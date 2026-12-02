package dev.lily.app.privacy

import android.app.Activity
import android.app.KeyguardManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.lily.app.ui.LocalLilyPalette
import dev.lily.app.ui.Radius
import dev.lily.app.ui.Space
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 这一次进程里的锁闩。
 *
 * 锁是「扣上就不再自己弹开」的：回到前台按 [AppLockPolicy] 判断要不要扣上，
 * 扣上之后只有 [onUnlocked]（系统验证通过）能解开。时间窗口只决定「锁不锁」，
 * 不决定「解不解」——取消验证、20 秒内切回来这些都不该把锁放掉。
 *
 * 放在进程级而不是 Composable 里，屏幕旋转、页面切换都不会把「刚解锁过」弄丢。
 * 进程被杀之后就清零，等于冷启动重新验证。
 */
class AppLockState {

    private var lastUnlockedAt = 0L
    private var backgroundedAt = 0L

    private val _locked = MutableStateFlow(false)
    val locked: StateFlow<Boolean> = _locked.asStateFlow()

    @Synchronized
    fun onForeground(enabled: Boolean, deviceSecure: Boolean, now: Long) {
        // 开关关掉、或手机没有锁屏密码：锁必须放行，否则用户会被自己的开关困住。
        if (!enabled || !deviceSecure) {
            lastUnlockedAt = 0L
            backgroundedAt = 0L
            _locked.value = false
            return
        }
        // 已经扣上了就什么都不做——这里没有「顺便解开」的分支。
        if (_locked.value) return
        if (AppLockPolicy.shouldLock(enabled, deviceSecure, lastUnlockedAt, backgroundedAt, now)) {
            _locked.value = true
        }
    }

    @Synchronized
    fun onBackground(now: Long) {
        backgroundedAt = now
    }

    /** 唯一能解开的入口：系统验证通过。 */
    @Synchronized
    fun onUnlocked(now: Long) {
        lastUnlockedAt = now
        _locked.value = false
    }
}

/** 进程级的那一把锁；界面与生命周期的观察都从这里读。 */
object AppLockSession {
    private val state = AppLockState()

    val locked: StateFlow<Boolean> get() = state.locked

    fun onForeground(enabled: Boolean, deviceSecure: Boolean, now: Long) =
        state.onForeground(enabled, deviceSecure, now)

    fun onBackground(now: Long) = state.onBackground(now)

    fun onUnlocked(now: Long) = state.onUnlocked(now)
}

/**
 * 应用锁：挂在 Activity 根部，盖住聊天、动态、设置和通话。
 *
 * 用系统的「确认锁屏密码」页验证，不额外接指纹库：
 * 手机怎么解锁，这里就怎么解锁；没设锁屏密码时开关不生效（隐私页会写清楚）。
 */
@Composable
fun AppLockGate() {
    val context = LocalContext.current
    val activity = context as? Activity ?: return
    val owner = LocalLifecycleOwner.current
    val state by Privacy.state.collectAsStateWithLifecycle()
    val locked by AppLockSession.locked.collectAsStateWithLifecycle()
    val keyguard = remember(context) { context.getSystemService(KeyguardManager::class.java) }
    val secure = remember(keyguard, state.appLock) { keyguard?.isDeviceSecure == true }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) AppLockSession.onUnlocked(System.currentTimeMillis())
    }

    fun prompt() {
        val intent = keyguard?.createConfirmDeviceCredentialIntent("解锁", "验证后继续") ?: return
        // 起不来验证页就保持锁定：失败不是「验证通过」，不能放行。
        runCatching { launcher.launch(intent) }
    }

    DisposableEffect(owner, state.appLock, secure) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START ->
                    AppLockSession.onForeground(state.appLock, secure, System.currentTimeMillis())
                Lifecycle.Event.ON_STOP -> AppLockSession.onBackground(System.currentTimeMillis())
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        // 组合发生在 onStart 之后的情况：补记一次，冷启动才拦得住。
        AppLockSession.onForeground(state.appLock, secure, System.currentTimeMillis())
        onDispose { owner.lifecycle.removeObserver(observer) }
    }

    // 锁上了就立刻要密码；用户取消后停在锁屏页，由按钮再发起一次。
    LaunchedEffect(locked, secure) {
        if (locked && secure) prompt()
    }

    if (!locked) return
    BackHandler(onBack = {})
    LockedScreen(onUnlock = ::prompt, onExit = { activity.finishAffinity() })
}

@Composable
private fun LockedScreen(onUnlock: () -> Unit, onExit: () -> Unit) {
    val palette = LocalLilyPalette.current
    Column(
        Modifier.fillMaxSize().background(palette.surfaceLow).padding(Space.page),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            Icons.Outlined.Lock,
            contentDescription = null,
            tint = palette.ink2,
            modifier = Modifier.size(40.dp),
        )
        Spacer(Modifier.height(Space.lg))
        Text(
            "已锁定",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.SemiBold,
            color = palette.ink,
        )
        Spacer(Modifier.height(Space.sm))
        Text(
            "验证手机锁屏密码后继续。",
            style = MaterialTheme.typography.bodyMedium,
            color = palette.ink2,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(Space.block))
        Text(
            "解锁",
            style = MaterialTheme.typography.bodyLarge,
            color = palette.accentOnSoft,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(Radius.lg))
                .background(palette.accentSoft)
                .clickable(onClick = onUnlock)
                .padding(vertical = Space.lg),
        )
        Spacer(Modifier.height(Space.lg))
        Box(
            Modifier.fillMaxWidth().clickable(onClick = onExit).padding(vertical = Space.md),
            contentAlignment = Alignment.Center,
        ) {
            Text("退出", style = MaterialTheme.typography.bodyMedium, color = palette.ink2)
        }
    }
}
