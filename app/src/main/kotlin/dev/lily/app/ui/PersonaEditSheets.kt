package dev.lily.app.ui
import androidx.compose.ui.res.stringResource
import dev.lily.app.R

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.lily.app.AppGraph
import dev.lily.app.persona.Gender
import dev.lily.app.persona.PersonaSettings
import dev.lily.app.portrait.PortraitStore
import java.time.Instant
import java.time.ZoneOffset

/** 主页上可以就地改的块：主页两块、人设页四块。 */
internal enum class HomeEditSheet { BASIC, BIO, SPEECH, CARE, ABOUT, LIFE }

/**
 * 主页的半屏编辑：一次只改一块，保存后由调用方原地更新，页面不跳走。
 *
 * 半屏里才出现输入框；主页始终是展示态。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PersonaEditSheet(
    target: HomeEditSheet,
    persona: PersonaSettings,
    graph: AppGraph,
    portraitStore: PortraitStore,
    onDismiss: () -> Unit,
    onSave: (PersonaSettings) -> Boolean,
) {
    val palette = LocalLilyPalette.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var draft by remember(target, persona) { mutableStateOf(persona) }
    var error by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }
    var showDatePicker by remember { mutableStateOf(false) }
    val pickAvatar = rememberPortraitPicker(graph, portraitStore)
    val bioFocus = remember { FocusRequester() }

    // 简介是唯一需要「进来就能写」的字段，其它半屏不抢键盘。
    LaunchedEffect(target) {
        if (target == HomeEditSheet.BIO) {
            kotlinx.coroutines.delay(240)
            runCatching { bioFocus.requestFocus() }
        }
    }

    val dirty = draft != persona
    fun requestDismiss() {
        if (dirty) confirmDiscard = true else onDismiss()
    }

    val title = when (target) {
        HomeEditSheet.BASIC -> "基本资料"
        HomeEditSheet.BIO -> "一句话"
        HomeEditSheet.SPEECH -> "说话方式"
        HomeEditSheet.CARE -> "在意的事"
        HomeEditSheet.ABOUT -> "其它资料"
        HomeEditSheet.LIFE -> "生活"
    }
    val nameValid = draft.nickname.trim().isNotEmpty() && draft.nickname.trim().length <= PersonaSettings.MAX_NAME

    LilyModalSheet(
        onDismissRequest = ::requestDismiss,
        sheetState = sheetState,
        containerColor = palette.bg,
    ) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().imePadding()
                .heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.72f).dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Space.page)
                .padding(bottom = Space.lg),
            verticalArrangement = Arrangement.spacedBy(Space.lg),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.ink,
                    modifier = Modifier.weight(1f),
                )
                // 保存是这一屏唯一的主操作：反色实心图标按钮，不另设文字按钮。
                LilyIconButton(
                    icon = androidx.compose.material.icons.Icons.Outlined.Check,
                    contentDescription = "保存",
                    tone = IconButtonTone.PRIMARY,
                    enabled = !saving && (target != HomeEditSheet.BASIC || nameValid),
                    onClick = {
                        if (saving || !nameValid) return@LilyIconButton
                        saving = true
                        error = false
                        val ok = onSave(draft.copy(nickname = draft.nickname.trim()))
                        saving = false
                        if (!ok) error = true
                    },
                )
            }

            when (target) {
                HomeEditSheet.BASIC -> {
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = Space.sm),
                        horizontalArrangement = Arrangement.spacedBy(Space.lg),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PortraitAvatar(graph, 56.dp, store = portraitStore)
                        TextButton(onClick = pickAvatar, modifier = Modifier.height(SizeTokens.touchTarget)) {
                            Text(stringResource(R.string.ui_auto_e656beb0bd))
                        }
                    }
                    SheetField(
                        label = "名字",
                        value = draft.nickname,
                        maxLength = PersonaSettings.MAX_NAME,
                        singleLine = true,
                        counter = "${draft.nickname.length}/${PersonaSettings.MAX_NAME}",
                    ) { draft = draft.copy(nickname = it) }
                    SheetLabel("性别")
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                        Gender.entries.forEach { option ->
                            LilyChip(
                                selected = draft.gender == option,
                                onClick = { draft = draft.copy(gender = option) },
                                label = option.label,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    SheetLabel("生日")
                    Row(
                        Modifier.fillMaxWidth().height(SizeTokens.touchTarget)
                            .clickable { showDatePicker = true },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            draft.birthdayDate()?.toString() ?: "未填",
                            style = MaterialTheme.typography.bodyLarge,
                            color = if (draft.birthdayDate() == null) palette.ink2 else palette.ink,
                            modifier = Modifier.weight(1f),
                        )
                        if (draft.birthdayDate() != null) {
                            TextButton(
                                onClick = {
                                    draft = draft.copy(
                                        birthdayYear = null,
                                        birthdayMonth = null,
                                        birthdayDay = null,
                                    )
                                },
                            ) { Text(stringResource(R.string.ui_auto_7b15e5e8e7)) }
                        }
                    }
                    SheetField(
                        label = "家乡",
                        value = draft.hometown,
                        maxLength = 20,
                        singleLine = true,
                    ) { draft = draft.copy(hometown = it) }
                }

                HomeEditSheet.BIO -> {
                    SheetField(
                        label = "一句话",
                        value = draft.bio,
                        maxLength = PersonaSettings.MAX_BIO,
                        multiline = true,
                        minLines = 6,
                        counter = "${draft.bio.length}/${PersonaSettings.MAX_BIO}",
                        modifier = Modifier.focusRequester(bioFocus),
                    ) { draft = draft.copy(bio = it) }
                    SheetHint("这段话会作为人设。")
                }

                HomeEditSheet.SPEECH -> {
                    SheetField(
                        label = "说话方式",
                        value = draft.speechStyle,
                        maxLength = PersonaSettings.MAX_BACKGROUND,
                        multiline = true,
                        minLines = 3,
                    ) { draft = draft.copy(speechStyle = it) }
                    SheetHint("写一两句就够，写多了角色会照着念。")
                }

                HomeEditSheet.CARE -> {
                    SheetField(
                        label = "在意的事",
                        value = draft.lifestyle,
                        maxLength = 60,
                        multiline = true,
                        minLines = 3,
                    ) { draft = draft.copy(lifestyle = it) }
                    SheetHint("回音平时会惦记的东西，比如睡眠、吃饭、散步。")
                }

                HomeEditSheet.ABOUT -> {
                    SheetField("外貌", draft.appearance, PersonaSettings.MAX_BACKGROUND, multiline = true, minLines = 2) {
                        draft = draft.copy(appearance = it)
                    }
                    SheetField("性格", draft.personality, PersonaSettings.MAX_BACKGROUND, multiline = true, minLines = 2) {
                        draft = draft.copy(personality = it)
                    }
                    SheetField("说话", draft.speechStyle, PersonaSettings.MAX_BACKGROUND, multiline = true, minLines = 2) {
                        draft = draft.copy(speechStyle = it)
                    }
                    SheetField("背景", draft.background, PersonaSettings.MAX_BACKGROUND, multiline = true, minLines = 2) {
                        draft = draft.copy(background = it)
                    }
                }

                HomeEditSheet.LIFE -> {
                    SheetField("学历", draft.education, 60, singleLine = true) { draft = draft.copy(education = it) }
                    SheetField("感情", draft.relationshipStatus, 60, singleLine = true) {
                        draft = draft.copy(relationshipStatus = it)
                    }
                    SheetField("生活", draft.lifestyle, 60, singleLine = true) { draft = draft.copy(lifestyle = it) }
                }
            }

            if (error) InlineError("没保存上，再试一次")
            Spacer(Modifier.height(Space.sm))
        }
    }

    if (confirmDiscard) {
        LilyConfirmDialog(
            title = "放弃修改？",
            text = "这次改的内容不会保留。",
            confirmLabel = "放弃",
            dismissLabel = "继续编辑",
            onConfirm = onDismiss,
            onDismiss = { confirmDiscard = false },
        )
    }

    if (showDatePicker) {
        val dateState = rememberDatePickerState(
            initialSelectedDateMillis = draft.birthdayDate()
                ?.atStartOfDay(ZoneOffset.UTC)
                ?.toInstant()
                ?.toEpochMilli(),
        )
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    dateState.selectedDateMillis?.let { millis ->
                        val date = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
                        draft = draft.copy(
                            birthdayYear = date.year,
                            birthdayMonth = date.monthValue,
                            birthdayDay = date.dayOfMonth,
                            fixedAge = null,
                        )
                    }
                    showDatePicker = false
                }) { Text(stringResource(R.string.ui_auto_f526c89937)) }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) { Text(stringResource(R.string.ui_auto_4d0b4688c7)) }
            },
        ) {
            DatePicker(state = dateState)
        }
    }
}

@Composable
private fun SheetLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = LocalLilyPalette.current.ink2,
    )
}

/** 半屏里的一句说明：跟在输入框下面，写清楚「写多少合适」。 */
@Composable
private fun SheetHint(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = LocalLilyPalette.current.ink3,
    )
}

@Composable
private fun SheetField(
    label: String,
    value: String,
    maxLength: Int,
    multiline: Boolean = false,
    minLines: Int = 1,
    singleLine: Boolean = false,
    counter: String? = null,
    modifier: Modifier = Modifier,
    onChange: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        SheetLabel(label)
        LilyTextField(
            value = value,
            onValueChange = { raw -> onChange(raw.take(maxLength)) },
            singleLine = singleLine,
            minLines = if (multiline) minLines else 1,
            maxLines = if (singleLine) 1 else 10,
            textStyle = MaterialTheme.typography.bodyLarge,
            modifier = modifier.fillMaxWidth(),
        )
        if (counter != null) {
            Text(
                counter,
                style = MaterialTheme.typography.labelMedium,
                color = LocalLilyPalette.current.ink2,
            )
        }
    }
}
