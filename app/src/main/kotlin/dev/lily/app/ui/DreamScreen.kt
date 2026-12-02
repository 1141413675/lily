package dev.lily.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.lily.app.AppGraph
import dev.lily.app.R
import dev.lily.app.dream.DreamConfig
import dev.lily.app.dream.DreamDay
import dev.lily.app.dream.DreamItem
import dev.lily.app.dream.DreamTypes
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate

data class DreamState(
    val config: DreamConfig = DreamConfig(),
    val days: List<DreamDay> = emptyList(),
    val loading: Boolean = true,
    val failed: Boolean = false,
)

private class DreamViewModel(private val conversation: AppGraph.Conversation) : ViewModel() {
    private val _state = MutableStateFlow(DreamState())
    val state: StateFlow<DreamState> = _state.asStateFlow()

    init {
        viewModelScope.launch { conversation.dream.revision.collect { load() } }
        load()
    }

    fun load() {
        viewModelScope.launch {
            _state.update { it.copy(loading = it.days.isEmpty(), failed = false) }
            val config = conversation.dreamStore.config()
            runCatching { conversation.dreamStore.days() }
                .onSuccess { days ->
                    _state.update { it.copy(config = config, days = days, loading = false) }
                }
                .onFailure {
                    _state.update { it.copy(config = config, loading = false, failed = true) }
                }
        }
    }

    fun setEnabled(enabled: Boolean) = save(conversation.dreamStore.config().copy(enabled = enabled))

    fun setAuto(auto: Boolean) = save(conversation.dreamStore.config().copy(autoLowRisk = auto))

    fun setTime(time: String) = save(conversation.dreamStore.config().copy(time = time))

    fun reject(day: DreamDay, item: DreamItem) = conversation.dream.rejectItem(day.date, item.id)

    fun restore(day: DreamDay, item: DreamItem) = conversation.dream.restoreItem(day.date, item.id)

    /** 待确认的提案：点头才写进记忆，之后仍能从卡片上撤回。 */
    fun confirm(day: DreamDay, item: DreamItem) =
        conversation.dream.apply(day.date, setOf(item.id), auto = false)

    /** 不想留的提案：直接划掉，不写进任何地方。 */
    fun dismiss(day: DreamDay, item: DreamItem) = conversation.dream.dismissItem(day.date, item.id)

    private fun save(config: DreamConfig) {
        conversation.dreamStore.saveConfig(config)
        conversation.dream.schedule()
        _state.update { it.copy(config = config) }
    }
}

