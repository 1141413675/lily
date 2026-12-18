package dev.lily.app.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import dev.lily.app.settings.AppSettings
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.lily.api.Skill
import dev.lily.api.SkillProblem
import dev.lily.api.SkillRepository
import dev.lily.app.AppGraph
import dev.lily.app.R
import dev.lily.skills.DirectorySkillRepository
import dev.lily.skills.SkillImporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SkillsState(
    val skills: List<Skill> = emptyList(),
    val problems: List<SkillProblem> = emptyList(),
    val loading: Boolean = true,
    val toggleError: String? = null,
)

class SkillsViewModel(
    private val repository: SkillRepository,
    private val ready: suspend () -> Unit,
    private val onReloaded: (Int, List<SkillProblem>) -> Unit,
) : ViewModel() {
    private val _state = MutableStateFlow(SkillsState())
    val state: StateFlow<SkillsState> = _state.asStateFlow()

    init {
        reload()
    }

    fun reload() {
        _state.update { it.copy(loading = true) }
        viewModelScope.launch {
            ready()
            val result = repository.reload()
            onReloaded(result.skills.count { it.enabled }, result.problems)
            _state.value = SkillsState(result.skills, result.problems, loading = false)
        }
    }

    fun isUserSkill(skill: Skill): Boolean =
        (repository as? DirectorySkillRepository)?.isUserSkill(skill) == true

    fun delete(name: String, onDone: (String) -> Unit) {
        val directory = repository as? DirectorySkillRepository ?: return
        viewModelScope.launch {
            runCatching { directory.deleteUserSkill(name) }
                .onSuccess { result ->
                    _state.update { it.copy(skills = result.skills, problems = result.problems) }
                    onDone(name)
                }
                .onFailure { error ->
                    _state.update {
                        it.copy(toggleError = error.message ?: error.javaClass.simpleName)
                    }
                }
        }
    }

    fun renameTitle(name: String, title: String, onDone: (Boolean) -> Unit) {
        val directory = repository as? DirectorySkillRepository ?: return onDone(false)
        viewModelScope.launch {
            runCatching { directory.renameTitle(name, title) }
                .onSuccess { result ->
                    _state.update { it.copy(skills = result.skills, problems = result.problems) }
                    onDone(true)
                }
                .onFailure { error ->
                    _state.update {
                        it.copy(toggleError = error.message ?: error.javaClass.simpleName)
                    }
                    onDone(false)
                }
        }
    }

    fun setEnabled(name: String, enabled: Boolean) {
        val directory = repository as? DirectorySkillRepository ?: return
        viewModelScope.launch {
            runCatching { directory.setEnabled(name, enabled) }
                .onSuccess { result ->
                    _state.update { it.copy(skills = result.skills, problems = result.problems) }
                }
                .onFailure { error ->
                    _state.update {
                        it.copy(toggleError = error.message ?: error.javaClass.simpleName)
                    }
                }
        }
    }
}

/** 设计稿的 44×26 开关；整行负责点击，这里只呈现状态。 */
@Composable
private fun SkillSwitch(checked: Boolean) {
    val palette = LocalLilyPalette.current
    val offset by animateDpAsState(if (checked) 21.dp else 3.dp, label = "skill-switch")
    Box(
        Modifier.width(44.dp).height(26.dp)
            .background(if (checked) palette.ink else palette.surface3, CircleShape),
    ) {
        Box(
            Modifier.offset(x = offset, y = 3.dp).size(20.dp)
                .background(palette.surface, CircleShape),
        )
    }
}

