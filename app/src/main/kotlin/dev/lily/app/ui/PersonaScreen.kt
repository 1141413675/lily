package dev.lily.app.ui

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.lily.app.AppGraph
import dev.lily.app.R
import dev.lily.app.chat.EmojiStyle
import dev.lily.app.life.LifeClock
import dev.lily.app.life.LifeSettings
import dev.lily.app.media.SceneryStore
import dev.lily.app.persona.Expression
import dev.lily.app.persona.Gender
import dev.lily.app.persona.Length
import dev.lily.app.persona.PersonaSettings
import dev.lily.app.persona.SelfRef
import dev.lily.app.persona.Tone
import dev.lily.app.persona.VoiceOption
import dev.lily.app.persona.Doubao3Voices
import dev.lily.app.persona.Voices
import dev.lily.app.portrait.PortraitStore
import dev.lily.app.settings.RoleSettings
import dev.lily.app.voice.Speaker
import dev.lily.app.voice.VoiceApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.roundToInt

/** 试听与样本共用同一句，换音色时听到的差异只来自音色本身。 */
private const val PREVIEW_LINE = "今天有点累，不过看到你就好了。"

/** 从单独对话进入，编辑当前角色的资料、生活和声音。 */
@Composable
fun PersonaScreen(
    graph: AppGraph,
    settings: RoleSettings,
    portraitStore: PortraitStore,
    sceneryStore: SceneryStore,
    onSaveSettings: (RoleSettings) -> Boolean,
    onBack: () -> Unit,
    isPrimary: Boolean = false,
    onOpenVoiceClone: (() -> Unit)? = null,
    onOpenRelation: (() -> Unit)? = null,
) {
    val persona = settings.persona
    val appName = stringResource(R.string.app_name)
    val displayName = persona.nameOr(appName)
    var editing by rememberSaveable { mutableStateOf<AgentProfileField?>(null) }
    var editingCustomSelf by remember { mutableStateOf(false) }
    var resetConfirm by remember { mutableStateOf(false) }
    var clearLifeConfirm by remember { mutableStateOf(false) }
    var previewVoice by remember { mutableStateOf<String?>(null) }
    var saveError by remember { mutableStateOf(false) }
    /** 当前打开的选项弹层：self / tone / length / expression / emoji。 */
    var choosing by remember { mutableStateOf<String?>(null) }

    fun save(next: RoleSettings): Boolean {
        if (onSaveSettings(next)) {
            saveError = false
            return true
        }
        // 保存失败留在页面里，用户看得见也能直接重试。
        saveError = true
        return false
    }

    fun update(p: PersonaSettings) = save(settings.copy(persona = p))

    val palette = LocalLilyPalette.current

    val today = LocalDate.now()
    val portraits = rememberPortraitPicker(graph, portraitStore)
    LilySubpage(title = "人设", onBack = onBack) {
        if (saveError) InlineError("保存失败，请重试。")

        LilySection("基本") {
            LilyList {
                LilyRow(
                    "头像",
                    value = if (portraitStore.displayFile() != null) "已设置" else "还没传",
                    onClick = portraits,
                )
                AgentProfileRow(AgentProfileField.NICKNAME, settings) { editing = it }
                AgentProfileRow(AgentProfileField.BIO, settings) { editing = it }
            }
        }

        LilySection("说话") {
            LilyList {
                LilyRow(
                    "自称",
                    value = persona.selfRef.choiceLabel(),
                    onClick = { choosing = "self" },
                )
                if (persona.selfRef == SelfRef.CUSTOM) {
                    LilyRow(
                        "自定义称呼",
                        value = persona.customSelf.takeIf { it.isNotBlank() } ?: "还没写",
                        onClick = { editingCustomSelf = true },
                    )
                }
                LilyRow("说话的样子", value = persona.tone.label, onClick = { choosing = "tone" })
                LilyRow("说多少", value = persona.length.label, onClick = { choosing = "length" })
                LilyRow("距离感", value = persona.expression.label, onClick = { choosing = "expression" })
                AgentProfileRow(AgentProfileField.SPEECH_STYLE, settings) { editing = it }
                LilyRow("表情", value = settings.emojiStyle.label, onClick = { choosing = "emoji" })
            }
        }

        if (isPrimary && settings.personaVoiceNotice) {
            LilyInlineNotice(
                text = stringResource(R.string.persona_voice_migrated),
                actionLabel = stringResource(R.string.persona_voice_migrated_ok),
                onAction = { graph.settings.clearVoiceNotice() },
                modifier = Modifier.padding(horizontal = Space.page, vertical = Space.sm),
            )
        }

        LilySection("生活") {
            LilyList {
                AgentProfileRow(AgentProfileField.LIFESTYLE, settings) { editing = it }
                AgentProfileRow(AgentProfileField.CITY, settings) { editing = it }
                AgentProfileRow(AgentProfileField.PET, settings) { editing = it }
            }
        }

        LilySection("更多资料") {
            LilyList {
                AgentProfileRow(AgentProfileField.GENDER, settings) { editing = it }
                AgentProfileRow(AgentProfileField.BIRTHDAY, settings) { editing = it }
                AgentProfileRow(AgentProfileField.AGE, settings) { editing = it }
                AgentProfileRow(AgentProfileField.HOMETOWN, settings) { editing = it }
                AgentProfileRow(AgentProfileField.EDUCATION, settings) { editing = it }
                AgentProfileRow(AgentProfileField.RELATIONSHIP, settings) { editing = it }
                AgentProfileRow(AgentProfileField.APPEARANCE, settings) { editing = it }
                AgentProfileRow(AgentProfileField.PERSONALITY, settings) { editing = it }
                AgentProfileRow(AgentProfileField.BACKGROUND, settings) { editing = it }
                AgentProfileRow(AgentProfileField.DOING, settings) { editing = it }
                AgentProfileRow(AgentProfileField.ROUTINE, settings) { editing = it }
                AgentProfileRow(AgentProfileField.WAKE_AT, settings) { editing = it }
                AgentProfileRow(AgentProfileField.SLEEP_AT, settings) { editing = it }
                AgentProfileRow(AgentProfileField.WORK_HOURS, settings) { editing = it }
                AgentProfileRow(AgentProfileField.CURRENT_CITY, settings) { editing = it }
                AgentProfileRow(AgentProfileField.MEDIA, settings) { editing = it }
                AgentProfileRow(AgentProfileField.LIFE_BIO, settings) { editing = it }
            }
        }

        LilySection("生活图库") {
            Text(
                "新动态会参考这些生活设定，时间按手机时区计算。",
                color = palette.ink3,
                fontSize = TypeScale.caption.size,
                lineHeight = TypeScale.caption.line,
            )
            ScenerySection(sceneryStore, name = persona.nameOr(stringResource(R.string.app_name)))
            LilyTextButton(
                text = "清空生活设定",
                enabled = !settings.life.isEmpty,
                onClick = { clearLifeConfirm = true },
            )
        }

        LilySection {
            LilyList {
                LilyRow(
                    stringResource(R.string.persona_reset),
                    danger = true,
                    showChevron = false,
                    onClick = { resetConfirm = true },
                )
            }
        }
        Spacer(Modifier.height(Space.group))
    }

    when (choosing) {
        "self" -> ChoiceSheet("自称", SelfRef.entries, persona.selfRef, { it.choiceLabel() }, { choosing = null }) { pick ->
            update(persona.copy(selfRef = pick))
        }
        "tone" -> ChoiceSheet("说话的样子", Tone.entries, persona.tone, { it.label }, { choosing = null }) { pick ->
            update(persona.copy(tone = pick))
        }
        "length" -> ChoiceSheet("说多少", Length.entries, persona.length, { it.label }, { choosing = null }) { pick ->
            update(persona.copy(length = pick))
        }
        "expression" -> ChoiceSheet("距离感", Expression.entries, persona.expression, { it.label }, { choosing = null }) { pick ->
            update(persona.copy(expression = pick))
        }
        "emoji" -> ChoiceSheet("表情", EmojiStyle.entries, settings.emojiStyle, { it.label }, { choosing = null }) { pick ->
            save(settings.copy(emojiStyle = pick))
        }
    }

    if (editingCustomSelf) {
        ProfileTextEditDialog(
            title = "自定义称呼",
            initial = persona.customSelf,
            hint = "怎么称呼自己",
            maxLength = PersonaSettings.MAX_SELF,
            onDismiss = { editingCustomSelf = false },
            onConfirm = { value ->
                if (update(persona.copy(customSelf = value, selfRef = SelfRef.CUSTOM))) {
                    editingCustomSelf = false
                }
            },
        )
    }
    editing?.let { field ->
        AgentProfileEditDialog(
            field = field,
            settings = settings,
            today = today,
            onDismiss = { editing = null },
            onSave = { next -> if (save(next)) editing = null },
        )
    }
    if (clearLifeConfirm) {
        ConfirmDangerDialog(
            title = "清空生活设定",
            text = "会清空常驻城市、宠物和生活细节，清空后无法恢复。",
            confirmLabel = "清空",
            onConfirm = { if (save(settings.copy(life = LifeSettings.EMPTY))) clearLifeConfirm = false },
            onDismiss = { clearLifeConfirm = false },
            dismissOnConfirm = false,
        )
    }
    if (resetConfirm) {
        ConfirmDangerDialog(
            title = stringResource(R.string.persona_reset),
            text = "会清空填写的角色资料和人设，并恢复默认性别和表达方式。",
            confirmLabel = stringResource(R.string.persona_reset_yes),
            onConfirm = {
                val resetName = if (isPrimary) appName else persona.nickname
                if (update(PersonaSettings.reset(persona).copy(nickname = resetName))) resetConfirm = false
            },
            onDismiss = { resetConfirm = false },
            dismissOnConfirm = false,
        )
    }
}

