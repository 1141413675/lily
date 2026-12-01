package dev.lily.app.privacy

import android.app.KeyguardManager
import android.content.Intent
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForwardIos
import androidx.compose.material3.Icon
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.lily.app.ui.IconSize
import dev.lily.app.ui.LilySwitch
import dev.lily.app.ui.LocalLilyPalette
import dev.lily.app.ui.SettingsGroup
import dev.lily.app.ui.SettingsNote
import dev.lily.app.ui.SettingsRow
import dev.lily.app.ui.SettingsSubpage

/**
 * 隐私页：应用锁与通知内容隐藏。
 *
 * 两件事都只在本机完成，不依赖账号或云端。
 */
@Composable
internal fun PrivacyScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val palette = LocalLilyPalette.current
    val state by Privacy.state.collectAsStateWithLifecycle()
    val keyguard = remember(context) { context.getSystemService(KeyguardManager::class.java) }
    var deviceSecure by remember { mutableStateOf(keyguard?.isDeviceSecure == true) }
    var doc by remember { mutableStateOf(false) }
    val owner = LocalLifecycleOwner.current
    // 用户可能刚离开这一页去系统里设了锁屏密码，回来时重新看一眼。
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) deviceSecure = keyguard?.isDeviceSecure == true
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }

    if (doc) {
        PrivacyDocScreen(onBack = { doc = false })
        return
    }

    SettingsSubpage("隐私与安全", onBack) {
        SettingsGroup("数据与隐私") {
            SettingsRow(
                title = "隐私说明",
                description = "数据存在哪、什么时候会发给模型服务商、怎么导出和删干净。",
                onClick = { doc = true },
                trailing = {
                    Icon(
                        Icons.AutoMirrored.Outlined.ArrowForwardIos,
                        contentDescription = null,
                        tint = palette.ink2,
                        modifier = Modifier.size(IconSize.sm),
                    )
                },
            )
        }

        SettingsGroup("应用锁") {
            SettingsRow(
                title = "打开应用锁",
                description = "每次冷启动、或离开超过 20 秒再回来，都要验证手机锁屏密码。",
                trailing = {
                    LilySwitch(
                        checked = state.appLock,
                        onCheckedChange = Privacy::setAppLock,
                    )
                },
            )
            if (state.appLock && !deviceSecure) {
                SettingsNote("手机还没设置锁屏密码，应用锁暂时不生效。")
                SettingsRow(
                    title = "去系统里设置锁屏密码",
                    onClick = {
                        context.startActivity(
                            Intent(Settings.ACTION_SECURITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    },
                    trailing = {
                        Icon(
                            Icons.AutoMirrored.Outlined.ArrowForwardIos,
                            contentDescription = null,
                            tint = palette.ink2,
                            modifier = Modifier.size(IconSize.sm),
                        )
                    },
                )
            } else {
                SettingsNote("手机怎么解锁，这里就怎么解锁；不用另外记一个密码。")
            }
        }

        SettingsGroup("通知") {
            SettingsRow(
                title = "隐藏通知内容",
                description = "锁屏和通知栏只显示「收到一条新消息」，不显示正文。",
                trailing = {
                    LilySwitch(
                        checked = state.hideNotificationContent,
                        onCheckedChange = Privacy::setHideNotificationContent,
                    )
                },
            )
            SettingsNote("主动消息、动态互动和待处理事项都按这个开关处理；提醒闹钟不受影响。")
        }
    }
}
