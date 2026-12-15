package dev.lily.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.lily.api.MemoryStore
import dev.lily.api.Note
import dev.lily.app.AppGraph
import dev.lily.app.R
import dev.lily.app.dream.DreamDay
import dev.lily.app.dream.DreamTypes
import dev.lily.app.feed.FeedMemory
import dev.lily.app.relationship.Milestone
import dev.lily.app.relationship.Milestones
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class MemoryState(
    val query: String = "",
    /** 全部记忆，时间线按 updatedAtMillis 倒序排列。 */
    val notes: List<Note> = emptyList(),
    /** 已落地的做梦结果，接在同一条时间线里。 */
    val dreams: List<DreamDay> = emptyList(),
    val loading: Boolean = true,
    val failed: Boolean = false,
    /** 打开的那一条。 */
    val open: Note? = null,
    /** 正在 140ms 收起的条目，用来让「忘掉」不是硬删除。 */
    val removing: String? = null,
)

/** 时间线的一行：一条记忆，或一次做梦整理出的结果。 */
private sealed class TimelineEntry {
    abstract val key: String
    abstract val at: Long

    data class Memory(val note: Note, val inferred: Boolean) : TimelineEntry() {
        override val key get() = "m-${note.permalink}"
        override val at get() = note.updatedAtMillis
    }

    data class Dream(val day: DreamDay, val text: String) : TimelineEntry() {
        override val key get() = "d-${day.date}"
        override val at get() = day.appliedAt ?: day.createdAt
    }

    /** 里程碑不是一条记忆，但日期站得住，和记忆一起排在时间线上。 */
    data class MilestoneEntry(val milestone: Milestone) : TimelineEntry() {
        override val key get() = "ml-${milestone.key}"
        override val at get() = milestone.date.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }
}

class MemoryViewModel(
    private val memory: MemoryStore,
    private val dreamDays: () -> List<DreamDay>,
) : ViewModel() {
    private val _state = MutableStateFlow(MemoryState())
    val state: StateFlow<MemoryState> = _state.asStateFlow()

    fun setQuery(text: String) = _state.update { it.copy(query = text) }

    fun refresh() {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, failed = false) }
            val dreams = runCatching { dreamDays() }
                .getOrDefault(emptyList())
                .sortedByDescending { it.appliedAt ?: it.createdAt }
            runCatching { memory.list().sortedByDescending { it.updatedAtMillis } }
                .onSuccess { notes ->
                    _state.update { it.copy(notes = notes, dreams = dreams, loading = false) }
                }
                .onFailure {
                    _state.update { it.copy(dreams = dreams, loading = false, failed = true) }
                }
        }
    }

    fun open(permalink: String) {
        viewModelScope.launch {
            val note = runCatching { memory.read(permalink) }.getOrNull()
            if (note != null) _state.update { it.copy(open = note) }
        }
    }

    fun close() = _state.update { it.copy(open = null) }

    /** 先让条目收起 140ms，再真正删掉。 */
    fun forget(note: Note) {
        viewModelScope.launch {
            _state.update { it.copy(open = null, removing = note.permalink) }
            delay(Motion.fast.toLong())
            runCatching { memory.delete(note.permalink) }
            _state.update {
                it.copy(
                    notes = it.notes.filterNot { item -> item.permalink == note.permalink },
                    removing = null,
                )
            }
        }
    }
}