@Composable
fun SkillsScreen(graph: AppGraph, onBack: (() -> Unit)? = null) {
    val context = LocalContext.current
    val vm = viewModel { SkillsViewModel(graph.skills, { graph.startup.await() }, graph::logSkillProblems) }
    val state by vm.state.collectAsStateWithLifecycle()
    val palette = LocalLilyPalette.current
    val scope = rememberCoroutineScope()
    var importing by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var importError by remember { mutableStateOf<String?>(null) }
    var selectedName by remember { mutableStateOf<String?>(null) }
    var pendingDelete by remember { mutableStateOf<Skill?>(null) }
    val selected = state.skills.firstOrNull { it.name == selectedName }
    val selectedUserSkill = selected?.let { vm.isUserSkill(it) } == true

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null || importing) return@rememberLauncherForActivityResult
        importing = true
        notice = null
        importError = null
        scope.launch {
            val result = runCatching {
                kotlinx.coroutines.withContext(Dispatchers.IO) {
                    val name = context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                        val index = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                        if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
                    }
                    SkillImporter.import(graph.skillsDir, name) {
                        context.contentResolver.openInputStream(uri)
                    }
                }
            }
            importing = false
            result.onSuccess {
                notice = context.getString(R.string.skills_installed, it.name)
                vm.reload()
            }.onFailure {
                importError = context.getString(
                    R.string.skills_install_failed,
                    it.message ?: it.javaClass.simpleName,
                )
            }
        }
    }

    LilySubpage(
        title = stringResource(R.string.skills_title),
        onBack = onBack,
    ) {
        // 「替你操作手机」的预算跟着技能放：技能决定做什么，这里决定一次最多走几步。
        // 它是 agent 跑手机任务时的上限，跟「怎么说话」无关，所以不放在对话页。
        val appSettings by graph.settings.settings.collectAsStateWithLifecycle()
        var stepsText by remember(appSettings.maxSteps) { mutableStateOf(appSettings.maxSteps.toString()) }
        LilySection("操作手机") {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = Space.page, vertical = Space.sm),
                verticalArrangement = Arrangement.spacedBy(Space.sm),
            ) {
                LilyTextField(
                    value = stepsText,
                    onValueChange = { raw ->
                        stepsText = raw.filter { it.isDigit() }.take(3)
                        stepsText.toIntOrNull()
                            ?.takeIf { it in AppSettings.MAX_STEPS_RANGE }
                            ?.let { n -> graph.settings.save(graph.settings.current.copy(maxSteps = n)) }
                    },
                    label = { Text(stringResource(R.string.settings_max_steps)) },
                    isError = stepsText.toIntOrNull()?.let { it in AppSettings.MAX_STEPS_RANGE } != true,
                    supportingText = { Text(stringResource(R.string.ui_auto_88fd31275e)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                )
                SettingsRow(
                    title = stringResource(R.string.settings_learn),
                    trailing = {
                        LilySwitch(checked = appSettings.learnFromSuccess) {
                            graph.settings.save(graph.settings.current.copy(learnFromSuccess = it))
                        }
                    },
                )
            }
        }
        if (state.loading) {
            // §8：不知道要多久的忙用转圈弧，不造新的进度条动效。
            Column(Modifier.fillMaxWidth().padding(horizontal = Space.page, vertical = Space.sm)) {
                SpinningArc(description = "正在读取技能")
            }
        }
        if (!state.loading && state.skills.isEmpty()) {
            LilyEmptyState(
                stringResource(R.string.skills_empty),
                Modifier.fillMaxWidth().padding(horizontal = Space.page, vertical = Space.xl),
            )
        }
        if (state.skills.isNotEmpty()) {
            LilySection("已装 ${state.skills.size} 个") {
                LilyList {
                    state.skills.forEach { skill ->
                        LilyRow(
                            title = skill.displayTitle,
                            subtitle = if (skill.enabled) {
                                skill.description.ifBlank { null }
                            } else {
                                stringResource(R.string.skills_disabled_description)
                            },
                            showChevron = true,
                            onClick = { selectedName = skill.name },
                            trailing = {
                                Box(
                                    Modifier.padding(horizontal = Space.xs, vertical = Space.sm)
                                        .clickable(
                                            role = Role.Switch,
                                            onClickLabel = skill.displayTitle,
                                        ) { vm.setEnabled(skill.name, !skill.enabled) },
                                ) {
                                    SkillSwitch(checked = skill.enabled)
                                }
                            },
                        )
                    }
                }
            }
        }
        LilySection {
            LilyList {
                LilyRow(
                    title = stringResource(R.string.skills_install),
                    subtitle = if (importing) {
                        stringResource(R.string.skills_installing)
                    } else {
                        stringResource(R.string.skills_install_hint)
                    },
                    showChevron = false,
                    onClick = if (importing) null else {
                        { picker.launch(arrayOf("application/zip", "text/markdown", "text/plain", "application/octet-stream")) }
                    },
                    leading = {
                        Icon(
                            Icons.Outlined.Download,
                            contentDescription = null,
                            tint = palette.ink2,
                            modifier = Modifier.size(IconSize.lg),
                        )
                    },
                )
            }
        }
        LilySection {
            LilyTextButton(
                text = stringResource(R.string.skills_reload),
                onClick = vm::reload,
                enabled = !state.loading,
            )
        }
        notice?.let {
            SettingsNote(it, Modifier.padding(horizontal = Space.page))
        }
        importError?.let {
            LilyErrorNotice(it, Modifier.padding(horizontal = Space.page))
        }
        state.toggleError?.let {
            LilyErrorNotice(
                stringResource(R.string.skills_toggle_failed, it),
                Modifier.padding(horizontal = Space.page),
            )
        }
        if (state.problems.isNotEmpty()) {
            LilySection(stringResource(R.string.skills_problems)) {
                Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                    state.problems.forEach { p ->
                        LilyCard(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(Space.lg), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(p.message, color = palette.ink, fontSize = TypeScale.body.size, lineHeight = TypeScale.body.line)
                                // §6：文件路径与行号不外抛，细节进详情页。
                                Text(
                                    "来自技能文件夹",
                                    color = palette.ink3,
                                    fontSize = TypeScale.caption.size,
                                    lineHeight = TypeScale.caption.line,
                                )
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(Space.xxl))
    }

    selected?.let { skill ->
        SkillDetailsSheet(
            skill = skill,
            userSkill = selectedUserSkill,
            onDismiss = { selectedName = null },
            onToggle = { vm.setEnabled(skill.name, !skill.enabled) },
            onRename = { title, done -> vm.renameTitle(skill.name, title) { done(it) } },
            onDelete = {
                selectedName = null
                pendingDelete = skill
            },
        )
    }

    pendingDelete?.let { skill ->
        ConfirmDangerDialog(
            title = stringResource(R.string.skills_delete_title, skill.displayTitle),
            text = stringResource(R.string.skills_delete_text),
            confirmLabel = stringResource(R.string.skills_delete),
            onConfirm = {
                vm.delete(skill.name) { name ->
                    notice = context.getString(R.string.skills_deleted, name)
                }
                pendingDelete = null
            },
            onDismiss = { pendingDelete = null },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SkillDetailsSheet(
    skill: Skill,
    userSkill: Boolean,
    onDismiss: () -> Unit,
    onToggle: () -> Unit,
    onRename: (String, (Boolean) -> Unit) -> Unit,
    onDelete: () -> Unit,
) {
    val palette = LocalLilyPalette.current
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var editingName by remember(skill.name) { mutableStateOf(false) }
    var titleDraft by remember(skill.title) { mutableStateOf(skill.title) }
    var savingName by remember { mutableStateOf(false) }
    var nameError by remember { mutableStateOf<String?>(null) }

    LilyModalSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.bg,
    ) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Space.page, vertical = Space.lg),
            verticalArrangement = Arrangement.spacedBy(Space.lg),
        ) {
            Text(
                skill.displayTitle,
                style = MaterialTheme.typography.titleLarge,
                color = palette.ink,
            )
            DetailRow(stringResource(R.string.skills_internal_id), skill.name)
            DetailRow(
                stringResource(if (userSkill) R.string.skills_source_user else R.string.skills_source_builtin),
                stringResource(
                    if (userSkill) R.string.skills_source_user_detail else R.string.skills_source_builtin_detail,
                ),
            )
            DetailRow(
                stringResource(R.string.skills_channel),
                stringResource(
                    when (skill.channel) {
                        dev.lily.api.SkillChannel.CHAT -> R.string.skills_channel_chat
                        dev.lily.api.SkillChannel.GUI,
                        dev.lily.api.SkillChannel.DEEPLINK,
                        dev.lily.api.SkillChannel.DEEPLINK_THEN_GUI,
                        -> R.string.skills_channel_gui
                        else -> R.string.skills_channel_other
                    },
                ),
            )
            DetailRow(stringResource(R.string.skills_allowed_apps), skill.apps.joinToString("、").ifBlank { null })
            DetailRow(stringResource(R.string.skills_confirm_before), skill.confirmBefore.joinToString("、").ifBlank { null })
            DetailRow(stringResource(R.string.skills_memory_refs), skill.memoryRefs.joinToString("、").ifBlank { null })

            HorizontalDivider(color = palette.line)
            Text(
                stringResource(R.string.skills_description),
                style = MaterialTheme.typography.titleMedium,
                color = palette.ink,
            )
            Text(skill.description, color = palette.ink2, fontSize = TypeScale.body.size, lineHeight = TypeScale.body.line)

            Text(
                stringResource(R.string.skills_instructions),
                style = MaterialTheme.typography.titleMedium,
                color = palette.ink,
            )
            LilyCard(Modifier.fillMaxWidth()) {
                Text(
                    skill.instructions.ifBlank { stringResource(R.string.skills_detail_empty) },
                    color = palette.ink2,
                    fontSize = TypeScale.caption.size,
                    lineHeight = TypeScale.caption.line,
                    modifier = Modifier.padding(Space.lg),
                )
            }

            HorizontalDivider(color = palette.line)
            SettingsRow(
                title = stringResource(R.string.skills_enabled_description),
                trailing = { SkillSwitch(checked = skill.enabled) },
                onClick = onToggle,
            )

            if (editingName) {
                LilyTextField(
                    value = titleDraft,
                    onValueChange = { if (it.length <= 40) titleDraft = it },
                    label = { Text(stringResource(R.string.skills_rename_title)) },
                    supportingText = {
                        Text(nameError ?: stringResource(R.string.skills_rename_hint))
                    },
                    isError = nameError != null,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                InlineActions {
                    LilyTextButton(
                        text = stringResource(R.string.cancel),
                        onClick = { editingName = false },
                    )
                    LilyTextButton(
                        text = stringResource(R.string.skills_rename_save),
                        enabled = !savingName,
                        onClick = {
                            savingName = true
                            nameError = null
                            onRename(titleDraft) { ok ->
                                savingName = false
                                if (ok) {
                                    editingName = false
                                } else {
                                    nameError = context.getString(R.string.skills_rename_error)
                                }
                            }
                        },
                    )
                }
            } else {
                LilyTextButton(
                    text = stringResource(R.string.skills_rename_title),
                    onClick = {
                        titleDraft = skill.title
                        editingName = true
                    },
                )
            }

            if (userSkill) {
                LilyDangerTextButton(
                    text = stringResource(R.string.skills_delete),
                    onClick = onDelete,
                )
            }
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String?) {
    val palette = LocalLilyPalette.current
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Space.lg),
    ) {
        Text(
            label,
            color = palette.ink3,
            fontSize = TypeScale.caption.size,
            modifier = Modifier.weight(0.36f),
        )
        Text(
            value ?: stringResource(R.string.skills_detail_empty),
            color = palette.ink2,
            fontSize = TypeScale.caption.size,
            lineHeight = TypeScale.caption.line,
            modifier = Modifier.weight(0.64f),
        )
    }
}
