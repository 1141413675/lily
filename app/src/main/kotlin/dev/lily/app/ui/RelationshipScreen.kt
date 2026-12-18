package dev.lily.app.ui

import android.widget.Toast

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.lily.app.AppGraph
import dev.lily.app.R
import dev.lily.app.feed.FeedStore
import dev.lily.app.life.FeedTexts
import dev.lily.app.life.LifeSettings
import dev.lily.app.relationship.Habit
import dev.lily.app.relationship.HabitRules
import dev.lily.app.relationship.Milestones
import dev.lily.app.relationship.OpenTopic
import dev.lily.app.relationship.ProactiveDecision
import dev.lily.app.relationship.Relationship
import dev.lily.app.relationship.RelationshipTiers
import dev.lily.app.settings.RelationSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

private class RelationshipViewModel(private val conversation: AppGraph.Conversation) : ViewModel() {
    private val store = conversation.relationship
    val saveFailed = MutableStateFlow(false)

    /** 「你们的小习惯」那一节要建议的一条；没有就是 null。 */
    val habitSuggestion = MutableStateFlow<String?>(null)

    init {
        viewModelScope.launch { runCatching { store.load() } }
        // 他的作息变了、或者习惯已经加过了，建议就跟着变——不缓存、不另外存一份。
        viewModelScope.launch {
            combine(conversation.facts.facts, store.state) { _, relation ->
                HabitRules.suggest(conversation.facts.routines(), relation.habits)
            }.collect { habitSuggestion.value = it }
        }
    }

    fun setAddress(text: String) = viewModelScope.launch { runCatching { store.setAddress(text) } }

    fun addMoment(text: String) = viewModelScope.launch { runCatching { store.addMoment(text) } }

    fun removeMoment(text: String) = viewModelScope.launch { runCatching { store.removeMoment(text) } }

    fun addTopic(text: String) = viewModelScope.launch { runCatching { store.addTopic(text) } }

    fun removeTopic(topic: OpenTopic) = viewModelScope.launch { runCatching { store.removeTopic(topic) } }

    fun addHabit(name: String) = viewModelScope.launch { runCatching { store.addHabit(name) } }

    fun checkIn(name: String) = viewModelScope.launch { runCatching { store.checkIn(name) } }

    fun removeHabit(name: String) = viewModelScope.launch { runCatching { store.removeHabit(name) } }

    fun upgrade() = viewModelScope.launch { runCatching { store.upgrade() } }

    fun rollback() = viewModelScope.launch { runCatching { store.rollback() } }

    fun saveRelation(relation: RelationSettings) {
        saveFailed.value = !conversation.saveRelation(relation)
    }

    fun checkNow() = conversation.proactive.check(dev.lily.app.relationship.ProactiveSource.MANUAL)
}

