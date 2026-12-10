package dev.lily.app.ui

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.lily.app.AppGraph
import dev.lily.app.BuildConfig
import dev.lily.app.experience.EventAction
import dev.lily.app.experience.EventActor
import dev.lily.app.experience.EventChannel
import dev.lily.app.experience.EventOutcome
import dev.lily.app.persona.AgentDirectory
import dev.lily.app.update.UpdateCheck
import dev.lily.app.update.UpdateClient
import dev.lily.app.update.UpdateException
import dev.lily.app.update.UpdateInfo
import dev.lily.app.update.UpdateInstaller
import dev.lily.app.update.formatBytes
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private sealed interface UpdateUiState {
    data object Idle : UpdateUiState
    data object Checking : UpdateUiState
    data object NoRelease : UpdateUiState
    data class UpToDate(val versionName: String) : UpdateUiState
    data class Available(val info: UpdateInfo) : UpdateUiState
    data class Downloading(val info: UpdateInfo) : UpdateUiState
    data class Downloaded(val info: UpdateInfo, val file: File) : UpdateUiState
    data class Failed(val reason: String) : UpdateUiState
}

/**
 * 「检查更新」：读 GitHub Releases 的最新正式版本，和本机 versionCode/versionName 比较。
 *
 * 下载失败、空间不足、签名不一致、用户取消安装都会把原因显示出来，并写入经历事件流；
 * 未授权安装未知应用时只引导去系统设置，不静默失败。
 */