/** 夜里：不是任务队列，是「她昨晚想了什么」的清晨一页。 */
@Composable
internal fun DreamScreen(conversation: AppGraph.Conversation, onBack: () -> Unit) {
    val vm = viewModel(key = "dream-${conversation.id}") { DreamViewModel(conversation) }
    val state by vm.state.collectAsStateWithLifecycle()
    val settings by conversation.effectiveSettings.collectAsStateWithLifecycle()
    BackHandler(onBack = onBack)

    // 页面永远以最近一次整理为准：待确认的也要看见，不能只显示已落地的。
    val latest = remember(state.days) { state.days.firstOrNull() }
    val pending = remember(latest) { latest?.items?.filter(::isPending).orEmpty() }
    val results = remember(latest) { latest?.items?.filter(::isResult).orEmpty() }
    var removing by remember { mutableStateOf<String?>(null) }
    var undo by remember { mutableStateOf<Pair<DreamDay, DreamItem>?>(null) }

    // 「这条不对」：卡片先收起 140ms，再把这一条从记忆里拿掉。
    val settle = motionMillis(Motion.fast)
    LaunchedEffect(removing) {
        val id = removing ?: return@LaunchedEffect
        val day = latest ?: return@LaunchedEffect
        val item = day.items.firstOrNull { it.id == id } ?: return@LaunchedEffect
        delay(settle)
        vm.reject(day, item)
        undo = day to item
        removing = null
    }
    LaunchedEffect(undo) {
        if (undo == null) return@LaunchedEffect
        delay(5_000)
        undo = null
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            DreamTopBar(onBack)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                        .padding(horizontal = Space.page)
                        .padding(bottom = if (undo != null) 64.dp else 0.dp),
                    verticalArrangement = Arrangement.spacedBy(Space.sm),
                ) {
                    when {
                        state.loading -> DreamSkeleton()
                        state.failed -> LilyErrorState(
                            text = stringResource(R.string.dream_night_failed),
                            modifier = Modifier.fillMaxWidth().padding(top = Space.md),
                            onRetry = vm::load,
                            card = true,
                        )
                        latest == null -> LilyEmptyState(
                            text = when {
                                !state.config.enabled -> stringResource(R.string.dream_night_disabled)
                                state.config.lastDreamDate.isBlank() ->
                                    stringResource(R.string.dream_night_empty_not_yet, state.config.time)
                                else -> stringResource(R.string.dream_night_empty_none)
                            },
                            modifier = Modifier.fillMaxWidth().padding(top = Space.md),
                            icon = Icons.Filled.DarkMode,
                            card = true,
                        )
                        latest.status == DreamTypes.FAILED -> LilyEmptyState(
                            text = stringResource(
                                R.string.dream_night_failed_reason,
                                latest.error.orEmpty().ifBlank { stringResource(R.string.dream_night_failed_fallback) },
                            ),
                            modifier = Modifier.fillMaxWidth().padding(top = Space.md),
                            icon = Icons.Filled.DarkMode,
                            card = true,
                        )
                        pending.isEmpty() && results.isEmpty() -> LilyEmptyState(
                            text = stringResource(R.string.dream_night_empty_none),
                            modifier = Modifier.fillMaxWidth().padding(top = Space.md),
                            icon = Icons.Filled.DarkMode,
                            card = true,
                        )
                        else -> {
                            val palette = LocalLilyPalette.current
                            Text(
                                stringResource(R.string.dream_night_date, nightDate(latest.date)),
                                style = CaptionTextStyle,
                                fontWeight = FontWeight.SemiBold,
                                // §3：日期是次要文字，用 ink2。
                                color = palette.ink2,
                                modifier = Modifier.padding(top = Space.md),
                            )
                            if (pending.isNotEmpty()) {
                                Text(
                                    stringResource(R.string.dream_pending, pending.size),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = palette.ink,
                                )
                                pending.forEach { item ->
                                    DreamPendingCard(
                                        item = item,
                                        onConfirm = { vm.confirm(latest, item) },
                                        onDismiss = { vm.dismiss(latest, item) },
                                    )
                                }
                                Text(
                                    stringResource(R.string.dream_night_pending_note),
                                    style = CaptionTextStyle,
                                    color = palette.ink2,
                                    modifier = Modifier.padding(top = Space.md),
                                )
                            }
                            if (results.isNotEmpty()) {
                                Text(
                                    stringResource(R.string.dream_night_intro, settings.persona.nameOr(stringResource(R.string.app_name)), results.size),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = palette.ink,
                                    modifier = Modifier.padding(top = if (pending.isEmpty()) Space.xs else Space.md),
                                )
                                results.forEach { item ->
                                    AnimatedVisibility(
                                        visible = removing != item.id,
                                        exit = fadeOut(exitTween()) + shrinkVertically(exitSizeTween()),
                                    ) {
                                        DreamResultCard(item) { removing = item.id }
                                    }
                                }
                                Text(
                                    stringResource(R.string.dream_night_note),
                                    style = CaptionTextStyle,
                                    color = palette.ink2,
                                    modifier = Modifier.padding(top = Space.md),
                                )
                            }
                        }
                    }
                    NightSettings(state.config, vm = vm)
                }
            }
        }
        AnimatedVisibility(
            visible = undo != null,
            modifier = Modifier.align(Alignment.BottomCenter).padding(horizontal = Space.page, vertical = Space.xl),
            enter = fadeIn(enterTween()),
            exit = fadeOut(exitTween()),
        ) {
            UndoBar(onUndo = {
                undo?.let { (day, item) -> vm.restore(day, item) }
                undo = null
            })
        }
    }
}

@Composable
private fun DreamTopBar(onBack: () -> Unit) {
    val palette = LocalLilyPalette.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = SizeTokens.rowSingle).padding(start = Space.xs, end = Space.page),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack, modifier = Modifier.size(SizeTokens.touchTarget)) {
            Icon(
                Icons.AutoMirrored.Outlined.ArrowBack,
                contentDescription = stringResource(R.string.back),
                tint = palette.ink2,
                modifier = Modifier.size(IconSize.lg),
            )
        }
        Text(
            stringResource(R.string.dream_night_title),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(start = Space.sm),
        )
    }
}

