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
    var choosingVoice3 by remember { mutableStateOf(false) }
    var hint by remember { mutableStateOf<String?>(null) }
    var saveError by remember { mutableStateOf(false) }
    var speed by remember(settings.tts.speed) { mutableStateOf(settings.tts.speed) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val speaker = remember { Speaker(File(context.cacheDir, "voice").apply { mkdirs() }) }
    val api = remember { VoiceApi() }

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

    DisposableEffect(speaker) { onDispose { speaker.stop() } }
    val palette = LocalLilyPalette.current

    val today = LocalDate.now()
    SettingsSubpage("更多设置", onBack) {
        if (saveError) InlineError("保存失败，请重试。")
        // 头像、名字、性别、生日、家乡、简介、其它资料、生活已经搬到主页就地改；
        // 这里只留主页不展示的行为配置。
        ProfileGroup("相处方式") {
            ChoiceRow(
                title = "自称",
                options = SelfRef.entries,
                selected = persona.selfRef,
                label = { it.choiceLabel() },
                onPick = { update(persona.copy(selfRef = it)) },
            )
            if (persona.selfRef == SelfRef.CUSTOM) {
                ProfileRow(
                    "自定义称呼",
                    persona.customSelf.takeIf { it.isNotBlank() },
                    onClick = { editingCustomSelf = true },
                )
            }
            ChoiceRow(
                title = "说话的样子",
                options = Tone.entries,
                selected = persona.tone,
                label = { it.label },
                onPick = { update(persona.copy(tone = it)) },
            )
            ChoiceRow(
                title = "说多少",
                options = Length.entries,
                selected = persona.length,
                label = { it.label },
                onPick = { update(persona.copy(length = it)) },
            )
            ChoiceRow(
                title = "距离感",
                options = Expression.entries,
                selected = persona.expression,
                label = { it.label },
                onPick = { update(persona.copy(expression = it)) },
            )
        }

        if (isPrimary && settings.personaVoiceNotice) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(Radius.lg),
                colors = CardDefaults.cardColors(containerColor = palette.accentSoft),
            ) {
                Column(Modifier.padding(Space.lg)) {
                    Text(stringResource(R.string.persona_voice_migrated), style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { graph.settings.clearVoiceNotice() }) {
                        Text(stringResource(R.string.persona_voice_migrated_ok))
                    }
                }
            }
        }

        PersonaCard(stringResource(R.string.settings_emoji)) {
            Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                EmojiStyle.entries.forEach { style ->
                    LilyChip(
                        selected = settings.emojiStyle == style,
                        onClick = { save(settings.copy(emojiStyle = style)) },
                        label = style.label,
                    )
                }
            }
            Text(
                stringResource(R.string.settings_emoji_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        ProfileGroup("生活细节") {
            // 主页只展示概况；常驻城市与宠物这类细节仍在这里改。
            AgentProfileRow(AgentProfileField.CITY, settings) { editing = it }
            AgentProfileRow(AgentProfileField.PET, settings) { editing = it }
            AgentProfileRow(AgentProfileField.DOING, settings) { editing = it }
            AgentProfileRow(AgentProfileField.ROUTINE, settings) { editing = it }
            AgentProfileRow(AgentProfileField.WAKE_AT, settings) { editing = it }
            AgentProfileRow(AgentProfileField.SLEEP_AT, settings) { editing = it }
            AgentProfileRow(AgentProfileField.WORK_HOURS, settings) { editing = it }
            AgentProfileRow(AgentProfileField.CURRENT_CITY, settings) { editing = it }
            AgentProfileRow(AgentProfileField.MEDIA, settings) { editing = it }
            AgentProfileRow(AgentProfileField.LIFE_BIO, settings) { editing = it }
        }
        PersonaCard("生活图库") {
            if (isPrimary) {
                Text(
                    "新动态会参考这些生活设定，时间按手机时区计算。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            ScenerySection(sceneryStore, name = persona.nameOr(stringResource(R.string.app_name)))
            TextButton(
                enabled = !settings.life.isEmpty,
                onClick = { clearLifeConfirm = true },
            ) { Text("清空生活设定") }
        }

        PersonaCard(stringResource(R.string.persona_voice)) {
            val clones by graph.clones.voices.collectAsStateWithLifecycle()
            // 实际音色只看这个角色自己的选择；引擎由运行时按整包解析。
            val runtime = settings.runtime
            val provider = runtime.voiceVendor
            val picked = persona.voice.trim()
            val current = when (provider) {
                // 人设里存的音色只有确实属于这家引擎时才用；
                // 换引擎后残留的旧音色（比如硅基的 speech:）会被换回这一家的默认。
                dev.lily.app.settings.VoiceVendor.DOUBAO ->
                    picked.takeIf { Voices.vendorOf(it) == provider } ?: Voices.doubaoDefault(persona.gender)
                dev.lily.app.settings.VoiceVendor.DOUBAO3 ->
                    picked.takeIf { Voices.vendorOf(it) == provider } ?: Voices.doubao3Default(persona.gender)
                dev.lily.app.settings.VoiceVendor.DEEPSEEK ->
                    picked.takeIf { Voices.vendorOf(it) == provider } ?: Voices.deepseekDefault(persona.gender)
                dev.lily.app.settings.VoiceVendor.SILICONFLOW ->
                    picked.takeIf { Voices.vendorOf(it) == provider } ?: Voices.defaultVoice(persona.gender)
                // 其它家音色 id 各不相同：人设里选的那个就用自己的，没选就用这一家的默认。
                else -> picked.ifBlank { provider.defaultVoice }
            }
            val currentGender = Voices.of(current)?.gender
            if (currentGender != null && persona.gender != Gender.UNSPECIFIED && currentGender != persona.gender) {
                Text(
                    stringResource(R.string.persona_voice_group_changed, currentGender.label),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                TextButton(
                    onClick = {
                        val fallback = when (provider) {
                            dev.lily.app.settings.VoiceVendor.DOUBAO -> Voices.doubaoDefault(persona.gender)
                            dev.lily.app.settings.VoiceVendor.DOUBAO3 -> Voices.doubao3Default(persona.gender)
                            dev.lily.app.settings.VoiceVendor.DEEPSEEK -> Voices.deepseekDefault(persona.gender)
                            else -> Voices.defaultVoice(persona.gender)
                        }
                        update(persona.copy(voice = fallback, voiceChosen = true))
                    },
                    modifier = Modifier.tapTarget(),
                ) { Text("换成${persona.gender.label}声") }
            }
            if (dev.lily.app.voice.VoiceRouting.isClone(current) &&
                !dev.lily.app.voice.VoiceRouting.realtimeSupports(settings.realtime.baseUrl, current)
            ) {
                Text(
                    "克隆音色用于朗读、语音消息与免提通话；实时通话仍用角色自己的音色。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            // 当前音色：抬成一张大卡，一眼看到现在用的是哪一个。
            val (femaleVoices, maleVoices) = Voices.forVendor(provider)
            // 克隆音色只给能用它的那家引擎看：硅基的 speech: uri 在豆包里合成不了，
            // 火山 3.0 的 speaker_id 在 2.0 里也用不了。混在一起只会让人选了个坏音色。
            val cloneVoices = clones
                .filter { it.vendor == provider }
                .map { PickerVoice(it.uri, it.name, null) }
            val currentName = Voices.of(current)?.label?.substringBeforeLast(" ")
                ?: cloneVoices.firstOrNull { it.id == current }?.name
                ?: Voices.label(current)
            val currentSub = buildString {
                append(Voices.of(current)?.gender?.label ?: "克隆音色")
                append(" · ")
                append(provider.displayName)
            }
            // 2.0 的音色在 3.0 没有同名款时会被换成默认音色：必须说出来，并给一个改选入口。
            runtime.voiceNotice(picked)?.let { notice ->
                VoiceNoticeCard(notice) { choosingVoice3 = true }
            }
            VoicePicker(
                female = femaleVoices,
                male = maleVoices,
                clones = cloneVoices,
                current = current,
                currentName = currentName,
                currentSub = currentSub,
                previewing = previewVoice,
                configured = runtime.tts(current, persona.gender).configured,
                onSelect = { update(persona.copy(voice = it, voiceChosen = true)) },
                onNeedTts = { hint = context.getString(R.string.persona_voice_preview_need_tts) },
                onPreview = { id ->
                    if (previewVoice == id) {
                        speaker.stop()
                        previewVoice = null
                    } else {
                        hint = null
                        previewVoice = id
                        // 试听同样走当前引擎，音色按供应商换算，切到豆包后不会再把硅基 id 发过去。
                        val voice = runtime.tts(id, persona.gender)
                        scope.launch {
                            try {
                                val audio = withContext(Dispatchers.IO) { api.speak(voice, PREVIEW_LINE) }
                                withContext(Dispatchers.Main) { speaker.play(audio) { previewVoice = null } }
                            } catch (e: Exception) {
                                previewVoice = null
                                hint = e.message ?: context.getString(R.string.persona_voice_preview_need_tts)
                            }
                        }
                    }
                },
                avatar = { PortraitAvatar(graph, SizeTokens.avatarRow, store = portraitStore) },
            )
            if (choosingVoice3) {
                Voice3PickerDialog(
                    voices = femaleVoices + maleVoices,
                    current = picked,
                    onPick = { id ->
                        choosingVoice3 = false
                        update(persona.copy(voice = id, voiceChosen = true))
                    },
                    onDismiss = { choosingVoice3 = false },
                )
            }
            Column(Modifier.fillMaxWidth().padding(top = Space.sm)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("语速", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Text(
                        String.format(java.util.Locale.ROOT, "%.1f×", speed),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Slider(
                    value = speed,
                    onValueChange = { speed = ((it * 10).roundToInt() / 10f).coerceIn(0.8f, 1.2f) },
                    valueRange = 0.8f..1.2f,
                    steps = 3,
                    onValueChangeFinished = {
                        if (settings.tts.speed != speed) {
                            // 语速两套引擎共用：保存时同时写进硅基与豆包 的配置。
                            if (!save(settings.copy(speechSpeed = speed))) {
                                speed = settings.speechSpeed
                            }
                        }
                    },
                )
                Row(Modifier.fillMaxWidth()) {
                    Text("0.8×", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.weight(1f))
                    Text("1.2×", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (onOpenVoiceClone != null) {
                TextButton(onClick = onOpenVoiceClone, modifier = Modifier.tapTarget()) {
                    Text("声音克隆 · 录制与管理")
                }
            }
            Text(
                stringResource(R.string.persona_voice_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            hint?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
        }

        if (onOpenRelation != null) {
            PersonaCard("关系档案") {
                Text(
                    "共同经历、未完成的话题、习惯打卡与边界，都在关系档案里。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = onOpenRelation, modifier = Modifier.tapTarget()) { Text("打开关系档案") }
            }
        }

        TextButton(onClick = { resetConfirm = true }) { Text(stringResource(R.string.persona_reset)) }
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
    ProfileRow(field.label, field.value(settings).takeIf(String::isNotBlank), onClick = { onEdit(field) })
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
            Modifier.fillMaxWidth().padding(Space.md),
            verticalArrangement = Arrangement.spacedBy(Space.xs),
        ) {
            Text(
                "音色已换成 3.0 的默认款",
                style = MaterialTheme.typography.titleSmall,
                color = palette.accentOnSoft,
            )
            Text(text, style = MaterialTheme.typography.bodySmall, color = palette.accentOnSoft)
            TextButton(onClick = onChoose) { Text("换一个 3.0 音色") }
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
        title = { Text("换一个 3.0 音色") },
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
        confirmButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
