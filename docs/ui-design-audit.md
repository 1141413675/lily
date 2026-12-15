> 说明：本文档记录的是多角色时期的界面审计。现在产品已收口为单角色，群聊/多角色相关条目仅作历史参考。

# Lily UI/UX 与动效审计（2026-12）

> 基线：`DESIGN.md`（v1，从 `DesignTokens.kt` 导出）+ `app/src/main/kotlin/dev/lily/app/ui/DesignTokens.kt`。
> 本文只记录**可执行规则**、**现状差距**与**交接清单**，不重复 DESIGN.md 的取值表。
> 旧文 `docs/ui-design-xiaoman.md` 已被 DESIGN.md 取代（色值、圆角、ink3 用途均有冲突），以 DESIGN.md 为准。

## 1. 本轮收敛的规则

| # | 规则 | 落点 |
|---|---|---|
| R1 | 一级页（会话 / 动态 / 我的）标题走 `display 28/36`，栏高 64；二级页仍走 `LilyTopBar` 的 `title 22/30`，栏高 56 | `LilyShell.kt` 的 `LilyPageHeader` / `LilyTopBar` |
| R2 | 二级页需要一句事实（关系天数、记忆条数）时用 `LilyTopBar(subtitle=…)`，不再自写「返回箭头 + 两行标题」 | `LilyShell.kt` |
| R3 | 空态只保留一套骨架：图标 + 主句（body 15 / ink）+ 可选补充句（bodySmall 13 / ink2）+ 可选操作 | `LilyStates.kt` 的 `LilyEmptyState(detail=…)` |
| R4 | 加载失败走 `LilyErrorState(onRetry)`；瞬时提示（点赞失败等）走 `InlineError`；表单/设置页走 `LilyErrorNotice`。三者不混用 | `LilyStates.kt` |
| R5 | 可点的整行 / 整卡必须有按压反馈：`pressClickable(0.98f)`（长按菜单用它）或 `pressClick(0.96f)`（文字链、底栏）。纯 `clickable` 只留给必须保留默认涟漪的控件 | `Theme.kt` |
| R6 | 行内文字链（「取消」「解散群聊」）最小热区 48dp；圆形发送键最小 48dp | `SizeTokens.touchTarget` |
| R7 | 动效只用 `Motion.*` + `enterTween/exitTween/popTween/pressTween`；列表插入也用同一组，不再写 `tween(200)` | `DesignTokens.kt` / `Theme.kt` |
| R8 | 说明性文字不得用 `ink3`（仅装饰）。可读文字只有 `ink` / `ink2` 两级 | DESIGN.md §3 |

## 2. 本轮已修的差距

| 文件 | 位置 | 改动 |
|---|---|---|
| `ui/LilyShell.kt` | `LilyPageHeader`（新增）、`LilyTopBar(subtitle)` | 建立一级/二级页头层级；关系页、记忆页改用共享顶栏与副标题 |
| `ui/LilyStates.kt` | `LilyEmptyState` | 新增 `detail`，主句改为 `body/ink`（原来是 `bodyMedium` 复用不明确），图标固定 `IconSize.nav` |
| `ui/DesignTokens.kt` | `SizeTokens` | 补 `pageHeader 64`、`inlineSpinner 14`、`badge 18`、`badgeWide 22`，替掉对应裸 dp |
| `ui/ConversationListScreen.kt` | 页头、`GroupEntryRow`、`UnreadBadge` | 页头改 `LilyPageHeader`；群入口补按压反馈；`›` 与 18sp/11sp 裸字换成 `ChevronRight` + `TypeScale.micro`；无会话时补空态与「添加角色」 |
| `ui/FeedScreen.kt` | 页头、加载失败、空态、分享面板 | 页头改大标题；失败改 `LilyErrorState` + 重试；空态改 `LilyEmptyState`（含「发第一条」）；分享按钮改 `LilyButton`；收藏入口补按压反馈；`labelSmall` 预览字改 `CaptionTextStyle` |
| `ui/GroupScreens.kt` | 群列表、新建群、群聊输入区、群信息 | 群行补按压反馈与箭头图标；新建群页去掉与 `SettingsSubpage` 叠加的 20dp 双重内边距；创建按钮改 `LilyButton`；失败改 `InlineError`；「取消」「发送」「解散群聊」补齐 48dp 热区与按压反馈；`animateItem` 改用 `enterTween/placementTween` |
| `ui/SettingsScreen.kt` | 首页页头、`SettingsHomeRow`、`SettingsRow` | 页头改 `LilyPageHeader` + `LilyMark`；两类设置行补 `pressClickable(0.98f)` 与 `Role.Button` |
| `ui/RelationshipScreen.kt` | 页头、升级按钮、mood 间距 | 自写两行页头改 `LilyTopBar(subtitle)`；主按钮改 `LilyButton`；`6.dp` 改 `Space.xs` |
| `ui/MemoryScreen.kt` | 页头、索引转圈 | 自写页头改 `LilyTopBar(subtitle)`；`14.dp / 2.dp` 改 `SizeTokens.inlineSpinner / hairline` |
| `ui/CallRecordsScreen.kt` | `CallLogRow` | 补按压反馈与 `Role.Button` |
| `ui/ChatSearchScreen.kt` | `ChatSearchRow` | 补按压反馈 |
| `ui/CompanionshipScreen.kt` | 入口卡 | 自写 `Surface` 改 `LilyCard` |
| `ui/PersonaScreen.kt` | 表情风格选择 | 原生 `FilterChip` 改 `LilyChip` |
| `ui/CreateAgentScreen.kt` | 人设占位、创建按钮 | 占位文字 `ink3` → `ink2`；禁用底色去掉 0.3 alpha；加载从 `CircularProgressIndicator` 改 `SpinningArc` |
| `ui/MusicShareCard.kt` | 平台标签 | `ink3` → `ink2` |
| `ui/ChatComponents.kt` / `ui/GroupScreens.kt` | 「已编辑」「表情已删除」 | `ink3` → `ink2` |
| `ui/DeviceSettingsScreen.kt` | 日历未授权 | 补一句「还没给日历权限，这里暂时读不到日程」 |
| `ui/SkillsScreen.kt` | 页头 | 自写「返回 + 标题 + 刷新」改 `LilyTopBar(action=刷新)` |
| `ui/StyleSamplesScreen.kt` | 示例列表 | 4/8dp 间距改 `Space.xs/sm` |
| `ui/FeedScreen.kt` | 动态卡片 | 14dp → `Space.lg`，5dp → `Space.xs`；「更多」补按压反馈 |
| `wellbeing/WellbeingScreen.kt` | 上限选项、退出键、不可用文案 | 5 个选项改 `FlowRow` 换行（原来 320/390 会溢出）；选项与退出键补 48dp 热区和按压反馈；去掉面向开发者的 `WellbeingRuntime.install` 文案 |

