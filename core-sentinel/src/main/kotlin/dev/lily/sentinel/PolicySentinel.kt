package dev.lily.sentinel

import dev.lily.api.Action
import dev.lily.api.ApprovalGateway
import dev.lily.api.ApprovalRequest
import dev.lily.api.ApprovalScope
import dev.lily.api.AuditRecord
import dev.lily.api.AuditSink
import dev.lily.api.Decision
import dev.lily.api.GuardContext
import dev.lily.api.Point
import dev.lily.api.ScreenState
import dev.lily.api.Sentinel
import dev.lily.api.Skill
import dev.lily.api.UiNode
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException

/**
 * The rule-based [Sentinel] described in docs/ARCHITECTURE.md (Safety).
 *
 * Rules, first match wins:
 * 1. deny
 *    - any device action on a secure (FLAG_SECURE) screen except `back`, `home` and `wait`; the user
 *      must take over. `ask_user` and `finish` never touch the device and stay allowed;
 *    - `type` into a password node ([Action.TypeText.nodeId], else the focused editable node);
 *    - any device action except navigation on a permission dialog (permissioncontroller /
 *      packageinstaller): granting permissions is the user's own job;
 *    - when the skill lists `apps`: `launch` / `deeplink` naming a package outside them, and `tap`,
 *      `long_press`, `type` while the foreground package is outside them. Launchers and
 *      [selfPackage] are always permitted. System UI (status bar, permission dialogs) is not
 *      exempt: there only `back`/`home` (and swipes) go through.
 * 2. ask
 *    - `tap`, `long_press`, `type` whose target, or the acted-on node's text or description,
 *      contains a confirmation word: the built-in list, plus the skill's `confirm_before`, plus
 *      [extraConfirmWords]. Neither source can remove a built-in word. The node is
 *      resolved by id, or for points as the smallest node containing the point; for `type`
 *      without an id it is the focused editable node;
 *    - `deeplink` whose URI matches none of the skill's `deeplinks` templates by scheme and host
 *      (always, when there is no skill or the skill has no templates);
 *    - `type` into a password / verification-code / amount / address field, text that looks like an
 *      amount on a money screen or a code on a verification screen, and text going to a third
 *      party (a message or comment box, or an unnamed input while the screen shows a send button).
 *      Search fields and search screens are exempt.
 * 3. allow everything else.
 *
 * [authorize] remembers TASK-scoped approvals per task id, keyed by the matched confirmation word
 * (or the deeplink's scheme and host) until [endTask]. Every decision goes to [audit]. Thread-safe.
 */
