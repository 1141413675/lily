package dev.lily.app.ui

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
import dev.lily.app.settings.MoneyStart
import dev.lily.app.settings.SettingsRouter
import dev.lily.app.settings.VoiceVendor
import dev.lily.app.privacy.PrivacyScreen
import dev.lily.app.wellbeing.WellbeingScreen
import dev.lily.app.wallet.MoneyStore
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
fun SettingsScreen(
    graph: AppGraph,
    onBack: (() -> Unit)? = null,
    /** 二级页打开时外层收起底栏，回到设置首页再出现。 */
    onSubpageChange: (Boolean) -> Unit = {},
) {
    val router = remember { SettingsRouter() }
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
            if (health.connectAvailable()) {
                val labels = health.grantedLabels()
                if (labels.isEmpty()) "未授权" else "已接入"
            } else {
                "传感器"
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
        SubpageEnter {
            when (current) {
                SettingsSubpage.Models -> ModelsScreen(graph, onBack = close)
                SettingsSubpage.Skills -> SkillsScreen(graph, onBack = close)
                SettingsSubpage.Mcp -> McpScreen(graph, onBack = close)
                SettingsSubpage.Safety -> SafetyScreen(graph, onBack = close)
                SettingsSubpage.Health -> HealthScreen(graph, onBack = close)
                SettingsSubpage.Device -> DeviceSettingsScreen(graph, onBack = close)
                SettingsSubpage.Appearance -> AppearanceScreen(graph, onBack = close)
                SettingsSubpage.Image -> ImageSettingsScreen(graph, onBack = close)
                SettingsSubpage.Dialogue -> DialogueScreen(graph, onBack = close)
                SettingsSubpage.Storage -> StorageScreen(graph, onBack = close)
                SettingsSubpage.Profile -> MyProfileScreen(graph, onBack = close)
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
                is SettingsSubpage.Money -> MoneyHub(
                    graph = graph,
                    start = when (current.start) {
                        MoneyStart.CHECKIN -> MoneyPage.CHECKIN
                        MoneyStart.WALLET -> MoneyPage.WALLET
                        MoneyStart.MALL -> MoneyPage.MALL
                    },
                    onClose = close,
                )
            }
        }
        return
    }
    val store = graph.settings
    val stored by store.settings.collectAsStateWithLifecycle()
    val moneyState by MoneyStore.state.collectAsStateWithLifecycle()
    // 邀请进小镇的人：邀请谁，谁才会出现在那个世界里，可以不止一个
    val townPrefs = remember { context.getSharedPreferences("town-state", android.content.Context.MODE_PRIVATE) }
    val agents by graph.agentDirectory.profiles.collectAsStateWithLifecycle()
    var invitedIds by remember {
        mutableStateOf(
            townPrefs.getString("invited", null)
                ?.split(",")?.filter { it.isNotBlank() }?.toSet()
                .orEmpty()
        )
    }
    fun leave(ids: Set<String>) {
        invitedIds = ids
        townPrefs.edit().putString("invited", ids.joinToString(",")).apply()
    }
    var pickingLiving by remember { mutableStateOf(false) }

    if (onBack != null) {
        BackHandler(onBack = onBack)
    }

    Column(Modifier.fillMaxSize()) {
        // 返回与标题固定在顶部，长列表滚到底也还能返回；一级页标题走 display 28。
        LilyPageHeader(
            title = stringResource(R.string.nav_me),
            onBack = onBack,
            action = { LilyMark() },
        )
        Column(
            // 分组自己带 20dp 左右边距，列表发丝线才能顶到屏幕两侧。
            Modifier.weight(1f).verticalScroll(rememberScrollState()),
        ) {
            LilySection {
                MyProfileSection(
                    graph,
                    onOpen = { router.open(SettingsSubpage.Profile) },
                    onOpenPersonas = { router.open(SettingsSubpage.MyPersonas) },
                )
            }
            // 等距小镇：2.5D 共同生活世界的第一版入口，先放这里让它能被点开。
            LilySection("我的世界") {
                LilyList {
                    LilyRow(
                        "小家",
                        value = "等距小镇",
                        onClick = {
                            context.startActivity(
                                android.content.Intent(context, dev.lily.app.towniso.IsoTownActivity::class.java)
                            )
                        },
                    )
                    LilyRow(
                        "邀请谁进小镇",
                        value = agents.filter { it.id in invitedIds }
                            .mapNotNull { it.persona.nickname.takeIf { n -> n.isNotBlank() } }
                            .joinToString("、")
                            .ifBlank { "还没请人" },
                        onClick = { pickingLiving = true },
                    )
                }
            }
            if (pickingLiving) {
                val choices = agents.filter { it.deletedAt == null }
                AlertDialog(
                    onDismissRequest = { pickingLiving = false },
                    title = { Text("邀请谁进小镇") },
                    text = {
                        Column {
                            choices.forEach { who ->
                                val name = who.persona.nickname.takeIf { it.isNotBlank() } ?: "没有名字的人"
                                val inSide = who.id in invitedIds
                                Text(
                                    (if (inSide) "✓ " else "　") + name,
                                    color = if (inSide) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            leave(
                                                if (inSide) invitedIds - who.id else invitedIds + who.id
                                            )
                                        }
                                        .padding(vertical = 12.dp),
                                )
                            }
                            Text(
                                "被邀请的人会住在镇上，各自过日子；没邀请的留在外面。",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                            if (choices.isEmpty()) {
                                Text("还没有别的角色，先去「我的人设」里建一个。")
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = { pickingLiving = false }) { Text("关掉") }
                    },
                )
            }
            LilySection("聊天与外观") {
                LilyList {
                    LilyRow(
                        stringResource(R.string.settings_group_dialog),
                        value = stringResource(stored.replyMode.label()),
                        onClick = { router.open(SettingsSubpage.Dialogue) },
                    )
                    LilyRow(
                        stringResource(R.string.settings_image_entry),
                        value = if (stored.image.enabled) "默认允许" else "默认关闭",
                        onClick = { router.open(SettingsSubpage.Image) },
                    )
                    // 明暗与背景都在「主题」里——拆成两个栏目会让用户以为它们各管各的。
                    LilyRow("主题", value = stored.appearance.mode.label, onClick = { router.open(SettingsSubpage.Appearance) })
                    LilyRow("最近删除", onClick = { router.open(SettingsSubpage.Trash) })
                }
            }
            LilySection("金币") {
                LilyList {
                    LilyRow("签到", value = "连续 ${moneyState.streak} 天", onClick = { router.open(SettingsSubpage.Money(MoneyStart.CHECKIN)) })
                    LilyRow("钱包", value = formatCoin(moneyState.balance), onClick = { router.open(SettingsSubpage.Money(MoneyStart.WALLET)) })
                    LilyRow("商场", onClick = { router.open(SettingsSubpage.Money(MoneyStart.MALL)) })
                }
            }
            LilySection("高级设置") {
                LilyList {
                    LilyRow(
                        stringResource(R.string.settings_models_entry),
                        value = if (stored.configured) "已配置" else "未配置",
                        onClick = { router.open(SettingsSubpage.Models) },
                    )
                    LilyRow(stringResource(R.string.settings_skills_entry), onClick = { router.open(SettingsSubpage.Skills) })
                    LilyRow(stringResource(R.string.settings_services_entry), onClick = { router.open(SettingsSubpage.Mcp) })
                    LilyRow(stringResource(R.string.settings_health_entry), value = healthStatus, onClick = { router.open(SettingsSubpage.Health) })
                    LilyRow("使用与陪伴", onClick = { router.open(SettingsSubpage.Wellbeing) })
                    LilyRow("隐私与安全", onClick = { router.open(SettingsSubpage.Privacy) })
                    LilyRow(stringResource(R.string.settings_device_entry), value = deviceStatus, onClick = { router.open(SettingsSubpage.Device) })
                    LilyRow(stringResource(R.string.settings_safety_entry), onClick = { router.open(SettingsSubpage.Safety) })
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
                    LilyRow(stringResource(R.string.settings_group_storage), onClick = { router.open(SettingsSubpage.Storage) })
                    // 版本号直接取 build.gradle.kts 生成的 BuildConfig，不另存一份。
                    LilyRow("检查更新", value = BuildConfig.VERSION_NAME, onClick = { router.open(SettingsSubpage.Update) })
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
            Text(
                title,
                color = palette.ink3,
                fontSize = TypeScale.label.size,
                lineHeight = TypeScale.label.line,
                letterSpacing = 0.5.sp,
                modifier = Modifier.padding(bottom = Space.sm),
            )
        }
        Column(
            Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(contentSpacing),
            content = content,
        )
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
private fun AppearanceScreen(graph: AppGraph, onBack: () -> Unit) {
    val store = graph.settings
    val stored by store.settings.collectAsStateWithLifecycle()
    SettingsSubpage("主题", onBack) {
        SettingsGroup("主题") {
            SegmentPicker(ThemeMode.entries, stored.appearance.mode, { it.label }) { mode ->
                store.save(store.current.copy(appearance = store.current.appearance.copy(mode = mode)))
            }
            SettingsNote(stringResource(R.string.appearance_mode_hint))        }
        // 明暗与背景都是「外观」，拆成两个栏目割裂了。
        // 这里就是全局的默认——每个角色可以在自己的聊天信息里单独换一张。
        SettingsGroup("聊天背景") {
            SettingsNote(stringResource(R.string.appearance_background_hint))
            ChatBackgroundSection(stored.appearance) { appearance ->
                store.save(store.current.copy(appearance = appearance))
            }
        }
    }
}

/** 一段式选择器：选中档实心主色，其余留表面色。 */
@Composable
private fun <T> SegmentPicker(
    options: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    onSelect: (T) -> Unit,
) {
    val palette = LocalLilyPalette.current
    Row(        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(Radius.pill))
            .background(palette.surface2)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        options.forEach { option ->
            val on = option == selected
            Box(
                Modifier.weight(1f)
                    .heightIn(min = 40.dp)
                    .clip(RoundedCornerShape(Radius.pill))
                    .background(if (on) palette.accent else androidx.compose.ui.graphics.Color.Transparent)
                    .selectable(selected = on, role = Role.RadioButton) { onSelect(option) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label(option),
                    color = if (on) palette.accentInk else palette.ink2,
                    fontSize = TypeScale.caption.size,
                    modifier = Modifier.padding(horizontal = Space.xs),
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun ImageSettingsScreen(graph: AppGraph, onBack: () -> Unit) {
    val store = graph.settings
    val stored by store.settings.collectAsStateWithLifecycle()
    SettingsSubpage(stringResource(R.string.settings_image_title), onBack) {
        SettingsGroup(stringResource(R.string.settings_image_default_group)) {
            SettingsRow(
                title = stringResource(R.string.settings_image_default_title),
                description = stringResource(R.string.settings_image_default_desc),
                trailing = {
                    LilySwitch(checked = stored.image.enabled) {
                        store.save(store.current.copy(image = store.current.image.copy(enabled = it)))
                    }
                },
            )
            SettingsNote(stringResource(R.string.settings_image_default_hint))
        }
        if (stored.image.enabled) {
            // 方舟一体接管发图时，模型由那边定；这里改了也会被覆盖，干脆只读。
            val arkDrivesImage = stored.unified.enabled &&
                stored.provisioning == dev.lily.app.settings.ProvisioningMode.UNIFIED &&
                stored.unified.isVolcano && stored.unified.imageModel.isNotBlank()
            SettingsGroup("生图服务方") {
                // 只有支持 OpenAI 风格生图接口的厂商才列出来。
                Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    ImageSettings.SUPPORTED_VENDORS.forEach { vendor ->
                        FilterChip(
                            selected = stored.image.vendor == vendor,
                            onClick = {
                                store.save(store.current.copy(image = store.current.image.copy(vendor = vendor)))
                            },
                            label = { Text(vendor.displayName) },
                        )
                    }
                }
                SettingsNote("这两家都支持通用生图接口；别的家还没有这个接口。")
            }
            SettingsGroup("生图地址") {
                LilyTextField(
                    value = stored.image.baseUrl,
                    onValueChange = {
                        store.save(store.current.copy(image = store.current.image.copy(baseUrl = it)))
                    },
                    enabled = !arkDrivesImage,
                    label = { Text("地址") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth(),
                )
                SettingsNote("留空默认 ${stored.image.vendor.baseUrl}；填了别的地址就按填的走。")
            }
            SettingsGroup("图片模型") {
                LilyTextField(
                    value = stored.image.model,
                    onValueChange = {
                        store.save(store.current.copy(image = store.current.image.copy(model = it)))
                    },
                    enabled = !arkDrivesImage,
                    label = { Text("模型") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (arkDrivesImage) {
                    SettingsNote("发图模型由「模型与接口」里的「火山方舟一体」接管，这里改不了。")
                } else {
                    SettingsNote("默认 ${stored.image.vendor.imageModels.firstOrNull() ?: ImageSettings.DEFAULT_MODEL}；留空也会回退到这个默认值。")
                    // 发图与聊天不是同一家时，不能拿聊天的密钥去发——会认证失败。
                    if (stored.image.apiKey.isBlank() && stored.image.vendor != stored.chat.vendor) {
                        SettingsNote("发图和聊天用的不是同一家，请在下面单独填发图的密钥；留空会拿不到密钥。")
                    }
                }
            }
            if (!arkDrivesImage) {
                SettingsGroup("生图密钥") {
                    var showImageKey by remember { mutableStateOf(false) }
                    LilyTextField(
                        value = stored.image.apiKey,
                        onValueChange = {
                            store.save(store.current.copy(image = store.current.image.copy(apiKey = it)))
                        },
                        label = { Text("${stored.image.vendor.displayName} 的密钥") },
                        singleLine = true,
                        visualTransformation = if (showImageKey) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                        trailingIcon = {
                            IconButton(onClick = { showImageKey = !showImageKey }) {
                                Icon(
                                    if (showImageKey) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                    contentDescription = stringResource(
                                        if (showImageKey) R.string.settings_hide_key else R.string.settings_show_key,
                                    ),
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    SettingsNote("留空就沿用聊天那家的密钥；单独填了就不用给聊天配同一把。")
                }
            }
            SettingsGroup("费用") {
                SettingsNote("用聊天模型的方舟密钥生成，一张约 ¥0.12。生成次数不限，费用从你的方舟账号直接扣。")
            }
            SettingsGroup("自拍") {
                SettingsRow(
                    title = "生成自拍",
                    description = "用你设的头像做参考，保持长相一致；没设头像时只发生活场景。",
                    trailing = {
                        LilySwitch(checked = stored.image.includeSelfie) {
                            store.save(store.current.copy(image = store.current.image.copy(includeSelfie = it)))
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun DialogueScreen(graph: AppGraph, onBack: () -> Unit) {
    val store = graph.settings
    val stored by store.settings.collectAsStateWithLifecycle()
    var form by remember { mutableStateOf(SettingsForm.of(stored)) }
    // 和设置首页一致：改完即时落盘，数字不合法时只提示不保存。
    fun persist(next: SettingsForm) {
        form = next
        next.toSettings()?.let { p ->
            store.save(
                store.current.copy(
                    replyMode = next.base.replyMode,
                    replyModeChosen = next.base.replyModeChosen,
                    replyModeNotice = next.base.replyModeNotice,
                    maxSteps = p.maxSteps,
                    learnFromSuccess = next.learnFromSuccess,
                ),
            )
        }
    }
    SettingsSubpage(stringResource(R.string.settings_group_dialog), onBack) {
        if (form.base.replyModeNotice) {
            LilyInlineNotice(
                text = "以前固定选的文字或语音，已经改成「看情况」；想固定的话重新选一次就好。",
                actionLabel = "知道了",
                onAction = { persist(form.copy(base = form.base.copy(replyModeNotice = false))) },
            )
        }
        SettingsGroup("对话方式") {
            SegmentPicker(
                options = ReplyMode.entries,
                selected = form.base.replyMode,
                label = { stringResource(it.label()) },
            ) {
                persist(
                    form.copy(
                        base = form.base.copy(replyMode = it, replyModeChosen = true, replyModeNotice = false),
                    ),
                )
            }
            SettingsNote(stringResource(form.base.replyMode.description()))
        }
        SettingsGroup("主动操作") {
            LilyTextField(
                value = form.maxSteps,
                onValueChange = { persist(form.copy(maxSteps = it)) },
                label = { Text(stringResource(R.string.settings_max_steps)) },
                isError = !form.maxStepsValid,
                supportingText = if (!form.maxStepsValid) ({ Text(stringResource(R.string.settings_invalid_number)) }) else null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            SettingsRow(
                title = stringResource(R.string.settings_learn),
                trailing = {
                    LilySwitch(checked = form.learnFromSuccess) { persist(form.copy(learnFromSuccess = it)) }
                },
            )
        }
        SettingsGroup(stringResource(R.string.call_overlay_setting)) {
            CallOverlayPermissionRow()
        }
    }
}

@Composable
private fun StorageScreen(graph: AppGraph, onBack: () -> Unit) {
    var usage by remember { mutableStateOf(computeStorageUsage(graph)) }

    SettingsSubpage(stringResource(R.string.settings_group_storage), onBack) {
        SettingsGroup("已用 ${formatStorageSize(usage.total)}") {
            UsageBar(usage.chat, usage.images, usage.voice)
            SettingsNote(
                "聊天 ${formatStorageSize(usage.chat)} · 图片 ${formatStorageSize(usage.images)} · 语音 ${formatStorageSize(usage.voice)}",
            )
        }
        SettingsGroup {
            SettingsRow(
                title = "清理图片缓存",
                onClick = {
                    clearStorageKind(graph, setOf("images", "photos"))
                    usage = computeStorageUsage(graph)
                },
                trailing = { SettingsValue(formatStorageSize(usage.images)) },
            )
            SettingsRow(
                title = "清理语音缓存",
                onClick = {
                    clearStorageKind(graph, setOf("audio", "calls"))
                    usage = computeStorageUsage(graph)
                },
                trailing = { SettingsValue(formatStorageSize(usage.voice)) },
            )
        }
    }
}

private data class StorageUsage(val chat: Long = 0, val images: Long = 0, val voice: Long = 0) {
    val total: Long get() = chat + images + voice
}

@Composable
private fun UsageBar(chat: Long, images: Long, voice: Long) {
    val palette = LocalLilyPalette.current
    val total = chat + images + voice
    Row(
        Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (total <= 0) {
            Box(Modifier.weight(1f).fillMaxHeight().background(palette.surface3))
        } else {
            Box(Modifier.weight(chat.toFloat()).fillMaxHeight().background(palette.ink))
            Box(Modifier.weight(images.toFloat()).fillMaxHeight().background(palette.ink2))
            Box(Modifier.weight(voice.toFloat()).fillMaxHeight().background(palette.ink3))
        }
    }
}

private fun computeStorageUsage(graph: AppGraph): StorageUsage {
    var chat = 0L
    var images = 0L
    var voice = 0L

    fun walk(dir: java.io.File) {
        val children = dir.listFiles() ?: return
        for (f in children) {
            if (f == graph.externalRoot || !f.isDirectory) continue
            when (f.name) {
                "chat" -> chat += dirSize(f)
                "images", "photos" -> images += dirSize(f)
                "audio", "calls" -> voice += dirSize(f)
                else -> walk(f)
            }
        }
    }

    walk(graph.app.filesDir)
    walk(graph.externalRoot)
    return StorageUsage(chat, images, voice)
}

private fun dirSize(dir: java.io.File): Long {
    var total = 0L
    dir.walkTopDown().forEach { if (it.isFile) total += it.length() }
    return total
}

private fun clearStorageKind(graph: AppGraph, dirNames: Set<String>) {
    fun clear(dir: java.io.File) {
        val children = dir.listFiles() ?: return
        for (f in children) {
            if (f == graph.externalRoot || !f.isDirectory) continue
            if (f.name in dirNames) f.deleteRecursively() else clear(f)
        }
    }
    clear(graph.app.filesDir)
    clear(graph.externalRoot)
}

private fun formatStorageSize(bytes: Long): String {
    val gb = bytes / (1024.0 * 1024.0 * 1024.0)
    if (gb >= 1.0) {
        val tenth = (gb * 10).toLong()
        return if (tenth % 10 == 0L) "${tenth / 10} GB" else "${tenth / 10}.${tenth % 10} GB"
    }
    val mb = bytes / (1024.0 * 1024.0)
    if (mb >= 1.0) return "${mb.toLong()} MB"
    val kb = bytes / 1024.0
    if (kb >= 1.0) return "${kb.toLong()} KB"
    return "0 B"
}

@Composable
private fun ReplyModeSection(value: ReplyMode, onChange: (ReplyMode) -> Unit) {
    ReplyMode.entries.forEach { mode ->
        SettingsChoice(
            title = stringResource(mode.label()),
            description = stringResource(mode.description()),
            selected = value == mode,
            onSelect = { onChange(mode) },
        )
    }
}

@Composable
private fun SettingsChoice(title: String, selected: Boolean, description: String? = null, onSelect: () -> Unit) {
    val palette = LocalLilyPalette.current
    // §5/§6：卡片不描边分层。选中态用 accentSoft 底 + accentOnSoft 字，
    // RadioButton 已经表达了选中，不需要再描一次边。
    Surface(
        shape = RoundedCornerShape(Radius.lg),
        color = if (selected) palette.accentSoft else palette.surface2,
    ) {
        Row(
            Modifier.fillMaxWidth()
                .selectable(selected = selected, onClick = onSelect, role = Role.RadioButton)
                // §4：带说明是双行行，最小高 64dp。
                .heightIn(min = if (description != null) SizeTokens.rowDouble else SizeTokens.rowSingle)
                .padding(horizontal = Space.lg, vertical = Space.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.sm),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (selected) palette.accentOnSoft else palette.ink,
                )
                if (description != null) {
                    Text(
                        description,
                        // §3 设置页放大规则：说明性文字按 body（15/24）渲染。
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.ink2,
                        modifier = Modifier.padding(top = Space.xs),
                    )
                }
            }
            RadioButton(selected = selected, onClick = null)
        }
    }
}

private fun ReplyMode.label() = when (this) {
    ReplyMode.AUTO -> R.string.settings_reply_auto
    ReplyMode.TEXT -> R.string.settings_reply_text
    ReplyMode.VOICE -> R.string.settings_reply_voice
    ReplyMode.CALL -> R.string.settings_reply_call
}

private fun ReplyMode.description() = when (this) {
    ReplyMode.AUTO -> R.string.settings_reply_auto_desc
    ReplyMode.TEXT -> R.string.settings_reply_text_desc
    ReplyMode.VOICE -> R.string.settings_reply_voice_desc
    ReplyMode.CALL -> R.string.settings_reply_call_desc
}

@Composable
internal fun VoiceSection(voice: SettingsForm.VoiceForm, onChange: (SettingsForm.VoiceForm) -> Unit) {
    var showKey by remember { mutableStateOf(false) }
    val context = LocalContext.current
    LilyTextField(
        value = voice.baseUrl,
        onValueChange = { onChange(voice.copy(baseUrl = it)) },
        label = { Text(stringResource(R.string.settings_base_url)) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        singleLine = true,
        trailingIcon = { CopyUrlButton(voice.baseUrl, context) },
        modifier = Modifier.fillMaxWidth(),
    )
    LilyTextField(
        value = voice.model,
        onValueChange = { onChange(voice.copy(model = it)) },
        label = { Text(stringResource(R.string.settings_model)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    LilyTextField(
        value = voice.apiKey,
        onValueChange = { onChange(voice.copy(apiKey = it)) },
        label = { Text(stringResource(R.string.settings_api_key)) },
        singleLine = true,
        visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
        trailingIcon = {
            IconButton(onClick = { showKey = !showKey }) {
                Icon(
                    if (showKey) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                    contentDescription = stringResource(if (showKey) R.string.settings_hide_key else R.string.settings_show_key),
                )
            }
        },
        modifier = Modifier.fillMaxWidth(),
    )
}

/**
 * 语音识别：挑一家，编辑这一家的配置。
 *
 * 各家配置都留着，切回来不用重填。
 */
@Composable
internal fun AsrSection(form: SettingsForm.AsrForm, onChange: (SettingsForm.AsrForm) -> Unit) {
    VoiceVendorChips(
        vendors = VoiceVendor.entries.filter { it.supportsAsr },
        current = form.vendor,
        onPick = { onChange(form.copy(vendor = it)) },
    )
    val current = form.active
    VoiceSection(current) { onChange(form.withVendor(form.vendor, it)) }
    SettingsNote(form.vendor.keyHint)
    val missing = form.toSettings().missing
    if (missing.isNotEmpty()) {
        SettingsNote(stringResource(R.string.models_asr_incomplete, missing.joinToString("、")))
    }
}

/**
 * 语音厂商：做成一行入口 + 底部抽屉。
 *
 * 原来七家横排一行放不下（要 943dp，屏宽 350dp），
 * 后三家会被挤出屏幕，根本点不到。抽屉 + 搜索后随便加。
 */
@Composable
internal fun VoiceVendorChips(
    vendors: List<VoiceVendor>,
    current: VoiceVendor,
    onPick: (VoiceVendor) -> Unit,
) {
    var sheet by remember { mutableStateOf(false) }
    val known = vendors.firstOrNull { it == current } ?: current
    VoiceVendorEntry(known) { sheet = true }
    if (sheet) {
        VoiceVendorPickerSheet(
            current = current,
            onPick = onPick,
            onDismiss = { sheet = false },
        )
    }
}
/** 模型页字段：标签单独一行放在输入框上方并留出间距，和输入框边框脱开。 */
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
internal fun ModelSection(
    model: SettingsForm.ModelForm,
    purpose: ModelPurpose,
    onChange: (SettingsForm.ModelForm) -> Unit,
    onVendor: (ModelVendor) -> Unit,
    /** 请求层的用户选择：思考强度 / 图片精细度；由上层整份传入并回写。 */
    modelRequest: ModelRequestSettings = ModelRequestSettings(),
    onModelRequest: (ModelRequestSettings) -> Unit = {},
    /** 模型目录：只读「是否即将下线」，手动刷新入口也走它。 */
    directory: ModelDirectory? = null,
    refreshDirectory: (suspend (String, String) -> Boolean)? = null,
) {
    var showKey by remember { mutableStateOf(false) }
    var vendorMenu by remember { mutableStateOf(false) }
    var modelMenu by remember { mutableStateOf(false) }
    // 接口拉到的模型按厂商缓存；拉不到就退回内置默认，保存不依赖它。
    var fetched by remember { mutableStateOf<Map<ModelVendor, List<String>>>(emptyMap()) }
    var failed by remember { mutableStateOf<Set<ModelVendor>>(emptySet()) }
    var fetching by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val custom = model.vendor == ModelVendor.CUSTOM
    // 能力表是唯一事实源：界面不自己判断「这家能不能思考、温度怎么发」。
    val capabilityConfig = remember(model.baseUrl, model.model, model.apiKey, model.protocol, model.vendor) {
        ModelConfig(
            role = if (purpose == ModelPurpose.OPERATOR) ModelRole.OPERATOR else ModelRole.CHAT,
            baseUrl = model.baseUrl,
            model = model.model,
            apiKey = model.apiKey,
            protocol = model.protocol,
            // 自定义端点没有固定方言：交给能力表按协议 / 地址推断。
            family = model.vendor.takeIf { it != ModelVendor.CUSTOM }?.family,
        )
    }
    val temperatureRule = remember(capabilityConfig) { LlmCapabilities.temperatureRule(capabilityConfig) }
    val temperatureEnabled =
        temperatureRule is TemperatureRule.Free || temperatureRule is TemperatureRule.Clamped
    val temperatureNote = when (val rule = temperatureRule) {
        TemperatureRule.Free -> null
        is TemperatureRule.Clamped -> "可填 ${rule.range.start} 到 ${rule.range.endInclusive}，超出会夹到范围内再发。"
        is TemperatureRule.Fixed -> rule.note
        is TemperatureRule.Unsupported -> rule.note
    }
    // 候选按用途分流：聊天列聊天的，操作只列能看图的（方舟那边标得准）。
    val choices = remember(model.vendor, purpose, fetched) {
        val base = if (model.vendor == ModelVendor.ARK) {
            dev.lily.app.settings.ArkCatalog.modelsFor(purpose).map { it.id }
        } else {
            model.vendor.modelsFor(purpose)
        }
        (base + fetched[model.vendor].orEmpty()).distinct()
    }

    FieldLabel("厂商") {
        OutlinedButton(onClick = { vendorMenu = true }, modifier = Modifier.fillMaxWidth()) {
            Text(model.vendor.displayName, modifier = Modifier.weight(1f))
            Icon(Icons.Filled.ArrowDropDown, contentDescription = stringResource(R.string.models_pick_vendor))
        }
    }
    if (vendorMenu) {
        VendorPickerSheet(
            current = model.vendor,
            onPick = onVendor,
            onDismiss = { vendorMenu = false },
        )
    }
    FieldLabel(stringResource(R.string.settings_base_url)) {
        LilyTextField(
            value = model.baseUrl,
            onValueChange = { if (custom) onChange(model.copy(baseUrl = it)) },
            readOnly = !custom,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            singleLine = true,
            trailingIcon = { CopyUrlButton(model.baseUrl, context) },
            modifier = Modifier.fillMaxWidth(),
        )
    }
    FieldLabel(stringResource(R.string.settings_model)) {
        Box {
            LilyTextField(
                value = model.model,
                onValueChange = { onChange(model.copy(model = it)) },
                singleLine = true,
                trailingIcon = {
                    IconButton(onClick = { modelMenu = true }, enabled = choices.isNotEmpty()) {
                        Icon(Icons.Filled.ArrowDropDown, contentDescription = stringResource(R.string.models_pick_model))
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            DropdownMenu(expanded = modelMenu, onDismissRequest = { modelMenu = false }) {
                choices.forEach { name ->
                    val known = dev.lily.app.settings.ArkCatalog.byId(name)
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(known?.displayName ?: name)
                                if (known != null) {
                                    Text(
                                        known.priceText,
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                            }
                        },
                        onClick = {
                            modelMenu = false
                            onChange(model.copy(model = name))
                        },
                    )
                }
            }
        }
    }
    // 目录按需刷新：只认方舟的接口，别家的地址发过去也拿不到东西。
    ModelDirectoryNotice(
        directory = directory,
        modelId = model.model,
        baseUrl = model.baseUrl,
        apiKey = model.apiKey,
        allowRefresh = purpose == ModelPurpose.CHAT && model.vendor == ModelVendor.ARK,
        refresh = refreshDirectory,
    )
    if (custom) {
        Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            FilterChip(
                selected = model.protocol == ApiProtocol.OPENAI,
                onClick = { onChange(model.copy(protocol = ApiProtocol.OPENAI)) },
                label = { Text(stringResource(R.string.models_protocol_openai)) },
            )
            FilterChip(
                selected = model.protocol == ApiProtocol.ANTHROPIC,
                onClick = { onChange(model.copy(protocol = ApiProtocol.ANTHROPIC)) },
                label = { Text(stringResource(R.string.models_protocol_anthropic)) },
            )
        }
        SettingsNote(stringResource(R.string.models_protocol_hint))
    }
    FieldLabel(
        if (model.vendor.keyOptional) {
            stringResource(R.string.settings_api_key) + "（可选）"
        } else {
            stringResource(R.string.settings_api_key)
        },
    ) {
        LilyTextField(
            value = model.apiKey,
            onValueChange = { onChange(model.copy(apiKey = it)) },
            singleLine = true,
            visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
            trailingIcon = {
                IconButton(onClick = { showKey = !showKey }) {
                    Icon(
                        if (showKey) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                        contentDescription = stringResource(if (showKey) R.string.settings_hide_key else R.string.settings_show_key),
                    )
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
    }
    if (model.vendor.keyOptional) SettingsNote(stringResource(R.string.models_key_optional))
    FieldLabel(stringResource(R.string.settings_temperature)) {
        LilyTextField(
            value = model.temperature,
            onValueChange = { onChange(model.copy(temperature = it)) },
            // 固定值 / 忽略温度的模型，输入框灰置，原因写在下面。
            enabled = temperatureEnabled,
            isError = temperatureEnabled && !model.temperatureValid,
            supportingText = if (temperatureEnabled && !model.temperatureValid) {
                ({ Text(stringResource(R.string.settings_invalid_number)) })
            } else {
                null
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        temperatureNote?.let { SettingsNote(it) }
    }
    // 两项请求能力都按能力表灰置：不支持的厂商 / 模型点不动，并写明原因。
    ModelRequestChips(
        config = capabilityConfig,
        purpose = purpose,
        request = modelRequest,
        onChange = onModelRequest,
    )
    if (!custom) {
        OutlinedButton(
            enabled = !fetching && (model.apiKey.isNotBlank() || model.vendor.keyOptional),
            onClick = {
                val vendor = model.vendor
                fetching = true
                scope.launch {
                    val names = ModelCatalog.list(
                        ModelConfig(
                            role = ModelRole.CHAT,
                            baseUrl = model.baseUrl,
                            model = model.model,
                            apiKey = model.apiKey,
                            protocol = model.protocol,
                        ),
                    )
                    fetched = fetched + (vendor to names)
                    failed = if (names.isEmpty()) failed + vendor else failed - vendor
                    fetching = false
                }
            },
        ) {
            if (fetching) {
                // §8：瞬时状态用动效，屏幕上不出现「正在拉取…」这样的一句话。
                SpinningArc(description = stringResource(R.string.models_fetching))
            } else {
                Text(stringResource(R.string.models_fetch_models))
            }
        }
    }
    if (model.vendor in failed) LilyErrorNotice(stringResource(R.string.models_fetch_failed))
    SettingsNote(stringResource(R.string.models_key_hint, model.vendor.keyHintText))
}

/**
 * 请求层两项：思考强度与图片精细度。
 *
 * 支持与否只看 [LlmCapabilities.report]：不支持就把胶囊灰置，并在下面写明原因。
 * 自定义接法与一体化接法共用这一份，不各写一套。
 */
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
            Text("刷新模型目录")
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
internal fun TtsSection(form: SettingsForm.TtsForm, onChange: (SettingsForm.TtsForm) -> Unit) {
    VoiceVendorChips(
        vendors = VoiceVendor.entries.filter { it.supportsTts },
        current = form.vendor,
        onPick = { onChange(form.copy(vendor = it)) },
    )
    val current = form.active
    VoiceSection(current) { onChange(form.withVendor(form.vendor, it)) }
    SettingsNote(form.vendor.keyHint)
    SettingsNote(stringResource(R.string.models_voice_hint))
    // 方舟的密钥调不了豆包语音——填错了这里就直接说，别等认证失败。
    if (current.apiKey.trim().startsWith("ark-", ignoreCase = true)) {
        SettingsNote(stringResource(R.string.models_unified_voice_key_ark_only))
    }
    VoiceTestButton(current)
}

/**
 * 「测试语音」：填完立刻知道对不对，不用等下次说话才发现认证失败。
 *
 * 走的是真实朗读链路，所以报出来的原因跟实际通话会遇到的完全一样。
 */
@Composable
internal fun VoiceTestButton(config: SettingsForm.VoiceForm, enabled: Boolean = true) {
    var testing by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    TextButton(
        modifier = Modifier.tapTarget(),
        enabled = !testing && enabled,
        onClick = {
            testing = true
            result = null
            scope.launch {
                val outcome = runCatching {
                    val bytes = dev.lily.app.voice.VoiceApi().speak(
                        config.toSettings(),
                        "测试",
                    )
                    context.getString(R.string.models_unified_voice_test_ok, bytes.size)
                }
                testing = false
                result = outcome.fold(
                    onSuccess = { it },
                    onFailure = { it.message ?: it.javaClass.simpleName },
                )
            }
        },
    ) {
        if (testing) {
            // §8：状态用动效，不用句子。读屏仍靠 contentDescription 说明。
            PulsingDots(description = stringResource(R.string.models_unified_voice_testing))
        } else {
            Text(stringResource(R.string.models_unified_voice_test))
        }
    }
    result?.let { VoiceTestResult(it) }
}

/**
 * 「体检」：把火山引擎的各项能力挨个试一遍。
 *
 * 火山按资源授权，同一把 Key 可能这个能用那个不能用；
 * 与其让用户一次次撞报错，不如一次列清楚。
 */
@Composable
internal fun VolcCapabilityCheck(
    voiceKey: String,
    checking: Boolean,
    onCheck: () -> Unit,
) {
    TextButton(
        modifier = Modifier.tapTarget(),
        enabled = !checking && voiceKey.isNotBlank(),
        onClick = onCheck,
    ) {
        if (checking) {
            PulsingDots(description = stringResource(R.string.models_unified_voice_testing))
        } else {
            Text(stringResource(R.string.models_unified_capability_check))
        }
    }
}

/** 测试结果：失败要看得见，别和成功一样都是灰字。 */
@Composable
private fun VoiceTestResult(text: String) {
    val failed = text.contains("失败") || text.contains("错误") || text.contains("异常")
    if (failed) LilyErrorNotice(text) else SettingsNote(text)
}

/** 体检结果卡：在触发它的按钮下面展开，不用滚到别处找。 */
@Composable
internal fun CapabilityResultCard(results: List<dev.lily.app.voice.VolcCapability.Result>) {
    CapabilityResultList(results)
}

/**
 * 「测试识别」：拿最近一次通话录下的用户语音去跑一遍识别。
 *
 * 用已有录音而不是现录，不用麦克风权限、不打扰用户；
 * 识别走的是跟「按住说话」完全一样的链路，报错原因也就完全一致。
 */
@Composable
internal fun AsrTestButton(asr: SettingsForm.AsrForm, enabled: Boolean = true) {
    var testing by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    TextButton(
        modifier = Modifier.tapTarget(),
        enabled = !testing && enabled,
        onClick = {
            testing = true
            result = null
            scope.launch {
                val outcome = runCatching {
                    val sample = latestUserRecording(context)
                        ?: error("没有可用的录音：先打一次语音通话，或在聊天页按住说一次话。")
                    val text = dev.lily.app.voice.VoiceApi().transcribe(
                        asr.toSettings(),
                        sample,
                    )
                    if (text.isBlank()) "识别失败：没有识别出内容。" else "识别成功：$text"
                }
                testing = false
                result = outcome.fold(
                    onSuccess = { it },
                    onFailure = { it.message ?: it.javaClass.simpleName },
                )
                // 真机日志常常读不到，把结果落盘，方便排查。
                runCatching {
                    context.filesDir.resolve("asr-test.txt").writeText(
                        "${result.orEmpty()}\n",
                    )
                }
            }
        },
    ) {
        if (testing) {
            PulsingDots(description = stringResource(R.string.models_unified_voice_testing))
        } else {
            Text(stringResource(R.string.models_unified_asr_test))
        }
    }
    result?.let { VoiceTestResult(it) }
}

/** 最近一次通话录下的用户语音（u-*.wav）；没有就返回 null。 */
private fun latestUserRecording(context: android.content.Context): java.io.File? {
    val calls = context.filesDir.resolve("calls")
    val newest = calls.listFiles()?.filter { it.isDirectory }?.maxByOrNull { it.name } ?: return null
    return newest.listFiles()
        ?.filter { it.isFile && it.name.startsWith("u-") && it.name.endsWith(".wav") }
        ?.maxByOrNull { it.name }
}

/** 单行 URL 显示不下时，提供一个复制完整地址的入口。 */
@Composable
private fun CopyUrlButton(url: String, context: android.content.Context) {
    IconButton(onClick = {
        context.getSystemService(ClipboardManager::class.java)
            ?.setPrimaryClip(ClipData.newPlainText("地址", url))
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
