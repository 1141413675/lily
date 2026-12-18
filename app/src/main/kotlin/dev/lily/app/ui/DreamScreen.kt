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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import dev.lily.app.dream.DreamRun
import dev.lily.app.dream.DreamTypes
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class DreamState(
    val config: DreamConfig = DreamConfig(),
    val days: List<DreamDay> = emptyList(),
    val loading: Boolean = true,
    val failed: Boolean = false,
    /** 上一次做完的结果：跳过/失败的原因、以及拦下几条重复。 */
    val lastRun: DreamRun? = null,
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
            val lastRun = conversation.dreamStore.lastRun()
            runCatching { conversation.dreamStore.days() }
                .onSuccess { days ->
                    _state.update { it.copy(config = config, days = days, loading = false, lastRun = lastRun) }
                }
                .onFailure {
                    _state.update { it.copy(config = config, loading = false, failed = true, lastRun = lastRun) }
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

/** 夜里：不是任务队列，是「回音昨晚想了什么」的清晨一页。 */
@Composable
internal fun DreamScreen(conversation: AppGraph.Conversation, onBack: () -> Unit) {
    val vm = viewModel(key = "dream-${conversation.id}") { DreamViewModel(conversation) }
    val state by vm.state.collectAsStateWithLifecycle()
    val palette = LocalLilyPalette.current

    // 页面永远以最近一次整理为准：只给还没决定去留的那几条。
    val latest = remember(state.days) { state.days.firstOrNull() }
    val pending = remember(latest) { latest?.items?.filter(::isPending).orEmpty() }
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
        LilySubpage(title = stringResource(R.string.dream_night_title), onBack = onBack) {
            when {
                state.loading -> DreamSkeleton()
                state.failed -> LilyErrorState(
                    text = stringResource(R.string.dream_night_failed),
                    modifier = Modifier.fillMaxWidth().padding(start = Space.page, end = Space.page, top = Space.lg),
                    onRetry = vm::load,
                )
                latest == null -> LilyEmptyState(
                    text = when {
                        !state.config.enabled -> stringResource(R.string.dream_night_disabled)
                        state.config.lastDreamDate.isBlank() ->
                            stringResource(R.string.dream_night_empty_not_yet, state.config.time)
                        else -> stringResource(R.string.dream_night_empty_none)
                    },
                    modifier = Modifier.fillMaxWidth().padding(start = Space.page, end = Space.page, top = Space.xxl),
                )
                latest.status == DreamTypes.FAILED -> LilyEmptyState(
                    text = stringResource(
                        R.string.dream_night_failed_reason,
                        latest.error.orEmpty().ifBlank { stringResource(R.string.dream_night_failed_fallback) },
                    ),
                    modifier = Modifier.fillMaxWidth().padding(start = Space.page, end = Space.page, top = Space.xxl),
                )
                pending.isEmpty() -> {
                    // 全被拦下也算「想过了」，只是没有新的。别只显示「没有」——
                    // 昨晚想到一堆、全撞了已有的记录，和昨晚什么都没想，不是一回事。
                    val blocked = state.lastRun?.blocked ?: 0
                    LilyEmptyState(
                        text = stringResource(R.string.dream_night_empty_none),
                        detail = if (blocked > 0) {
                            stringResource(R.string.dream_night_blocked, blocked)
                        } else {
                            null
                        },
                        modifier = Modifier.fillMaxWidth().padding(start = Space.page, end = Space.page, top = Space.xxl),
                    )
                }
                else -> {
                    Column(
                        Modifier.fillMaxWidth().padding(start = Space.page, end = Space.page, top = Space.xl),
                    ) {
                        Text(
                            stringResource(R.string.dream_night_thought, pending.size),
                            color = palette.ink,
                            fontSize = TypeScale.headline.size,
                            lineHeight = TypeScale.headline.line,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            stringResource(R.string.dream_night_thought_note),
                            color = palette.ink3,
                            fontSize = TypeScale.caption.size,
                            lineHeight = TypeScale.caption.line,
                            modifier = Modifier.padding(top = Space.xs),
                        )
                        // 关于他本人的那几条，这里不重复存——说出来，别让人以为漏了。
                        val blocked = state.lastRun?.blocked ?: 0
                        if (blocked > 0) {
                            Text(
                                stringResource(R.string.dream_night_blocked, blocked),
                                color = palette.ink3,
                                fontSize = TypeScale.caption.size,
                                lineHeight = TypeScale.caption.line,
                                modifier = Modifier.padding(top = Space.xs),
                            )
                        }
                    }
                    LilySection {
                        Column(verticalArrangement = Arrangement.spacedBy(Space.lg)) {
                            pending.forEach { item ->
                                AnimatedVisibility(
                                    visible = removing != item.id,
                                    exit = fadeOut(exitTween()) + shrinkVertically(exitSizeTween()),
                                ) {
                                    DreamPendingCard(
                                        item = item,
                                        onConfirm = { vm.confirm(latest, item) },
                                        onDismiss = { removing = item.id },
                                    )
                                }
                            }
                        }
                    }
                }
            }
            NightSettings(state.config, vm = vm)
            if (undo != null) Spacer(Modifier.height(72.dp))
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
    LilySection {
        Column(verticalArrangement = Arrangement.spacedBy(Space.lg)) {
            repeat(3) {
                LilyCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth().padding(Space.xl), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                        Box(Modifier.fillMaxWidth(0.78f).height(12.dp).clip(RoundedCornerShape(Radius.bubbleTail)).background(palette.line))
                        Box(Modifier.fillMaxWidth(0.5f).height(12.dp).clip(RoundedCornerShape(Radius.bubbleTail)).background(palette.line))
                    }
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
    var time by remember(config.time) { mutableStateOf(config.time) }
    val valid = Regex("""^([01]?\d|2[0-3]):[0-5]\d$""").matches(time.trim())
    LilySection(stringResource(R.string.dream_night_settings)) {
        LilyList {
            LilyRow(
                title = stringResource(R.string.dream_enabled),
                showChevron = false,
                trailing = { LilySwitch(checked = config.enabled) { vm.setEnabled(it) } },
            )
            LilyRow(
                title = stringResource(R.string.dream_auto),
                subtitle = stringResource(R.string.dream_auto_desc),
                showChevron = false,
                trailing = { LilySwitch(checked = config.autoLowRisk) { vm.setAuto(it) } },
            )
        }
        LilyCard(Modifier.fillMaxWidth().padding(top = Space.lg)) {
            Column(Modifier.fillMaxWidth().padding(Space.xl)) {
                LilyTextField(
                    value = time,
                    onValueChange = { time = it },
                    label = { Text(stringResource(R.string.dream_time)) },
                    singleLine = true,
                    isError = !valid,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    LilyTextButton(
                        text = stringResource(R.string.dream_time_save),
                        enabled = valid && time.trim() != config.time,
                        onClick = { vm.setTime(time.trim()) },
                    )
                }
            }
        }
    }
    Spacer(Modifier.height(Space.group))
}

/** 整理出来但还没落地的提案；划掉（selected=false）的不再出现。 */
private fun isPending(item: DreamItem): Boolean = item.selected && !item.applied

/** 一张待确认提案：句子 + 「丢掉 / 留下」，留下才写进记忆。 */
@Composable
private fun DreamPendingCard(item: DreamItem, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val palette = LocalLilyPalette.current
    LilyCard(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(Space.xl)) {
            Text(
                item.title.trim().ifBlank { item.observations.firstOrNull()?.content?.trim().orEmpty() },
                color = palette.ink,
                fontSize = TypeScale.body.size,
                lineHeight = TypeScale.body.line,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
            // 待确认时要看得到「确认后到底写什么」，不能只给一个标题。
            val details = item.observations.map { it.content.trim() }.filter { it.isNotBlank() }
                .joinToString("\n")
            if (details.isNotBlank()) {
                Text(
                    details,
                    color = palette.ink3,
                    fontSize = TypeScale.caption.size,
                    lineHeight = TypeScale.caption.line,
                    maxLines = 6,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = Space.sm),
                )
            } else if (item.reason.isNotBlank()) {
                Text(
                    item.reason,
                    color = palette.ink3,
                    fontSize = TypeScale.caption.size,
                    lineHeight = TypeScale.caption.line,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = Space.sm),
                )
            }
            item.error?.takeIf { it.isNotBlank() }?.let { error ->
                Text(
                    stringResource(R.string.dream_item_failed, error),
                    color = palette.danger,
                    fontSize = TypeScale.caption.size,
                    lineHeight = TypeScale.caption.line,
                    modifier = Modifier.padding(top = Space.sm),
                )
            }
            Row(
                Modifier.fillMaxWidth().padding(top = Space.sm),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.sm),
            ) {
                LilyIconButton(
                    icon = Icons.Outlined.DeleteOutline,
                    contentDescription = stringResource(R.string.dream_night_dismiss),
                    onClick = onDismiss,
                    tone = IconButtonTone.GHOST,
                )
                LilyIconButton(
                    icon = Icons.Outlined.Check,
                    contentDescription = stringResource(R.string.dream_night_confirm),
                    onClick = onConfirm,
                    tone = IconButtonTone.PRIMARY,
                )
            }
        }
    }
}
