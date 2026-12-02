package dev.lily.app.ui

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForwardIos
import androidx.compose.material.icons.outlined.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.rememberAsyncImagePainter
import dev.lily.app.AppGraph
import dev.lily.app.persona.Gender
import dev.lily.app.persona.PersonaSettings
import dev.lily.app.persona.Voices
import dev.lily.app.settings.VoiceVendor
import dev.lily.app.voice.Speaker
import dev.lily.app.voice.VoiceApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 新角色：全屏五件事——头像、名字、性别、声音、人设。
 *
 * 只取必须的一层，其余留给之后在「更多设置」里慢慢补；建完直接进聊天，不落设置长页。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CreateAgentScreen(
    graph: AppGraph,
    existingNames: List<String>,
    onBack: () -> Unit,
    onCreate: (PersonaSettings, File?) -> Boolean,
) {
    val palette = LocalLilyPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    val provider = dev.lily.app.settings.RuntimeCapabilities(settings).voiceVendor

    var name by rememberSaveable { mutableStateOf("") }
    var gender by rememberSaveable { mutableStateOf(Gender.UNSPECIFIED) }
    var voiceId by rememberSaveable { mutableStateOf("") }
    var voiceChosen by rememberSaveable { mutableStateOf(false) }
    var bio by rememberSaveable { mutableStateOf("") }
    var avatarPath by rememberSaveable { mutableStateOf<String?>(null) }
    var creating by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }
    var voiceSheet by remember { mutableStateOf(false) }
    var previewVoice by remember { mutableStateOf<String?>(null) }
    var voiceHint by remember { mutableStateOf<String?>(null) }

    val speaker = remember { Speaker(File(context.cacheDir, "voice").apply { mkdirs() }) }
    val api = remember { VoiceApi() }
    DisposableEffect(speaker) { onDispose { speaker.stop() } }

    val focusRequester = remember { FocusRequester() }
    // 等一帧再聚焦：页面刚组合时输入框还没挂上，直接 requestFocus 会抛异常。
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(120)
        runCatching { focusRequester.requestFocus() }
    }

    fun defaultVoice(gender: Gender): String = when (provider) {
        VoiceVendor.DOUBAO -> Voices.doubaoDefault(gender)
        VoiceVendor.DOUBAO3 -> Voices.doubao3Default(gender)
        VoiceVendor.DEEPSEEK -> Voices.deepseekDefault(gender)
        VoiceVendor.SILICONFLOW -> Voices.defaultVoice(gender)
        else -> provider.defaultVoice
    }

    val effectiveVoice = voiceId.trim().ifBlank { defaultVoice(gender) }
    val voiceOption = Voices.of(effectiveVoice)
    val voiceName = voiceOption?.label ?: Voices.label(effectiveVoice)
    val voiceSub = buildString {
        append(
            when (voiceOption?.gender) {
                Gender.FEMALE -> "女声"
                Gender.MALE -> "男声"
                Gender.UNSPECIFIED -> "不指定"
                null -> "克隆音色"
            },
        )
        append(" · ")
        append(provider.displayName)
        if (!voiceChosen) append("（默认）")
    }

    val trimmedName = name.trim()
    val duplicate = trimmedName.isNotEmpty() && existingNames.any { it == trimmedName }
    val dirty = trimmedName.isNotEmpty() || gender != Gender.UNSPECIFIED || voiceId.isNotBlank() ||
        bio.isNotBlank() || avatarPath != null

    fun cleanupTemp() {
        avatarPath?.let { runCatching { File(it).delete() } }
    }

    fun requestBack() {
        if (dirty) confirmDiscard = true else onBack()
    }
    BackHandler(onBack = ::requestBack)

    fun submit() {
        if (creating || trimmedName.isEmpty()) return
        creating = true
        saveError = false
        speaker.stop()
        val ok = onCreate(
            PersonaSettings(
                nickname = trimmedName,
                gender = gender,
                voice = voiceId,
                voiceChosen = voiceChosen,
                bio = bio.trim(),
            ),
            avatarPath?.let(::File),
        )
        creating = false
        if (ok) cleanupTemp() else saveError = true
    }

    // 相册选图：先裁成方图放进缓存，创建成功后再写进这个角色的头像目录。
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val path = withContext(Dispatchers.IO) {
                runCatching {
                    val square = decodeSquare(context, uri, 512)
                    val tmp = File(context.cacheDir, "new-agent-${System.currentTimeMillis()}.jpg")
                    tmp.outputStream().use { out -> square.compress(Bitmap.CompressFormat.JPEG, 92, out) }
                    tmp.absolutePath
                }.getOrNull()
            }
            if (path != null) {
                val previous = avatarPath
                avatarPath = path
                previous?.takeIf { it != path }?.let { runCatching { File(it).delete() } }
            }
        }
    }

    if (confirmDiscard) {
        LilyConfirmDialog(
            title = "放弃这次填写？",
            text = "填过的内容不会保留。",
            confirmLabel = "放弃",
            dismissLabel = "继续填写",
            onConfirm = {
                speaker.stop()
                cleanupTemp()
                onBack()
            },
            onDismiss = { confirmDiscard = false },
        )
    }

    if (voiceSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        val clones by graph.clones.voices.collectAsStateWithLifecycle()
        val (femaleVoices, maleVoices) = Voices.forVendor(provider)
        val cloneVoices = clones
            .filter { it.vendor == provider }
            .map { PickerVoice(it.uri, it.name, null) }
        ModalBottomSheet(
            onDismissRequest = { voiceSheet = false },
            sheetState = sheetState,
            containerColor = palette.bg,
        ) {
            Column(
                Modifier.fillMaxWidth().navigationBarsPadding()
                    .heightIn(max = 560.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = Space.page, vertical = Space.md),
            ) {
                Text(
                    "声音",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.ink,
                )
                Spacer(Modifier.height(Space.md))
                VoicePicker(
                    female = femaleVoices,
                    male = maleVoices,
                    clones = cloneVoices,
                    current = effectiveVoice,
                    currentName = voiceName,
                    currentSub = voiceSub,
                    previewing = previewVoice,
                    configured = dev.lily.app.settings.RuntimeCapabilities(settings).tts(voiceId, gender).configured,
                    onSelect = {
                        voiceId = it
                        voiceChosen = true
                        voiceSheet = false
                    },
                    onNeedTts = { voiceHint = "还没配好声音，可以先选，之后在设置里补上。" },
                    onPreview = { id ->
                        if (previewVoice == id) {
                            speaker.stop()
                            previewVoice = null
                        } else {
                            voiceHint = null
                            previewVoice = id
                            val voice = dev.lily.app.settings.RuntimeCapabilities(settings).tts(id, gender)
                            scope.launch {
                                try {
                                    val audio = withContext(Dispatchers.IO) { api.speak(voice, PREVIEW_LINE_CREATE) }
                                    withContext(Dispatchers.Main) { speaker.play(audio) { previewVoice = null } }
                                } catch (e: Exception) {
                                    previewVoice = null
                                    voiceHint = e.message ?: "还没配好声音，可以先选，之后在设置里补上。"
                                }
                            }
                        }
                    },
                    avatar = {
                        Box(Modifier.size(SizeTokens.avatarRow).clip(CircleShape)) {
                            AvatarPreview(avatarPath, Modifier.fillMaxSize())
                        }
                    },
                )
                voiceHint?.let {
                    Spacer(Modifier.height(Space.sm))
                    InlineError(it)
                }
            }
        }
    }

    Column(Modifier.fillMaxSize().background(palette.surface)) {
        LilyTopBar(title = "新角色", onBack = ::requestBack, divider = true)
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState())
                .padding(horizontal = Space.page),
            verticalArrangement = Arrangement.spacedBy(Space.lg),
        ) {
            Spacer(Modifier.height(Space.md))
            // ── 头像 ──
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier.size(96.dp).clip(CircleShape)
                        .then(Modifier.clickable {
                            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        }),
                ) {
                    AvatarPreview(avatarPath, Modifier.fillMaxSize())
                }
                Box(
                    Modifier.width(96.dp).height(SizeTokens.touchTarget)
                        .clickable {
                            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "换一张",
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.ink2,
                    )
                }
            }

            // ── 名字 ──
            FieldLabel("名字")
            LilyTextField(
                value = name,
                onValueChange = { raw ->
                    name = raw.replace('\n', ' ').replace('\r', ' ').take(PersonaSettings.MAX_NAME)
                    saveError = false
                },
                placeholder = { Text("叫什么名字", style = MaterialTheme.typography.bodyLarge, color = palette.ink3) },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge,
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    imeAction = ImeAction.Done,
                    keyboardType = KeyboardType.Text,
                ),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(
                    onDone = { if (trimmedName.isNotEmpty()) submit() },
                ),
                modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
            )
            Text(
                "${name.length}/${PersonaSettings.MAX_NAME}",
                style = MaterialTheme.typography.labelMedium,
                color = palette.ink2,
                modifier = Modifier.fillMaxWidth(),
            )
            if (duplicate) {
                Text(
                    "已经有一个「$trimmedName」",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.ink2,
                )
            }

            // ── 性别 ──
            FieldLabel("性别")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                Gender.entries.forEach { option ->
                    LilyChip(
                        selected = gender == option,
                        onClick = { gender = option },
                        label = option.label,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            Text(
                "只影响默认音色，称呼一律用名字",
                style = MaterialTheme.typography.bodySmall,
                color = palette.ink2,
            )

            // ── 声音 ──
            Row(
                Modifier.fillMaxWidth().heightIn(min = SizeTokens.rowDouble)
                    .clickable { voiceSheet = true }
                    .padding(vertical = Space.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                    Text("声音", style = MaterialTheme.typography.bodyLarge, color = palette.ink)
                    Text(
                        if (dev.lily.app.settings.RuntimeCapabilities(settings).tts(voiceId, gender).configured) "$voiceName · $voiceSub" else "还没配好声音",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.ink2,
                    )
                }
                Box(
                    Modifier.size(SizeTokens.touchTarget).clickable {
                        if (!dev.lily.app.settings.RuntimeCapabilities(settings).tts(voiceId, gender).configured) return@clickable
                        if (previewVoice != null) {
                            speaker.stop()
                            previewVoice = null
                            return@clickable
                        }
                        previewVoice = effectiveVoice
                        val voice = dev.lily.app.settings.RuntimeCapabilities(settings).tts(effectiveVoice, gender)
                        scope.launch {
                            try {
                                val audio = withContext(Dispatchers.IO) { api.speak(voice, PREVIEW_LINE_CREATE) }
                                withContext(Dispatchers.Main) { speaker.play(audio) { previewVoice = null } }
                            } catch (e: Exception) {
                                previewVoice = null
                                voiceHint = e.message ?: "还没配好声音"
                            }
                        }
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    if (previewVoice != null) {
                        PulsingDots(color = palette.accent, dotSize = 5.dp, gap = 3.dp, description = "正在试听")
                    } else {
                        Icon(
                            Icons.Outlined.VolumeUp,
                            contentDescription = "试听",
                            tint = palette.accent,
                            modifier = Modifier.size(IconSize.md),
                        )
                    }
                }
                Icon(
                    Icons.AutoMirrored.Outlined.ArrowForwardIos,
                    contentDescription = null,
                    tint = palette.ink2,
                    modifier = Modifier.size(IconSize.sm),
                )
            }

            // ── 人设 ──
            FieldLabel("人设")
            LilyTextField(
                value = bio,
                onValueChange = { bio = it.take(PersonaSettings.MAX_BIO) },
                placeholder = {
                    Text(
                        "写性格、说话方式、经历。可以留空。",
                        style = MaterialTheme.typography.bodyLarge,
                        color = palette.ink2,
                    )
                },
                textStyle = MaterialTheme.typography.bodyLarge,
                minLines = 5,
                maxLines = 10,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(Space.md))
        }

        // ── 底部：唯一实心主色按钮 ──
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().imePadding()
                .padding(horizontal = Space.page, vertical = Space.md),
            verticalArrangement = Arrangement.spacedBy(Space.sm),
        ) {
            Text(
                "其余的，以后慢慢补。",
                style = MaterialTheme.typography.bodySmall,
                color = palette.ink2,
            )
            if (saveError) InlineError("没保存上，再试一次")
            Button(
                onClick = ::submit,
                enabled = trimmedName.isNotEmpty() && !creating,
                shape = RoundedCornerShape(Radius.pill),
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.accent,
                    contentColor = palette.accentInk,
                    disabledContainerColor = palette.surface2,
                    disabledContentColor = palette.ink3,
                ),
                modifier = Modifier.fillMaxWidth().height(SizeTokens.rowSingle),
            ) {
                if (creating) {
                    SpinningArc(
                        modifier = Modifier.size(IconSize.sm),
                        strokeWidth = SizeTokens.hairline,
                        color = palette.accentInk,
                        description = "正在创建角色",
                    )
                } else {
                    Text("创建", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun FieldLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = LocalLilyPalette.current.ink2,
    )
}

/** 头像预览：选了图显示图，没选显示与其他页面一致的渐变剪影。 */
@Composable
private fun AvatarPreview(path: String?, modifier: Modifier = Modifier) {
    if (path == null) {
        Box(modifier) { PortraitSilhouette(Modifier.fillMaxSize()) }
        return
    }
    val painter = rememberAsyncImagePainter(model = File(path))
    Image(
        painter = painter,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = modifier,
    )
}

/** 试听固定同一句，换音色时听到的差异只来自音色本身。 */
private const val PREVIEW_LINE_CREATE = "今天有点累，不过看到你就好了。"
