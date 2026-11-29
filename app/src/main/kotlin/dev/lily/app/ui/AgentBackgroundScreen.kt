package dev.lily.app.ui

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.lily.app.AppGraph
import dev.lily.app.R
import dev.lily.app.appearance.ChatBackground
import dev.lily.app.appearance.ChatBackdrop
import dev.lily.app.persona.AgentDirectory
import java.io.File

/**
 * 某个角色自己的聊天背景。
 *
 * 与「我的 → 聊天背景」的区别：
 * - 全局那份是**所有对话的默认**；
 * - 这一份是**这个角色专属**，图片副本也存到角色自己的目录，
 *   所以两个角色的壁纸不会互相覆盖。
 */
@Composable
internal fun AgentBackgroundScreen(
    graph: AppGraph,
    conversationId: String,
    onBack: () -> Unit,
) {
    val isPrimary = conversationId == AgentDirectory.PRIMARY_ID
    val primary by graph.agentDirectory.primary.collectAsStateWithLifecycle()
    val agents by graph.agentDirectory.agents.collectAsStateWithLifecycle()
    val override = if (isPrimary) primary.chatBackground else agents.firstOrNull { it.id == conversationId }?.chatBackground
    val global = graph.settings.current.appearance.background

    SettingsSubpage(stringResource(R.string.settings_agent_background_title), onBack) {
        SettingsGroup(stringResource(R.string.settings_agent_background_group)) {
            SettingsRow(
                title = stringResource(R.string.settings_agent_background_follow),
                description = stringResource(R.string.settings_agent_background_follow_desc),
                onClick = {
                    graph.agentDirectory.setChatBackground(conversationId, null)
                },
                trailing = { if (override == null) FollowMark() },
            )
            ChatBackdrop.entries.forEach { backdrop ->
                SettingsRow(
                    title = backdrop.label,
                    description = stringResource(R.string.settings_agent_background_builtin_desc),
                    onClick = {
                        graph.agentDirectory.setChatBackground(
                            conversationId,
                            (override ?: global).copy(backdrop = backdrop),
                        )
                    },
                    trailing = { if (override?.backdrop == backdrop) FollowMark() },
                )
            }
        }

        // 自选照片：存到这个角色自己的目录。
        val dir = File(graph.app.filesDir, "agents/$conversationId").apply { mkdirs() }
        ChatBackgroundSection(
            appearance = graph.settings.current.appearance.copy(
                background = override ?: global,
            ),
            targetDir = dir,
            onChange = { updated ->
                graph.agentDirectory.setChatBackground(conversationId, updated.background)
            },
        )
    }
}

/** 选中标记：一个小圆点，不用打勾图标以免和别的行的箭头混淆。 */
@Composable
private fun FollowMark() {
    Text("●", color = androidx.compose.material3.MaterialTheme.colorScheme.primary)
}
