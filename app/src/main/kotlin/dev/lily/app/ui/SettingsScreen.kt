package dev.lily.app.ui

import androidx.compose.foundation.shape.CircleShape
import androidx.activity.compose.BackHandler
import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.outlined.Api
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.lily.api.ApiProtocol
import dev.lily.api.ImageDetail
import dev.lily.api.ModelConfig
import dev.lily.api.ModelDirectory
import dev.lily.api.ModelRole
import dev.lily.api.ThinkingEffort
import dev.lily.app.AppGraph
import dev.lily.app.BuildConfig
import dev.lily.app.R
import dev.lily.app.appearance.ThemeMode
import dev.lily.app.settings.ImageSettings
import dev.lily.app.settings.ModelPurpose
import dev.lily.app.settings.ModelRequestSettings
import dev.lily.app.settings.ModelVendor
import dev.lily.app.settings.ReplyMode
import dev.lily.app.settings.SettingsForm
import dev.lily.app.settings.SettingsSubpage
import dev.lily.app.settings.SettingsRouter
import dev.lily.app.settings.VoiceVendor
import dev.lily.app.privacy.PrivacyScreen
import dev.lily.app.wellbeing.WellbeingScreen
import dev.lily.llm.LlmCapabilities
import dev.lily.llm.LlmFeature
import dev.lily.llm.ModelCatalog
import dev.lily.llm.TemperatureRule
import kotlinx.coroutines.launch
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.content.pm.PackageManager
import androidx.compose.material.icons.outlined.Accessibility
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

