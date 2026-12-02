package dev.lily.app.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import dev.lily.app.R

/**
 * 「通话悬浮窗」的权限入口。
 *
 * 悬浮窗权限是系统管的，App 里没有开关可拨：这里只做两件事——
 * 告诉用户它是什么、没开的时候带用户去系统页开。从系统页回来要刷新状态。
 */
@Composable
internal fun CallOverlayPermissionRow(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) granted = Settings.canDrawOverlays(context)
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    SettingsRow(
        title = stringResource(R.string.call_overlay_setting),
        description = stringResource(R.string.call_overlay_setting_hint),
        modifier = modifier,
        trailing = {
            if (granted) {
                Text(stringResource(R.string.call_overlay_on), color = LocalLilyPalette.current.ink2)
            } else {
                TextButton(onClick = { context.startActivity(overlayPermissionIntent(context)) }) {
                    Text(stringResource(R.string.call_overlay_permission_action))
                }
            }
        },
    )
}

private fun overlayPermissionIntent(context: Context): Intent =
    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
