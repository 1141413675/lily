package dev.lily.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.lily.agent.StyleSample
import dev.lily.app.AppGraph
import dev.lily.app.R
import dev.lily.app.style.StyleSampleStore

/**
 * 少样本示例的管理页，**一个角色一页**。
 *
 * 她会自动收集自己说过的话，但**哪些值得当范例由用户说了算**——
 * 可以钉住某几句（永远优先用），也可以删掉不想要的。
 *
 * 池子是每个角色各自一份：示范她的语气，只能是她自己的话。
 * 混着别人的口气，她说话就不稳了。
 */
@Composable
internal fun StyleSamplesScreen(
    graph: AppGraph,
    conversation: AppGraph.Conversation,
    onBack: () -> Unit,
) {
    val store = graph.styleSamplesFor(conversation.id)
    val settings by conversation.effectiveSettings.collectAsStateWithLifecycle()
    val name = settings.persona.nameOr(stringResource(R.string.app_name))
    // 称呼跟角色的性别走：她是「她」，他是「他」，没指定就是「TA」。
    val ta = settings.persona.gender.pronoun
    val pinned by store.pinned.collectAsStateWithLifecycle()
    val candidates by store.candidates.collectAsStateWithLifecycle()

    SettingsSubpage(stringResource(R.string.style_samples_title), onBack) {
        SettingsNote(stringResource(R.string.style_samples_intro, name, ta))

        if (pinned.isNotEmpty()) {
            SettingsGroup(stringResource(R.string.style_samples_pinned)) {
                pinned.forEach { sample ->
                    StyleSampleRow(sample, store)
                }
            }
        }

        SettingsGroup(stringResource(R.string.style_samples_candidates)) {
            if (candidates.isEmpty()) {
                SettingsNote(stringResource(R.string.style_samples_empty, ta))
            } else {
                candidates.take(30).forEach { sample ->
                    StyleSampleRow(sample, store)
                }
            }
        }
    }
}

/**
 * 「我的 → 语气示例」这一页：先选一个人，再管她的示例。
 *
 * 每个人一份池子，所以这里得先选是谁——不给一份混在一起的列表。
 */
@Composable
internal fun StyleSampleRolesScreen(
    graph: AppGraph,
    onBack: () -> Unit,
    onOpenRole: (String) -> Unit,
) {
    val appName = stringResource(R.string.app_name)
    val primaryState by graph.agentDirectory.primary.collectAsStateWithLifecycle()
    val addedAgents by graph.agentDirectory.agents.collectAsStateWithLifecycle()

    SettingsSubpage(stringResource(R.string.style_samples_title), onBack) {
        SettingsNote(stringResource(R.string.style_samples_roles_intro))

        SettingsGroup(stringResource(R.string.style_samples_roles_group)) {
            // 默认角色跟别人一样能选：她的示例也是她自己的那一份。
            if (primaryState.deletedAt == null) {
                graph.conversation(dev.lily.app.persona.AgentDirectory.PRIMARY_ID)?.let { primary ->
                    StyleSampleRoleRow(graph, primary, appName, onOpenRole)
                }
            }
            addedAgents.filter { it.deletedAt == null }.forEach { profile ->
                graph.conversation(profile.id)?.let { role ->
                    StyleSampleRoleRow(graph, role, appName, onOpenRole)
                }
            }
        }
    }
}

/** 一个角色一行：名字、攒了多少条，点了进去管她的示例。 */
@Composable
private fun StyleSampleRoleRow(
    graph: AppGraph,
    conversation: AppGraph.Conversation,
    appName: String,
    onOpenRole: (String) -> Unit,
) {
    val settings by conversation.effectiveSettings.collectAsStateWithLifecycle()
    val store = graph.styleSamplesFor(conversation.id)
    val candidates by store.candidates.collectAsStateWithLifecycle()
    SettingsRow(
        title = settings.persona.nameOr(appName),
        description = stringResource(R.string.style_samples_role_count, candidates.size),
        onClick = { onOpenRole(conversation.id) },
        trailing = { ForwardChevron(LocalLilyPalette.current.ink2) },
    )
}

@Composable
private fun StyleSampleRow(sample: StyleSample, store: StyleSampleStore) {
    val palette = LocalLilyPalette.current
    val pinned by store.pinned.collectAsStateWithLifecycle()
    val isPinned = pinned.any { it.reply == sample.reply }
    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            "「${sample.user}」",
            style = MaterialTheme.typography.bodyMedium,
            color = palette.ink2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            sample.reply,
            style = MaterialTheme.typography.bodyLarge,
            color = palette.ink,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LilyTextButton(
                onClick = { store.togglePin(sample) },
                text = stringResource(
                    if (isPinned) R.string.style_samples_unpin else R.string.style_samples_pin,
                ),
            )
            LilyTextButton(
                onClick = { store.remove(sample) },
                text = stringResource(R.string.style_samples_remove),
            )
        }
    }
}
