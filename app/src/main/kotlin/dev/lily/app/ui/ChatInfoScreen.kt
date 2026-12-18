package dev.lily.app.ui
import dev.lily.app.setAgentBlocked
import dev.lily.app.trashAgent

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForwardIos
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.lily.app.AppGraph
import dev.lily.app.R
import dev.lily.app.feed.FeedStore
import dev.lily.app.persona.AgentDirectory
import dev.lily.app.persona.Voices
import dev.lily.app.relationship.ProactiveDecision
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/**
 * 角色的唯一「Hub」：所有角色级设置都在这一页，按六组排。
 *
 * 1. 角色卡：整卡可点，进只读主页；2. 角色：人设 / 声音 / 口头禅 / 背景；
 * 3. 陪伴与回忆：关系 / 记忆 / 做梦 / 通话记录；4. 内容：照片 / 她的动态 / 外貌参考图；
 * 5. 对话与通知：允许她发图 / 主动消息 / 免打扰时段 / 我的人设；6. 危险区：拉黑 / 删除角色。
 *
 * 聊天记录搜索是动作不是设置，放在顶栏 action；设置项一项只有一处控件，
 * 原来的「陪伴」「角色设置」两个中间页已经并进来，不再保留重复入口。
 */
@Composable
internal fun ChatInfoScreen(
    graph: AppGraph,
    conversation: AppGraph.Conversation,
    onBack: () -> Unit,
    /** 只读主页：点角色卡进入。 */
    onOpenHome: () -> Unit,
    onOpenPersona: () -> Unit,
    onOpenVoice: () -> Unit,
    onOpenCatchphrases: () -> Unit,
    onOpenBackground: () -> Unit,
    onOpenRelation: () -> Unit,
    onOpenMemory: () -> Unit,
    onOpenDream: () -> Unit,
    onOpenCallRecords: () -> Unit,
    onOpenPhotos: () -> Unit,
    onOpenPosts: () -> Unit,
    onOpenAppearanceRefs: () -> Unit,
    onOpenMyPersonas: () -> Unit,
    /** 角色在「最近删除」时的恢复动作：和今天、聊天、动态同一个。 */
    onRestore: () -> Unit,
    onDeleted: () -> Unit,
) {
    val palette = LocalLilyPalette.current
    val settings by conversation.effectiveSettings.collectAsStateWithLifecycle()
    val profile = settings.persona
    val name = profile.nameOr(stringResource(R.string.app_name))
    val relationship by conversation.relationship.state.collectAsStateWithLifecycle()
    val catchphraseStore = remember(conversation.id) { graph.catchphrasesFor(conversation.id) }
    val catchphrases by catchphraseStore.entries.collectAsStateWithLifecycle()
    val myPersonaSelections by MyPersonaStore.selections.collectAsStateWithLifecycle()
    val myPersona = MyPersonaStore.get(myPersonaSelections[conversation.id])
    val primaryState by graph.agentDirectory.primary.collectAsStateWithLifecycle()
    val blocked = conversation.id == AgentDirectory.PRIMARY_ID && primaryState.blocked
    val voiceLabel = remember(profile.voice) {
        Voices.of(profile.voice.trim())?.label?.substringBeforeLast(" ").orEmpty().ifBlank { "默认" }
    }
    // 内容组：照片来自她生成的图与动态配图，动态只数她发的，参考图跟随角色。
    val posts by graph.feedStore.posts.collectAsStateWithLifecycle()
    val herPosts = remember(posts) { posts.filter { it.author == FeedStore.AUTHOR_HER } }
    val album = remember(posts, conversation) { roleAlbum(conversation, posts) }
    val refs by conversation.appearanceRefs.refs.collectAsStateWithLifecycle()

    val scope = rememberCoroutineScope()
    var confirming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var deleteError by remember { mutableStateOf<String?>(null) }
    var memoryCount by remember { mutableStateOf<Int?>(null) }
    var dreamCount by remember { mutableStateOf<Int?>(null) }
    var callCount by remember { mutableStateOf<Int?>(null) }
    var editingQuiet by remember { mutableStateOf(false) }
    // 聊天记录搜索只搜这一处对话，入口在顶栏。
    var searching by rememberSaveable { mutableStateOf(false) }
    val items by conversation.session.items.collectAsStateWithLifecycle()

    LaunchedEffect(conversation.id) {
        memoryCount = runCatching {
            withContext(Dispatchers.IO) { conversation.memory.list().size }
        }.getOrDefault(0)
        dreamCount = runCatching {
            withContext(Dispatchers.IO) {
                conversation.dreamStore.days().firstOrNull()?.items?.count { it.applied || it.selected } ?: 0
            }
        }.getOrDefault(0)
        callCount = runCatching {
            withContext(Dispatchers.IO) { conversation.callLogs.list().size }
        }.getOrDefault(0)
    }

    if (searching) {
        ChatSearchScreen(
            items = items,
            speakerName = name,
            onBack = { searching = false },
            onPick = { searching = false },
        )
        return
    }

    // 角色已经进了「最近删除」：Hub 也只显示同一张降级卡，不给任何可写入口。
    val deletedAt = primaryState.deletedAt
    if (deletedAt != null) {
        LilySubpage(title = "角色", onBack = onBack) {
            DeletedAgentCard(name = name, deletedAt = deletedAt, onRestore = onRestore)
            Spacer(Modifier.height(Space.group))
        }
        return
    }

    LilySubpage(
        title = "角色",
        onBack = onBack,
        action = {
            LilyIconButton(
                icon = Icons.Outlined.Search,
                contentDescription = "搜索聊天记录",
                onClick = { searching = true },
                iconSize = IconSize.md,
            )
        },
    ) {
        // 角色卡：整卡可点，进只读主页；主页上不再放任何设置入口。
        LilySection {
            LilyCard(
                Modifier.fillMaxWidth().clickable(onClick = onOpenHome),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(Space.xl),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.xl),
                ) {
                    PortraitAvatar(graph, SizeTokens.avatarRow, store = conversation.portrait)
                    Column(Modifier.weight(1f)) {
                        Text(
                            name,
                            color = palette.ink,
                            fontSize = TypeScale.headline.size,
                            lineHeight = TypeScale.headline.line,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            profile.bio.trim().ifBlank { "还没写一句话" },
                            color = palette.ink3,
                            fontSize = TypeScale.caption.size,
                            lineHeight = TypeScale.caption.line,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                        // 统计只报事实；没读出来就显示「—」，不显示 0。
                        Text(
                            "陪伴 ${relationship?.let { "${it.daysKnown(LocalDate.now())} 天" } ?: "— 天"}" +
                                " · 记忆 ${memoryCount?.let { "$it 条" } ?: "— 条"}",
                            color = palette.ink3,
                            fontSize = TypeScale.caption.size,
                            lineHeight = TypeScale.caption.line,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = Space.xs),
                        )
                    }
                    Icon(
                        Icons.AutoMirrored.Outlined.ArrowForwardIos,
                        contentDescription = null,
                        tint = palette.ink3,
                        modifier = Modifier.size(IconSize.sm),
                    )
                }
            }
        }

        LilySection("角色") {
            LilyList {
                LilyRow("人设", subtitle = "昵称、性格、说话方式", onClick = onOpenPersona)
                LilyRow("声音", subtitle = "音色、语速、克隆声音", value = voiceLabel, onClick = onOpenVoice)
                LilyRow(
                    "口头禅",
                    subtitle = "她常说的话，会带进语气",
                    value = "${catchphrases.count { it.enabled }} 句",
                    onClick = onOpenCatchphrases,
                )
                LilyRow("背景", subtitle = "聊天页的背景图", onClick = onOpenBackground)
            }
        }

        LilySection("陪伴与回忆") {
            LilyList {
                LilyRow(
                    "关系",
                    subtitle = "称呼、共享、话题与边界",
                    value = relationship?.let { "第 ${it.daysKnown(LocalDate.now())} 天" },
                    onClick = onOpenRelation,
                )
                LilyRow("记忆", subtitle = "她记住的事", value = memoryCount?.let { "$it 条" } ?: "—", onClick = onOpenMemory)
                LilyRow(
                    "做梦",
                    subtitle = "夜里整理白天的事",
                    value = dreamCount?.takeIf { it > 0 }?.let { "今天 $it 条" },
                    onClick = onOpenDream,
                )
                LilyRow(
                    "通话记录",
                    subtitle = "听过的每一句",
                    value = callCount?.let { "$it 次" } ?: "—",
                    onClick = onOpenCallRecords,
                )
            }
        }

        LilySection("内容") {
            LilyList {
                LilyRow("照片", subtitle = "她生成的照片", value = "${album.size} 张", onClick = onOpenPhotos)
                LilyRow("她的动态", subtitle = "她发过的动态", value = "${herPosts.size} 条", onClick = onOpenPosts)
                LilyRow(
                    "外貌参考图",
                    subtitle = "生图时保持长相一致",
                    value = "${refs.size} 张",
                    onClick = onOpenAppearanceRefs,
                )
            }
        }

        LilySection("对话与通知") {
            LilyList {
                // 发图是**每个角色自己的**开关；全局默认在「我的 → 发图设置」改。
                val override = conversation.imagesEnabledOverride()
                val globalDefault = graph.settings.current.image.enabled
                LilyRow(
                    "允许${name}发图",
                    subtitle = "只对这个角色生效，默认跟随全局",
                    showChevron = false,
                    trailing = {
                        LilySwitch(
                            checked = override ?: globalDefault,
                            onCheckedChange = { on -> conversation.setImagesEnabled(on) },
                        )
                    },
                )
                LilyRow(
                    "主动消息",
                    subtitle = "她会不会自己找你说话",
                    showChevron = false,
                    trailing = {
                        LilySwitch(
                            checked = settings.relation.proactive,
                            onCheckedChange = { on ->
                                conversation.saveRelation(settings.relation.copy(proactive = on))
                            },
                        )
                    },
                )
                LilyRow(
                    "免打扰时段",
                    subtitle = "这段时间她不会主动找你",
                    value = "${settings.relation.quietStart} – ${settings.relation.quietEnd}",
                    onClick = { editingQuiet = true },
                )
                LilyRow(
                    "我的人设",
                    subtitle = "你在她面前的身份",
                    value = myPersona?.name?.trim()?.takeIf { it.isNotEmpty() } ?: "主人设",
                    onClick = onOpenMyPersonas,
                )
            }
        }

        LilySection("危险区") {
            LilyList {
                LilyRow(
                    "拉黑$name",
                    subtitle = "主动消息、来电、做梦推送都会停下",
                    showChevron = false,
                    trailing = {
                        LilySwitch(
                            checked = blocked,
                            onCheckedChange = { on -> graph.setAgentBlocked(conversation.id, on) },
                        )
                    },
                )
                LilyRow(
                    "删除角色",
                    subtitle = "先放进最近删除，15 天内可恢复",
                    danger = true,
                    showChevron = false,
                    onClick = { confirming = true },
                )
            }
        }
        Text(
            "删除之后，${name}会先进「最近删除」，15 天内还能找回来。过了这 15 天，对话、照片、记忆、关系档案和通话记录才会真正清空。",
            color = palette.ink3,
            fontSize = TypeScale.caption.size,
            lineHeight = TypeScale.caption.line,
            modifier = Modifier.padding(horizontal = Space.page, vertical = Space.lg),
        )
        Spacer(Modifier.height(Space.group))
    }

    if (confirming) {
        ConfirmDangerDialog(
            title = "删除$name？",
            text = "${name}会先被放进「最近删除」，15 天内随时可以恢复。这 15 天里${name}的对话、照片、记忆都还留着；到期之后才会真正清空，那之后就找不回来了。",
            confirmLabel = "删除",
            // 失败留在弹窗里：确认后不自动关，成功才由调用方关。
            dismissOnConfirm = false,
            running = deleting,
            error = deleteError,
            onConfirm = {
                if (deleting) return@ConfirmDangerDialog
                deleting = true
                deleteError = null
                scope.launch {
                    val ok = withContext(Dispatchers.IO) { graph.trashAgent(conversation.id) }
                    deleting = false
                    if (ok) {
                        confirming = false
                        onDeleted()
                    } else {
                        deleteError = "没能删掉，再试一次"
                    }
                }
            },
            onDismiss = {
                if (deleting) return@ConfirmDangerDialog
                confirming = false
                deleteError = null
            },
        )
    }

    if (editingQuiet) {
        QuietHoursDialog(
            start = settings.relation.quietStart,
            end = settings.relation.quietEnd,
            onDismiss = { editingQuiet = false },
            onSave = { start, end ->
                if (conversation.saveRelation(settings.relation.copy(quietStart = start, quietEnd = end))) {
                    editingQuiet = false
                }
            },
        )
    }
}