/** 一张整理结果：只有句子、来源和右下角的「这条不对」。 */
@Composable
private fun DreamResultCard(item: DreamItem, onWrong: () -> Unit) {
    val palette = LocalLilyPalette.current
    Surface(
        shape = RoundedCornerShape(Radius.lg),
        color = palette.surface,
        modifier = Modifier.fillMaxWidth().padding(top = Space.sm),
    ) {
        Column(Modifier.fillMaxWidth().padding(Space.xl)) {
            Text(
                item.title.trim().ifBlank { item.observations.firstOrNull()?.content?.trim().orEmpty() },
                style = MaterialTheme.typography.bodyMedium,
                color = palette.ink,
                maxLines = 6,
                overflow = TextOverflow.Ellipsis,
            )
            Row(Modifier.fillMaxWidth().padding(top = Space.xs), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.dream_night_source),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = TypeScale.micro.size,
                        lineHeight = TypeScale.micro.line,
                    ),
                    color = palette.ink2,
                    modifier = Modifier.weight(1f),
                )
                // 只有能整条撤回的（记忆/合并）才给「这条不对」；规则、删除要另走别的办法。
                val wrongable = item.undo != null
                Box(
                    if (wrongable) Modifier.tapTarget().clickable(onClick = onWrong) else Modifier,
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    Text(
                        if (wrongable) stringResource(R.string.dream_night_wrong) else dreamTypeLabel(item.type),
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.ink2,
                    )
                }
            }
        }
    }
}

@Composable
private fun UndoBar(onUndo: () -> Unit) {
    val palette = LocalLilyPalette.current
    Surface(shape = RoundedCornerShape(Radius.md), color = palette.ink) {
        Row(
            Modifier.fillMaxWidth().padding(start = Space.xl, end = Space.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.dream_night_removed),
                style = MaterialTheme.typography.bodySmall,
                color = palette.bg,
                modifier = Modifier.weight(1f),
            )
            Box(Modifier.tapTarget().clickable(onClick = onUndo), contentAlignment = Alignment.Center) {
                Text(
                    stringResource(R.string.dream_night_undo),
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.bg,
                    modifier = Modifier.padding(horizontal = Space.lg),
                )
            }
        }
    }
}

/** 加载态：3 张结果卡骨架。 */
@Composable
private fun DreamSkeleton() {
    val palette = LocalLilyPalette.current
    Column(Modifier.fillMaxWidth()) {
        repeat(3) {
            Surface(
                shape = RoundedCornerShape(Radius.lg),
                color = palette.surface,
                modifier = Modifier.fillMaxWidth().padding(top = Space.sm),
            ) {
                Column(Modifier.fillMaxWidth().padding(Space.xl), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                    Box(Modifier.fillMaxWidth(0.78f).height(12.dp).clip(RoundedCornerShape(Radius.bubbleTail)).background(palette.line))
                    Box(Modifier.fillMaxWidth(0.5f).height(12.dp).clip(RoundedCornerShape(Radius.bubbleTail)).background(palette.line))
                }
            }
        }
    }
}

/**
 * 夜间整理的开关、时间与自动处理收在同一组。
 */
@Composable
private fun NightSettings(config: DreamConfig, vm: DreamViewModel) {
    val palette = LocalLilyPalette.current
    var time by remember(config.time) { mutableStateOf(config.time) }
    val valid = Regex("""^([01]?\d|2[0-3]):[0-5]\d$""").matches(time.trim())
    Column(Modifier.fillMaxWidth().padding(top = Space.block, bottom = Space.block)) {
        Text(
            stringResource(R.string.dream_night_settings),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = palette.ink2,
            modifier = Modifier.padding(start = Space.sm, bottom = Space.sm),
        )
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(Radius.lg),
            color = palette.surface,
        ) {
            Column(Modifier.padding(horizontal = Space.lg, vertical = Space.xs)) {
                SettingsRow(
                    title = stringResource(R.string.dream_enabled),
                    trailing = { LilySwitch(checked = config.enabled) { vm.setEnabled(it) } },
                )
                HorizontalDivider(color = palette.line)
                LilyTextField(
                    value = time,
                    onValueChange = { time = it },
                    label = { Text(stringResource(R.string.dream_time)) },
                    singleLine = true,
                    isError = !valid,
                    textStyle = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.fillMaxWidth().padding(top = Space.sm),
                )
                TextButton(
                    onClick = { vm.setTime(time.trim()) },
                    enabled = valid && time.trim() != config.time,
                    modifier = Modifier.align(Alignment.End).tapTarget(),
                ) {
                    Text(stringResource(R.string.dream_time_save))
                }
                HorizontalDivider(color = palette.line)
                SettingsRow(
                    title = stringResource(R.string.dream_auto),
                    description = stringResource(R.string.dream_auto_desc),
                    trailing = { LilySwitch(checked = config.autoLowRisk) { vm.setAuto(it) } },
                )
            }
        }
    }
}

