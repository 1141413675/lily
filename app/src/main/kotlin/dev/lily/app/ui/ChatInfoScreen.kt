package dev.lily.app.ui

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
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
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
import dev.lily.app.persona.AgentDirectory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/**
 * 单个对话的「聊天信息」页：角色资料压在顶部一张卡里，功能入口只留必要项。
 *
 * 角色主页、陪伴、记忆、聊天记录、背景、口头禅、我的人设都在这里；
 * 只放真的能跑的东西——允许发图、主动消息、拉黑，置顶与免打扰数据层还没有。
 * 删除类操作放最后一行，用危险色，并且先放进「最近删除」。
 */
@Composable
internal fun ChatInfoScreen(
    graph: AppGraph,
    conversation: AppGraph.Conversation,
    onBack: () -> Unit,
    /** 角色的主页：看资料，也能就地改。 */
    onOpenHome: () -> Unit,
    /** 主页不展示的人设、声音、背景、相册与相处方式。 */
    onOpenRoleSettings: () -> Unit,
    onOpenCompanionship: () -> Unit,
    onOpenMemory: () -> Unit,
    onOpenAppearance: () -> Unit,
    onOpenCatchphrases: () -> Unit,
    onOpenMyPersonas: () -> Unit,
    onDeleted: () -> Unit,
) {
    val palette = LocalLilyPalette.current
    val settings by conversation.effectiveSettings.collectAsStateWithLifecycle()
    val name = settings.persona.nameOr(stringResource(R.string.app_name))
    val relationship = conversation.relationship.state.collectAsStateWithLifecycle().value
    val catchphraseStore = remember(conversation.id) { graph.catchphrasesFor(conversation.id) }
    val catchphrases by catchphraseStore.entries.collectAsStateWithLifecycle()
    val myPersonaSelections by MyPersonaStore.selections.collectAsStateWithLifecycle()
    val myPersona = MyPersonaStore.get(myPersonaSelections[conversation.id])
    val agents by graph.agentDirectory.agents.collectAsStateWithLifecycle()
    val primaryState by graph.agentDirectory.primary.collectAsStateWithLifecycle()
    val blocked = agents.firstOrNull { it.id == conversation.id }?.blocked
        ?: (conversation.id == AgentDirectory.PRIMARY_ID && primaryState.blocked)
    val scope = rememberCoroutineScope()
    var confirming by remember { mutableStateOf(false) }
    var memoryCount by remember { mutableStateOf(0) }
    // 聊天记录搜索只在这里：只搜这处对话。
    var searching by rememberSaveable { mutableStateOf(false) }
    val items by conversation.session.items.collectAsStateWithLifecycle()

    LaunchedEffect(conversation.id) {
        memoryCount = runCatching {
            withContext(Dispatchers.IO) { conversation.memory.list().size }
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

    LilySubpage(title = "聊天信息", onBack = onBack) {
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
                            settings.persona.bio.trim().ifBlank { "还没写一句话" },
                            color = palette.ink3,
                            fontSize = TypeScale.caption.size,
                            lineHeight = TypeScale.caption.line,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 2.dp),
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

        LilySection {
            LilyList {
                LilyRow("角色主页", onClick = onOpenHome)
                LilyRow(
                    "陪伴",
                    value = relationship?.let { "第 ${it.daysKnown(LocalDate.now())} 天" },
                    onClick = onOpenCompanionship,
                )
                LilyRow("记忆", value = "$memoryCount 条", onClick = onOpenMemory)
                LilyRow("聊天记录", value = "搜索", onClick = { searching = true })
                LilyRow("背景", onClick = onOpenAppearance)
                LilyRow("口头禅", value = "${catchphrases.count { it.enabled }} 句", onClick = onOpenCatchphrases)
                LilyRow(
                    "我的人设",
                    value = myPersona?.name?.trim()?.takeIf { it.isNotEmpty() } ?: "主人设",
                    onClick = onOpenMyPersonas,
                )
            }
        }

        LilySection {
            LilyList {
                // 发图是**每个角色自己的**开关；全局默认在「我的 → 发图设置」改。
                val override = conversation.imagesEnabledOverride()
                val globalDefault = graph.settings.current.image.enabled
                LilyRow(
                    "允许${name}发图",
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
                    showChevron = false,
                    subtitle = "她会不会自己找你说话",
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
                    "拉黑$name",
                    showChevron = false,
                    subtitle = "主动消息、来电、做梦推送都会停下",
                    trailing = {
                        LilySwitch(
                            checked = blocked,
                            onCheckedChange = { on -> graph.setAgentBlocked(conversation.id, on) },
                        )
                    },
                )
            }
        }

        LilySection {
            LilyList {
                LilyRow("删除角色", danger = true, showChevron = false, onClick = { confirming = true })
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
            onConfirm = {
                confirming = false
                scope.launch {
                    val ok = withContext(Dispatchers.IO) { graph.trashAgent(conversation.id) }
                    if (ok) onDeleted()
                }
            },
            onDismiss = { confirming = false },
        )
    }
}