@Composable
internal fun MemoryScreen(
    conversation: AppGraph.Conversation,
    focusPermalink: String? = null,
    onFocusConsumed: () -> Unit = {},
    onDetailChange: (Boolean) -> Unit = {},
    onBack: (() -> Unit)? = null,
) {
    val vm = viewModel(key = "memory-${conversation.id}") {
        MemoryViewModel(conversation.memory) { conversation.dreamStore.days() }
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val settings by conversation.effectiveSettings.collectAsStateWithLifecycle()
    val relationship by conversation.relationship.state.collectAsStateWithLifecycle()
    val embedding = settings.memoryEmbedding
    val memorySearch = conversation.memorySearch
    val progress by memorySearch.progress.collectAsStateWithLifecycle()
    var searchHits by remember(conversation.id, state.query, embedding) { mutableStateOf(emptySet<String>()) }
    val personaName = settings.persona.nameOr(stringResource(R.string.app_name))
    val pronoun = personaName
    LaunchedEffect(Unit) { vm.refresh() }
    LaunchedEffect(embedding) { memorySearch.prepare() }
    LaunchedEffect(state.query, embedding, progress.indexed) {
        val query = state.query.trim()
        if (embedding.active && query.length >= 2) {
            delay(350)
            searchHits = try {
                memorySearch.search(query, limit = 30).mapTo(mutableSetOf()) { it.permalink }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptySet()
            }
        }
    }
    LaunchedEffect(focusPermalink) {
        if (focusPermalink != null) {
            vm.open(focusPermalink)
            onFocusConsumed()
        }
    }
    val note = state.open
    BackHandler(enabled = onBack != null || note != null) {
        if (note != null) vm.close() else onBack?.invoke()
    }
    // 详情是浮层：告诉外层收起底栏；离开时复位。
    LaunchedEffect(note != null) { onDetailChange(note != null) }
    DisposableEffect(Unit) { onDispose { onDetailChange(false) } }
    // 「正在构建」是过程，交给动效说；其余是事实，仍然写字。
    val indexing = embedding.active && progress.running && progress.indexed == 0
    val indexStatus = if (embedding.active) {
        when {
            indexing -> null
            progress.unavailable -> "语义检索暂时不可用，仍可用关键词查找"
            progress.total == 0 -> "有新记忆后会建立语义索引"
            else -> "语义索引 · ${progress.indexed}/${progress.total} 段"
        }
    } else null
    MemoryTimeline(
        state = state,
        vm = vm,
        pronoun = pronoun,
        onBack = onBack,
        searchHits = searchHits,
        indexStatus = indexStatus,
        indexing = indexing,
        since = relationship.since,
    )
    if (note != null) {
        NoteDetailSheet(
            note = note,
            inferred = isInferred(note),
            pronoun = pronoun,
            onDismiss = vm::close,
            onForget = { vm.forget(note) },
        )
    }
}

/** 顶部只有「记得 N 件事」与搜索；下面按月份分段，右侧小灰标区分来源。 */
@Composable
private fun MemoryTimeline(
    state: MemoryState,
    vm: MemoryViewModel,
    pronoun: String,
    onBack: (() -> Unit)?,
    searchHits: Set<String>,
    indexStatus: String?,
    indexing: Boolean,
    since: String,
) {
    if (onBack != null) BackHandler(onBack = onBack)
    val palette = LocalLilyPalette.current
    // 搜索时不掺里程碑：找某句话的人不该被节日卡挡住。
    val milestones = remember(since, state.query) {
        if (state.query.isBlank()) {
            Milestones.reachedFrom(since, LocalDate.now())
        } else {
            emptyList()
        }
    }
    val entries = remember(state.notes, state.dreams, state.query, searchHits, milestones) {
        val q = state.query.trim()
        val notes = state.notes
            .filter {
                q.isEmpty() || it.permalink in searchHits ||
                    it.title.contains(q, ignoreCase = true) || it.body.contains(q, ignoreCase = true)
            }
            .map { TimelineEntry.Memory(it, isInferred(it)) }
        // 时间线只列真的留下内容的夜晚；空跑和失败只在做梦页里说明。
        val dreams = state.dreams
            .filter { day -> day.items.any { it.applied || it.selected } }
            .map { TimelineEntry.Dream(it, dreamLine(it)) }
        val marks = milestones.map { TimelineEntry.MilestoneEntry(it) }
        (notes + dreams + marks).sortedByDescending { it.at }
    }
    val groups = remember(entries) { entries.groupBy { monthLabel(it.at) } }

    Column(Modifier.fillMaxSize()) {
        if (onBack != null) {
            LilyTopBar(title = stringResource(R.string.memory_title_short), onBack = onBack)
        }
        Column(Modifier.fillMaxWidth().padding(start = Space.page, end = Space.page, top = Space.page)) {
            Text(
                stringResource(R.string.memory_count, state.notes.size),
                color = palette.ink,
                fontSize = TypeScale.headline.size,
                lineHeight = TypeScale.headline.line,
                fontWeight = FontWeight.SemiBold,
            )
            MemorySearch(
                query = state.query,
                onQueryChange = vm::setQuery,
                modifier = Modifier.padding(top = Space.lg),
            )
            if (indexStatus != null) {
                Text(
                    indexStatus,
                    color = palette.ink3,
                    fontSize = TypeScale.caption.size,
                    lineHeight = TypeScale.caption.line,
                    modifier = Modifier.padding(top = Space.sm),
                )
            }
            // 索引刚起步时：过程交给转圈，文字只留「在弄什么」这个主语。
            if (indexing) {
                Row(
                    Modifier.fillMaxWidth().padding(top = Space.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SpinningArc(
                        color = palette.ink2,
                        size = SizeTokens.inlineSpinner,
                        strokeWidth = SizeTokens.hairline,
                        description = "正在构建语义索引",
                    )
                    Text(
                        "语义索引",
                        color = palette.ink2,
                        fontSize = TypeScale.caption.size,
                        lineHeight = TypeScale.caption.line,
                        modifier = Modifier.padding(start = Space.sm),
                    )
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                state.loading -> MemorySkeleton()
                state.failed -> LilyErrorState(
                    text = stringResource(R.string.memory_load_failed),
                    modifier = Modifier.fillMaxSize(),
                    onRetry = vm::refresh,
                )
                entries.isEmpty() -> LilyEmptyState(
                    text = if (state.query.isBlank()) {
                        stringResource(R.string.memory_empty_timeline, pronoun)
                    } else {
                        stringResource(R.string.memory_no_hits)
                    },
                    modifier = Modifier.fillMaxSize(),
                    icon = Icons.AutoMirrored.Outlined.MenuBook,
                )
                else -> TimelineList(state, groups, vm, pronoun)
            }
        }
    }
}

@Composable
private fun MemorySearch(query: String, onQueryChange: (String) -> Unit, modifier: Modifier = Modifier) {
    val palette = LocalLilyPalette.current
    val focus = LocalFocusManager.current
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = SizeTokens.touchTarget)
            .clip(RoundedCornerShape(Radius.md))
            .background(palette.surface2)
            .padding(start = Space.lg, end = Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Search, contentDescription = null, tint = palette.ink3, modifier = Modifier.size(IconSize.sm))
        BasicTextField(
            value = query,
            onValueChange = onQueryChange,
            singleLine = true,
            textStyle = androidx.compose.material3.MaterialTheme.typography.bodyMedium.copy(color = palette.ink),
            cursorBrush = SolidColor(palette.accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
            decorationBox = { inner ->
                Box(Modifier.fillMaxWidth().padding(start = Space.sm)) {
                    if (query.isEmpty()) {
                        Text(
                            stringResource(R.string.memory_search_hint),
                            color = palette.ink3,
                            fontSize = TypeScale.body.size,
                            lineHeight = TypeScale.body.line,
                        )
                    }
                    inner()
                }
            },
            modifier = Modifier.weight(1f),
        )
        if (query.isNotEmpty()) {
            LilyIconButton(
                icon = Icons.Outlined.Close,
                contentDescription = stringResource(R.string.clear),
                onClick = { onQueryChange("") },
                iconSize = IconSize.sm,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TimelineList(
    state: MemoryState,
    groups: Map<String, List<TimelineEntry>>,
    vm: MemoryViewModel,
    pronoun: String,
) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = Space.xl)) {
        groups.forEach { (month, rows) ->
            stickyHeader(key = "month-$month") { MonthHeader(month) }
            items(rows, key = { it.key }) { entry ->
                AnimatedVisibility(
                    visible = state.removing != entry.key,
                    exit = fadeOut(exitTween()) + shrinkVertically(exitSizeTween()),
                ) {
                    MemoryAppear {
                        when (entry) {
                            is TimelineEntry.Memory -> NoteRow(
                                note = entry.note,
                                inferred = entry.inferred,
                                pronoun = pronoun,
                                onClick = { vm.open(entry.note.permalink) },
                            )
                            is TimelineEntry.Dream -> TimelineRow(
                                text = entry.text,
                                source = stringResource(R.string.memory_dream_source_short),
                                dream = true,
                            )
                            is TimelineEntry.MilestoneEntry -> TimelineRow(
                                text = entry.milestone.label,
                                source = "${entry.milestone.date.monthValue} 月 ${entry.milestone.date.dayOfMonth} 日",
                                dream = false,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 时间线进入动画：只做 180ms 淡入，位移交给二级页统一转场，避免双重动画。 */
@Composable
private fun MemoryAppear(content: @Composable () -> Unit) {
    val appear = remember { MutableTransitionState(false).apply { targetState = true } }
    AnimatedVisibility(
        visibleState = appear,
        enter = fadeIn(enterTween()),
        modifier = Modifier.fillMaxWidth(),
    ) { content() }
}

/** 粘性月份标题，滚动时保留时间分组。 */
@Composable
private fun MonthHeader(month: String) {
    val palette = LocalLilyPalette.current
    Column(
        Modifier.fillMaxWidth().background(palette.bg)
            .padding(start = Space.page, end = Space.page, top = Space.xl, bottom = Space.sm),
    ) {
        Text(
            month,
            color = palette.ink3,
            fontSize = TypeScale.label.size,
            lineHeight = TypeScale.label.line,
        )
    }
}

/** 一条记忆：左一个 6dp 圆点，中间句子，右边来源小灰标。 */
@Composable
private fun NoteRow(note: Note, inferred: Boolean, pronoun: String, onClick: () -> Unit) {
    TimelineRow(
        text = shortLine(note),
        source = stringResource(if (inferred) R.string.memory_source_her else R.string.memory_source_user, pronoun),
        dream = false,
        onClick = onClick,
    )
}

/** 时间线的一行：圆点 + 句子 + 右侧来源；做梦的结果用实心点区分。 */
@Composable
private fun TimelineRow(
    text: String,
    source: String,
    dream: Boolean,
    onClick: (() -> Unit)? = null,
) {
    val palette = LocalLilyPalette.current
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .padding(start = Space.page, end = Space.page, top = Space.lg, bottom = Space.lg),
            verticalAlignment = Alignment.Top,
        ) {
            Box(
                Modifier
                    .padding(top = 8.dp)
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(if (dream) palette.ink else palette.ink3),
            )
            Text(
                text,
                color = palette.ink,
                fontSize = TypeScale.body.size,
                lineHeight = TypeScale.body.line,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = Space.lg),
            )
            Text(
                source,
                color = palette.ink3,
                fontSize = TypeScale.label.size,
                lineHeight = TypeScale.label.line,
                modifier = Modifier.padding(start = Space.lg, top = 3.dp),
            )
        }
        HorizontalDivider(color = palette.line)
    }
}

/** 加载态只给三行句子骨架，不转圈。 */
@Composable
private fun MemorySkeleton() {
    val palette = LocalLilyPalette.current
    Column(Modifier.fillMaxWidth().padding(horizontal = Space.page, vertical = Space.lg)) {
        repeat(3) {
            Column(Modifier.fillMaxWidth().padding(vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                Box(Modifier.fillMaxWidth(0.72f).height(12.dp).clip(RoundedCornerShape(Radius.bubbleTail)).background(palette.line))
                Box(Modifier.fillMaxWidth(0.42f).height(10.dp).clip(RoundedCornerShape(Radius.bubbleTail)).background(palette.line))
            }
        }
    }
}

/** 详情浮层：完整内容在上，「忘掉这条」和「知道了」两颗图标按钮在下。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NoteDetailSheet(
    note: Note,
    inferred: Boolean,
    pronoun: String,
    onDismiss: () -> Unit,
    onForget: () -> Unit,
) {
    val palette = LocalLilyPalette.current
    var confirming by remember(note.permalink) { mutableStateOf(false) }
    val content = fullContent(note)
    LilyModalSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = palette.surface,
        contentColor = palette.ink,
    ) {
        Column(
            Modifier.fillMaxWidth().fillMaxHeight(0.7f)
                .padding(start = Space.page, end = Space.page, bottom = Space.page)
                .navigationBarsPadding(),
        ) {
            Text(
                shortLine(note),
                color = palette.ink,
                fontSize = TypeScale.headline.size,
                lineHeight = TypeScale.headline.line,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                listOf(
                    stringResource(if (inferred) R.string.memory_source_her else R.string.memory_source_user, pronoun),
                    dateLabel(note.updatedAtMillis),
                ).filter { it.isNotBlank() }.joinToString(" · "),
                color = palette.ink3,
                fontSize = TypeScale.caption.size,
                lineHeight = TypeScale.caption.line,
                modifier = Modifier.padding(top = Space.xs),
            )
            HorizontalDivider(color = palette.line, modifier = Modifier.padding(top = Space.lg))
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(top = Space.lg, bottom = Space.lg),
            ) {
                SelectionContainer {
                    Text(
                        chatRichText(content),
                        color = palette.ink2,
                        fontSize = TypeScale.body.size,
                        lineHeight = TypeScale.body.line,
                    )
                }
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Space.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LilyIconButton(
                    icon = Icons.Outlined.DeleteOutline,
                    contentDescription = stringResource(R.string.memory_forget_this),
                    tone = IconButtonTone.DANGER,
                    onClick = { confirming = true },
                )
                Spacer(Modifier.weight(1f))
                LilyIconButton(
                    icon = Icons.Outlined.Check,
                    contentDescription = stringResource(R.string.memory_detail_ok),
                    tone = IconButtonTone.PRIMARY,
                    onClick = onDismiss,
                )
            }
        }
    }

    if (confirming) {
        ConfirmDangerDialog(
            title = stringResource(R.string.memory_forget_this),
            text = stringResource(R.string.memory_forget_confirm_line),
            confirmLabel = stringResource(R.string.memory_forget_action),
            onConfirm = {
                confirming = false
                onForget()
            },
            onDismiss = { confirming = false },
        )
    }
}

/** 来自动态、做梦归纳或长期规则的记忆属于角色推断。 */
private fun isInferred(note: Note): Boolean =
    note.extraFrontmatter[FeedMemory.SOURCE_KEY] != null ||
        note.extraFrontmatter["dream"] != null ||
        note.type == "rule"

private fun shortLine(note: Note): String =
    note.title.trim().ifBlank { note.observations.firstOrNull()?.content?.trim().orEmpty() }
        .ifBlank { "一件还说不清的小事" }

/** 详情正文：去掉与标题重复的行、自动生成的标题行与小标题，只留内容。 */
private fun fullContent(note: Note): String {
    val title = note.title.trim()
    fun isTitleLike(text: String) =
        text == title || text == "# $title" || text == "标题：$title" || text == "**$title**"
    val body = note.body.lineSequence()
        .map { it.trim() }
        .filterNot { line -> line.isBlank() || isTitleLike(line) || Regex("^#{1,6}\\s+").containsMatchIn(line) }
        .joinToString("\n")
    val observations = note.observations
        .map { it.content.trim() }
        .filterNot { it.isNotBlank() && isTitleLike(it) }
    return body.ifBlank { observations.joinToString("\n") }
        .ifBlank { title }
}

private fun dreamLine(day: DreamDay): String =
    day.summary.trim().ifBlank {
        day.items.firstOrNull { it.applied }?.title?.trim().orEmpty()
    }.ifBlank { "夜里整理了几件事" }

private fun monthLabel(millis: Long): String {
    if (millis <= 0) return "更早"
    val date = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDate()
    return "${date.monthValue} 月"
}

private fun dateLabel(millis: Long): String {
    if (millis <= 0) return ""
    val date = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDate()
    return "${date.monthValue} 月 ${date.dayOfMonth} 日"
}
