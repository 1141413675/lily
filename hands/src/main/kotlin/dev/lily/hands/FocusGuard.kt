package dev.lily.hands

import android.accessibilityservice.AccessibilityService
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/** 当前这把锁：锁到什么时候、允许哪些应用、拦住之后退回哪里。 */
data class FocusLock(
    val until: Long,
    val allowed: Set<String>,
    val returnTo: String?,
    val startedAt: Long,
) {
    fun remainingMs(now: Long = System.currentTimeMillis()): Long = (until - now).coerceAtLeast(0)
}

/**
 * 专注锁：把前台守在允许范围内，离开就退回。
 *
 * 这是能力层，不带人格——开不开、锁多久、允许哪些应用都由角色和用户决定。
 *
 * 几条刻意的边界：
 * - 只在无障碍服务活着时生效。服务被系统关掉，锁随之失效，不会把人锁在门外。
 * - 系统界面、输入法、桌面、拨号、设置永远放行。设置放行是有意留的最后一条脱身路：
 *   宁可让用户自己关掉无障碍，也不要制造一个真的出不去的手机关。
 * - 通知常驻并在到期后自动解除，解不掉的锁不能存在。
 */
object FocusGuard {

    const val ACTION_DISARM = "dev.lily.hands.FOCUS_DISARM"

    private const val CHANNEL_ID = "focus"
    private const val NOTIFICATION_ID = 4201
    private const val BLOCK_COOLDOWN_MS = 1_200L
    private const val BACK_SETTLE_MS = 700L
    private const val HOME_SETTLE_MS = 350L
    private const val MAX_MINUTES = 8 * 60

    private val _lock = MutableStateFlow<FocusLock?>(null)
    val lock: StateFlow<FocusLock?> = _lock.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val lastBlockedAt = AtomicLong(0)

    @Volatile
    private var lastBlockedPackage: String? = null

    @Volatile
    private var expiryJob: Job? = null

    fun isArmed(): Boolean = _lock.value != null

    /** 开始一轮专注。[allowed] 是额外放行的包名，系统必需项由 [systemPackages] 兜底。 */
    fun arm(
        service: LilyAccessibilityService,
        allowed: Set<String>,
        minutes: Int,
        returnTo: String?,
    ): FocusLock {
        val now = System.currentTimeMillis()
        val mins = minutes.coerceIn(1, MAX_MINUTES)
        val lock = FocusLock(
            until = now + mins * 60_000L,
            allowed = allowed.map { it.trim() }.filter { it.isNotEmpty() }.toSet(),
            returnTo = returnTo?.takeIf { it.isNotBlank() },
            startedAt = now,
        )
        _lock.value = lock
        lastBlockedPackage = null
        lastBlockedAt.set(0)
        expiryJob?.cancel()
        expiryJob = scope.launch {
            delay(lock.remainingMs())
            if (_lock.value?.startedAt == lock.startedAt) disarm(service)
        }
        showNotification(service, lock)
        return lock
    }

    /** 解除。传入 null 只清状态，不碰通知（服务已经断开时用）。 */
    fun disarm(context: Context?) {
        expiryJob?.cancel()
        expiryJob = null
        _lock.value = null
        context?.let {
            runCatching { NotificationManagerCompat.from(it).cancel(NOTIFICATION_ID) }
        }
    }

    /** 前台变了：不在锁的范围内就退回去。由 [LilyAccessibilityService] 在每次窗口变化时调用。 */
    fun onForeground(service: LilyAccessibilityService, packageName: String) {
        val lock = _lock.value ?: return
        val now = System.currentTimeMillis()
        if (now >= lock.until) {
            disarm(service)
            return
        }
        if (packageName.isBlank()) return
        if (packageName == service.packageName) return
        if (packageName in lock.allowed) return
        if (packageName in systemPackages(service)) return

        // 退回动作本身也会触发窗口变化：同一个包短时间内只拦一次，避免来回拉锯。
        val previous = lastBlockedPackage
        if (previous == packageName && now - lastBlockedAt.get() < BLOCK_COOLDOWN_MS) return
        lastBlockedPackage = packageName
        lastBlockedAt.set(now)
        block(service, packageName, lock)
    }

    private fun block(service: LilyAccessibilityService, packageName: String, lock: FocusLock) {
        service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        scope.launch {
            delay(BACK_SETTLE_MS)
            // 返回键被 App 吃掉（如「再按一次退出」）时才升级到回桌面 + 拉起目标。
            if (service.foreground.value?.packageName != packageName) return@launch
            service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
            delay(HOME_SETTLE_MS)
            openApp(service, lock.returnTo ?: service.packageName)
        }
    }

    /** 永远放行的包：系统界面、输入法、桌面、拨号、设置，以及我们自己。 */
    private fun systemPackages(context: Context): Set<String> {
        val pm = context.packageManager
        val set = mutableSetOf(
            "android",
            "com.android.systemui",
            "com.android.settings",
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller",
        )
        context.packageName.takeIf { it.isNotBlank() }?.let { set += it }
        runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        }.getOrNull()?.substringBefore('/')?.takeIf { it.isNotBlank() }?.let { set += it }
        runCatching {
            @Suppress("DEPRECATION")
            pm.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
                ?.activityInfo?.packageName
        }.getOrNull()?.takeIf { it.isNotBlank() }?.let { set += it }
        runCatching {
            @Suppress("DEPRECATION")
            pm.resolveActivity(Intent(Intent.ACTION_DIAL), 0)?.activityInfo?.packageName
        }.getOrNull()?.takeIf { it.isNotBlank() }?.let { set += it }
        return set
    }

    private fun openApp(context: Context, packageName: String) {
        val intent = context.packageManager.getLaunchIntentForPackage(packageName) ?: return
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        runCatching { context.startActivity(intent) }
    }

    private fun showNotification(service: LilyAccessibilityService, lock: FocusLock) {
        val manager = NotificationManagerCompat.from(service)
        createChannel(service)
        val stop = PendingIntent.getBroadcast(
            service,
            0,
            Intent(ACTION_DISARM).setPackage(service.packageName),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val open = service.packageManager.getLaunchIntentForPackage(service.packageName)?.let {
            PendingIntent.getActivity(
                service,
                1,
                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }
        val clock = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(lock.until))
        val builder = NotificationCompat.Builder(service, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
            .setContentTitle("专注中，到 $clock 结束")
            .setContentText("离开允许的应用会退回，点这里可以立刻结束")
            .setOngoing(true)
            .setSilent(true)
            .addAction(0, "结束专注", stop)
        open?.let { builder.setContentIntent(it) }
        runCatching { manager.notify(NOTIFICATION_ID, builder.build()) }
    }

    private fun createChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "专注", NotificationManager.IMPORTANCE_LOW).apply {
                description = "专注期间的常驻提醒，结束入口在这里"
                setShowBadge(false)
            },
        )
    }
}