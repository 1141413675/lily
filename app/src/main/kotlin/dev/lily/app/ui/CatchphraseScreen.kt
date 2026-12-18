package dev.lily.app.ui
import androidx.compose.ui.res.stringResource
import dev.lily.app.R

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.lily.app.AppGraph
import dev.lily.app.style.CatchphraseStore

/**
 * 口头禅：用户自己写、自己开关。
 *
 * 和旧「语气示例」不同，这里不再自动收集、不再自动统计——
 * 提示词里只会出现用户打开开关的几句。
 */
@Composable
internal fun CatchphraseScreen(
    graph: AppGraph,
    conversationId: String,
    onBack: () -> Unit,
) {
    val store = remember(conversationId) { graph.catchphrasesFor(conversationId) }
    val entries by store.entries.collectAsStateWithLifecycle()
    var adding by remember { mutableStateOf(false) }
    var editingId by remember { mutableStateOf<String?>(null) }
    val editing = entries.firstOrNull { it.id == editingId }

    LilySubpage(
        title = "口头禅",
        onBack = onBack,
        action = {
            LilyIconButton(
                icon = Icons.Outlined.Add,
                contentDescription = "新增口头禅",
                onClick = { adding = true },
                iconSize = IconSize.md,
            )
        },
    ) {
        LilySection {
            Text(
                "写几句回音常说的话。打开开关的句子会带进回音的语气，最多同时生效 ${CatchphraseStore.MAX_INJECTED} 句。",
                color = LocalLilyPalette.current.ink3,
                fontSize = TypeScale.caption.size,
                lineHeight = TypeScale.caption.line,
            )
        }

        if (adding) {
            CatchphraseEditor(
                initialText = "",
                initialEnabled = true,
                isNew = true,
                onCancel = { adding = false },
                onDelete = null,
                onSave = { text, enabled ->
                    if (store.add(text, enabled)) {
                        adding = false
                        null
                    } else {
                        "这句已经加过了"
                    }
                },
            )
        }

        editing?.let { entry ->
            CatchphraseEditor(
                initialText = entry.text,
                initialEnabled = entry.enabled,
                isNew = false,
                onCancel = { editingId = null },
                onDelete = {
                    store.remove(entry.id)
                    editingId = null
                },
                onSave = { text, enabled ->
                    if (store.update(entry.id, text, enabled)) {
                        editingId = null
                        null
                    } else {
                        "这句已经加过了"
                    }
                },
            )
        }

        val active = entries.filter { it.enabled }
        val inactive = entries.filterNot { it.enabled }

        if (entries.isEmpty() && !adding) {
            LilyEmptyState(
                text = "还没有口头禅",
                detail = "写一句回音常说的话，就会出现在这里。",
                actionLabel = "写第一句",
                onAction = { adding = true },
                modifier = Modifier.padding(horizontal = Space.page, vertical = Space.xxl),
            )
        }

        if (active.isNotEmpty()) {
            LilySection("启用中") {
                LilyList {
                    active.forEach { entry ->
                        LilyRow(
                            title = "「${entry.text}」",
                            onClick = { editingId = entry.id },
                            trailing = {
                                LilySwitch(checked = true) { on -> store.setEnabled(entry.id, on) }
                            },
                        )
                    }
                }
            }
        }

        if (inactive.isNotEmpty()) {
            LilySection("已停用") {
                LilyList {
                    inactive.forEach { entry ->
                        LilyRow(
                            title = "「${entry.text}」",
                            onClick = { editingId = entry.id },
                            trailing = {
                                LilySwitch(checked = false) { on -> store.setEnabled(entry.id, on) }
                            },
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(Space.group))
    }
}

/** 就地编辑：一句话 + 启用开关 + 保存/删除。 */
@Composable
private fun CatchphraseEditor(
    initialText: String,
    initialEnabled: Boolean,
    isNew: Boolean,
    onCancel: () -> Unit,
    onDelete: (() -> Unit)?,
    onSave: (text: String, enabled: Boolean) -> String?,
) {
    val palette = LocalLilyPalette.current
    var text by remember(initialText) { mutableStateOf(initialText) }
    var enabled by remember(initialEnabled) { mutableStateOf(initialEnabled) }
    var error by remember { mutableStateOf<String?>(null) }

    LilySection {
        LilyCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(Space.xl)) {
                Text(
                    if (isNew) "新增口头禅" else "改这一句",
                    color = palette.ink,
                    fontSize = TypeScale.headline.size,
                    lineHeight = TypeScale.headline.line,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(Space.lg))
                LilyTextField(
                    value = text,
                    onValueChange = {
                        text = it.take(CatchphraseStore.MAX_TEXT)
                        error = null
                    },
                    label = { Text(stringResource(R.string.ui_auto_8d93391fc2)) },
                    placeholder = { Text(stringResource(R.string.ui_auto_04e08d8818)) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    isError = error != null,
                    supportingText = {
                        Text(error ?: "${text.length}/${CatchphraseStore.MAX_TEXT}")
                    },
                )
                Spacer(Modifier.height(Space.sm))
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "启用",
                        color = palette.ink,
                        fontSize = TypeScale.body.size,
                        lineHeight = TypeScale.body.line,
                        modifier = Modifier.weight(1f),
                    )
                    LilySwitch(checked = enabled) { enabled = it }
                }
                Row(
                    Modifier.fillMaxWidth().padding(top = Space.lg),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (onDelete != null) {
                        LilyIconButton(
                            icon = Icons.Outlined.DeleteOutline,
                            contentDescription = "删除",
                            tone = IconButtonTone.GHOST,
                            onClick = onDelete,
                        )
                        Spacer(Modifier.width(Space.sm))
                    }
                    LilyIconButton(
                        icon = Icons.Outlined.Close,
                        contentDescription = "取消",
                        tone = IconButtonTone.GHOST,
                        onClick = onCancel,
                    )
                    Spacer(Modifier.width(Space.sm))
                    LilyIconButton(
                        icon = Icons.Outlined.Check,
                        contentDescription = "保存",
                        tone = IconButtonTone.PRIMARY,
                        enabled = text.isNotBlank(),
                        onClick = { error = onSave(text.trim(), enabled) },
                    )
                }
            }
        }
    }
}