/** 「我的」汇集个人资料和全局设置。 */
@Composable
internal fun SettingsScreen(
    graph: AppGraph,
    onBack: (() -> Unit)? = null,
    /** 二级页打开时外层收起底栏，回到设置首页再出现。 */
    onSubpageChange: (Boolean) -> Unit = {},
    /** 从别处直达某个二级页（例如聊天空态去配置模型）。 */
    initialSubpage: SettingsSubpage? = null,
    onInitialConsumed: () -> Unit = {},
) {
    val router = remember { SettingsRouter(initialSubpage) }
    LaunchedEffect(initialSubpage) {
        if (initialSubpage != null) {
            router.open(initialSubpage)
            onInitialConsumed()
        }
    }
    val page by router.current.collectAsStateWithLifecycle()
    // 无障碍服务是「角色能操作手机」的前提：这里给一个能直达系统开关的入口。
    val context = LocalContext.current
    var accessibilityOn by remember { mutableStateOf(accessibilityEnabled(context)) }
    // 日历授权状态：没授权就说没授权，别含糊。
    var deviceStatus by remember { mutableStateOf("未授权") }
    LaunchedEffect(Unit) {
        deviceStatus = if (graph.calendar.available()) "已授权" else "未授权"
    }
    // 健康数据的接入状态：接上了就说接了哪些，没接上说清楚为什么。
    var healthStatus by remember { mutableStateOf("未接入") }
    LaunchedEffect(Unit) {
        healthStatus = runCatching {
            val health = graph.health
            when {
                health.connectAvailable() -> {
                    val labels = health.grantedLabels()
                    if (labels.isEmpty()) "未授权" else "已接入"
                }
                health.connectInstalled() -> "未授权"
                else -> "传感器"
            }
        }.getOrDefault("未接入")
    }
    val owner = LocalLifecycleOwner.current
    // 我的人设：列表在二级页里，编辑态只在这一层记，返回回到列表。
    var myPersonaEditId by remember { mutableStateOf<String?>(null) }
    var myPersonaEditNew by remember { mutableStateOf(false) }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) accessibilityOn = accessibilityEnabled(context)
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(page != null) { onSubpageChange(page != null) }
    DisposableEffect(Unit) { onDispose { onSubpageChange(false) } }
    page?.let { current ->
        val close = router::close
        // 子页统一兜底：这层在最外面，页面自己的 BackHandler 会先吃掉返回，
        // 只有它们没接的时候才轮到这里——不至于按返回直接退出 App。
        BackHandler(onBack = close)
        SubpageEnter {
            when (current) {
                SettingsSubpage.Models -> ModelsScreen(graph, onBack = close)
                SettingsSubpage.Skills -> SkillsScreen(graph, onBack = close)
                SettingsSubpage.Mcp -> McpScreen(graph, onBack = close)
                SettingsSubpage.Safety -> SafetyScreen(graph, onBack = close)
                SettingsSubpage.Health -> HealthScreen(graph, onBack = close)
                SettingsSubpage.Device -> DeviceSettingsScreen(graph, onBack = close)
                SettingsSubpage.Appearance -> AppearanceScreen(graph, onBack = close)
                SettingsSubpage.Dialogue -> DialogueScreen(graph, onBack = close)
                SettingsSubpage.Storage -> StorageScreen(graph, onBack = close)
                SettingsSubpage.Profile -> MyProfileScreen(
                    graph,
                    onBack = close,
                    onOpenPersonas = { router.open(SettingsSubpage.MyPersonas) },
                )
                SettingsSubpage.MyPersonas -> if (myPersonaEditNew || myPersonaEditId != null) {
                    MyPersonaEditScreen(
                        personaId = myPersonaEditId.takeUnless { myPersonaEditNew },
                        onBack = {
                            myPersonaEditNew = false
                            myPersonaEditId = null
                        },
                    )
                } else {
                    MyPersonasScreen(
                        graph = graph,
                        onBack = close,
                        onOpenEdit = { id ->
                            myPersonaEditNew = id == null
                            myPersonaEditId = id
                        },
                    )
                }
                SettingsSubpage.Trash -> TrashScreen(graph, onBack = close)
                SettingsSubpage.Wellbeing -> WellbeingScreen(graph = graph, onBack = close)
                SettingsSubpage.Privacy -> PrivacyScreen(onBack = close)
                SettingsSubpage.Update -> UpdateScreen(graph, onBack = close)
                SettingsSubpage.More -> MoreSettingsScreen(
                    onOpen = { router.open(it) },
                    onBack = close,
                )
            }
        }
        return
    }
    val store = graph.settings
    val stored by store.settings.collectAsStateWithLifecycle()
    if (onBack != null) {
        BackHandler(onBack = onBack)
    }

    Column(Modifier.fillMaxSize()) {
        // 返回与标题固定在顶部，长列表滚到底也还能返回；一级页标题走 display 28。
        LilyPageHeader(
            title = stringResource(R.string.nav_me),
            onBack = onBack,
        )
        Column(
            // 分组自己带 20dp 左右边距，列表发丝线才能顶到屏幕两侧。
            Modifier.weight(1f).verticalScroll(rememberScrollState()),
        ) {
            LilySection {
                MyProfileSection(
                    graph,
                    onOpen = { router.open(SettingsSubpage.Profile) },
                )
            }
            // 模型排在最前：没连上模型时整个 App 只能看不能聊，不能埋进「高级设置」。
            LilySection("回音的能力") {
                LilyList {
                    LilyRow(
                        stringResource(R.string.settings_models_entry),
                        value = if (stored.configured) "已配置" else "未配置",
                        icon = Icons.Outlined.AutoAwesome,
                        iconTint = Prism.cyan,
                        onClick = { router.open(SettingsSubpage.Models) },
                    )
                    LilyRow(stringResource(R.string.settings_skills_entry), icon = Icons.Outlined.AutoAwesome, iconTint = Prism.mint, onClick = { router.open(SettingsSubpage.Skills) })
                    LilyRow(stringResource(R.string.settings_services_entry), icon = Icons.Outlined.Hub, iconTint = Prism.violet, onClick = { router.open(SettingsSubpage.Mcp) })
                    LilyRow(stringResource(R.string.settings_device_entry), value = deviceStatus, icon = Icons.Outlined.PhoneAndroid, iconTint = Prism.mint, onClick = { router.open(SettingsSubpage.Device) })
                }
            }
            LilySection("聊天与外观") {
                LilyList {
                    LilyRow(
                        stringResource(R.string.settings_group_dialog),
                        value = stringResource(stored.replyMode.label()),
                        icon = Icons.Outlined.ChatBubbleOutline,
                        iconTint = Prism.cyan,
                        onClick = { router.open(SettingsSubpage.Dialogue) },
                    )
                    // 明暗与背景都在「主题」里——拆成两个栏目会让用户以为它们各管各的。
                    LilyRow("主题", value = stored.appearance.mode.label, icon = Icons.Outlined.Palette, iconTint = Prism.violet, onClick = { router.open(SettingsSubpage.Appearance) })
                    LilyRow("最近删除", icon = Icons.Outlined.DeleteOutline, iconTint = Prism.peach, onClick = { router.open(SettingsSubpage.Trash) })
                }
            }
            LilySection("陪伴与隐私") {
                LilyList {
                    LilyRow("使用与陪伴", icon = Icons.Outlined.FavoriteBorder, iconTint = Prism.mint, onClick = { router.open(SettingsSubpage.Wellbeing) })
                    LilyRow("隐私与安全", icon = Icons.Outlined.Lock, iconTint = Prism.violet, onClick = { router.open(SettingsSubpage.Privacy) })
                }
            }
            LilySection("高级设置") {
                LilyList {
                    // 模型、技能、外部服务、设备都在「回音的能力」里；这里只剩系统权限与杂项。
                    LilyRow(
                        "无障碍服务",
                        value = if (accessibilityOn) "已开启" else "未开启",
                        showChevron = false,
                        onClick = {
                            context.startActivity(
                                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        },
                    )
                    // 通知权限只在设置里显式引导，不在聊天页第一次进入时自动弹。
                    LilyRow(
                        "通知权限",
                        value = "去设置",
                        showChevron = false,
                        onClick = {
                            runCatching {
                                context.startActivity(
                                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                            }
                        },
                    )
                    LilyRow("更多设置", icon = Icons.Outlined.Tune, iconTint = Prism.pink, onClick = { router.open(SettingsSubpage.More) })
                }
            }
            // 滚到底时最后一行会钻进底部导航底下：留出整条导航高度（含手势区与栏内留白）。
            Spacer(Modifier.height(SizeTokens.navHeight + 56.dp))
            Spacer(Modifier.height(Space.xxl))
        }
    }
}

/**
 * 「更多设置」：偏技术、平时不需要动的项收在这里。
 *
 * 一级页只留三个「缺了会影响使用」的入口（模型 / 设备 / 无障碍），
 * 其余从这里进，避免一级页变成设置控制台。
 */
@Composable
private fun MoreSettingsScreen(
    onOpen: (SettingsSubpage) -> Unit,
    onBack: () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        LilyTopBar(title = "更多设置", onBack = onBack)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            LilySection {
                LilyList {
                    LilyRow(stringResource(R.string.settings_health_entry), icon = Icons.Outlined.MonitorHeart, iconTint = Prism.cyan, onClick = { onOpen(SettingsSubpage.Health) })
                    LilyRow(stringResource(R.string.settings_safety_entry), icon = Icons.Outlined.Shield, iconTint = Prism.pink, onClick = { onOpen(SettingsSubpage.Safety) })
                    LilyRow(stringResource(R.string.settings_group_storage), icon = Icons.Outlined.Storage, iconTint = Prism.peach, onClick = { onOpen(SettingsSubpage.Storage) })
                    // 版本号直接取 build.gradle.kts 生成的 BuildConfig，不另存一份。
                    LilyRow("检查更新", value = BuildConfig.VERSION_NAME, icon = Icons.Outlined.SystemUpdate, iconTint = Prism.cyan, onClick = { onOpen(SettingsSubpage.Update) })
                }
            }
            Spacer(Modifier.height(Space.xxl))
        }
    }
}

