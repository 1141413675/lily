package dev.lily.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.content.ContextCompat
import dev.lily.app.session.PendingApproval
import dev.lily.app.session.PendingQuestion

/** Notification channels and the four notifications: status (foreground service), approval, question, reminder. */
class Notifier(private val context: Context, private val name: () -> String = { context.getString(R.string.app_name) }) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    fun createChannels() {
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_STATUS, context.getString(R.string.channel_status), NotificationManager.IMPORTANCE_LOW).apply {
                description = context.getString(R.string.channel_status_description)
                setShowBadge(false)
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ATTENTION, context.getString(R.string.channel_attention), NotificationManager.IMPORTANCE_HIGH).apply {
                description = context.getString(R.string.channel_attention_description)
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_REMINDERS, context.getString(R.string.channel_reminders), NotificationManager.IMPORTANCE_HIGH).apply {
                description = context.getString(R.string.channel_reminders_description)
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_CALL, context.getString(R.string.channel_call), NotificationManager.IMPORTANCE_LOW).apply {
                description = context.getString(R.string.channel_call_description)
                setShowBadge(false)
                setSound(null, null)
            },
        )
    }

    /**
     * 通话中的持续通知：点回通话页；挂断、未接后由 [CallService] 撤掉。
     *
     * 样式走 [NotificationCompat.CallStyle]：系统会把它认成「正在进行的通话」，
     * 再配合 [requestPromotedOngoing] 申请上岛 —— Android 16 起这类通知会被系统提升成
     * 状态栏胶囊（国产 ROM 上叫灵动岛/流体云/超级岛），退到桌面也能看到通话还在继续。
     */
    fun call(startedAt: Long): Notification {
        val callerName = name()
        return notification(
            channel = CHANNEL_CALL,
            title = context.getString(R.string.notification_call),
            text = context.getString(R.string.notification_call_return),
            hiddenTitle = context.getString(R.string.notification_call),
            hiddenText = context.getString(R.string.notification_call_return),
        ) { hidden ->
            // 锁屏上只留「正在通话」和 App 名，不出现角色名。
            val who = if (hidden) context.getString(R.string.app_name) else callerName
            val caller = Person.Builder()
                .setName(who)
                .setKey(dev.lily.app.persona.AgentDirectory.PRIMARY_ID)
                .setImportant(true)
                .build()
            setStyle(
                // CallStyle 的第二个参数是通知上那颗「挂断」键；点它要真挂断，不能跳回 App。
                NotificationCompat.CallStyle.forOngoingCall(caller, hangUpCall())
                    .setIsVideo(false),
            )
            setOngoing(true)
            setOnlyAlertOnce(true)
            setSilent(true)
            // 普通状态下通话通知要能在锁屏上直接操作；脱敏由出口设成 SECRET，这里不覆盖。
            if (!hidden) setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            setCategory(NotificationCompat.CATEGORY_CALL)
            setWhen(startedAt)
            setUsesChronometer(true)
            setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            setContentIntent(openCall())
            // 状态栏胶囊只显示短文本；不写就退回应用名，和展开后的角色名对不上。
            extras.putString(EXTRA_SHORT_CRITICAL_TEXT, who)
            requestPromotedOngoing(this)
        }
    }

    /**
     * 申请把通知提升成「实时更新」：这是上岛的那一步。
     *
     * androidx.core 1.17 的 `setRequestPromotedOngoing` 就是往通知 extras 里写一个布尔，
     * 这里直接写同样的键，就不必把整个依赖树升到需要 JDK 21 的版本。低版本系统读到
     * 不认识的键会直接忽略，不会有副作用。
     */
    private fun requestPromotedOngoing(builder: NotificationCompat.Builder) {
        builder.extras.putBoolean(EXTRA_REQUEST_PROMOTED_ONGOING, true)
    }

    /**
     * 所有通知的唯一出口。
     *
     * 标题、正文、展开正文、多行汇总和锁屏可见性都只在这里决定：「隐藏通知内容」
     * 开启时一律换成 [hiddenTitle]/[hiddenText] 并把可见性设为 SECRET。
     * 各条通知只负责描述「正常情况下的文案」，没有机会漏掉脱敏，也不存在
     * 「这条通道忘了加开关」的可能。
     *
     * [configure] 拿得到 `hidden`，只用于需要按是否脱敏换素材的地方（通话的来电人）。
     */
    private fun notification(
        channel: String,
        title: String,
        text: String?,
        hiddenTitle: String,
        hiddenText: String,
        bigText: String? = text,
        lines: List<String> = emptyList(),
        subText: String? = null,
        configure: NotificationCompat.Builder.(hidden: Boolean) -> Unit = {},
    ): Notification {
        val hidden = hideContent()
        val builder = builder(channel)
            .setContentTitle(if (hidden) hiddenTitle else title)
            .setContentText(if (hidden) hiddenText else text)
            .setVisibility(if (hidden) NotificationCompat.VISIBILITY_SECRET else NotificationCompat.VISIBILITY_PRIVATE)
        when {
            hidden -> builder.setStyle(NotificationCompat.BigTextStyle().bigText(hiddenText))
            lines.isNotEmpty() -> {
                val inbox = NotificationCompat.InboxStyle()
                lines.forEach(inbox::addLine)
                builder.setStyle(inbox)
                subText?.let(builder::setSubText)
            }

            else -> builder.setStyle(NotificationCompat.BigTextStyle().bigText(bigText ?: text.orEmpty()))
        }
        configure(builder, hidden)
        return builder.build()
    }

    /** 唯一允许调用 `manager.notify` 的地方；权限没给就什么都不发。 */
    private fun post(id: Int, notification: Notification) {
        if (!allowed()) return
        manager.notify(id, notification)
    }

    fun status(text: String?): Notification = notification(
        channel = CHANNEL_STATUS,
        title = context.getString(R.string.notification_running),
        text = text,
        hiddenTitle = context.getString(R.string.notification_running),
        hiddenText = HIDDEN_STATUS,
    ) {
        setOngoing(true)
        setOnlyAlertOnce(true)
        setSilent(true)
        setCategory(NotificationCompat.CATEGORY_SERVICE)
        setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        setContentIntent(openChat())
        addAction(0, context.getString(R.string.chat_stop), action(NotificationActionReceiver.ACTION_STOP, null))
    }

    /** Refreshes the foreground notification posted by [AgentService]. */
    fun updateStatus(text: String?) {
        post(ID_STATUS, status(text))
    }

    fun showApproval(pending: PendingApproval?) {
        if (pending == null) return manager.cancel(ID_APPROVAL)
        post(
            ID_APPROVAL,
            notification(
                channel = CHANNEL_ATTENTION,
                title = context.getString(R.string.approval_title),
                text = pending.request.prompt,
                hiddenTitle = context.getString(R.string.approval_title),
                hiddenText = HIDDEN_APPROVAL,
            ) {
                setPriority(NotificationCompat.PRIORITY_HIGH)
                setCategory(NotificationCompat.CATEGORY_REMINDER)
                setOngoing(true)
                setContentIntent(openChat())
                addAction(0, context.getString(R.string.approval_once), action(NotificationActionReceiver.ACTION_APPROVE_ONCE, pending.id))
                addAction(0, context.getString(R.string.approval_task), action(NotificationActionReceiver.ACTION_APPROVE_TASK, pending.id))
                addAction(0, context.getString(R.string.approval_deny), action(NotificationActionReceiver.ACTION_DENY, pending.id))
            },
        )
    }

    fun showQuestion(pending: PendingQuestion?) {
        if (pending == null) return manager.cancel(ID_QUESTION)
        post(
            ID_QUESTION,
            notification(
                channel = CHANNEL_ATTENTION,
                title = context.getString(if (pending.takeover) R.string.chat_takeover_label else R.string.notification_question),
                text = pending.question,
                hiddenTitle = context.getString(R.string.notification_question),
                hiddenText = HIDDEN_QUESTION,
            ) {
                setPriority(NotificationCompat.PRIORITY_HIGH)
                setAutoCancel(true)
                setContentIntent(openChat())
            },
        )
    }

    /** Heads-up notification posted when a reminder_set alarm fires. */
    fun showReminder(id: Int, text: String) {
        post(
            id,
            notification(
                channel = CHANNEL_REMINDERS,
                title = context.getString(R.string.reminder_title),
                text = text,
                hiddenTitle = HIDDEN_TITLE,
                hiddenText = HIDDEN_TAP,
            ) {
                setPriority(NotificationCompat.PRIORITY_HIGH)
                setCategory(NotificationCompat.CATEGORY_REMINDER)
                setAutoCancel(true)
                setContentIntent(openApp())
            },
        )
    }

    /** 主动开口：复用提醒渠道，系统勿扰（DND）照常生效。 */
    fun showProactive(text: String, agentId: String? = null, agentName: String = name()) {
        val body = text.trim()
        if (body.isEmpty()) return
        // 多个角色同时开口时合成一条：同一个角色后来的那句覆盖自己那条，别人那句留着。
        val notification = synchronized(proactiveLock) {
            val key = agentId ?: agentName
            proactiveLines.remove(key)
            proactiveLines[key] = ProactiveLine(agentId, agentName, body)
            while (proactiveLines.size > MAX_PROACTIVE_LINES) proactiveLines.remove(proactiveLines.keys.first())
            buildProactive(proactiveLines.values.toList())
        }
        post(ID_PROACTIVE, notification)
    }

    /**
     * 汇总通知：一个角色只留最新一句，最多 [MAX_PROACTIVE_LINES] 个角色。
     *
     * 只有一个角色时仍是「角色名 + 原话」，点开直达角色的对话；
     * 多个角色时标题说「新的消息」，正文按「名字：内容」列成几行，点开回到会话列表。
     */
    private fun buildProactive(entries: List<ProactiveLine>): Notification {
        val many = entries.size > 1
        val latest = entries.last()
        return notification(
            channel = CHANNEL_REMINDERS,
            title = if (many) "新的消息" else latest.name,
            text = if (many) "${entries.size} 个角色发来消息" else latest.text,
            hiddenTitle = HIDDEN_TITLE,
            hiddenText = HIDDEN_MESSAGE,
            lines = if (many) {
                entries.takeLast(MAX_PROACTIVE_LINES).map { line ->
                    "${line.name}：${line.text.replace('\n', ' ').take(80)}"
                }
            } else {
                emptyList()
            },
            subText = if (many) "${entries.size} 个角色" else null,
        ) {
            setPriority(NotificationCompat.PRIORITY_HIGH)
            setCategory(NotificationCompat.CATEGORY_REMINDER)
            setAutoCancel(true)
            setDeleteIntent(dismissProactive())
            setContentIntent(if (many) openApp() else openChat(latest.agentId))
        }
    }

    /** 汇总缓存与通知一起清掉：打开 App、或用户手动划掉通知时调用。 */
    fun clearProactive() {
        synchronized(proactiveLock) { proactiveLines.clear() }
        manager.cancel(ID_PROACTIVE)
    }

    /** 用户划掉通知：只清缓存，通知本身已经被系统移除。 */
    fun clearProactiveCache() {
        synchronized(proactiveLock) { proactiveLines.clear() }
    }

    private data class ProactiveLine(val agentId: String?, val name: String, val text: String)

    private val proactiveLock = Any()
    private val proactiveLines = LinkedHashMap<String, ProactiveLine>()

    /**
     * 动态互动：角色赞了你的动态、评论了你的动态，或者直接私聊找你。
     *
     * 只在 App 不可见时由调用方触发；点一下回到 App，由动态页 / 聊天页自己接上。
     */
    fun showFeedActivity(text: String, agentName: String = name()) {
        post(
            ID_FEED,
            notification(
                channel = CHANNEL_REMINDERS,
                title = agentName,
                text = text,
                hiddenTitle = HIDDEN_FEED,
                hiddenText = HIDDEN_TAP,
            ) {
                setPriority(NotificationCompat.PRIORITY_DEFAULT)
                setCategory(NotificationCompat.CATEGORY_SOCIAL)
                setAutoCancel(true)
                setContentIntent(openApp())
            },
        )
    }

    /** 消息和待处理事项直接打开会话，复用活动以保留会话草稿。 */
    private fun openChat(agentId: String? = null): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_OPEN_CHAT, true)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (agentId != null) {
            intent.identifier = agentId
            intent.putExtra(MainActivity.EXTRA_OPEN_CHAT_AGENT, agentId)
        }
        return PendingIntent.getActivity(
            context, 1, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    /** 隐私开关：开了就只留一句通用提示，正文不上锁屏。 */
    private fun hideContent(): Boolean = dev.lily.app.privacy.Privacy.isHideNotificationContent(context)

    private fun allowed(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** 通知右侧的大图用新版应用图标；小图标只能是单色剪影，两者各司其职。 */
    private val largeIcon: Bitmap? by lazy {
        runCatching { BitmapFactory.decodeResource(context.resources, R.drawable.ic_launcher_art) }.getOrNull()
    }

    private fun builder(channel: String): NotificationCompat.Builder {
        val builder = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification_lily)
            .setColor(ContextCompat.getColor(context, R.color.lily_notification_accent))
        largeIcon?.let(builder::setLargeIcon)
        return builder
    }

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** 点通知回到正在进行的通话，由 MainActivity 转成 openCall 事件。 */
    private fun openCall(): PendingIntent = PendingIntent.getActivity(
        context,
        5,
        Intent(context, MainActivity::class.java)
            .putExtra(dev.lily.app.voice.CallService.EXTRA_OPEN_CALL, true)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** 通知上的「挂断」：发给广播接收器，由它找到当前通话并结束。 */
    private fun hangUpCall(): PendingIntent = PendingIntent.getBroadcast(
        context,
        6,
        Intent(context, NotificationActionReceiver::class.java)
            .setAction(NotificationActionReceiver.ACTION_END_CALL),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** 汇总通知被划掉：顺手清掉缓存，下一条消息不会把旧的几条再带出来。 */
    private fun dismissProactive(): PendingIntent = PendingIntent.getBroadcast(
        context,
        7,
        Intent(context, NotificationActionReceiver::class.java)
            .setAction(NotificationActionReceiver.ACTION_DISMISS_PROACTIVE),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun action(action: String, approvalId: Long?): PendingIntent {
        val intent = Intent(context, NotificationActionReceiver::class.java).setAction(action)
        if (approvalId != null) intent.putExtra(NotificationActionReceiver.EXTRA_APPROVAL_ID, approvalId)
        return PendingIntent.getBroadcast(context, action.hashCode(), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    companion object {
        const val CHANNEL_STATUS = "status"
        const val CHANNEL_ATTENTION = "attention"
        const val CHANNEL_REMINDERS = "reminders"
        const val CHANNEL_CALL = "calls"
        const val ID_STATUS = 1
        const val ID_APPROVAL = 2
        const val ID_QUESTION = 3
        const val ID_PROACTIVE = 4
        const val ID_CALL = 5
        const val ID_FEED = 7

        /** 主动开口汇总里最多保留几个角色；多的从最旧的开始丢。 */
        const val MAX_PROACTIVE_LINES = 5

        /** Live Updates（实时更新）的请求键：系统据此把通知提升成状态栏胶囊。 */
        const val EXTRA_REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing"

        /** 状态栏胶囊上的短文本键：和上面一样直接写平台键，免得把 core 升到要 JDK 21 的版本。 */
        const val EXTRA_SHORT_CRITICAL_TEXT = "android.shortCriticalText"

        /** 「隐藏通知内容」开启时替换文案用的几句话；不出现任何聊天内容与角色名之外的信息。 */
        private const val HIDDEN_STATUS = "正在处理"
        private const val HIDDEN_TITLE = "有新消息"
        private const val HIDDEN_TAP = "点开看看"
        private const val HIDDEN_MESSAGE = "收到一条新消息"
        private const val HIDDEN_FEED = "有新动态"
        private const val HIDDEN_APPROVAL = "有一件事等你确认"
        private const val HIDDEN_QUESTION = "有一句话等你回答"
    }
}
