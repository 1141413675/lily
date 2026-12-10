package dev.lily.app.town

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import dev.lily.app.ui.LilyTheme

/**
 * 小镇的独立入口。
 *
 * 先做成单独一页，不挤进 `LilyRoot` 的导航状态机——切片阶段要能随时打开看效果，
 * 也不至于让一次试验影响主流程。等这一屏定下来，再从「小家」那一栏接进去。
 *
 * 启动：adb shell am start -n dev.lily.app/.town.TownActivity
 */
class TownActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // 游戏页全屏：状态栏会压住屋顶，也让整屏比例对不上 176×400 的整数倍。
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        setContent {
            LilyTheme {
                TownScreen(onExit = { finish() })
            }
        }
    }
}