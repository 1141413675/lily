# 状态契约（可实施版）

> 对应《界面信息架构与状态收敛方案》第二节与 S2 / S6。
> 目标：把现在散落在各页的 `loading: Boolean` / `failed: Boolean` / `status: String` / `runCatching{}.getOrDefault()` 收敛成三层状态模型，并用七个组件统一渲染。
> 本文件只定义接口与文案，不含实现；落地时按 S6 分批接入。

---

## 0. 原则（实现时必须成立）

| # | 规则 | 反面例子（当前代码） |
|---|---|---|
| 1 | 空 ≠ 错：没内容说「还没有…」，读失败说「没读出来…」+ 重试 | [MemoryScreen.kt#L348-L356](file:///workspace/lily-phads85g/app/src/main/kotlin/dev/lily/app/ui/MemoryScreen.kt#L348-L356) 只有空态，搜索失败也落进空态 |
| 2 | 加载超过 200ms 才出现骨架，形状与真实行一致 | [TodayScreen.kt#L60-L86](file:///workspace/lily-phads85g/app/src/main/kotlin/dev/lily/app/ui/TodayScreen.kt#L60-L86) 先渲染空、再整块跳出 |
| 3 | 错误留在页面内，可重试的必须给「重试」 | 全局 `runCatching { … }.getOrDefault(emptyList())` |
| 4 | 写入 = 回滚 + 就地说明 + 重试；禁止先关弹窗再干活 | [ChatInfoScreen.kt#L222-L228](file:///workspace/lily-phads85g/app/src/main/kotlin/dev/lily/app/ui/ChatInfoScreen.kt#L222-L228)、[TrashScreen.kt#L89-L99](file:///workspace/lily-phads85g/app/src/main/kotlin/dev/lily/app/ui/TrashScreen.kt#L89-L99) |
| 5 | 权限四态；永久拒绝给系统设置深链 | 全仓没有 `shouldShowRequestPermissionRationale` |
| 6 | 未知不显示为 0 / 否，显示「—」；读屏读「未知」 | [ChatInfoScreen.kt#L83-L87](file:///workspace/lily-phads85g/app/src/main/kotlin/dev/lily/app/ui/ChatInfoScreen.kt#L83-L87) 记忆条数失败显示 0 |
| 7 | 忙态与开关必须带语义（description / toggleableState） | [CallStages.kt#L226-L231](file:///workspace/lily-phads85g/app/src/main/kotlin/dev/lily/app/ui/CallStages.kt#L226-L231) 转圈无 description |

---

## 1. 类型定义

放在 `app/src/main/kotlin/dev/lily/app/ui/state/UiState.kt`，全部为不可变值类型，不带副作用。

```kotlin
package dev.lily.app.ui.state

/** 读：一次查询的四种结果。Loading 是初始态，不是错误。 */
sealed interface LoadState<out T> {
    data object Loading : LoadState<Nothing>
    data class Ready<T>(val data: T) : LoadState<T>
    data class Empty(val spec: EmptySpec) : LoadState<Nothing>
    data class Failed(val spec: FailureSpec) : LoadState<Nothing>
}

/** 失败的五类根因；文案由这里决定，页面只负责覆盖"哪件事"。 */
enum class FailureReason {
    Offline,        // 网络
    NotConfigured,  // 模型 / 服务未配置
    Storage,        // 本机读写
    Permission,     // 系统权限
    Unknown,        // 兜底
}

/** 空态：必须回答"为什么空"，可选给一个下一步。 */
data class EmptySpec(
    val text: String,
    val detail: String? = null,
    val action: UiAction? = null,
)

/** 错误态：标题可覆盖，动作最多两个（重试 + 替代路径）。 */
data class FailureSpec(
    val reason: FailureReason,
    /** 覆盖默认标题，写清"哪件事"，例如「日程没读出来」。 */
    val title: String? = null,
    val detail: String? = null,
    val retry: UiAction? = null,
    val fallback: UiAction? = null,
)

/** 一个可执行动作；label 同时作为读屏文案。 */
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

/** 权限：四态。Unknown 只出现在第一次读取之前。 */
sealed interface PermissionState {
    data object Unknown : PermissionState
    data object Granted : PermissionState
    data object DeniedCanAsk : PermissionState
    data object DeniedPermanent : PermissionState
}
```

辅助扩展（同文件，`internal`）：

```kotlin
val <T> LoadState<T>.dataOrNull: T? get() = (this as? LoadState.Ready)?.data

val LoadState<*>.isLoading: Boolean get() = this is LoadState.Loading

fun WriteState.isBusy(): Boolean = this is WriteState.Running

/** 计数、时长等未知值统一走这里，禁止页面自己写 0。 */
fun metric(value: Int?, unit: String = ""): String =
    if (value == null) "—" else "$value$unit"

/** 权限行右侧的值文案。 */
val PermissionState.valueLabel: String
    get() = when (this) {
        PermissionState.Unknown -> "检查中"
        PermissionState.Granted -> "已开启"
        PermissionState.DeniedCanAsk -> "未开启"
        PermissionState.DeniedPermanent -> "已被系统拒绝"
    }
```

**不可变性约束**：`LoadState` / `WriteState` 只作为 UI 输入；真实数据仍由 `AppGraph` 的 store 持有。页面不得把 `LoadState` 当作缓存回写（避免出现"UI 说成功、磁盘没写"的第二种真相）。

---

## 2. 七个组件

全部 `internal`，放在 `ui/` 下；除最后一个外都是新增。

### 2.1 `LilyLoadHost` —— 读状态的统一出口

```kotlin
@Composable
internal fun <T> LilyLoadHost(
    state: LoadState<T>,
    onRetry: (() -> Unit)?,
    modifier: Modifier = Modifier,
    /** 骨架出现延迟：小于该值直接显示内容，避免闪一下。 */
    appearAfterMillis: Long = 200,
    skeleton: @Composable () -> Unit = { LilySkeletonRows() },
    /** 需要在空态里加动作时传；默认用 EmptySpec.action。 */
    emptyContent: (@Composable (EmptySpec) -> Unit)? = null,
    failedContent: (@Composable (FailureSpec) -> Unit)? = null,
    content: @Composable (T) -> Unit,
)
```

行为契约：

- `Loading`：先渲染**高度占位**（与 `skeleton` 同高），超过 `appearAfterMillis` 才显示骨架，避免快速返回时闪动。
- `Empty`：`LilyEmptyState(text, detail, actionLabel, onAction)`；`EmptySpec.action` 为空时不给按钮。
- `Failed`：`LilyErrorState(title, onRetry)`；`spec.fallback` 存在时按钮改为 fallback 文案。
- `Ready`：直接 `content(data)`。
- 切换用 `AnimatedContent` + `enterTween()/exitTween()`，`LocalMotionEnabled` 关闭时不播放。
- 语义：整个 host 加 `liveRegion = Polite`，状态变化朗读一次。

### 2.2 `LilySkeletonRows` —— 与真实行同形

```kotlin
@Composable
internal fun LilySkeletonRows(
    modifier: Modifier = Modifier,
    count: Int = 3,
    /** 每行骨架条数：1 = 单行，2 = 双行（带说明）。 */
    lines: Int = 2,
    description: String = "正在读取",
)
```

- 行高对齐 `SizeTokens.rowSingle / rowDouble`，左右内边距与 `LilyRow` 一致。
- 骨架色 `palette.line`，`LocalMotionEnabled` 为 false 时静止。
- 语义：整块 `contentDescription = description`，内部条目不单独朗读。

### 2.3 `LilyInlineRetry` —— 分区级失败（不是整页）

```kotlin
@Composable
internal fun LilyInlineRetry(
    text: String,
    onRetry: (() -> Unit)?,
    modifier: Modifier = Modifier,
    retryLabel: String = "重试",
    tone: Tone = Tone.Danger,   // Danger | Neutral
)
```

- 一行 12sp：`text` + 右/后就近的「重试」文字按钮，热区 ≥48dp（`tapTarget()`）。
- 用于「今天」的每个卡片、「记忆」的搜索栏下、Hub 的计数行下。
- 语义：`liveRegion = Polite`；重试按钮 `Role.Button`。

### 2.4 `LilyPermissionRow` —— 权限四态行

```kotlin
@Composable
internal fun LilyPermissionRow(
    title: String,
    state: PermissionState,
    onRequest: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    requestLabel: String = "允许",
    settingsLabel: String = "去设置",
    /** 行内不显示右侧箭头；权限行一律不给箭头。 */
)
```

行为：

| state | 右侧 | 点击 |
|---|---|---|
| `Unknown` | 「检查中」+ 12dp 转圈（带 description） | 无 |
| `Granted` | 「已开启」 | 无 |
| `DeniedCanAsk` | 文字按钮「允许」 | `onRequest()` |
| `DeniedPermanent` | 文字按钮「去设置」 | `onOpenSettings()` |

- 语义：`role = Role.Button`（可点态），`stateDescription = state.valueLabel`。
- 禁止把「去设置」写成右侧灰色文字而不给按钮语义（当前 [SettingsScreen.kt#L305-L334](file:///workspace/lily-phads85g/app/src/main/kotlin/dev/lily/app/ui/SettingsScreen.kt#L305-L334) 就是这样）。

### 2.5 `LilyToggleRow` —— 带回滚的开关行

```kotlin
@Composable
internal fun LilyToggleRow(
    title: String,
    /** 已落盘的真实值；组件只做乐观显示，失败必须回到这个值。 */
    checked: Boolean,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    /** 返回 true 表示写成功。 */
    onWrite: suspend (Boolean) -> Boolean,
    failureText: String = "没能保存，已恢复原来的设置。",
    retryLabel: String = "再试一次",
)
```

行为契约：

1. 点击 → 立即切换视觉（乐观），内部 `WriteState.Running`，开关置 60% 且不可再点。
2. `onWrite` 返回 `true` → 回到 `Idle`，无提示。
3. 返回 `false` 或抛异常 → 视觉回滚到 `checked`，行下出现 `LilyInlineRetry(failureText, retry)`；重试使用同一个目标值。
4. `enabled = false` 或处于 `Running` 时点击无效。
5. 语义：`Role.Switch` + `toggleableState`；`Running` 时 `stateDescription = "正在保存"`。

这替代现在四类写法：`LilyRow + LilySwitch + 丢弃返回值`（[ChatInfoScreen.kt#L168-L198](file:///workspace/lily-phads85g/app/src/main/kotlin/dev/lily/app/ui/ChatInfoScreen.kt#L168-L198)）、`LilyRow + 开关 + saveFailed`（关系页）、以及所有"拨过去又弹回但没有解释"的开关。

### 2.6 `LilyUnknown` —— 未知值

```kotlin
@Composable
internal fun LilyUnknown(modifier: Modifier = Modifier)
```

- 渲染「—」，颜色 `ink3`，与 `LilyRow` 的值位同规格。
- 语义：`contentDescription = "未知"`，避免读屏念"破折号"。
- 计数场景直接用 `metric(value)` 生成字符串，不需要组合 `LilyUnknown`。

### 2.7 `ConfirmDangerDialog` —— 已有的破坏性确认（收紧契约）

```kotlin
@Composable
internal fun ConfirmDangerDialog(
    title: String,
    text: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    confirmLabel: String = "删除",
    /** 契约：默认不自动关闭；失败时留在弹窗里说明原因。 */
    dismissOnConfirm: Boolean = false,
    confirmEnabled: Boolean = true,
    error: String? = null,
    running: Boolean = false,
)
```

- 现有实现见 [Theme.kt#L404-L431](file:///workspace/lily-phads85g/app/src/main/kotlin/dev/lily/app/ui/Theme.kt#L404-L431)；需要补 `running`（确认按钮显示「删除中…」并禁用）。
- **迁移注意**：当前默认 `dismissOnConfirm = true`，改为 `false` 会让所有未显式传参的调用点保持弹窗。按 S6 逐页改造，禁止一次性改默认值后不回归。

---

## 3. 状态 → 文案映射

### 3.1 `FailureReason` 默认文案（页面可覆盖标题）

| reason | 标题 | 说明 | 主动作 |
|---|---|---|---|
| `Offline` | 没连上 | 网络没通。等一会儿再试，刚才的内容不会丢。 | 重试 |
| `NotConfigured` | 还没配置 | 填好模型地址和 Key 就能开始。 | 去配置 |
| `Storage` | 没读出来 / 没保存上 | 这台手机上的文件没读/写成功。已经有的内容不会丢。 | 重试 |
| `Permission` | 没有权限 | 这个操作需要系统权限。 | 去设置 |
| `Unknown` | 出了点问题 | 可以重试一次；还不行就退出这个页面再进来。 | 重试 |

页面覆盖标题时只改"哪件事"，不重写原因与后果：

| 场景 | 覆盖后的标题 |
|---|---|
| 关系 | 关系没读出来 |
| 记忆 | 记忆没读出来 |
| 做梦 | 做梦记录没读出来 |
| 通话记录 | 通话记录没读出来 |
| 动态 | 动态没读出来 |
| 日程 | 日程没读出来 |
| 健康 | 健康数据没读出来 |
| 忘掉记忆（写） | 这条记忆没能忘掉 |
| 删除角色（写） | 角色没能删除 |
| 恢复角色（写） | 角色没能恢复 |

### 3.2 权限四态文案

| 场景 | `DeniedCanAsk` | `DeniedPermanent` |
|---|---|---|
| 麦克风（聊天语音 / 通话 / 声音克隆） | 需要麦克风才能说话。 + 「允许」 | 麦克风已被系统拒绝。到设置里打开就能继续。 + 「去设置」 |
| 相机（给回音看 / 视频通话） | 需要相机才能让她看到画面。 + 「允许」 | 相机已被系统拒绝。到设置里打开即可。 + 「去设置」 |
| 通知 | 打开通知，她不在时也能叫你一声。 + 「允许」 | 通知已被关闭。到设置里打开。 + 「去设置」 |
| 无障碍服务 | 打开无障碍，才能替你点按和滑动。 + 「去打开」 | （系统页常驻，不区分） |

### 3.3 空态文案（按页）

| 页面 / 分区 | text | detail | 动作 |
|---|---|---|---|
| 聊天（未配置） | 我还差一步就能开口了。 | 在「我的 → 模型与接口」填好地址和 Key。 | 去配置 |
| 聊天（已配置） | 今天想聊点什么？ | 在下面说第一句吧。 | — |
| 动态 | 这里还没有动态。 | 发一条，或者等她先发。 | 发一条 |
| 记忆 | 她还没有记住什么。 | 聊过的事会慢慢留在这里。 | — |
| 记忆（搜索无结果） | 没找到相关的记忆。 | 换个词试试，或清空搜索。 | 清空 |
| 关系 · 共享 | 还没有约定的事。 | 写一件你们说好要一起做的事。 | — |
| 关系 · 话题 | 还没有挂着的话题。 | 记下一件想继续聊的事。 | — |
| 关系 · 习惯 | 还没有固定的小习惯。 | 比如每天睡前一句晚安。 | — |
| 今天 · 她的此刻 | 她今天还没发动态。 | 去主页看看她在做什么。 | 看主页 |
| 今天 · 你的今天 | 还没接入健康数据。 | 接入后能看到步数与睡眠。 | 去接入 |
| 最近删除 | 现在没有人在这里。 | 删除的角色会在保留 15 天后清空。 | — |
| 通话记录 | 还没有通话记录。 | 打给她一次，这里就会留下。 | 打给她 |

### 3.4 未知值显示

| 类型 | 显示 | 备注 |
|---|---|---|
| 计数（记忆 / 照片 / 动态 / 通话次数） | 「—」 | 禁止 0；0 只表示"确实没有" |
| 天数（陪伴） | 「— 天」 | 与计数同一规则 |
| 时间（免打扰时段） | 「—」 | 不显示默认 23:00 |
| 授权状态 | 「检查中」 | 检查完成后才落到已授权/未授权 |
| 开关 | 置灰不可点 | 不显示"关"，避免误读为已关闭 |
| 索引进度 | 不显示整行 | 由 `indexing` 忙态替代 |

### 3.5 写入失败文案

| 操作 | 文案 | 动作 |
|---|---|---|
| 开关类（发图 / 主动消息 / 拉黑） | 没能保存，已恢复原来的设置。 | 再试一次 |
| 忘掉记忆 | 这条记忆没能忘掉。 | 再试一次 |
| 删除角色 / 彻底删除 / 恢复角色 | 没能删除/恢复，请重试。 | 重试 |
| 关系页各卡（称呼 / 共享 / 话题 / 习惯 / 关系档位） | 没保存上，刚才的改动已撤销。 | 重试 |
| 聊天发送 | 没发出去。 | 重试 |
| 通话记录保存 | 这次通话没能记下来。 | 重试（不阻断通话） |

---

## 4. 接入清单（六个页面）

> 每个页面给出：**目标状态结构**、**现有字段映射**、**要删掉的旧状态**。按 S6 顺序：记忆 → 关系 → 动态 → 聊天/通话 → 设置/今天 → 最近删除。

### 4.1 聊天

```kotlin
data class ChatUiState(
    val configured: Boolean,
    val items: List<ChatItem>,
    /** 原 session.busy：一轮回复进行中。 */
    val reply: WriteState,
    val question: Question?,
    val approval: PendingApproval?,
    /** 原 ChatItem.failed / transcriptionError：按消息 id 的重试。 */
    val sendFailures: Map<Long, WriteState.Failed>,
    val mic: PermissionState,
    val camera: PermissionState,
    /** 原 chatImages.notice，保留原结构。 */
    val imageNotice: ImageNotice?,
    /** 原 looking: Boolean。 */
    val vision: WriteState,
)
```

| 目标字段 | 现有来源 | 处理 |
|---|---|---|
| `configured` | `settings.configured`（[ChatScreen.kt#L166](file:///workspace/lily-phads85g/app/src/main/kotlin/dev/lily/app/ui/ChatScreen.kt#L166)） | 保留 |
| `items` | `session.visibleItems` | 保留 |
| `reply` | `session.busy`（[ChatScreen.kt#L163](file:///workspace/lily-phads85g/app/src/main/kotlin/dev/lily/app/ui/ChatScreen.kt#L163)） | `busy=true` → `Running("正在回复", "回音正在回复")` |
| `sendFailures` | `ChatItem.failed`、`transcriptionError`、`onRetry/onRetryRow` | 统一为 `Map<Long, WriteState.Failed>`，重试调用原 `session.retry` |
| `mic` / `camera` | `rememberMicPermission`（[CallScreen.kt#L485-L501](file:///workspace/lily-phads85g/app/src/main/kotlin/dev/lily/app/ui/CallScreen.kt#L485-L501)） | **新增** `shouldShowRequestPermissionRationale` 判定，产出四态 |
| `vision` | `looking`（[ChatScreen.kt#L203](file:///workspace/lily-phads85g/app/src/main/kotlin/dev/lily/app/ui/ChatScreen.kt#L203)） | `Writing("正在看")`；失败给一行错误 |
| `imageNotice` | `conversation.chatImages.notice` | 保留，不改结构 |

要删掉：`notConnected: Boolean` + 8 秒自动消失（[ChatScreen.kt#L231-L236](file:///workspace/lily-phads85g/app/src/main/kotlin/dev/lily/app/ui/ChatScreen.kt#L231-L236)）→ 改为 `sendFailures` 里的具体原因（`NotConfigured` / `Offline` / `Empty`）。

### 4.2 关系

```kotlin
data class RelationshipUiState(
    val page: LoadState<RelationshipProfile>,
    val settings: RelationSettings,
    val habitSuggestion: String?,
    /** 每个写操作的独立状态；key 见 WriteKey。 */
    val writes: Map<WriteKey, WriteState>,
)

enum class WriteKey { Address, Moment, Topic, Habit, Relation, Upgrade, Rollback }
```

| 目标字段 | 现有来源 | 处理 |
|---|---|---|
| `page` | `conversation.relationship.state`（[RelationshipScreen.kt#L120](file:///workspace/lily-phads85g/app/src/main/kotlin/dev/lily/app/ui/RelationshipScreen.kt#L120)） | 现在是 `StateFlow<Relationship>` 且默认空对象；**新增** `loaded: Boolean` 后映射为 `Loading/Ready/Failed` |
| `settings` | `conversation.effectiveSettings` | 保留 |
| `habitSuggestion` | `vm.habitSuggestion` | 保留 |
| `writes` | 各方法 `runCatching{}` 丢弃返回值；`saveFailed: MutableStateFlow<Boolean>`（[RelationshipScreen.kt#L75-L115](file:///workspace/lily-phads85g/app/src/main/kotlin/dev/lily/app/ui/RelationshipScreen.kt#L75-L115)） | 每个方法返回 `Boolean`，写失败写入对应 key 的 `Failed`；卡片内用 `LilyInlineRetry` |

要删掉：`saveFailed: Boolean`（只覆盖了 `saveRelation`，其余静默）。

### 4.3 记忆

```kotlin
data class MemoryUiState(
    val list: LoadState<List<TimelineEntry>>,
    val query: String,
    val search: SearchState,
    val index: IndexState,
    val open: Note?,
    val forget: WriteState,
)

sealed interface SearchState {
    data object Off : SearchState                              // 未开启语义检索
    data object Idle : SearchState                             // 已开启，无查询
    data class Active(val hits: Set<String>) : SearchState
    data class Failed(val spec: FailureSpec) : SearchState     // 静默降级为关键词
}

sealed interface IndexState {
    data object Building : IndexState
    data class Ready(val indexed: Int, val total: Int) : IndexState
    data object Unavailable : IndexState
}
```

| 目标字段 | 现有来源 | 处理 |
|---|---|---|
| `list` | `MemoryState.loading` / `failed` / `notes` / `dreams`（[MemoryScreen.kt#L88-L100](file:///workspace/lily-phads85g/app/src/main/kotlin/dev/lily/app/ui/MemoryScreen.kt#L88-L100)） | 三个布尔合并为一个 `LoadState`；`Empty` 由 `notes + dreams + milestones` 是否为空决定 |
| `search` | `searchHits = emptySet()` 的 `catch { emptySet() }`（[MemoryScreen.kt#L196-L208](file:///workspace/lily-phads85g/app/src/main/kotlin/dev/lily/app/ui/MemoryScreen.kt#L196-L208)） | 失败进 `Failed`，页面显示「语义检索没成功，以下是关键词结果」 |
| `index` | `progress.running / indexed / total / unavailable` | 保留，映射为三态 |
| `forget` | `forget()` 里 `runCatching { delete }` + 无条件移除（[MemoryScreen.kt#L159-L171](file:///workspace/lily-phads85g/app/src/main/kotlin/dev/lily/app/ui/MemoryScreen.kt#L159-L171)） | 以 `delete()` 返回值为准；失败恢复条目 + `Failed` |

要删掉：`loading: Boolean`、`failed: Boolean`、`removing: String?`（`removing` 保留为动画细节，但必须由写入结果驱动）。

### 4.4 设置

```kotlin
data class SettingsUiState(
    val form: LoadState<SettingsForm>,
    val dirty: Boolean,
    val save: WriteState,
    val device: LoadState<DeviceAuth>,       // 日历
    val health: LoadState<HealthAuth>,
    val accessibility: PermissionState,
    val notifications: PermissionState,
)
```

| 目标字段 | 现有来源 | 处理 |
|---|---|---|
| `form` | `store.settings` | 首次读取前 `Loading` |
| `dirty` | 各页 `saved = false` | 抽出共享 `dirty`；离开时二次确认 |
| `save` | 各页 `saved: Boolean` | 改 `WriteState`，失败保留在保存条 |
| `device` | `deviceStatus: String = "未授权"`（[SettingsScreen.kt#L165-L168](file:///workspace/lily-phads85g/app/src/main/kotlin/dev/lily/app/ui/SettingsScreen.kt#L165-L168)） | **新增**三态：检查中 / 已授权 / 未授权 |
| `health` | `healthStatus: String = "未接入"`（[SettingsScreen.kt#L170-L183](file:///workspace/lily-phads85g/app/src/main/kotlin/dev/lily/app/ui/SettingsScreen.kt#L170-L183)） | 同上，区分"未接入 / 未授权 / 已接入" |
| `accessibility` | `accessibilityOn: Boolean` | 改 `PermissionState.Granted / DeniedPermanent`（系统页无"可再问"） |
| `notifications` | 无（只有一行跳系统设置） | **新增**读取 `NotificationManager.areNotificationsEnabled()` |

要删掉：`deviceStatus` / `healthStatus` 的字符串初值（会先显示错误事实）。

### 4.5 今天

```kotlin
data class TodayUiState(
    val configured: Boolean,
    val profile: LoadState<TodayProfile>,      // 名字、头像、陪伴天数、记忆条数
    val waiting: LoadState<Waiting?>,          // 审批或提问，null 表示没有
    val plan: LoadState<PlanBlock?>,
    val feedLatest: LoadState<FeedStore.Post?>,
    val healthToday: LoadState<HealthSnapshot?>,
    val didToday: LoadState<List<String>>,
)
```

| 目标字段 | 现有来源 | 处理 |
|---|---|---|
| `profile` | `relationship` + `memoryCount`（[TodayScreen.kt#L54-L86](file:///workspace/lily-phads85g/app/src/main/kotlin/dev/lily/app/ui/TodayScreen.kt#L54-L86)） | 计数失败 → `Ready` 但值为 null → 显示「—」；读取失败才 `Failed` |
| `waiting` | `approval` / `question` | 无内容 → `Ready(null)`（整块不渲染），不是 `Empty` |
| `plan` | `planText` / `planBlocks` | 空 → `Empty`「她今天还没排日程」 |
| `feedLatest` | `graph.feedStore.posts.maxByOrNull` | 空 → `Empty`「她今天还没发动态」 |
| `healthToday` | `graph.health.read()` | 未接入 → `Empty`「还没接入健康数据」+ 去接入 |
| `didToday` | `experience.recent(30)` | 空 → `Ready(emptyList())`，整块不渲染 |

要删掉：所有 `runCatching { … }.getOrDefault(0/emptyList())`（[TodayScreen.kt#L65-L86](file:///workspace/lily-phads85g/app/src/main/kotlin/dev/lily/app/ui/TodayScreen.kt#L65-L86)）。

### 4.6 最近删除

```kotlin
data class TrashUiState(
    val entries: LoadState<List<TrashEntry>>,
    val restore: Map<String, WriteState>,
    val purge: Map<String, WriteState>,
)
```

| 目标字段 | 现有来源 | 处理 |
|---|---|---|
| `entries` | `primaryState.deletedAt`（[TrashScreen.kt#L48-L56](file:///workspace/lily-phads85g/app/src/main/kotlin/dev/lily/app/ui/TrashScreen.kt#L48-L56)） | 空 → `Empty`；读取失败 → `Failed`（目前无法失败，保留契约一致性） |
| `restore` | `graph.restoreAgent` 结果被丢弃（[TrashScreen.kt#L89-L92](file:///workspace/lily-phads85g/app/src/main/kotlin/dev/lily/app/ui/TrashScreen.kt#L89-L92)） | 返回 `Boolean`，失败 → 行内错误 |
| `purge` | `graph.purgeAgent` 结果被丢弃（[TrashScreen.kt#L109-L121](file:///workspace/lily-phads85g/app/src/main/kotlin/dev/lily/app/ui/TrashScreen.kt#L109-L121)） | 确认弹窗 `dismissOnConfirm = false` + `error` + `running` |

---

## 5. 迁移与测试

### 5.1 迁移顺序（与 S6 对齐）

1. 记忆：先换 `list`，再换 `search`，最后换 `forget`（三处独立提交）。
2. 关系：先读状态骨架，再逐卡换 `LilyToggleRow` / 写状态。
3. 动态：只补首次加载骨架与写失败回滚（错误态已达标，作为参照）。
4. 聊天 + 通话：先权限四态（影响最大），再发送失败原因细分。
5. 设置 + 今天：先去掉字符串假状态，再补分区失败。
6. 最近删除：最后做，改动最小。

### 5.2 测试

| 类型 | 内容 |
|---|---|
| 单测 | `FailureReason → 标题/说明/动作` 映射 100% 覆盖；`metric(null) == "—"`；`PermissionState.valueLabel` 四态 |
| 组件测 | `LilyToggleRow`：写成功不回滚、写失败回滚到入参、重试使用同一目标值；`LilyLoadHost`：`appearAfterMillis` 内不闪骨架 |
| 失败注入 | 用抛错的 fake store 跑「忘掉记忆 / 恢复角色 / 保存开关」，断言 UI 出现文案且状态与 fake store 一致 |
| 截图 | 每个接入页 5 张（正常/加载/失败/未授权/未知），基线入库 |
| 守卫 | `ui/` 不得直接 `import androidx.compose.material3.Button`；`SpinningArc` / `PulsingDots` 必须传 description；`ui/` 内新增 `runCatching` 需白名单 |

### 5.3 不做什么

- 不引入新的状态管理框架（继续 Compose + `StateFlow`），不重构 `AppGraph`。
- 不改 `core-*` 与 `hands/`；`MemoryStore.delete()` 已返回 `Boolean`，够用。
- 不把 `LoadState` 持久化，不做离线缓存层。
- 不为每个页面造状态类：只对"有异步读 + 有写操作"的六个页面接入，静态页继续用 `remember`。