/**
 * 二级设置页的固定标题栏和可滚动内容。
 *
 * [scroll] 为 false 时内容区不自带滚动：里面要放 LazyColumn/LazyVerticalGrid 时用，
 * 由内容自己滚。两层竖向滚动套在一起会让 LazyList 拿到无限高度约束，直接崩。
 */
@Composable
internal fun SettingsSubpage(
    title: String,
    onBack: () -> Unit,
    scroll: Boolean = true,
    action: (@Composable () -> Unit)? = null,
    scrollState: androidx.compose.foundation.ScrollState? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize()) {
        LilyTopBar(title = title, onBack = onBack, action = action)
        Column(
            Modifier
                .weight(1f)
                .then(
                    if (scroll) Modifier.verticalScroll(scrollState ?: rememberScrollState()) else Modifier,
                )
                .padding(start = Space.page, top = Space.lg, end = Space.page, bottom = Space.xxl),
            verticalArrangement = Arrangement.spacedBy(Space.group),
            content = content,
        )
    }
}

/** 分组标题与设置控件保持同一条左对齐线。 */
@Composable
internal fun SettingsGroup(
    title: String? = null,
    contentSpacing: androidx.compose.ui.unit.Dp = Space.lg,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = LocalLilyPalette.current
    Column(modifier.fillMaxWidth()) {
        if (title != null) {
            Row(
                Modifier.padding(bottom = Space.sm),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.sm),
            ) {
                // 中性细条：标题靠字重和留白分组，不再用彩色棱镜。
                Box(
                    Modifier
                        .size(width = 3.dp, height = 10.dp)
                        .background(palette.line2, RoundedCornerShape(2.dp)),
                )
                Text(
                    title,
                    color = palette.ink3,
                    fontSize = TypeScale.label.size,
                    lineHeight = TypeScale.label.line,
                    letterSpacing = 0.5.sp,
                )
            }
        }
        LilyCard(Modifier.fillMaxWidth()) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = Space.xl, vertical = Space.xl),
                verticalArrangement = Arrangement.spacedBy(contentSpacing),
                content = content,
            )
        }
    }
}