@Composable
private fun PersonaCard(title: String, content: @Composable () -> Unit) {
    val palette = LocalLilyPalette.current
    // §5：卡片走 LilyCard（surfaceLow 底 + Radius.lg + 不描边 + 暗色内高光）。
    LilyCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().padding(Space.xl),
            verticalArrangement = Arrangement.spacedBy(Space.sm),
        ) {
            Text(title, style = MaterialTheme.typography.headlineMedium, color = palette.ink)
            content()
        }
    }
}

@Composable
private fun AgentProfileRow(
    field: AgentProfileField,
    settings: RoleSettings,
    onEdit: (AgentProfileField) -> Unit,
) {
    LilyRow(
        title = field.label,
        value = field.value(settings).takeIf(String::isNotBlank) ?: "还没写",
        onClick = { onEdit(field) },
    )
}

@Composable
private fun AgentProfileEditDialog(
    field: AgentProfileField,
    settings: RoleSettings,
    today: LocalDate,
    onDismiss: () -> Unit,
    onSave: (RoleSettings) -> Unit,
) {
    val current = field.value(settings)
    fun submit(value: String) {
        if (value == current) onDismiss()
        else onSave(field.withText(settings, value))
    }

    if (field == AgentProfileField.GENDER) {
        ProfileGenderEditDialog(
            initial = settings.persona.gender,
            options = Gender.entries,
            label = { it.label },
            onDismiss = onDismiss,
            onConfirm = { onSave(settings.copy(persona = settings.persona.copy(gender = it))) },
        )
    } else {
        ProfileTextEditDialog(
            title = field.label,
            initial = current,
            hint = field.hint,
            maxLength = field.maxLength,
            multiline = field.multiline,
            keyboardType = if (field == AgentProfileField.AGE) KeyboardType.Number else KeyboardType.Text,
            onDismiss = onDismiss,
            onConfirm = ::submit,
            validate = { raw -> field.validate(raw.trim(), current, today) },
        )
    }
}

