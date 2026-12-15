package dev.lily.app.privacy

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.lily.app.ui.LocalLilyPalette
import dev.lily.app.ui.Radius
import dev.lily.app.ui.SizeTokens
import dev.lily.app.ui.Space
import dev.lily.app.wellbeing.WellbeingRuntime
import dev.lily.app.wellbeing.WellbeingStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 年龄声明：第一次进入时问一次，选完记在本机。
 *
 * 没有并进 [Privacy] 的应用锁，也没有放进会被「彻底删除」清掉的 `wellbeing.json`：
 * 删完交互数据不该连带把年龄声明也忘了，否则下次打开又要问一遍。
 */
object AgeGate {

    data class State(
        val declared: Boolean = false,
        val adult: Boolean = true,
    )

    private const val FILE = "age_gate"
    private const val KEY_DECLARED = "declared"
    private const val KEY_ADULT = "adult"

    @Volatile
    private var prefs: SharedPreferences? = null

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    /** 由 [dev.lily.app.LilyApp] 启动时调一次；重复调用无副作用。 */
    fun install(context: Context) {
        if (prefs != null) return
        synchronized(this) {
            if (prefs != null) return
            val p = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            prefs = p
            _state.value = State(
                declared = p.getBoolean(KEY_DECLARED, false),
                adult = p.getBoolean(KEY_ADULT, true),
            )
        }
    }

    /** 记下选择。声明为未成年人时由调用方顺带打开未成年人模式。 */
    fun declare(adult: Boolean) {
        prefs?.edit()?.putBoolean(KEY_DECLARED, true)?.putBoolean(KEY_ADULT, adult)?.apply()
        _state.value = State(declared = true, adult = adult)
    }
}

/**
 * 年龄门：挂在 Activity 根部，第一次进入时盖住整个界面。
 *
 * 不能返回、不能滑掉，只能选一个年龄或退出 App。选「未满 18 岁」时打开已有的
 * 未成年人模式，之后的行为完全交给「使用与陪伴」里那套规则，这里不再重复限制。
 */
@Composable
fun AgeGateScreen() {
    val activity = LocalActivity.current ?: return
    val state by AgeGate.state.collectAsStateWithLifecycle()
    if (state.declared) return

    val palette = LocalLilyPalette.current
    val store = WellbeingRuntime.store
    val limit = store?.state?.value?.settings?.minorDailyLimitMinutes
        ?: WellbeingStore.DEFAULT_MINOR_LIMIT_MINUTES

    BackHandler(onBack = {})
    Column(
        Modifier.fillMaxSize().background(palette.surface2).padding(Space.page),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            "先确认一下年龄",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.SemiBold,
            color = palette.ink,
        )
        Spacer(Modifier.height(Space.lg))
        Text(
            "按你实际的年龄选。选完会记住，以后不再问。",
            style = MaterialTheme.typography.bodyMedium,
            color = palette.ink2,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(Space.xxl))
        AgeOption("我已满 18 岁") {
            AgeGate.declare(adult = true)
        }
        Spacer(Modifier.height(Space.sm))
        AgeOption("我还不到 18 岁") {
            // 先把未成年人模式打开，再落声明；两步都在主线程，界面下一帧就换过来。
            store?.let { it.setSettings(it.state.value.settings.copy(minorMode = true)) }
            AgeGate.declare(adult = false)
        }
        Spacer(Modifier.height(Space.lg))
        Text(
            "选「我还不到 18 岁」会打开未成年人模式：每天 $limit 分钟，到点锁住，第二天恢复。" +
                "之后可以在「我的 → 使用与陪伴」里调整。",
            style = MaterialTheme.typography.bodyMedium,
            color = palette.ink2,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(Space.xxl))
        Text(
            "退出",
            style = MaterialTheme.typography.bodyMedium,
            color = palette.ink2,
            modifier = Modifier
                .heightIn(min = SizeTokens.touchTarget)
                .clickable { activity.finishAffinity() }
                .padding(horizontal = Space.xl, vertical = Space.lg),
        )
    }
}

@Composable
private fun AgeOption(text: String, onClick: () -> Unit) {
    val palette = LocalLilyPalette.current
    Text(
        text,
        style = MaterialTheme.typography.bodyLarge,
        color = palette.ink,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = SizeTokens.touchTarget)
            .clip(RoundedCornerShape(Radius.lg))
            .background(palette.surface2)
            .clickable(onClick = onClick)
            .padding(vertical = Space.lg),
    )
}
