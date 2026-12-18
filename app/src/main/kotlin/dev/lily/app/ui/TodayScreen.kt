package dev.lily.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.lily.app.AppGraph
import dev.lily.app.R
import dev.lily.app.experience.EventOutcome
import dev.lily.app.persona.AgentDirectory
import dev.lily.app.schedule.SchedulePart
import dev.lily.health.HealthSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * 「今天」：她和你的今天，按六块排。
 *
 * 1. 配置卡：没连模型时只显示它；2. 她的今天（头像卡 + 当前日程 + 三条统计 + 继续聊/打给她）；
 * 3. 在等你（审批或提问最多一条）；4. 她的此刻（最新动态 + 日程三行 → 看主页）；
 * 5. 你的今天（步数/睡眠摘要 → 健康）；6. 她替你做过（最多三条）。
 *
 * 角色被删除时整页换成同一张降级卡；这张卡和聊天、动态、Hub 用的是同一个组件。
 */
@Composable
internal fun TodayScreen(
    graph: AppGraph,
    /** 角色在「最近删除」里的时间戳；非 null 时整页只显示降级卡。 */
    deletedAt: Long?,
    onRestore: () -> Unit,
    onOpenChat: () -> Unit,
    onOpenHome: () -> Unit,
    onOpenFeed: () -> Unit,
    onOpenHealth: () -> Unit,
    onOpenCalls: () -> Unit,
    onOpenModels: () -> Unit,
) {
    val palette = LocalLilyPalette.current
    val stored by graph.settings.settings.collectAsStateWithLifecycle()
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
    val posts by graph.feedStore.posts.collectAsStateWithLifecycle()
    val latestPost = remember(posts) { posts.maxByOrNull { it.at } }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            memoryCount = runCatching { conversation?.memory?.list()?.size ?: 0 }.getOrDefault(0)
            val plan = runCatching { conversation?.dayPlan?.peek() }.getOrNull()
            planText = plan?.block(SchedulePart.at(LocalTime.now().hour))?.doing.orEmpty()
            planBlocks = plan?.blocks?.map { "${it.part.label} · ${it.doing}" }.orEmpty()
            health = runCatching { graph.health.read() }.getOrNull()
            val today = LocalDate.now().toString()
            didToday = runCatching {
                conversation?.experience?.recent(30)
                    ?.filter { it.actor == "self" && it.outcome == EventOutcome.SUCCESS }
                    ?.filter { event ->
                        runCatching {
                            Instant.ofEpochMilli(event.ts).atZone(ZoneId.systemDefault()).toLocalDate().toString()
                        }.getOrDefault("") == today
                    }
                    ?.map { it.summary }
                    ?.take(5)
                    .orEmpty()
            }.getOrDefault(emptyList())
        }
    }
    val name = profile.persona.nameOr(stringResource(R.string.app_name))
    val days = relationship?.let { it.daysKnown() } ?: 0
    // 在等你：审批优先，其次提问；两个槽位都在时第二条折成「另有 1 条」。
    val pending = listOfNotNull(
        approval?.request?.prompt?.let { "需要你确认" to it },
        question?.question?.let { "她在问你" to it },
    )

    Column(Modifier.fillMaxWidth()) {
        LilyPageHeader(title = stringResource(R.string.nav_today))
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 96.dp)) {
            when {
                // 1. 没连模型：整页只有配置卡，别让用户对着一堆死入口。
                !stored.configured -> LilySection {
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
                                    "连上之后${name}才能开口",
                                    color = palette.ink2,
                                    fontSize = TypeScale.caption.size,
                                    lineHeight = TypeScale.caption.line,
                                )
                            }
                            LilySecondaryButton(onClick = onOpenModels, text = "去配置")
                        }
                    }
                }

                // 角色被删进「最近删除」：和聊天、动态、Hub 同一张卡。
                deletedAt != null -> DeletedAgentCard(
                    name = name,
                    deletedAt = deletedAt,
                    onRestore = onRestore,
                )

                else -> {
                    StaggerIn {
                        HerTodayCard(
                            graph = graph,
                            conversation = conversation,
                            name = name,
                            planText = planText,
                            days = days,
                            memoryCount = memoryCount,
                            planCount = planBlocks.size,
                            onOpenChat = onOpenChat,
                            onOpenCalls = onOpenCalls,
                        )
                    }

                    if (pending.isNotEmpty()) {
                        val (title, detail) = pending.first()
                        LilySection("在等你") {
                            LilyList {
                                LilyRow(title, value = detail.take(30), onClick = onOpenChat)
                                if (pending.size > 1) {
                                    LilyRow("另有 ${pending.size - 1} 条", onClick = onOpenChat)
                                }
                            }
                        }
                    }

                    LilySection("她的此刻") {
                        LilyList {
                            latestPost?.let { post ->
                                LilyRow(
                                    post.text.take(34).ifBlank { "$name 刚发了一条动态" },
                                    subtitle = "最新动态",
                                    onClick = onOpenFeed,
                                )
                            }
                            planBlocks.take(3).forEach { line -> LilyRow(line, showChevron = false) }
                            LilyRow("看主页", value = "日程、动态与记忆", onClick = onOpenHome)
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
                        LilySection("她替你做过") {
                            LilyList {
                                didToday.take(3).forEach { line -> LilyRow(line, showChevron = false) }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 2. 她的今天：头像卡 + 当前日程一句 + 三条统计 + 一颗主按钮、一颗次按钮。 */
@Composable
private fun HerTodayCard(
    graph: AppGraph,
    conversation: AppGraph.Conversation?,
    name: String,
    planText: String,
    days: Int,
    memoryCount: Int,
    planCount: Int,
    onOpenChat: () -> Unit,
    onOpenCalls: () -> Unit,
) {
    val palette = LocalLilyPalette.current
    LilySection {
        LilyCard {
            Column(Modifier.fillMaxWidth().padding(Space.xl)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.lg),
                ) {
                    PortraitAvatar(graph, SizeTokens.avatarProfile, store = conversation?.portrait ?: graph.portrait)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            name,
                            color = palette.ink,
                            fontSize = TypeScale.headline.size,
                            lineHeight = TypeScale.headline.line,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            planText.ifBlank { "今天也在这里。" },
                            color = palette.ink2,
                            fontSize = TypeScale.body.size,
                            lineHeight = TypeScale.body.line,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.height(Space.lg))
                Row(horizontalArrangement = Arrangement.spacedBy(Space.lg)) {
                    TodayStat("陪伴", if (days > 0) "$days 天" else "刚开始", Modifier.weight(1f))
                    TodayStat("记忆", "$memoryCount 条", Modifier.weight(1f))
                    TodayStat("日程", if (planCount > 0) "$planCount 段" else "未排", Modifier.weight(1f))
                }
                Spacer(Modifier.height(Space.lg))
                Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    LilyButton(onClick = onOpenChat, text = "继续聊", modifier = Modifier.weight(1f))
                    LilySecondaryButton(onClick = onOpenCalls, text = "打给她", modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

/** 统计小列：13 灰标签 + 17 正文。 */
@Composable
private fun TodayStat(label: String, value: String, modifier: Modifier = Modifier) {
    val palette = LocalLilyPalette.current
    Column(modifier) {
        Text(
            label,
            color = palette.ink3,
            fontSize = TypeScale.label.size,
            lineHeight = TypeScale.label.line,
        )
        Text(
            value,
            color = palette.ink,
            fontSize = TypeScale.body.size,
            lineHeight = TypeScale.body.line,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}