@Composable
internal fun RelationshipScreen(conversation: AppGraph.Conversation, onBack: () -> Unit, showBack: Boolean = true) {
    val vm = viewModel(key = "relationship-${conversation.id}") { RelationshipViewModel(conversation) }
    val relationship by conversation.relationship.state.collectAsStateWithLifecycle()
    val settings by conversation.effectiveSettings.collectAsStateWithLifecycle()
    val saveFailed by vm.saveFailed.collectAsStateWithLifecycle()
    val palette = LocalLilyPalette.current
    val today = LocalDate.now()
    val days = relationship.daysKnown(today)
    val since = Milestones.parseSince(relationship.since)
    if (showBack) BackHandler(onBack = onBack)

    LilySubpage(
        title = if (showBack) stringResource(R.string.relation_title) else settings.persona.nameOr(stringResource(R.string.app_name)),
        onBack = if (showBack) onBack else null,
    ) {
        // 页面顶部只给一个数字：走到第几天，从哪天开始。
        Column(
            Modifier.fillMaxWidth().padding(top = Space.xxl, bottom = Space.sm),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                "$days 天",
                color = palette.ink,
                fontSize = TypeScale.display.size,
                lineHeight = TypeScale.display.line,
                fontWeight = FontWeight.SemiBold,
            )
            if (since != null) {
                Text(
                    "从 ${since.monthValue} 月 ${since.dayOfMonth} 日开始",
                    color = palette.ink3,
                    fontSize = TypeScale.caption.size,
                    lineHeight = TypeScale.caption.line,
                    modifier = Modifier.padding(top = Space.xs),
                )
            }
        }
        if (since != null) {
            LilySection("里程碑") {
                LilyList {
                    listOf(100, 30, 7, 1).forEach { count ->
                        val date = since.plusDays((count - 1).toLong())
                        LilyRow(
                            title = "第 $count 天",
                            value = if (date.isAfter(today)) {
                                "还有 ${ChronoUnit.DAYS.between(today, date)} 天"
                            } else {
                                "${date.monthValue} 月 ${date.dayOfMonth} 日"
                            },
                            showChevron = false,
                        )
                    }
                }
            }
        }
        AddressCard(relationship, vm)
        StatusCard(relationship, settings.life, vm)
        SharedCard(relationship, vm)
        TopicCard(relationship, vm)
        HabitCard(relationship, vm)
        ProactiveCard(settings.relation, vm, saveFailed)
        BoundaryCard(relationship, settings.relation, vm)
        Spacer(Modifier.height(Space.group))
    }
}