class PolicySentinel(
    private val approvals: ApprovalGateway,
    private val audit: AuditSink,
    launcherPackages: Set<String> = DEFAULT_LAUNCHERS,
    private val selfPackage: String = "dev.lily.app",
    extraConfirmWords: List<String> = emptyList(),
    private val clock: () -> Long = System::currentTimeMillis,
) : Sentinel {

    private val launcherPackages: Set<String> = launcherPackages.toSet()
    private val baseWords: List<String> = ConfirmWords.normalize(ConfirmWords.BUILT_IN + extraConfirmWords)

    /** taskId -> approval keys granted with [ApprovalScope.TASK]. */
    private val taskApprovals = ConcurrentHashMap<String, MutableSet<String>>()

    override suspend fun guard(context: GuardContext, action: Action): Decision = evaluate(context, action).decision

    override suspend fun authorize(context: GuardContext, action: Action): Boolean {
        val verdict = evaluate(context, action)
        val decision = verdict.decision
        if (decision !is Decision.Ask) {
            record(context, action, decision, approved = null)
            return decision is Decision.Allow
        }
        val key = verdict.approvalKey
        if (key != null && taskApprovals[context.taskId]?.contains(key) == true) {
            record(context, action, decision, approved = true)
            return true
        }
        val answer = try {
            approvals.request(ApprovalRequest(context.taskId, action, decision.prompt, decision.reason))
        } catch (e: CancellationException) {
            record(context, action, decision, approved = false)
            throw e
        } catch (e: Exception) {
            null
        }
        val approved = answer?.approved == true
        if (approved && answer?.scope == ApprovalScope.TASK && key != null) {
            taskApprovals.computeIfAbsent(context.taskId) { ConcurrentHashMap.newKeySet() }.add(key)
        }
        record(context, action, decision, approved)
        return approved
    }

    /** Forgets the TASK-scoped approvals of [taskId]. */
    fun endTask(taskId: String) {
        taskApprovals.remove(taskId)
    }

    private fun record(context: GuardContext, action: Action, decision: Decision, approved: Boolean?) {
        audit.record(AuditRecord(clock(), context.taskId, context.stepIndex, action, decision, approved))
    }

    private class Verdict(val decision: Decision, val approvalKey: String? = null)

    private fun evaluate(context: GuardContext, action: Action): Verdict {
        deny(context, action)?.let { return Verdict(Decision.Deny(it)) }
        return ask(context, action) ?: Verdict(Decision.Allow())
    }

    // ---- rule 1: deny ----

    private fun deny(context: GuardContext, action: Action): String? {
        val screen = context.screen
        if (screen?.secure == true && action.touchesDevice() && !action.isNavigation()) {
            return "secure screen: the user must take over"
        }
        if (action is Action.TypeText && screen != null && typeTarget(screen, action)?.password == true) {
            return "typing into a password field"
        }
        // 授权默认不做：系统权限弹窗里点「允许 / 始终允许」只能由用户自己来。
        // 普通系统设置仍然可以操作（打开 WLAN 这类是已有的技能），只拦权限授予界面。
        val packageName = screen?.packageName
        if (packageName != null && isPermissionSurface(packageName) && action.touchesDevice() && !action.isNavigation()) {
            return "permission dialog: the user must grant it"
        }
        val skill = context.skill ?: return null
        if (skill.apps.isEmpty()) return null
        when (action) {
            is Action.LaunchApp ->
                if (!permitted(skill, action.packageName)) return "package ${action.packageName} is not in the apps of skill ${skill.name}"
            is Action.OpenDeeplink -> {
                val pkg = action.packageName
                if (pkg != null && !permitted(skill, pkg)) return "package $pkg is not in the apps of skill ${skill.name}"
            }
            is Action.Tap, is Action.LongPress, is Action.TypeText -> {
                val pkg = screen?.packageName
                if (pkg != null && !permitted(skill, pkg)) return "screen package $pkg is outside the apps of skill ${skill.name}"
            }
            else -> Unit
        }
        return null
    }

    private fun permitted(skill: Skill, packageName: String): Boolean =
        packageName in skill.apps || packageName == selfPackage || packageName in launcherPackages

    /** 系统的权限授予界面：Android 11 起是 permissioncontroller，旧机器是 packageinstaller。 */
    private fun isPermissionSurface(packageName: String): Boolean =
        packageName.contains("permissioncontroller") || packageName == "com.android.packageinstaller"

    private fun Action.isNavigation(): Boolean = this is Action.Back || this is Action.Home || this is Action.Wait

    private fun Action.touchesDevice(): Boolean = this !is Action.AskUser && this !is Action.Finish

    // ---- rule 2: ask ----

    private fun ask(context: GuardContext, action: Action): Verdict? = when (action) {
        is Action.Tap, is Action.LongPress -> askForWord(context, action)
        // 字段名里本来就有确认词的，沿用原来的提示；其余敏感输入再按硬规则补一次确认。
        is Action.TypeText -> askForWord(context, action) ?: askForTyping(context, action)
        is Action.OpenDeeplink -> askForDeeplink(context.skill, action)
        else -> null
    }

    /**
     * 打字前的硬规则：密码、验证码、金额、地址，以及会发给第三方的文字（消息、评论），
     * 都要先点一次确认再输入。搜索框和搜索页不拦——找东西不发出去、也不花钱。
     * 密码框在 rule 1 就已经拒绝，根本走不到这里。
     */
    private fun askForTyping(context: GuardContext, action: Action.TypeText): Verdict? {
        val text = action.text.trim()
        if (text.isEmpty()) return null
        val screen = context.screen
        val field = screen?.let { typeTarget(it, action) }
        val label = listOfNotNull(action.target, field?.text, field?.description)
            .joinToString(" ")
            .trim()
        if (SEARCH_WORDS.containsMatchIn(label)) return null

        if (SENSITIVE_FIELD.containsMatchIn(label)) {
            val what = when {
                CODE_FIELD.containsMatchIn(label) -> "验证码"
                AMOUNT_FIELD.containsMatchIn(label) -> "金额"
                ADDRESS_FIELD.containsMatchIn(label) -> "地址"
                else -> "密码或账户信息"
            }
            val prompt = if (what == "金额" && text.length <= 12) {
                "即将填写金额「$text」，是否继续？"
            } else {
                "即将填写$what，是否继续？"
            }
            return Verdict(Decision.Ask(prompt, "sensitive field in '$label'"), "typing:$what")
        }

        val screenText = screenWords(screen)
        if (AMOUNT_TEXT.matches(text) && AMOUNT_FIELD.containsMatchIn(screenText)) {
            return Verdict(Decision.Ask("即将填写金额「$text」，是否继续？", "amount on a money screen"), "typing:金额")
        }
        if (CODE_TEXT.matches(text) && CODE_FIELD.containsMatchIn(screenText)) {
            return Verdict(Decision.Ask("即将填写验证码，是否继续？", "code on a verification screen"), "typing:验证码")
        }
        if (MESSAGE_FIELD.containsMatchIn(label) || (label.isEmpty() && hasSendButton(screen))) {
            return Verdict(Decision.Ask("即将输入要发出去的内容，是否继续？", "typing into a message box"), "typing:消息")
        }
        return null
    }

    private fun screenWords(screen: ScreenState?): String =
        screen?.nodes?.joinToString(" ") { node -> listOfNotNull(node.text, node.description).joinToString(" ") }.orEmpty()

    /** 输入框本身没名字时，看界面上有没有「发送 / 发表 / 评论」这类按钮。 */
    private fun hasSendButton(screen: ScreenState?): Boolean = screen?.nodes?.any { node ->
        val text = (node.text ?: node.description)?.trim().orEmpty()
        text in SEND_BUTTONS
    } == true

    private fun askForWord(context: GuardContext, action: Action): Verdict? {
        val words = wordsFor(context.skill)
        val node = context.screen?.let { node(it, action) }
        val candidates = listOfNotNull(
            action.target?.let { "target" to it },
            node?.text?.let { "node text" to it },
            node?.description?.let { "node description" to it },
        )
        var best: Triple<String, String, String>? = null // word, where, text
        for ((where, text) in candidates) {
            val word = ConfirmWords.longestIn(text, words) ?: continue
            if (best == null || word.length > best.first.length) best = Triple(word, where, text)
        }
        val (word, where, text) = best ?: return null
        val label = text.trim().ellipsize(LABEL_MAX)
        val prompt = when (action) {
            is Action.LongPress -> "即将长按「$label」，是否继续？"
            is Action.TypeText -> if (action.submit) "即将在「$label」输入并提交，是否继续？" else "即将在「$label」输入内容，是否继续？"
            else -> "即将点击「$label」，是否继续？"
        }
        return Verdict(Decision.Ask(prompt, "confirmation word '$word' in $where"), "word:${word.lowercase()}")
    }

    private fun askForDeeplink(skill: Skill?, action: Action.OpenDeeplink): Verdict? {
        val target = SchemeHost.of(action.uri)
        if (skill != null && target != null && skill.deeplinks.values.any { SchemeHost.of(it) == target }) return null
        val reason = when {
            skill == null -> "deeplink without a skill"
            else -> "deeplink matches none of the deeplinks of skill ${skill.name}"
        }
        val prompt = "即将打开链接「${action.uri.ellipsize(URI_MAX)}」，是否继续？"
        return Verdict(Decision.Ask(prompt, reason), "deeplink:${target ?: action.uri}")
    }

    private fun wordsFor(skill: Skill?): List<String> =
        if (skill == null || skill.confirmBefore.isEmpty()) baseWords else ConfirmWords.normalize(baseWords + skill.confirmBefore)

    // ---- node resolution ----

    private fun node(screen: ScreenState, action: Action): UiNode? = when (action) {
        is Action.Tap -> byId(screen, action.nodeId) ?: action.point?.let { atPoint(screen, it) }
        is Action.LongPress -> byId(screen, action.nodeId) ?: action.point?.let { atPoint(screen, it) }
        is Action.TypeText -> typeTarget(screen, action)
        else -> null
    }

    private fun typeTarget(screen: ScreenState, action: Action.TypeText): UiNode? =
        if (action.nodeId != null) byId(screen, action.nodeId) else focusedEditable(screen)

    private fun byId(screen: ScreenState, id: Int?): UiNode? =
        id?.let { wanted -> screen.nodes.firstOrNull { it.id == wanted } }

    private fun focusedEditable(screen: ScreenState): UiNode? =
        screen.nodes.firstOrNull { it.focused && it.editable }

    /** Smallest node whose bounds contain [point]; on equal area the later (usually deeper) node. */
    private fun atPoint(screen: ScreenState, point: Point): UiNode? {
        var best: UiNode? = null
        var bestArea = Long.MAX_VALUE
        for (node in screen.nodes) {
            val b = node.bounds
            if (point.x !in b.left..b.right || point.y !in b.top..b.bottom) continue
            val area = (b.right - b.left).toLong() * (b.bottom - b.top).toLong()
            if (area <= bestArea) {
                best = node
                bestArea = area
            }
        }
        return best
    }

    private fun String.ellipsize(max: Int): String = if (length <= max) this else take(max - 1) + "…"

    companion object {
        /** Common home-screen packages: AOSP, Pixel, Samsung, Xiaomi, Huawei, Honor, OPPO/realme, vivo, OnePlus, Meizu. */
        val DEFAULT_LAUNCHERS: Set<String> = setOf(
            "com.android.launcher",
            "com.android.launcher2",
            "com.android.launcher3",
            "com.google.android.apps.nexuslauncher",
            "com.sec.android.app.launcher",
            "com.miui.home",
            "com.huawei.android.launcher",
            "com.hihonor.android.launcher",
            "com.oppo.launcher",
            "com.bbk.launcher2",
            "net.oneplus.launcher",
            "com.meizu.flyme.launcher",
        )

        /** Built-in confirmation words; skills and [extraConfirmWords] can only add to them. */
        val BUILT_IN_CONFIRM_WORDS: List<String> = ConfirmWords.BUILT_IN

        private const val LABEL_MAX = 24
        private const val URI_MAX = 80

        // ---- 输入敏感度的判断词；都按中文界面和常见英文控件写，宁可多问一次 ----

        /** 这些字段里输入要先确认：密码、验证码、金额、地址。 */
        private val SENSITIVE_FIELD = Regex("密码|验证码|校验码|动态码|短信码|金额|价格|总价|付款|支付|转账|收款|地址|收货|收件人")
        private val CODE_FIELD = Regex("验证码|校验码|动态码|短信码")
        private val AMOUNT_FIELD = Regex("金额|价格|总价|付款|支付|转账|收款|订单|充值|红包")
        private val ADDRESS_FIELD = Regex("地址|收货|收件人")
        private val MESSAGE_FIELD = Regex("消息|评论|回复|留言|说点什么|写点什么|发表|发送")

        /** 搜索框和搜索页：找东西不发出去、也不花钱，不拦。 */
        private val SEARCH_WORDS = Regex("搜索|查找|搜一搜|search", RegexOption.IGNORE_CASE)

        /** 界面上能看见这些按钮，说明当前输入框里的字会被发出去。 */
        private val SEND_BUTTONS = setOf("发送", "发表", "发布", "评论", "回复", "留言", "投稿")

        /** 纯金额、纯验证码样子的文本。 */
        private val AMOUNT_TEXT = Regex("^[¥￥$]?\\s*\\d{1,9}([.,]\\d{1,2})?\\s*(元|块)?$")
        private val CODE_TEXT = Regex("^\\d{4,8}$")
    }
}