/** 免打扰时段：两个本地时间，按 `HH:mm` 填。 */
@Composable
private fun QuietHoursDialog(
    start: String,
    end: String,
    onDismiss: () -> Unit,
    onSave: (String, String) -> Unit,
) {
    var startDraft by remember(start) { mutableStateOf(start) }
    var endDraft by remember(end) { mutableStateOf(end) }
    val valid = ProactiveDecision.parseMinutes(startDraft.trim()) != null &&
        ProactiveDecision.parseMinutes(endDraft.trim()) != null
    LilyDialogFrame(
        title = "免打扰时段",
        onDismiss = onDismiss,
        confirm = {
            TextButton(
                enabled = valid,
                onClick = { onSave(startDraft.trim(), endDraft.trim()) },
            ) { Text(stringResource(R.string.ui_auto_fadf24dbc5)) }
        },
        dismiss = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ui_auto_4d0b4688c7)) } },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(Space.lg)) {
            LilyTextField(
                value = startDraft,
                onValueChange = { startDraft = it },
                label = { Text(stringResource(R.string.ui_auto_79cc871ca9)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            LilyTextField(
                value = endDraft,
                onValueChange = { endDraft = it },
                label = { Text(stringResource(R.string.ui_auto_76b9880829)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                "按 23:30 这样填；跨夜也可以。",
                color = LocalLilyPalette.current.ink3,
                fontSize = TypeScale.caption.size,
                lineHeight = TypeScale.caption.line,
            )
        }
    }
}