@Composable
internal fun UpdateScreen(graph: AppGraph, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val client = remember { UpdateClient() }
    val installer = remember(context) { UpdateInstaller(context) }
    var state by remember { mutableStateOf<UpdateUiState>(UpdateUiState.Idle) }
    var canInstall by remember { mutableStateOf(installer.canRequestPackageInstalls()) }
    var pendingConfirm by remember { mutableStateOf<UpdateInfo?>(null) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                canInstall = installer.canRequestPackageInstalls()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val installLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_CANCELED) {
            state = UpdateUiState.Failed("已取消安装")
            logUpdate(
                graph = graph,
                action = EventAction.INSTALL_UPDATE,
                outcome = EventOutcome.ABORTED,
                summary = "用户在系统安装器里取消了安装",
                reason = "user_canceled",
            )
        } else {
            logUpdate(
                graph = graph,
                action = EventAction.INSTALL_UPDATE,
                outcome = EventOutcome.SUCCESS,
                summary = "系统安装器返回成功",
            )
        }
    }

    suspend fun checkForUpdate() {
        state = UpdateUiState.Checking
        when (val result = withContext(Dispatchers.IO) {
            client.latest(BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME)
        }) {
            is UpdateCheck.Available -> {
                state = UpdateUiState.Available(result.info)
                logUpdate(
                    graph = graph,
                    action = EventAction.CHECK_UPDATE,
                    outcome = EventOutcome.SUCCESS,
                    summary = "检查更新：发现新版本 ${result.info.versionName}",
                    meta = versionMeta(result.info),
                )
            }
            is UpdateCheck.UpToDate -> {
                state = UpdateUiState.UpToDate(result.versionName)
                logUpdate(
                    graph = graph,
                    action = EventAction.CHECK_UPDATE,
                    outcome = EventOutcome.SUCCESS,
                    summary = "检查更新：已是最新版本 ${result.versionName}",
                )
            }
            is UpdateCheck.NoRelease -> {
                state = UpdateUiState.NoRelease
                logUpdate(
                    graph = graph,
                    action = EventAction.CHECK_UPDATE,
                    outcome = EventOutcome.SUCCESS,
                    summary = "检查更新：仓库还没有已发布的版本",
                )
            }
            is UpdateCheck.Failed -> {
                state = UpdateUiState.Failed(result.reason)
                logUpdate(
                    graph = graph,
                    action = EventAction.CHECK_UPDATE,
                    outcome = EventOutcome.FAILED,
                    summary = "检查更新失败（${result.kind.label}）",
                    reason = result.reason,
                    meta = mapOf("errorKind" to result.kind.name),
                )
            }
        }
    }

    fun startDownload(info: UpdateInfo) {
        pendingConfirm = null
        state = UpdateUiState.Downloading(info)
        scope.launch {
            val downloaded = withContext(Dispatchers.IO) { runCatching { installer.download(info) } }
            downloaded.fold(
                onSuccess = { file ->
                    logUpdate(
                        graph = graph,
                        action = EventAction.DOWNLOAD_UPDATE,
                        outcome = EventOutcome.SUCCESS,
                        summary = "已下载 ${info.versionName} 安装包",
                        artifacts = listOf(file.absolutePath),
                        meta = versionMeta(info),
                    )
                    val signatureError = withContext(Dispatchers.IO) { installer.verifyApk(file) }
                    if (signatureError != null) {
                        state = UpdateUiState.Failed(signatureError)
                        logUpdate(
                            graph = graph,
                            action = EventAction.DOWNLOAD_UPDATE,
                            outcome = EventOutcome.FAILED,
                            summary = "安装包校验失败",
                            reason = signatureError,
                            meta = versionMeta(info),
                        )
                    } else {
                        canInstall = installer.canRequestPackageInstalls()
                        state = UpdateUiState.Downloaded(info, file)
                        if (!canInstall) {
                            logUpdate(
                                graph = graph,
                                action = EventAction.INSTALL_UPDATE,
                                outcome = EventOutcome.BLOCKED,
                                summary = "未授权安装未知应用，等待用户去系统设置",
                                reason = "REQUEST_INSTALL_PACKAGES 未授权",
                                meta = versionMeta(info),
                            )
                        }
                    }
                },
                onFailure = { error ->
                    val reason = (error as? UpdateException)?.message
                        ?: error.message
                        ?: error::class.simpleName
                        ?: "未知错误"
                    state = UpdateUiState.Failed(reason)
                    logUpdate(
                        graph = graph,
                        action = EventAction.DOWNLOAD_UPDATE,
                        outcome = EventOutcome.FAILED,
                        summary = "下载更新包失败",
                        reason = reason,
                        meta = versionMeta(info),
                    )
                },
            )
        }
    }

    fun startInstall(info: UpdateInfo, file: File) {
        if (!installer.canRequestPackageInstalls()) {
            canInstall = false
            logUpdate(
                graph = graph,
                action = EventAction.INSTALL_UPDATE,
                outcome = EventOutcome.BLOCKED,
                summary = "未授权安装未知应用，安装被拦下",
                reason = "REQUEST_INSTALL_PACKAGES 未授权",
                meta = versionMeta(info),
            )
            return
        }
        runCatching { installLauncher.launch(installer.installIntent(file)) }
            .onSuccess {
                logUpdate(
                    graph = graph,
                    action = EventAction.INSTALL_UPDATE,
                    outcome = EventOutcome.SUCCESS,
                    summary = "已把 ${info.versionName} 交给系统安装器",
                    meta = versionMeta(info),
                )
            }
            .onFailure { error ->
                val reason = "无法打开系统安装器：${error.message ?: error::class.simpleName}"
                state = UpdateUiState.Failed(reason)
                logUpdate(
                    graph = graph,
                    action = EventAction.INSTALL_UPDATE,
                    outcome = EventOutcome.FAILED,
                    summary = "打开系统安装器失败",
                    reason = reason,
                    meta = versionMeta(info),
                )
            }
    }

    // 进入页面就检查一次，用户不用先点一下才知道有没有更新。
    LaunchedEffect(Unit) { checkForUpdate() }

    SettingsSubpage("检查更新", onBack) {
        SettingsGroup("当前版本") {
            SettingsNote("${BuildConfig.VERSION_NAME}（versionCode ${BuildConfig.VERSION_CODE}）")
        }

        when (val current = state) {
            UpdateUiState.Idle, UpdateUiState.Checking -> {
                SettingsGroup("检查更新") {
                    SettingsNote("正在读取 GitHub Releases 上的最新版本…")
                }
                LilyButton(
                    onClick = { scope.launch { checkForUpdate() } },
                    enabled = false,
                    text = "检查中…",
                )
            }

            is UpdateUiState.UpToDate -> {
                SettingsGroup("已是最新版本") {
                    SettingsNote(
                        "当前 ${BuildConfig.VERSION_NAME} 已是 GitHub Releases 上的最新版本" +
                            "（${current.versionName}）。",
                    )
                }
                LilySecondaryButton(
                    onClick = { scope.launch { checkForUpdate() } },
                    text = "重新检查",
                )
            }

            UpdateUiState.NoRelease -> {
                SettingsGroup("当前没有可用的新版本") {
                    SettingsNote(
                        "GitHub Releases 上还没有已发布的版本，当前 ${BuildConfig.VERSION_NAME} " +
                            "可以继续使用。",
                    )
                }
                LilySecondaryButton(
                    onClick = { scope.launch { checkForUpdate() } },
                    text = "重新检查",
                )
            }

            is UpdateUiState.Available -> {
                val info = current.info
                SettingsGroup("发现新版本 ${info.versionName}") {
                    SettingsNote(
                        "当前 ${BuildConfig.VERSION_NAME} → 最新 ${info.versionName}" +
                            (info.versionCode?.let { "（versionCode $it）" } ?: ""),
                    )
                    if (info.notes.isNotBlank()) {
                        SettingsNote(info.notes)
                    }
                    SettingsNote(
                        "安装包 ${formatBytes(info.apkSize)}。安装会覆盖当前版本，" +
                            "签名必须与已安装版本一致。",
                    )
                }
                LilyButton(
                    onClick = { pendingConfirm = info },
                    text = "下载并安装",
                )
            }

            is UpdateUiState.Downloading -> {
                SettingsGroup("正在下载") {
                    SettingsNote(
                        "正在下载 ${current.info.versionName} 安装包" +
                            "（${formatBytes(current.info.apkSize)}）…",
                    )
                }
            }

            is UpdateUiState.Downloaded -> {
                val info = current.info
                if (!canInstall) {
                    SettingsGroup("需要允许安装未知应用") {
                        SettingsNote(
                            "安装包已下载到应用私有目录，但系统还不允许本应用安装未知来源应用。" +
                                "请到系统设置里打开「允许来自此来源的应用」，回来后再点安装。",
                        )
                    }
                    LilyButton(
                        onClick = {
                            runCatching { context.startActivity(installer.installPermissionIntent()) }
                                .onFailure { error ->
                                    val reason = "无法打开系统设置：${error.message ?: error::class.simpleName}"
                                    state = UpdateUiState.Failed(reason)
                                    logUpdate(
                                        graph = graph,
                                        action = EventAction.INSTALL_UPDATE,
                                        outcome = EventOutcome.FAILED,
                                        summary = "无法打开安装未知应用设置页",
                                        reason = reason,
                                        meta = versionMeta(info),
                                    )
                                }
                        },
                        text = "去系统设置授权",
                    )
                } else {
                    SettingsGroup("准备安装 ${info.versionName}") {
                        SettingsNote("打开系统安装器后将覆盖安装；安装成功应用会重启。")
                    }
                    LilyButton(
                        onClick = { startInstall(info, current.file) },
                        text = "安装",
                    )
                }
            }

            is UpdateUiState.Failed -> {
                SettingsGroup("更新失败") {
                    LilyErrorNotice(current.reason)
                }
                LilyButton(
                    onClick = { scope.launch { checkForUpdate() } },
                    text = "重试",
                )
            }
        }

        SettingsNote(
            "更新包只会从 GitHub Releases 下载，不在应用里保存 GitHub 凭据。",
            modifier = Modifier.fillMaxWidth(),
        )
    }

    pendingConfirm?.let { info ->
        LilyConfirmDialog(
            title = "下载 ${info.versionName}？",
            text = "将从 GitHub 下载 ${formatBytes(info.apkSize)} 的安装包到应用私有目录，" +
                "然后交给系统安装器。",
            confirmLabel = "下载",
            onConfirm = { startDownload(info) },
            onDismiss = { pendingConfirm = null },
        )
    }
}

/** 事件里带上版本元数据，排查「为什么没提示更新」时能对上号。 */
private fun versionMeta(info: UpdateInfo): Map<String, String> = buildMap {
    put("versionName", info.versionName)
    info.versionCode?.let { put("versionCode", it.toString()) }
    put("apk", info.apkName)
}

private fun logUpdate(
    graph: AppGraph,
    action: String,
    outcome: String,
    summary: String,
    reason: String? = null,
    artifacts: List<String> = emptyList(),
    meta: Map<String, String> = emptyMap(),
) {
    graph.conversation(AgentDirectory.PRIMARY_ID)?.experience?.record(
        actor = EventActor.SYSTEM,
        channel = EventChannel.UPDATE,
        action = action,
        summary = summary,
        outcome = outcome,
        reason = reason,
        artifacts = artifacts,
        meta = meta,
    )
}
