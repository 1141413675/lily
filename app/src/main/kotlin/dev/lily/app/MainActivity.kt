package dev.lily.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.lily.app.ui.HandsGuide
import dev.lily.app.ui.LilyRoot
import dev.lily.app.ui.LilyTheme
import dev.lily.app.persona.AgentDirectory
import dev.lily.app.privacy.AgeGateScreen
import dev.lily.app.privacy.AppLockGate
import dev.lily.app.voice.CallService
import dev.lily.app.wellbeing.MinorModeLock
import dev.lily.app.wellbeing.WellbeingRuntime

class MainActivity : ComponentActivity() {
    override fun onStart() {
        super.onStart()
        (application as LilyApp).graph.uiVisible.value = true
        // 人已经回到 App：主动消息的汇总通知与缓存一起收掉，不会在下次开口时带出旧内容。
        (application as LilyApp).graph.notifier.clearProactive()
        // 记步服务到这里才起：这时 App 在前台，系统才允许启动前台服务。
        (application as LilyApp).startStepServiceIfAllowed()
    }

    override fun onStop() {
        (application as LilyApp).graph.uiVisible.value = false
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // 必须在 super.onCreate 之前：先挂上启动主题，首帧画完再换回 Theme.Lily。
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val graph = (application as LilyApp).graph
        openDestinationFrom(intent)
        setContent {
            val settings by graph.settings.settings.collectAsStateWithLifecycle()
            LilyTheme(mode = settings.appearance.mode) {
                Box(Modifier.fillMaxSize()) {
                    LilyRoot(graph)
                    // 第一次角色真要操作手机时，讲清楚读屏和悬浮窗两件事。
                    HandsGuide(graph)
                    // 年龄声明只问一次；确认前不让人往下用，也不和未成年人模式互相抢焦点。
                    AgeGateScreen()
                    MinorModeGate()
                    // 应用锁放在最上层：锁上时聊天、通话、设置都盖得住。
                    AppLockGate()
                }
            }
        }
    }

    /** 通知指定的是会话或正在进行的通话，导航只消费一次。 */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openDestinationFrom(intent)
    }

    private fun openDestinationFrom(intent: Intent?) {
        if (intent == null) return
        val graph = (application as LilyApp).graph
        val openCall = intent.getBooleanExtra(CallService.EXTRA_OPEN_CALL, false)
        val openChat = intent.getBooleanExtra(EXTRA_OPEN_CHAT, false)
        val chatAgentId = intent.getStringExtra(EXTRA_OPEN_CHAT_AGENT)
        intent.removeExtra(CallService.EXTRA_OPEN_CALL)
        intent.removeExtra(EXTRA_OPEN_CHAT)
        intent.removeExtra(EXTRA_OPEN_CHAT_AGENT)
        if (openCall) {
            graph.openCall.value = graph.activeCallAgentId()
        } else if (openChat) {
            val target = chatAgentId ?: AgentDirectory.PRIMARY_ID
            // 角色已经不在列表里（进了最近删除或被彻底删掉），就别打开一个空对话。
            if (graph.isAgentAvailable(target)) graph.openChat.value = target
        }
    }

    companion object {
        internal const val EXTRA_OPEN_CHAT = "dev.lily.app.extra.OPEN_CHAT"
        internal const val EXTRA_OPEN_CHAT_AGENT = "dev.lily.app.extra.OPEN_CHAT_AGENT"
    }
}

/**
 * 未成年人模式到每日上限后盖住整个界面。
 *
 * 挂在 Activity 根上而不是某一页里：聊天、通话、设置都盖得住，只能退出 App。
 * 计时由 [WellbeingRuntime] 每分钟推进，这里只跟着状态重算。
 */
@Composable
private fun MinorModeGate() {
    val activity = LocalActivity.current ?: return
    val store = WellbeingRuntime.store ?: return
    val state by store.state.collectAsStateWithLifecycle()
    val limitMs = state.settings.minorDailyLimitMinutes * 60_000L
    if (!state.settings.minorMode || state.day.totalMs < limitMs) return
    MinorModeLock(onExit = { activity.finishAffinity() })
}