/** 左侧文字可换行，右侧控件有独立间距。 */
@Composable
internal fun SettingsRow(
    title: String,
    description: String? = null,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val palette = LocalLilyPalette.current
    Row(
        // §4：单行 52dp，带说明是双行 64dp。
        modifier.fillMaxWidth().heightIn(min = if (description != null) SizeTokens.rowDouble else SizeTokens.rowSingle)
            .then(
                if (onClick != null) {
                    Modifier.semantics { role = Role.Button }
                        .pressClickable(pressedScale = 0.98f, onClick = onClick)
                } else {
                    Modifier
                },
            )
            .padding(vertical = Space.sm),
        horizontalArrangement = Arrangement.spacedBy(Space.lg),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                color = palette.ink,
                fontSize = TypeScale.body.size,
                lineHeight = TypeScale.body.line,
            )
            if (description != null) {
                Text(
                    description,
                    color = palette.ink3,
                    fontSize = TypeScale.caption.size,
                    lineHeight = TypeScale.caption.line,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        trailing?.let { content ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.sm),
                content = content,
            )
        }
    }
}

/** 辅助说明保持正文的换行和对比度。 */
@Composable
internal fun SettingsNote(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        color = LocalLilyPalette.current.ink3,
        fontSize = TypeScale.caption.size,
        lineHeight = TypeScale.caption.line,
        modifier = modifier.fillMaxWidth(),
    )
}

/** 控件里的当前值：13、ink3；主色只留给每屏唯一的主强调。 */
@Composable
internal fun SettingsValue(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        color = LocalLilyPalette.current.ink3,
        fontSize = TypeScale.caption.size,
        lineHeight = TypeScale.caption.line,
        modifier = modifier,
    )
}

@Composable
internal fun FieldLabel(label: String, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        content()
    }
}