/** 回音怎么称呼你：一栏文本，改完按保存。 */
@Composable
private fun AddressCard(relationship: Relationship, vm: RelationshipViewModel) {
    var draft by remember(relationship.address) { mutableStateOf(relationship.address) }
    SectionCard(stringResource(R.string.relation_call_name)) {
        LilyTextField(
            value = draft,
            onValueChange = { draft = it },
            placeholder = { Text(stringResource(R.string.relation_call_name)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        LilyTextButton(
            text = stringResource(R.string.relation_save),
            enabled = draft.trim() != relationship.address,
            onClick = { vm.setAddress(draft) },
            modifier = Modifier.align(Alignment.End),
        )
    }
}

/** 现在的状态：心情、关系、聊过多少次，以及回音那边几点。 */
@Composable
private fun StatusCard(
    relationship: Relationship,
    /** 只用来显示「当地几点」；时区按角色所在地算。 */
    life: dev.lily.app.life.LifeSettings,
    vm: RelationshipViewModel,
) {
    val palette = LocalLilyPalette.current
    val today = LocalDate.now()
    val mood = relationship.effectiveMood()
    val next = relationship.tier + 1
    val canUpgrade = RelationshipTiers.canUpgradeTo(relationship.tier, next, relationship.interactions, relationship.daysKnown(today))
    val clock = dev.lily.app.life.CharacterTime.clockLine(life)
    val anniversary = relationship.anniversaryLabel()
    LilySection("现在") {
        LilyList {
            if (mood.isNotBlank()) {
                LilyRow(
                    title = "心情",
                    subtitle = relationship.moodBasis.takeIf { it.isNotBlank() },
                    value = Relationship.moodLabel(mood),
                    showChevron = false,
                )
            }
            LilyRow(
                title = "关系",
                value = RelationshipTiers.name(relationship.tier),
                showChevron = false,
            )
            LilyRow(
                title = "聊过",
                value = "${relationship.interactions} 次",
                showChevron = false,
            )
            if (anniversary.isNotEmpty()) {
                LilyRow(title = "纪念日", value = anniversary, showChevron = false)
            }
            if (clock != null) {
                LilyRow(title = "回音那边", subtitle = clock, showChevron = false)
            }
        }
        if (relationship.tier < RelationshipTiers.NAMES.lastIndex) {
            Column(Modifier.fillMaxWidth().padding(top = Space.lg)) {
                if (canUpgrade) {
                    LilyButton(
                        onClick = vm::upgrade,
                        text = stringResource(R.string.relation_upgrade, RelationshipTiers.name(next)),
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    Text(
                        stringResource(R.string.relation_next, RelationshipTiers.requirementFor(next)),
                        color = palette.ink3,
                        fontSize = TypeScale.caption.size,
                        lineHeight = TypeScale.caption.line,
                    )
                }
            }
        }
        if (relationship.tier > 0) {
            LilyTextButton(
                text = stringResource(R.string.relation_rollback),
                onClick = vm::rollback,
                modifier = Modifier.padding(top = Space.xs),
            )
        }
    }
}

@Composable
private fun SharedCard(relationship: Relationship, vm: RelationshipViewModel) {
    var draft by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf<String?>(null) }
    SectionCard(stringResource(R.string.relation_shared)) {
        Text(
            stringResource(R.string.relation_shared_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        AddRow(draft, { draft = it }, stringResource(R.string.relation_shared_add)) {
            vm.addMoment(draft)
            draft = ""
        }
        relationship.sharedMoments.forEach { moment ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(moment, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                IconButton(onClick = { pending = moment }) {
                    Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.relation_remove))
                }
            }
        }
        pending?.let { moment ->
            ConfirmDangerDialog(
                title = "删掉这条共享？",
                text = "「$moment」会从你们的共享里移走，删掉就找不回来了。",
                onConfirm = { vm.removeMoment(moment) },
                onDismiss = { pending = null },
            )
        }
    }
}

@Composable
private fun TopicCard(relationship: Relationship, vm: RelationshipViewModel) {
    var draft by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf<OpenTopic?>(null) }
    SectionCard(stringResource(R.string.relation_topics)) {
        AddRow(draft, { draft = it }, stringResource(R.string.relation_topic_hint)) {
            vm.addTopic(draft)
            draft = ""
        }
        relationship.openTopics.forEach { topic ->
            val followed = stringResource(R.string.relation_followed)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(topic.text, style = MaterialTheme.typography.bodyMedium)
                    val meta = buildString {
                        if (topic.notedOn.isNotBlank()) append(topic.notedOn)
                        if (topic.followedOn != null) {
                            if (isNotEmpty()) append(" · ")
                            append(followed)
                        }
                    }
                    if (meta.isNotEmpty()) {
                        Text(meta, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                IconButton(onClick = { pending = topic }) {
                    Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.relation_remove))
                }
            }
        }
        pending?.let { topic ->
            ConfirmDangerDialog(
                title = "删掉这个话题？",
                text = "「${topic.text}」会从待聊话题里移走，删掉就找不回来了。",
                onConfirm = { vm.removeTopic(topic) },
                onDismiss = { pending = null },
            )
        }
    }
}

@Composable
private fun HabitCard(relationship: Relationship, vm: RelationshipViewModel) {
    var draft by remember { mutableStateOf("") }
    // 只看这一页：点过「先不」这次就不提了，下次进来还会在（那说明他确实还没决定）。
    var dismissed by remember { mutableStateOf(false) }
    val suggestion by vm.habitSuggestion.collectAsStateWithLifecycle()
    SectionCard(stringResource(R.string.relation_habits)) {
        val suggestionText = suggestion
        if (suggestionText != null && !dismissed) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(suggestionText, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        stringResource(R.string.relation_habit_suggest),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = { vm.addHabit(suggestionText) }) {
                    Text(stringResource(R.string.relation_habit_suggest_yes))
                }
                TextButton(onClick = { dismissed = true }) {
                    Text(stringResource(R.string.relation_habit_suggest_no))
                }
            }
        }
        AddRow(draft, { draft = it }, stringResource(R.string.relation_habit_hint)) {
            vm.addHabit(draft)
            draft = ""
        }
        relationship.habits.forEach { habit ->
            HabitRow(habit, vm)
        }
    }
}