private fun PersonaSettings.profileBirthdayText(): String? {
    birthdayDate()?.let { return it.toString() }
    if (birthdayDay != null) return null
    val year = birthdayYear?.takeIf { it in PersonaSettings.BIRTH_YEAR_RANGE } ?: return null
    val month = birthdayMonth?.takeIf { it in 1..12 } ?: return null
    return YearMonth.of(year, month).toString()
}

private enum class AgentProfileField(
    val label: String,
    val hint: String,
    val multiline: Boolean = false,
    val maxLength: Int = PersonaSettings.MAX_PROFILE_TEXT,
) {
    NICKNAME("昵称", "希望在聊天中怎么称呼这个角色", maxLength = PersonaSettings.MAX_NAME),
    GENDER("性别", ""),
    BIRTHDAY("生日", "1998-03-05；留空就用固定年龄", maxLength = 10),
    AGE("年龄", "没填生日时使用", maxLength = 3),
    HOMETOWN("家乡", "比如：杭州"),
    CITY("常驻城市", "现在住哪儿", maxLength = LifeSettings.MAX_CITY),
    EDUCATION("学历", "比如：本科 / 在读研究生"),
    PET("宠物", "比如：一只叫团子的猫", maxLength = LifeSettings.MAX_PET),
    RELATIONSHIP("感情状态", "比如：单身 / 有伴侣"),
    LIFESTYLE("生活偏好", "作息、饮食、喜欢的东西", multiline = true),
    APPEARANCE("外貌特征", "比如：短发、戴眼镜", multiline = true),
    PERSONALITY("性格设定", "比如：慢热、爱开玩笑", multiline = true),
    SPEECH_STYLE("语气设定", "比如：说话慢一点，常用短句", multiline = true),
    BACKGROUND("经历补充", "角色过去发生过的事", multiline = true, maxLength = PersonaSettings.MAX_BACKGROUND),
    BIO("人设", "写角色是谁、怎么说话、在意什么", multiline = true, maxLength = PersonaSettings.MAX_BIO),
    DOING("在做什么", "比如：在小书店选书，周三休息", maxLength = LifeSettings.MAX_DOING),
    ROUTINE("作息", "比如：七点起，十一点半睡", maxLength = LifeSettings.MAX_ROUTINE),
    WAKE_AT("几点起", "比如：07:00，用来推算此刻在做什么", maxLength = LifeSettings.MAX_WAKE_AT),
    SLEEP_AT("几点睡", "比如：23:30，早于起床时间按跨夜算", maxLength = LifeSettings.MAX_SLEEP_AT),
    WORK_HOURS("工作时段", "比如：09:00-18:00；不上班就留空", maxLength = LifeSettings.MAX_WORK_HOURS),
    CURRENT_CITY("此刻在哪", "出差/旅行时填，留空按常驻城市", maxLength = LifeSettings.MAX_CURRENT_CITY),
    MEDIA("在读 / 在追", "比如：在读《夜航西飞》", maxLength = LifeSettings.MAX_MEDIA),
    LIFE_BIO("一句自述", "比如：不太会安慰人，但会一直听", maxLength = LifeSettings.MAX_BIO);

    fun value(settings: RoleSettings): String {
        val persona = settings.persona
        val life = settings.life
        return when (this) {
            NICKNAME -> persona.nickname
            GENDER -> persona.gender.label
            BIRTHDAY -> persona.profileBirthdayText().orEmpty()
            AGE -> persona.fixedAge?.toString().orEmpty()
            HOMETOWN -> persona.hometown
            CITY -> life.city
            EDUCATION -> persona.education
            PET -> life.pet
            RELATIONSHIP -> persona.relationshipStatus
            LIFESTYLE -> persona.lifestyle
            APPEARANCE -> persona.appearance
            PERSONALITY -> persona.personality
            SPEECH_STYLE -> persona.speechStyle
            BACKGROUND -> persona.background
            BIO -> persona.bio
            DOING -> life.doing
            ROUTINE -> life.routine
            WAKE_AT -> life.wakeAt
            SLEEP_AT -> life.sleepAt
            WORK_HOURS -> life.workHours
            CURRENT_CITY -> life.currentCity
            MEDIA -> life.media
            LIFE_BIO -> life.bio
        }
    }

    fun validate(value: String, current: String, today: LocalDate): String? {
        if (value.isBlank() || value == current) return null
        return when (this) {
            BIRTHDAY -> {
                val date = runCatching { LocalDate.parse(value) }.getOrNull()
                if (date == null || date.isAfter(today) || date.year !in PersonaSettings.BIRTH_YEAR_RANGE) {
                    "按 1998-03-05 填写生日，或留空用固定年龄"
                } else {
                    null
                }
            }
            AGE -> {
                val age = value.toIntOrNull()
                if (age == null || age !in PersonaSettings.AGE_RANGE) "填 1–130 之间的年龄" else null
            }
            WAKE_AT, SLEEP_AT -> if (LifeClock.parseTime(value) == null) "按 07:00 这样填" else null
            WORK_HOURS -> if (LifeClock.parseRange(value) == null) "按 09:00-18:00 这样填，或留空" else null
            else -> null
        }
    }

    fun withText(settings: RoleSettings, value: String): RoleSettings {
        val persona = settings.persona
        val life = settings.life
        return when (this) {
            NICKNAME -> settings.copy(persona = persona.copy(nickname = value.ifBlank { PersonaSettings.DEFAULT_NICKNAME }))
            GENDER -> error("Gender uses the choice dialog.")
            BIRTHDAY -> {
                val date = value.takeIf(String::isNotBlank)?.let(LocalDate::parse)
                settings.copy(persona = persona.copy(
                    birthdayYear = date?.year,
                    birthdayMonth = date?.monthValue,
                    birthdayDay = date?.dayOfMonth,
                    fixedAge = if (date == null) persona.ageAt() ?: persona.fixedAge else null,
                ))
            }
            AGE -> settings.copy(persona = persona.copy(fixedAge = value.toIntOrNull()))
            HOMETOWN -> settings.copy(persona = persona.copy(hometown = value))
            CITY -> settings.copy(life = life.copy(city = value))
            EDUCATION -> settings.copy(persona = persona.copy(education = value))
            PET -> settings.copy(life = life.copy(pet = value))
            RELATIONSHIP -> settings.copy(persona = persona.copy(relationshipStatus = value))
            LIFESTYLE -> settings.copy(persona = persona.copy(lifestyle = value))
            APPEARANCE -> settings.copy(persona = persona.copy(appearance = value))
            PERSONALITY -> settings.copy(persona = persona.copy(personality = value))
            SPEECH_STYLE -> settings.copy(persona = persona.copy(speechStyle = value))
            BACKGROUND -> settings.copy(persona = persona.copy(background = value))
            BIO -> settings.copy(persona = persona.copy(bio = value))
            DOING -> settings.copy(life = life.copy(doing = value))
            ROUTINE -> settings.copy(life = life.copy(routine = value))
            WAKE_AT -> settings.copy(life = life.copy(wakeAt = value))
            SLEEP_AT -> settings.copy(life = life.copy(sleepAt = value))
            WORK_HOURS -> settings.copy(life = life.copy(workHours = value))
            CURRENT_CITY -> settings.copy(life = life.copy(currentCity = value))
            MEDIA -> settings.copy(life = life.copy(media = value))
            LIFE_BIO -> settings.copy(life = life.copy(bio = value))
        }
    }
}