/** 已经落地的条目：仍然是「她昨晚想了什么」，只是已经写进记忆了。 */
private fun isResult(item: DreamItem): Boolean = item.applied

/** 整理出来但还没落地的提案；划掉（selected=false）的不再出现。 */
private fun isPending(item: DreamItem): Boolean = item.selected && !item.applied

/** 一张待确认提案：类型 + 内容 + 「不用记 / 确认」，确认了才写进记忆。 */
@Composable
private fun DreamPendingCard(item: DreamItem, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val palette = LocalLilyPalette.current
    Surface(
        shape = RoundedCornerShape(Radius.lg),
        color = palette.surface,
        modifier = Modifier.fillMaxWidth().padding(top = Space.sm),
    ) {
        Column(Modifier.fillMaxWidth().padding(Space.xl)) {
            Text(
                dreamTypeLabel(item.type),
                style = CaptionTextStyle,
                color = palette.ink2,
            )
            Text(
                item.title.trim().ifBlank { item.observations.firstOrNull()?.content?.trim().orEmpty() },
                style = MaterialTheme.typography.bodyMedium,
                color = palette.ink,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = Space.xs),
            )
            // 待确认时要看得到「确认后到底写什么」，不能只给一个标题。
            val details = item.observations.map { it.content.trim() }.filter { it.isNotBlank() }
                .joinToString("\n")
            if (details.isNotBlank()) {
                Text(
                    details,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.ink2,
                    maxLines = 6,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = Space.xs),
                )
            } else if (item.reason.isNotBlank()) {
                Text(
                    item.reason,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.ink2,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = Space.xs),
                )
            }
            item.error?.takeIf { it.isNotBlank() }?.let { error ->
                Text(
                    stringResource(R.string.dream_item_failed, error),
                    style = CaptionTextStyle,
                    color = palette.danger,
                    modifier = Modifier.padding(top = Space.xs),
                )
            }
            Row(
                Modifier.fillMaxWidth().padding(top = Space.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.sm),
            ) {
                Box(Modifier.weight(1f))
                Box(Modifier.tapTarget().clickable(onClick = onDismiss), contentAlignment = Alignment.CenterEnd) {
                    Text(
                        stringResource(R.string.dream_night_dismiss),
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.ink2,
                        modifier = Modifier.padding(horizontal = Space.lg),
                    )
                }
                Box(Modifier.tapTarget().clickable(onClick = onConfirm), contentAlignment = Alignment.CenterEnd) {
                    Text(
                        stringResource(R.string.dream_night_confirm),
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.accent,
                        modifier = Modifier.padding(horizontal = Space.lg),
                    )
                }
            }
        }
    }
}

@Composable
private fun dreamTypeLabel(type: String): String = when (type) {
    DreamTypes.REMEMBER -> stringResource(R.string.dream_type_remember)
    DreamTypes.MERGE -> stringResource(R.string.dream_type_merge)
    DreamTypes.FORGET -> stringResource(R.string.dream_type_forget)
    DreamTypes.CONTRADICTION -> stringResource(R.string.dream_type_contradiction)
    DreamTypes.RULE -> stringResource(R.string.dream_type_rule)
    else -> ""
}

/** `2026-11-23` → `11月23日`。 */
private fun nightDate(raw: String): String = runCatching {
    val date = LocalDate.parse(raw)
    "${date.monthValue}月${date.dayOfMonth}日"
}.getOrDefault(raw)