@Composable
internal fun ModelRequestChips(
    config: ModelConfig,
    purpose: ModelPurpose,
    request: ModelRequestSettings,
    onChange: (ModelRequestSettings) -> Unit,
) {
    val features = remember(config) {
        LlmCapabilities.report(config).associateBy { it.feature }
    }
    val operator = purpose == ModelPurpose.OPERATOR
    val thinking = if (operator) request.operatorThinking else request.chatThinking
    val imageDetail = if (operator) request.operatorImageDetail else request.chatImageDetail
    FieldLabel("思考强度") {
        Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            ThinkingEffort.entries.forEach { effort ->
                LilyChip(
                    selected = thinking == effort,
                    onClick = {
                        onChange(
                            if (operator) request.copy(operatorThinking = effort)
                            else request.copy(chatThinking = effort),
                        )
                    },
                    enabled = features[LlmFeature.THINKING]?.supported == true,
                    label = when (effort) {
                        ThinkingEffort.OFF -> "关"
                        ThinkingEffort.LOW -> "轻"
                        ThinkingEffort.MEDIUM -> "中"
                        ThinkingEffort.HIGH -> "深"
                    },
                )
            }
        }
        features[LlmFeature.THINKING]?.takeIf { !it.supported }?.let { SettingsNote(it.note) }
    }
    FieldLabel("图片精细度") {
        Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            ImageDetail.entries.forEach { detail ->
                LilyChip(
                    selected = imageDetail == detail,
                    onClick = {
                        onChange(
                            if (operator) request.copy(operatorImageDetail = detail)
                            else request.copy(chatImageDetail = detail),
                        )
                    },
                    enabled = features[LlmFeature.IMAGE_DETAIL]?.supported == true,
                    label = when (detail) {
                        ImageDetail.AUTO -> "厂商默认"
                        ImageDetail.LOW -> "看大意"
                        ImageDetail.HIGH -> "读小字"
                    },
                )
            }
        }
        features[LlmFeature.IMAGE_DETAIL]?.takeIf { !it.supported }?.let { SettingsNote(it.note) }
    }
}

/** 「即将下线」提示与手动刷新入口；目录本身不可观察，刷新成功后自己重读一次。 */
@Composable
internal fun ModelDirectoryNotice(
    directory: ModelDirectory?,
    modelId: String,
    baseUrl: String,
    apiKey: String,
    allowRefresh: Boolean,
    refresh: (suspend (String, String) -> Boolean)?,
) {
    var refreshing by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var tick by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()
    val retiring = remember(modelId, tick, directory) { directory?.retiringNotice(modelId) }
    retiring?.let { SettingsNote(it) }
    if (!allowRefresh || refresh == null) return
    TextButton(
        enabled = !refreshing && apiKey.isNotBlank(),
        onClick = {
            refreshing = true
            message = null
            scope.launch {
                val ok = refresh(baseUrl, apiKey)
                refreshing = false
                message = if (ok) "模型目录已更新" else "这次没刷新成功，稍后再试"
                if (ok) tick++
            }
        },
    ) {
        if (refreshing) {
            SpinningArc(description = stringResource(R.string.models_fetching))
        } else {
            Text(stringResource(R.string.ui_auto_fb89d3ea7d))
        }
    }
    message?.let { SettingsNote(it) }
}

/**
 * 朗读：挑一家，编辑这一家的配置。
 *
 * 各家配置都留着，切回来不用重填。
 */
@Composable
internal fun CopyUrlButton(url: String, context: android.content.Context) {
    val addressLabel = stringResource(R.string.clip_address)
    IconButton(onClick = {
        context.getSystemService(ClipboardManager::class.java)
            ?.setPrimaryClip(ClipData.newPlainText(addressLabel, url))
        Toast.makeText(context, "已复制完整地址", Toast.LENGTH_SHORT).show()
    }) {
        Icon(
            Icons.Outlined.ContentCopy,
            contentDescription = "复制完整地址",
            modifier = Modifier.size(IconSize.md),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** 系统里是否已经勾上我们的无障碍服务。跳出去开关再回来会重新算一次。 */
private fun accessibilityEnabled(context: Context): Boolean {
    val enabled = Settings.Secure.getString(
        context.contentResolver,
        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
    ).orEmpty()
    return enabled.split(':').any { it.endsWith("LilyAccessibilityService") }
}