## 3. 未修差距（非锁定文件，按优先级）

| P | 文件:行 | 问题 | 建议 |
|---|---|---|---|
| P1 | `ui/CallScreen.kt:538` | 通话球 `176.dp`，DESIGN.md §12 写的是 `216.dp` | 统一取值（改文档或改代码，二选一） |
| P1 | `ui/CallScreen.kt:289,328,384,294` | 底部留白 64/48、双键间距 96 为裸 dp | 收敛进 `SizeTokens`（如 `callBottom / callButtonGap`） |
| P2 | `ui/FeedScreen.kt:595,1160,1165,1280` | 分享预览 156dp、缩略图 92dp、分享面板上下 6dp 为裸值 | 图片走比例；6→`Space.sm`；缩略图进 `SizeTokens` |
| P2 | `ui/MemoryScreen.kt:485,491,547,596,656` | 时间线轴宽 36、点 6、距 17/23，图标 14、骨架 12 为裸值 | 轴宽/点径进 `SizeTokens`，14→`IconSize.sm` |
| P2 | `ui/ComposerPanels.kt:149,211,393` | 附件格 56、发送 32、贴纸 34 为裸值 | 进 `SizeTokens`（`composerTile/send/sticker`） |
| P2 | `ui/VoicePicker.kt:137,247,282` | 试听点 5/3、选中描边 1.5、网格点 4/2.5 | 点用 `PulsingDots` 默认值；描边改 `SizeTokens.hairline` 或 `line2` 1dp |
| P2 | `ui/GroupScreens.kt` 群聊「正在回应」 | `PulsingDots(dotSize = 5, gap = 3)` 与私聊尺寸不一致 | 与私聊共用一套默认值 |
| P3 | `ui/HealthScreen.kt:113-145` | 「记住规律」只有禁用态，没有进行中表达 | 用 `PulsingDots` 挂在按钮右侧 |
| P3 | `ui/DeviceSettingsScreen.kt:40-43` | 日程读取无加载态、读失败被 `runCatching` 静默吞掉 | 补 `SpinningArc` 与失败句 |
| P3 | `ui/ChatInfoScreen.kt:180-188` | 删除按钮用 `OutlinedButton` + 描边 + danger 字 | 统一为次按钮 + danger 文字，或独立危险区 |
| P3 | `ui/SettingsScreen.kt:164-336` | 二级页用 15 个布尔 + `SubpageEnter` 手写路由，返回栈不可恢复 | 迁移到单一密封路由（不影响视觉） |

## 4. 锁定文件交接（只列清单，不动代码）

| 文件 | 差距 |
|---|---|
| `ui/ChatScreen.kt:1344` | `CircularProgressIndicator(14.dp)` 与 `SizeTokens.inlineSpinner` 重复，应改 `SpinningArc` |
| `ui/ChatScreen.kt:1186` | `rememberInfiniteTransition("hold-wave")` 未走 `LocalMotionEnabled`，关动画时可能仍闪烁 |
| `ui/RoleHomeScreen.kt:435,443,564,588,601` | `ink3` 承载可读文字（状态句、「还没写」），应改 `ink2` / `ink1` |
| `ui/ModelsScreen.kt:282` | 只有错误条，缺少失败后的空态骨架与重试入口 |
| `ui/DreamScreen.kt:165-191` | 状态齐全，但空态/失败态与本轮 `LilyEmptyState(detail)` 新签名需复核排版 |
| `ui/AppGraph.kt` / `ui/image/*` | 本轮未涉及；`image/*` 内若有进度文案，按 DESIGN.md §8 交给动效 |

## 5. 需要真机确认

1. 一级页标题 28sp 后，320dp 窄屏「我的」+ `LilyMark` 是否仍在一行。
2. `LilyTopBar` 带副标题时 56dp 高度是否压字（尤其系统字体放大 1.3×）。
3. 会话列表空态、动态空态、动态失败态三种状态的实际留白。
4. 群聊「发送」圆形键 48dp 后，输入行高度是否与私聊输入条一致。
5. 新建群聊页去掉双重内边距后，与「群聊信息」页左边线是否对齐。
6. 关闭系统动画后：`SpinningArc`、`PulsingDots`、列表插入是否静止且不空白。
