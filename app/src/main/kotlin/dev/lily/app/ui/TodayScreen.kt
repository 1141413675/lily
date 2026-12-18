package dev.lily.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.lily.app.AppGraph
import dev.lily.app.experience.ExperienceEvent
import dev.lily.health.HealthSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import dev.lily.app.R
import dev.lily.app.persona.AgentDirectory
import dev.lily.app.schedule.SchedulePart
import java.time.LocalTime

/** 「今天」：回音和你的今天，而不是会话列表。 */
@Composable
internal fun TodayScreen(
    graph: AppGraph,
    onOpenChat: () -> Unit,
    onOpenHome: () -> Unit,
    onOpenFeed: () -> Unit,
    onOpenHealth: () -> Unit,
    onOpenCalls: () -> Unit,
    onOpenModels: () -> Unit,
) {
    val palette = LocalLilyPalette.current
    val profile by graph.agentDirectory.primary.collectAsStateWithLifecycle()
    val conversation = remember { graph.conversation(AgentDirectory.PRIMARY_ID) }
    val relationship by conversation?.relationship?.state?.collectAsStateWithLifecycle()
        ?: remember { mutableStateOf(null) }
    val question by conversation?.session?.question?.collectAsStateWithLifecycle()
        ?: remember { mutableStateOf(null) }
    val approval by conversation?.session?.approval?.collectAsStateWithLifecycle()
        ?: remember { mutableStateOf(null) }
    var memoryCount by remember { mutableStateOf(0) }
    var planText by remember { mutableStateOf("") }
    var planBlocks by remember { mutableStateOf(emptyList<String>()) }
    var health by remember { mutableStateOf<HealthSnapshot?>(null) }
    var didToday by remember { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            memoryCount = runCatching { conversation?.memory?.list()?.size ?: 0 }.getOrDefault(0)
            val plan = runCatching { conversation?.dayPlan?.peek() }.getOrNull()
            planText = plan?.block(SchedulePart.at(LocalTime.now().hour))?.doing.orEmpty()
            planBlocks = plan?.blocks?.map { "${it.part.label} · ${it.doing}" }?.take(4).orEmpty()
            health = runCatching { graph.health.read() }.getOrNull()
            val today = LocalDate.now().toString()
            didToday = runCatching {
                conversation?.experience?.recent(30)
                    ?.filter {
                        it.actor == "self" && it.outcome == dev.lily.app.experience.EventOutcome.SUCCESS
                    }
                    ?.filter { runCatching {
                        Instant.ofEpochMilli(it.ts).atZone(ZoneId.systemDefault()).toLocalDate().toString()
                    }.getOrDefault("") == today }
                    ?.map { it.summary }
                    ?.take(5)
                    .orEmpty()
            }.getOrDefault(emptyList())
        }
    }
    val name = profile.persona.nameOr(stringResource(R.string.app_name))
    val days = relationship?.let { it.daysKnown() } ?: 0

    Column(Modifier.fillMaxWidth()) {
        LilyPageHeader(title = stringResource(R.string.nav_today))
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 96.dp)) {
            val stored by graph.settings.settings.collectAsStateWithLifecycle()
            if (!stored.configured) {
                LilySection {
                    LilyCard(Modifier.fillMaxWidth()) {
                        Row(
                            Modifier.fillMaxWidth().padding(Space.lg),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Space.lg),
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    "还没连上模型",
                                    color = palette.ink,
                                    fontSize = TypeScale.body.size,
                                    lineHeight = TypeScale.body.line,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    "连上之后回音才能开口",
                                    color = palette.ink2,
                                    fontSize = TypeScale.caption.size,
                                    lineHeight = TypeScale.caption.line,
                                )
                            }
                            LilySecondaryButton(onClick = onOpenModels, text = "去配置")
                        }
                    }
                }
            }
            StaggerIn {
            LilySection {
                LilyCard {
                    Column(Modifier.fillMaxWidth().padding(Space.xl)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.lg)) {
                            PortraitAvatar(graph, SizeTokens.avatarProfile, store = conversation?.portrait ?: graph.portrait)
                            Column(Modifier.weight(1f)) {
                                Text(name, color = palette.ink, fontSize = TypeScale.headline.size, lineHeight = TypeScale.headline.line, fontWeight = FontWeight.SemiBold)
                                Text(
                                    if (planText.isNotBlank()) planText else "今天也在这里。",
                                    color = palette.ink2,
                                    fontSize = TypeScale.body.size,
                                    lineHeight = TypeScale.body.line,
                                )
                                if (days > 0) {
                                    Text("在一起 $days 天 · 记住 $memoryCount 件事", color = palette.ink3, fontSize = TypeScale.caption.size, lineHeight = TypeScale.caption.line)
                                }
                            }
                        }
                        Spacer(Modifier.height(Space.lg))
                        Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                            LilyButton(onClick = onOpenChat, text = "找回音说", modifier = Modifier.weight(1f))
                            LilySecondaryButton(onClick = onOpenCalls, text = "打给回音", modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
            }
            val waiting = approval?.request?.prompt ?: question?.question
            if (waiting != null) {
                LilySection("回音在等你") {
                    LilyList {
                        LilyRow(
                            "需要你确认",
                            value = waiting.take(30),
                            onClick = onOpenChat,
                        )
                    }
                }
            }
            if (planBlocks.isNotEmpty()) {
                LilySection("回音的今天") {
                    LilyList {
                        planBlocks.forEach { line -> LilyRow(line, showChevron = false) }
                        LilyRow("看完整日程", value = "去回音的主页", onClick = onOpenHome)
                    }
                }
            }
            health?.let { snapshot ->
                val steps = snapshot.steps
                val sleep = snapshot.sleepMinutes
                if (steps != null || sleep != null) {
                    LilySection("你的今天") {
                        LilyList {
                            steps?.let { LilyRow("步数", value = "$it 步", onClick = onOpenHealth) }
                            sleep?.let { LilyRow("睡眠", value = "${it / 60} 小时 ${it % 60} 分", onClick = onOpenHealth) }
                        }
                    }
                }
            }
            if (didToday.isNotEmpty()) {
                LilySection("回音替你做过") {
                    LilyList {
                        didToday.forEach { line -> LilyRow(line, showChevron = false) }
                    }
                }
            }
    }
}
}
