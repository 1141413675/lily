package dev.lily.app.ui
import androidx.compose.ui.res.stringResource
import dev.lily.app.R

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.lily.app.AppGraph
import dev.lily.app.relationship.Milestones
import dev.lily.app.relationship.ProactiveDecision
import java.time.LocalDate

/**
 * 陪伴：角色相关的总入口。
 *
 * 关系、记忆、通话记录、做梦都从这里进；主动发消息和免打扰时段也在这里改。
 */
@Composable
internal fun CompanionshipScreen(
    graph: AppGraph,
    conversation: AppGraph.Conversation,
    onBack: () -> Unit,
    onOpenRelationship: () -> Unit,
    onOpenMemory: () -> Unit,
    onOpenCallRecords: () -> Unit,
    onOpenDream: (() -> Unit)? = null,
) {
    val palette = LocalLilyPalette.current
    val settings by conversation.effectiveSettings.collectAsStateWithLifecycle()
    val relationship by conversation.relationship.state.collectAsStateWithLifecycle()
    val today = LocalDate.now()
    val days = relationship.daysKnown(today)
    val since = Milestones.parseSince(relationship.since)
    val next = since?.let { Milestones.next(it, today) }
    val progress = next?.let { (days.toFloat() / it.days).coerceIn(0f, 1f) } ?: 1f

    var memoryCount by remember { mutableStateOf(0) }
    var dreamCount by remember { mutableStateOf(0) }
    LaunchedEffect(conversation.id) {
        memoryCount = runCatching { conversation.memory.list().size }.getOrDefault(0)
        dreamCount = runCatching {
            conversation.dreamStore.days().firstOrNull()?.items?.count { it.applied || it.selected } ?: 0
        }.getOrDefault(0)
    }
    val callCount = remember(conversation.id) { runCatching { conversation.callLogs.list().size }.getOrDefault(0) }
    var editingQuiet by remember { mutableStateOf(false) }

    LilySubpage(title = "陪伴", onBack = onBack) {
        LilySection {
            LilyCard(Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().padding(Space.xl)) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            "$days",
                            color = palette.ink,
                            fontSize = TypeScale.display.size,
                            lineHeight = TypeScale.display.line,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            "天",
                            color = palette.ink3,
                            fontSize = TypeScale.caption.size,
                            lineHeight = TypeScale.caption.line,
                            modifier = Modifier.padding(start = Space.sm, bottom = 4.dp),
                        )
                    }
                    // 进度条只有 2dp：走到哪一步一眼看得出，不抢天数的位置。
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(top = Space.lg)
                            .height(2.dp)
                            .clip(CircleShape)
                            .background(palette.surface3),
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth(progress)
                                .height(2.dp)
                                .background(palette.ink),
                        )
                    }
                    Text(
                        next?.let { "下一个里程碑：${it.label}" } ?: "五个年头都走过了。",
                        color = palette.ink3,
                        fontSize = TypeScale.caption.size,
                        lineHeight = TypeScale.caption.line,
                        modifier = Modifier.padding(top = Space.sm),
                    )
                }
            }
        }

        LilySection {
            LilyList {
                LilyRow("关系", onClick = onOpenRelationship)
                LilyRow("记忆", value = "$memoryCount 条", onClick = onOpenMemory)
                LilyRow("通话记录", value = "$callCount 次", onClick = onOpenCallRecords)
                if (onOpenDream != null) {
                    LilyRow("做梦", value = if (dreamCount > 0) "今天 $dreamCount 条" else null, onClick = onOpenDream)
                }
            }
        }

        LilySection {
            LilyList {
                LilyRow(
                    "主动发消息",
                    subtitle = "免打扰时段内不打扰",
                    showChevron = false,
                    trailing = {
                        LilySwitch(checked = settings.relation.proactive) { on ->
                            conversation.saveRelation(settings.relation.copy(proactive = on))
                        }
                    },
                )
                LilyRow(
                    "免打扰时段",
                    value = "${settings.relation.quietStart} – ${settings.relation.quietEnd}",
                    onClick = { editingQuiet = true },
                )
            }
        }
        Spacer(Modifier.height(Space.group))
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
