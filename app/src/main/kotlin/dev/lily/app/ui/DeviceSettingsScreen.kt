package dev.lily.app.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.content.Intent
import android.provider.Settings
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.lily.app.AppGraph
import dev.lily.app.R
import dev.lily.device.DaySchedule

/**
 * 日程与音乐。
 *
 * 日历要用户授权才能读；音乐控制不需要任何权限，她随时能放能停。
 * 这一页把两件事分开说清楚——一个是「你给不给看」，一个是「本来就该能做」。
 */
@Composable
internal fun DeviceSettingsScreen(graph: AppGraph, onBack: () -> Unit) {
    var granted by remember { mutableStateOf(false) }
    var schedule by remember { mutableStateOf<DaySchedule?>(null) }
    var mediaOn by remember { mutableStateOf(true) }
    val context = LocalContext.current

    val requestCalendar = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { ok ->
        granted = ok
    }

    LaunchedEffect(Unit) {
        granted = graph.calendar.available()
        schedule = graph.calendar.read(java.time.LocalDate.now())
    }

    SettingsSubpage(stringResource(R.string.settings_device_title), onBack) {
        SettingsGroup(stringResource(R.string.settings_device_calendar)) {
            SettingsRow(
                title = stringResource(R.string.settings_device_calendar),
                description = stringResource(R.string.settings_device_calendar_desc),
                trailing = {
                    LilySwitch(checked = granted, onCheckedChange = { on ->
                        if (on) requestCalendar.launch(Manifest.permission.READ_CALENDAR) else granted = false
                    })
                },
            )
            if (granted) {
                val today = schedule
                SettingsNote(
                    if (today == null || today.isEmpty) {
                        stringResource(R.string.settings_device_empty)
                    } else {
                        dev.lily.app.device.DeviceNarrator.scheduleSection(today)
                            .substringAfter("\n")
                            .replace("\n- ", " · ")
                    },
                )
            }
        }

        SettingsGroup(stringResource(R.string.settings_device_media)) {
            SettingsRow(
                title = stringResource(R.string.settings_device_media),
                description = stringResource(R.string.settings_device_media_desc),
                trailing = {
                    LilySwitch(checked = mediaOn, onCheckedChange = { mediaOn = it })
                },
            )
            // 通知使用权：系统里手动给的，装 App 时拿不到。
            SettingsRow(
                title = stringResource(R.string.settings_device_media_know),
                description = stringResource(R.string.settings_device_media_know_desc),
                onClick = {
                    context.startActivity(
                        Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                },
                trailing = {
                    Text(
                        stringResource(
                            if (graph.media.hasNotificationAccess()) {
                                R.string.settings_device_media_know_on
                            } else {
                                R.string.settings_device_media_know_off
                            },
                        ),
                        style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                        color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
            )
            SettingsNote(stringResource(R.string.settings_device_song_desc))
        }
    }
}