@Composable
private fun HabitRow(habit: Habit, vm: RelationshipViewModel) {
    var confirming by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(habit.name, style = MaterialTheme.typography.bodyMedium)
            Text(
                habit.lastDoneOn ?: stringResource(R.string.relation_never_done),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        TextButton(onClick = { vm.checkIn(habit.name) }) { Text(stringResource(R.string.relation_check_in)) }
        IconButton(onClick = { confirming = true }) {
            Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.relation_remove))
        }
    }
    if (confirming) {
        ConfirmDangerDialog(
            title = "删掉这个习惯？",
            text = "「${habit.name}」和它的打卡记录会一起消失，删掉就找不回来了。",
            onConfirm = { vm.removeHabit(habit.name) },
            onDismiss = { confirming = false },
        )
    }
}

@Composable
private fun ProactiveCard(config: RelationSettings, vm: RelationshipViewModel, saveFailed: Boolean) {
    var form by remember(config) { mutableStateOf(RelationForm.of(config)) }
    var saved by remember { mutableStateOf(false) }
    var checked by remember { mutableStateOf(false) }
    val parsed = form.toSettings(config)
    SectionCard(stringResource(R.string.relation_proactive)) {
        Text(
            stringResource(R.string.relation_proactive_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.relation_enabled), Modifier.weight(1f))
            LilySwitch(checked = form.proactive) {
                form = form.copy(proactive = it)
                saved = false
            }
        }
        NumberField(stringResource(R.string.relation_max_per_day), form.maxPerDay) {
            form = form.copy(maxPerDay = it)
            saved = false
        }
        NumberField(stringResource(R.string.relation_min_gap), form.minGap) {
            form = form.copy(minGap = it)
            saved = false
        }
        NumberField(stringResource(R.string.relation_absence), form.absence) {
            form = form.copy(absence = it)
            saved = false
        }
        NumberField(stringResource(R.string.relation_habit_miss), form.habitDays) {
            form = form.copy(habitDays = it)
            saved = false
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            LilyTextField(
                value = form.quietStart,
                onValueChange = {
                    form = form.copy(quietStart = it)
                    saved = false
                },
                label = { Text(stringResource(R.string.relation_quiet_start)) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            LilyTextField(
                value = form.quietEnd,
                onValueChange = {
                    form = form.copy(quietEnd = it)
                    saved = false
                },
                label = { Text(stringResource(R.string.relation_quiet_end)) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
        }
        Text(
            stringResource(R.string.relation_quiet_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!form.valid) {
            Text(stringResource(R.string.relation_invalid), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(enabled = parsed != null, onClick = {
                parsed?.let {
                    vm.saveRelation(it)
                    saved = true
                }
            }) { Text(stringResource(R.string.relation_save)) }
            TextButton(onClick = {
                vm.checkNow()
                checked = true
            }, modifier = Modifier.tapTarget()) { Text(stringResource(R.string.relation_check_now)) }
        }
        if (saveFailed) InlineError("保存失败，请重试。")
        if (saved) Text(stringResource(R.string.relation_saved), style = MaterialTheme.typography.bodyMedium)
        if (checked) {
            Text(
                stringResource(R.string.relation_checked),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun BoundaryCard(relationship: Relationship, config: RelationSettings, vm: RelationshipViewModel) {
    val today = LocalDate.now().toString()
    val used = if (relationship.proactiveDate == today) relationship.proactiveCount else 0
    val dailyCap = config.maxPerDay + RelationshipTiers.proactiveAllowance(relationship.tier).extraPerDay
    val last = lastProactiveText(relationship.lastProactiveAt)
    SectionCard(stringResource(R.string.relation_boundary)) {
        Text(stringResource(R.string.relation_today_count, used, dailyCap), style = MaterialTheme.typography.bodyMedium)
        Text(
            stringResource(R.string.relation_last_proactive, last),
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            stringResource(R.string.relation_overreach),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            OutlinedButton(
                onClick = { vm.saveRelation(RelationSettings.degraded()) },
                colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(
                    contentColor = MaterialTheme.colorScheme.error,
                ),
            ) {
                Text(stringResource(R.string.relation_degrade))
            }
            TextButton(onClick = { vm.saveRelation(RelationSettings()) }) {
                Text(stringResource(R.string.relation_restore))
            }
        }
        Text(
            stringResource(R.string.relation_never_do),
            style = MaterialTheme.typography.bodyLarge,
            color = LocalLilyPalette.current.ink,
            modifier = Modifier.padding(top = Space.sm),
        )
        SettingsNote(stringResource(R.string.relation_boundary_text))
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    LilySection(title) {
        LilyCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                Modifier.fillMaxWidth().padding(Space.xl),
                verticalArrangement = Arrangement.spacedBy(Space.sm),
                content = content,
            )
        }
    }
}

@Composable
private fun AddRow(value: String, onChange: (String) -> Unit, hint: String, onAdd: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        LilyTextField(
            value = value,
            onValueChange = onChange,
            placeholder = { Text(hint, style = MaterialTheme.typography.bodyMedium) },
            singleLine = true,
            modifier = Modifier.weight(1f),
        )
        TextButton(enabled = value.isNotBlank(), onClick = onAdd, modifier = Modifier.tapTarget()) { Text(stringResource(R.string.relation_add)) }
    }
}

@Composable
private fun NumberField(label: String, value: String, onChange: (String) -> Unit) {
    LilyTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.fillMaxWidth(),
    )
}

/** 空状态：虚线框在 Compose 里用细线 + 浅底近似，不留白板。「记忆」「做梦」共用同一套。 */
@Composable
internal fun EmptyBox(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Surface(
        shape = RoundedCornerShape(Radius.sm),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = androidx.compose.foundation.BorderStroke(SizeTokens.hairline, LocalLilyPalette.current.line2),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
            content = content,
        )
    }
}

@Composable
private fun lastProactiveText(millis: Long): String = if (millis <= 0) {
    stringResource(R.string.relation_never)
} else {
    Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))
}

/** Text fields of the proactive card; null when a number or a time is out of range. */
private data class RelationForm(
    val proactive: Boolean,
    val maxPerDay: String,
    val minGap: String,
    val absence: String,
    val habitDays: String,
    val quietStart: String,
    val quietEnd: String,
) {
    val valid: Boolean get() = toSettings(RelationSettings()) != null

    fun toSettings(base: RelationSettings): RelationSettings? {
        val max = maxPerDay.trim().toIntOrNull()?.takeIf { it in RelationSettings.MAX_PER_DAY_RANGE } ?: return null
        val gap = minGap.trim().toIntOrNull()?.takeIf { it in RelationSettings.MIN_GAP_RANGE } ?: return null
        val absence = absence.trim().toIntOrNull()?.takeIf { it in RelationSettings.ABSENCE_RANGE } ?: return null
        val habit = habitDays.trim().toIntOrNull()?.takeIf { it in RelationSettings.HABIT_MISS_RANGE } ?: return null
        if (ProactiveDecision.parseMinutes(quietStart) == null) return null
        if (ProactiveDecision.parseMinutes(quietEnd) == null) return null
        return base.copy(
            proactive = proactive,
            maxPerDay = max,
            minGapHours = gap,
            absenceHours = absence,
            habitMissDays = habit,
            quietStart = quietStart.trim(),
            quietEnd = quietEnd.trim(),
        )
    }

    companion object {
        fun of(r: RelationSettings) = RelationForm(
            proactive = r.proactive,
            maxPerDay = r.maxPerDay.toString(),
            minGap = r.minGapHours.toString(),
            absence = r.absenceHours.toString(),
            habitDays = r.habitMissDays.toString(),
            quietStart = r.quietStart,
            quietEnd = r.quietEnd,
        )
    }
}
