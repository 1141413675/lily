package dev.lily.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.health.connect.client.PermissionController
import dev.lily.api.Note
import dev.lily.api.Observation
import dev.lily.app.AppGraph
import dev.lily.app.R
import dev.lily.app.health.HealthConnectProvider
import dev.lily.health.HealthNarrator
import dev.lily.health.HealthSnapshot
import kotlinx.coroutines.launch

/**
 * 健康数据接入页。
 *
 * 说清楚三件事：能接什么、接了哪些数据、今天的数据长什么样。
 * 数据只留在本机（用户的选择），这一页不会把任何东西发出去。
 */
@Composable
internal fun HealthScreen(graph: AppGraph, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val health = graph.health
    var snapshot by remember { mutableStateOf<HealthSnapshot?>(null) }
    var granted by remember { mutableStateOf<List<String>>(emptyList()) }
    var systemInstalled by remember { mutableStateOf(false) }
    var systemAvailable by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var remembered by remember { mutableStateOf<String?>(null) }

    // 记步要 ACTIVITY_RECOGNITION（Android 10+ 的运行时权限）。
    val activityPermission = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            dev.lily.app.health.HealthStepService.start(context)
        }
    }
    val requestPermissions = rememberLauncherForActivityResult(
        contract = PermissionController.createRequestPermissionResultContract(),
    ) {
        scope.launch {
            systemInstalled = health.connectInstalled()
            systemAvailable = health.connectAvailable()
            granted = health.grantedLabels()
            snapshot = runCatching { health.read() }.getOrNull()
        }
    }

    LaunchedEffect(Unit) {
        systemInstalled = health.connectInstalled()
        systemAvailable = health.connectAvailable()
        granted = health.grantedLabels()
        snapshot = runCatching { health.read() }.getOrNull()
    }

    SettingsSubpage(stringResource(R.string.settings_health_title), onBack) {
        SettingsNote(stringResource(R.string.settings_health_intro))

        SettingsGroup(stringResource(R.string.settings_health_entry)) {
            when {
                !systemInstalled -> {
                    SettingsNote(stringResource(R.string.settings_health_sensor_only))
                    SettingsNote(stringResource(R.string.settings_health_unavailable))
                }
                systemAvailable -> {
                    SettingsNote(
                        stringResource(R.string.settings_health_connected, granted.joinToString("、")),
                    )
                }
                else -> {
                    SettingsNote(stringResource(R.string.settings_health_permission_needed))
                }
            }
            // 没装 Health Connect 时不要给一个点了没反应的按钮。
            if (systemInstalled) {
                LilyTextButton(
                    onClick = {
                        scope.launch {
                            val permissions = health.requiredPermissions()
                            if (permissions.isNotEmpty()) requestPermissions.launch(permissions)
                        }
                    },
                    text = stringResource(R.string.settings_health_connect),
                )
            }
        }

        SettingsGroup(stringResource(R.string.settings_health_today)) {
            val today = snapshot
            val steps = today?.steps ?: 0L
            if (steps > 0) {
                SettingsNote(context.getString(R.string.settings_health_steps_today, steps))
            } else {
                SettingsNote(stringResource(R.string.settings_health_no_steps))
            }
            today?.metrics?.forEach { metric ->
                if (metric !is dev.lily.health.HealthMetric.Steps) {
                    HealthNarrator.describe(metric)?.let { SettingsNote(it) }
                }
            }
            // 记步要权限与后台服务；用户点了才要。
            if (steps <= 0L) {
                LilyTextButton(
                    onClick = {
                        activityPermission.launch(android.Manifest.permission.ACTIVITY_RECOGNITION)
                    },
                    text = stringResource(R.string.settings_health_steps_enable),
                )
                SettingsNote(stringResource(R.string.settings_health_steps_permission))
            }
        }

        SettingsGroup(stringResource(R.string.settings_health_remember)) {
            SettingsNote("把最近两周里稳定出现的规律记下来，长期记住你的身体习惯。一次性的波动不会记。")
            LilyTextButton(
                enabled = !busy,
                onClick = {
                    busy = true
                    scope.launch {
                        val patterns = health.patterns()
                        remembered = if (patterns.isEmpty()) {
                            "还没有稳定到可以记住的规律。"
                        } else {
                            val ok = try {
                                graph.primaryMemory().write(
                                    Note(
                                        title = "health-patterns",
                                        permalink = "health-patterns",
                                        type = "health",
                                        observations = patterns.map { Observation("health", it) },
                                    ),
                                )
                                true
                            } catch (e: Exception) {
                                false
                            }
                            if (ok) "已记下：${patterns.joinToString("；")}" else "没写成。"
                        }
                        busy = false
                    }
                },
                text = stringResource(R.string.settings_health_remember),
            )
            remembered?.let { SettingsNote(it) }
        }
    }
}
