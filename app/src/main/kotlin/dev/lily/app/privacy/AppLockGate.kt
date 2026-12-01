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

/**
 * 这一次进程里的解锁账：冷启动要锁一次，退到后台超过宽限再回来也要锁一次。
 *
 * 放在进程级而不是 Composable 里，屏幕旋转、页面切换都不会把「刚解锁过」弄丢。
 * 进程被杀之后就清零，等于冷启动重新验证。
 */
object AppLockSession {

    private var lastUnlockedAt = 0L
    private var backgroundedAt = 0L

    private val _locked = kotlinx.coroutines.flow.MutableStateFlow(false)
    val locked: kotlinx.coroutines.flow.StateFlow<Boolean> = _locked

    @Synchronized
    fun onForeground(enabled: Boolean, deviceSecure: Boolean, now: Long) {
        val require = AppLockPolicy.shouldRequireUnlock(enabled, deviceSecure, lastUnlockedAt, backgroundedAt, now)
        _locked.value = require
        // 短时间切回来不算离开：把时间往前推，避免下一次真的离开时被旧时间误伤。
        if (!require && enabled && deviceSecure) lastUnlockedAt = now
    }

    @Synchronized
    fun onBackground(now: Long) {
        backgroundedAt = now
    }

    @Synchronized
    fun onUnlocked(now: Long) {
        lastUnlockedAt = now
        _locked.value = false
    }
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
        runCatching { launcher.launch(intent) }
            .onFailure { AppLockSession.onUnlocked(System.currentTimeMillis()) }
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
