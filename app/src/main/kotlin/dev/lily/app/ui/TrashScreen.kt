package dev.lily.app.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.lily.app.AppGraph
import dev.lily.app.R
import dev.lily.app.persona.AgentDirectory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 保留期，与 LilyRoot 里的清理口径一致。 */
private const val TRASH_KEEP_MS = 15L * 24L * 60L * 60L * 1000L

private data class TrashEntry(val id: String, val name: String, val deletedAt: Long)

/**
 * 「最近删除」：删掉的人先住在这儿。
 * 这期间对话、照片、记忆一个字节都没动，恢复就是把时间戳抹掉；
 * 过了保留期，启动时会被真正清空 —— 清空之后不可逆。
 */
@Composable
internal fun TrashScreen(
    graph: AppGraph,
    onBack: () -> Unit,
) {
    val palette = LocalLilyPalette.current
    val agents by graph.agentDirectory.agents.collectAsStateWithLifecycle()
    val primaryState by graph.agentDirectory.primary.collectAsStateWithLifecycle()
    val appName = stringResource(R.string.app_name)
    val trash = remember(agents, primaryState) {
        buildList {
            primaryState.deletedAt?.let { since ->
                add(TrashEntry(AgentDirectory.PRIMARY_ID, primaryState.persona.nameOr(appName), since))
            }
            agents.filter { it.deletedAt != null }.forEach { profile ->
                add(TrashEntry(profile.id, profile.persona.nameOr(appName), profile.deletedAt ?: 0L))
            }
        }.sortedByDescending { it.deletedAt }
    }
    val scope = rememberCoroutineScope()
    var purging by remember { mutableStateOf<TrashEntry?>(null) }

    LilySubpage(title = "最近删除", onBack = onBack) {
        LilySection {
            Text(
                "这些人都还在，只是先住这儿。保留 15 天，到期后真正清空。",
                color = palette.ink3,
                fontSize = TypeScale.caption.size,
                lineHeight = TypeScale.caption.line,
            )
        }

        if (trash.isEmpty()) {
            LilyEmptyState(
                "现在没有人在这里。",
                Modifier.fillMaxWidth().padding(horizontal = Space.page, vertical = Space.xxl),
                icon = Icons.Outlined.DeleteOutline,
            )
        } else {
            LilySection {
                LilyList {
                    trash.forEach { entry ->
                        val portrait = graph.conversation(entry.id)?.portrait ?: graph.portrait
                        LilyRow(
                            title = entry.name,
                            subtitle = "还有 ${remainingDays(entry.deletedAt)} 天",
                            showChevron = false,
                            leading = {
                                PortraitAvatar(graph, SizeTokens.avatarLg, store = portrait)
                            },
                            trailing = {
                                LilyTextButton(
                                    text = "恢复",
                                    onClick = { scope.launch { graph.restoreAgent(entry.id) } },
                                )
                                // §2：danger 一屏最多一次——真正的删除在确认弹窗里。
                                LilyIconButton(
                                    icon = Icons.Outlined.DeleteOutline,
                                    contentDescription = "彻底删除${entry.name}",
                                    onClick = { purging = entry },
                                    tone = IconButtonTone.GHOST,
                                )
                            },
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(Space.xxl))
    }

    purging?.let { entry ->
        ConfirmDangerDialog(
            title = "彻底删除${entry.name}？",
            text = "${entry.name}的对话记录、照片、记忆、关系档案、通话记录会立刻清空，这一次没有后悔的余地。",
            confirmLabel = "彻底删除",
            onConfirm = {
                val id = entry.id
                purging = null
                scope.launch { withContext(Dispatchers.IO) { graph.purgeAgent(id) } }
            },
            onDismiss = { purging = null },
        )
    }
}

private fun remainingDays(deletedAt: Long?): Int {
    val since = deletedAt ?: return 0
    val left = TRASH_KEEP_MS - (System.currentTimeMillis() - since)
    return ((left + 86_399_999L) / 86_400_000L).toInt().coerceAtLeast(0)
}
