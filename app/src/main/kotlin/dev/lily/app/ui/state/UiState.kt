package dev.lily.app.ui.state

/**
 * 三层状态模型：读（[LoadState]）、写（[WriteState]）、权限（[PermissionState]）。
 *
 * 全部是不可变值类型，不带副作用；真实数据仍由 `AppGraph` 的 store 持有。
 * 页面只把它们当「这一次渲染的输入」，**不得**把 [LoadState] 当缓存回写——
 * 否则会出现「UI 说成功、磁盘没写」的第二种真相。
 */

/** 读：一次查询的四种结果。Loading 是初始态，不是错误。 */
sealed interface LoadState<out T> {
    data object Loading : LoadState<Nothing>
    data class Ready<T>(val data: T) : LoadState<T>
    data class Empty(val spec: EmptySpec) : LoadState<Nothing>
    data class Failed(val spec: FailureSpec) : LoadState<Nothing>
}

/**
 * 失败的五类根因；文案由这里决定，页面只负责覆盖「哪件事」。
 *
 * 阅读顺序：先认原因（网络 / 没配置 / 本机读写 / 权限 / 兜底），再补标题。
 */
enum class FailureReason {
    /** 网络没通。 */
    Offline,

    /** 模型或服务还没配置。 */
    NotConfigured,

    /** 本机文件读写失败。 */
    Storage,

    /** 缺少系统权限。 */
    Permission,

    /** 兜底：说不清原因的那一类。 */
    Unknown,
}

/** 空态：必须回答「为什么空」，可选给一个下一步。 */
data class EmptySpec(
    val text: String,
    val detail: String? = null,
    val action: UiAction? = null,
)

/** 错误态：标题可覆盖，动作最多两个（重试 + 替代路径）。 */
data class FailureSpec(
    val reason: FailureReason,
    /** 覆盖默认标题，写清「哪件事」，例如「日程没读出来」。 */
    val title: String? = null,
    val detail: String? = null,
    val retry: UiAction? = null,
    val fallback: UiAction? = null,
)

/** 一个可执行动作；[label] 同时作为读屏文案。 */
data class UiAction(
    val label: String,
    val onRun: () -> Unit,
)

/** 写：只有三种结果，成功不留态（靠读状态回显事实）。 */
sealed interface WriteState {
    data object Idle : WriteState

    /** 正在写。[label] 给按钮/行内文案，[description] 给读屏。 */
    data class Running(
        val label: String = "正在保存",
        val description: String = label,
    ) : WriteState

    data class Failed(
        val message: String,
        val retryLabel: String = "再试一次",
        val onRetry: (() -> Unit)? = null,
    ) : WriteState
}

/** 权限：四态。[PermissionState.Unknown] 只出现在第一次读取之前。 */
sealed interface PermissionState {
    data object Unknown : PermissionState
    data object Granted : PermissionState
    data object DeniedCanAsk : PermissionState
    data object DeniedPermanent : PermissionState
}

/** 失败态最终显示的三段文案。 */
internal data class FailureCopy(
    val title: String,
    val detail: String,
    val actionLabel: String,
)

/**
 * §3.1 的默认文案：只写原因与后果，不写「哪件事」——那部分由页面覆盖。
 *
 * 读写都走这张表；写操作要更具体的说明时，直接用 [WriteState.Failed.message]。
 */
internal fun failureCopy(reason: FailureReason): FailureCopy = when (reason) {
    FailureReason.Offline -> FailureCopy(
        title = "没连上",
        detail = "网络没通。等一会儿再试，刚才的内容不会丢。",
        actionLabel = "重试",
    )
    FailureReason.NotConfigured -> FailureCopy(
        title = "还没配置",
        detail = "填好模型地址和 Key 就能开始。",
        actionLabel = "去配置",
    )
    FailureReason.Storage -> FailureCopy(
        title = "没读出来",
        detail = "这台手机上的文件没读成功。已经有的内容不会丢。",
        actionLabel = "重试",
    )
    FailureReason.Permission -> FailureCopy(
        title = "没有权限",
        detail = "这个操作需要系统权限。",
        actionLabel = "去设置",
    )
    FailureReason.Unknown -> FailureCopy(
        title = "出了点问题",
        detail = "可以重试一次；还不行就退出这个页面再进来。",
        actionLabel = "重试",
    )
}

/** 页面覆盖标题时只改「哪件事」，原因与后果沿用默认文案。 */
internal fun FailureSpec.resolvedCopy(): FailureCopy {
    val base = failureCopy(reason)
    return base.copy(
        title = title ?: base.title,
        detail = detail ?: base.detail,
    )
}

/**
 * 错误态的主动作：替代路径优先，其次页面给的重试，最后才是 host 的统一重试。
 *
 * 契约里最多两个动作；当前实现只渲染主动作，第二个（重试 + 替代路径并存）留给 S6 按页接。
 */
internal fun FailureSpec.primaryAction(onRetry: (() -> Unit)? = null): UiAction? =
    fallback ?: retry ?: onRetry?.let { UiAction("重试", it) }

/** 读成功时的数据；其余三态是 null。 */
internal val <T> LoadState<T>.dataOrNull: T?
    get() = (this as? LoadState.Ready)?.data

internal val LoadState<*>.isLoading: Boolean
    get() = this is LoadState.Loading

internal fun WriteState.isBusy(): Boolean = this is WriteState.Running

/** 计数、时长等未知值统一走这里，禁止页面自己写 0。 */
internal fun metric(value: Int?, unit: String = ""): String = when {
    value == null -> "—"
    unit.isEmpty() -> "$value"
    else -> "$value $unit"
}

/** 权限行右侧的值文案。 */
internal val PermissionState.valueLabel: String
    get() = when (this) {
        PermissionState.Unknown -> "检查中"
        PermissionState.Granted -> "已开启"
        PermissionState.DeniedCanAsk -> "未开启"
        PermissionState.DeniedPermanent -> "已被系统拒绝"
    }

/**
 * 骨架是否该出现：小于延迟阈值时不闪骨架，避免快速返回时闪一下。
 *
 * 纯函数，方便单测；组件里只负责把经过的时间喂进来。
 */
internal fun skeletonVisible(elapsedMillis: Long, appearAfterMillis: Long): Boolean =
    elapsedMillis >= appearAfterMillis