/** 相处方式的一行选择：标题 + 等宽胶囊。 */
@Composable
private fun <T> ChoiceRow(
    title: String,
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onPick: (T) -> Unit,
) {
    val palette = LocalLilyPalette.current
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Space.xl, vertical = Space.sm),
        verticalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        Text(title, style = MaterialTheme.typography.bodyMedium, color = palette.ink)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            options.forEach { option ->
                LilyChip(
                    selected = selected == option,
                    onClick = { onPick(option) },
                    label = label(option),
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** 选项弹层：一行一个，选中打勾。 */
@Composable
private fun <T> ChoiceSheet(
    title: String,
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onDismiss: () -> Unit,
    onPick: (T) -> Unit,
) {
    val palette = LocalLilyPalette.current
    LilySheet(onDismiss = onDismiss, title = title) {
        LilyList {
            options.forEach { option ->
                val isSelected = option == selected
                LilyRow(
                    title = label(option),
                    showChevron = false,
                    onClick = {
                        onPick(option)
                        onDismiss()
                    },
                    trailing = if (isSelected) {
                        {
                            Icon(
                                Icons.Filled.Check,
                                contentDescription = "已选",
                                tint = palette.ink,
                                modifier = Modifier.size(IconSize.md),
                            )
                        }
                    } else {
                        null
                    },
                )
            }
        }
    }
}

private fun SelfRef.choiceLabel(): String = when (this) {
    SelfRef.ME -> "我"
    SelfRef.NAME -> "昵称"
    SelfRef.CUSTOM -> "自定义"
}

/** 音色被 3.0 换成默认款时的说明；按钮直接打开 3.0 音色列表。 */
@Composable
private fun VoiceNoticeCard(text: String, onChoose: () -> Unit) {
    val palette = LocalLilyPalette.current
    Surface(color = palette.accentSoft, shape = RoundedCornerShape(Radius.lg)) {
        Column(
            Modifier.fillMaxWidth().padding(Space.lg),
            verticalArrangement = Arrangement.spacedBy(Space.xs),
        ) {
            Text(
                "音色已换成 3.0 的默认款",
                style = MaterialTheme.typography.titleSmall,
                color = palette.accentOnSoft,
            )
            Text(text, style = MaterialTheme.typography.bodySmall, color = palette.accentOnSoft)
            TextButton(onClick = onChoose) { Text(stringResource(R.string.ui_auto_5cd5d3eaee)) }
        }
    }
}

/** 只列当前引擎的 3.0 音色，点一下直接换上。 */
@Composable
private fun Voice3PickerDialog(
    voices: List<VoiceOption>,
    current: String,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalLilyPalette.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.ui_auto_5cd5d3eaee)) },
        text = {
            Column(
                Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
            ) {
                voices.distinctBy { it.id }.forEach { voice ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onPick(voice.id) }
                            .padding(vertical = Space.sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            voice.label.substringBeforeLast(" "),
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.ink,
                            modifier = Modifier.weight(1f),
                        )
                        if (voice.id == current) {
                            Icon(Icons.Filled.Check, contentDescription = "当前", tint = palette.accent)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ui_auto_4d0b4688c7)) } },
    )
}
