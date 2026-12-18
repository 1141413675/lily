package dev.lily.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.lily.app.AppGraph
import dev.lily.app.R
import dev.lily.app.feed.FeedStore
import dev.lily.app.persona.AgentDirectory
import dev.lily.app.schedule.DayPlan
import dev.lily.app.schedule.SchedulePart
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** 角色主页的三个分类：日程 / 动态 / 记忆。 */
private enum class HomeTab(val label: String) {
    PLAN("日程"),
    POSTS("动态"),
    MEMORY("记忆"),
}

/**
 * 角色主页：日程优先。
 *
 * 头部是头像卡（名字、一句话、在线点、陪伴天数/记忆/今日时段三条统计），
 * 下面是日程 / 动态 / 记忆三分类：默认看今天的六时段时间线，此刻那段高亮。
 * 通话记录与做梦收在页面末尾，不占主视线。
 */
@Composable
internal fun RoleHomeScreen(
    graph: AppGraph,
    conversationId: String,
    onBack: () -> Unit,
    onOpenCompanionship: () -> Unit,
    onOpenMemory: () -> Unit,
    onOpenCallRecords: () -> Unit,
    onOpenDream: () -> Unit,
    onOpenRoleSettings: () -> Unit,
    onOpenPosts: () -> Unit,
) {
    val palette = LocalLilyPalette.current
    val conversation = remember(conversationId) { graph.conversation(conversationId) }
    val settings by remember(conversationId, conversation) {
        conversation?.effectiveSettings ?: graph.conversation(AgentDirectory.PRIMARY_ID)!!.effectiveSettings
    }.collectAsStateWithLifecycle()
    val profile = settings.persona
    val relationship = conversation?.relationship?.state?.collectAsStateWithLifecycle()?.value
    var memoryCount by remember { mutableStateOf(0) }
    LaunchedEffect(conversationId) {
        memoryCount = runCatching {
            conversation?.memory?.list()?.size ?: 0
        }.getOrDefault(0)
    }

    // 先读今天已有的日程（不触发模型）；没有就后台补一份，失败也如实显示为空。
    val planOwner = conversation ?: graph.conversation(AgentDirectory.PRIMARY_ID)
    var plan by remember(conversationId) { mutableStateOf(planOwner?.dayPlan?.peek()) }
    var planLoading by remember(conversationId) { mutableStateOf(false) }
    LaunchedEffect(conversationId) {
        if (plan == null) {
            planLoading = true
            plan = runCatching { planOwner?.dayPlan?.planFor() }.getOrNull()
            planLoading = false
        }
    }

    val posts by graph.feedStore.posts.collectAsStateWithLifecycle()
    val herPosts = remember(posts) {
        posts.filter { it.author == FeedStore.AUTHOR_HER }.sortedByDescending { it.at }
    }

    var tab by remember { mutableStateOf(HomeTab.PLAN) }
    val name = profile.nickname.trim().ifBlank { stringResource(R.string.app_name) }
    val nowPart = SchedulePart.at(LocalTime.now().hour)

    LilySubpage(
        title = "角色主页",
        onBack = onBack,
        action = {
            LilyIconButton(
                icon = Icons.Outlined.Settings,
                contentDescription = "角色设置",
                onClick = onOpenRoleSettings,
                iconSize = IconSize.md,
            )
        },
    ) {
        // 头部：头像卡 + 统计 + 两个操作按钮
        LilySection {
            LilyCard {
                Row(
                    Modifier.fillMaxWidth().padding(Space.xl),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.xl),
                ) {
                    PortraitAvatar(
                        graph,
                        SizeTokens.avatarProfile,
                        store = conversation?.portrait ?: graph.portrait,
                    )
                    Column(Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Space.sm),
                        ) {
                            Text(
                                name,
                                color = palette.ink,
                                fontSize = TypeScale.headline.size,
                                lineHeight = TypeScale.headline.line,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            Box(Modifier.size(8.dp).clip(CircleShape).background(palette.online))
                        }
                        Text(
                            profile.bio.trim().ifBlank { "还没写一句话" },
                            color = palette.ink3,
                            fontSize = TypeScale.caption.size,
                            lineHeight = TypeScale.caption.line,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }

                HorizontalDivider(color = palette.line)

                Row(
                    Modifier.fillMaxWidth().padding(horizontal = Space.xl, vertical = Space.lg),
                    horizontalArrangement = Arrangement.spacedBy(Space.lg),
                ) {
                    StatItem(
                        label = "陪伴",
                        value = relationship?.let { "${it.daysKnown(LocalDate.now())} 天" } ?: "刚开始",
                        modifier = Modifier.weight(1f),
                    )
                    StatItem(
                        label = "记忆",
                        value = "$memoryCount 条",
                        modifier = Modifier.weight(1f),
                    )
                    StatItem(
                        label = "今日",
                        value = "${plan?.blocks?.size ?: 0} 个时段",
                        modifier = Modifier.weight(1f),
                    )
                }

                Row(
                    Modifier.fillMaxWidth().padding(start = Space.xl, end = Space.xl, bottom = Space.xl),
                    horizontalArrangement = Arrangement.spacedBy(Space.lg),
                ) {
                    LilySecondaryButton(
                        onClick = onOpenCompanionship,
                        text = "陪伴与通话",
                        modifier = Modifier.weight(1f),
                    )
                    LilySecondaryButton(
                        onClick = onOpenRoleSettings,
                        text = "角色设置",
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        // 三分类
        Row(
            Modifier.fillMaxWidth().padding(start = Space.page, end = Space.page, top = Space.page),
            horizontalArrangement = Arrangement.spacedBy(Space.sm),
        ) {
            HomeTab.entries.forEach { item ->
                LilyChip(
                    selected = tab == item,
                    onClick = { tab = item },
                    label = item.label,
                )
            }
        }

        when (tab) {
            HomeTab.PLAN -> PlanTimeline(
                plan = plan,
                loading = planLoading,
                current = nowPart,
            )

            HomeTab.POSTS -> PostsPreview(
                posts = herPosts,
                onOpenAll = onOpenPosts,
            )

            HomeTab.MEMORY -> MemoryPreview(
                count = memoryCount,
                onOpenAll = onOpenMemory,
            )
        }

        LilySection {
            LilyList {
                LilyRow("通话记录", onClick = onOpenCallRecords)
                LilyRow("做梦", onClick = onOpenDream)
            }
        }
        Spacer(Modifier.height(Space.group))
    }
}

/** 统计小列：13 灰标签 + 17 正文字号的值。 */
@Composable
private fun StatItem(label: String, value: String, modifier: Modifier = Modifier) {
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
            fontSize = TypeScale.headline.size,
            lineHeight = TypeScale.headline.line,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

/** 六时段时间线：此刻那段用强调色标出来；还没有日程时整列显示「—」。 */
@Composable
private fun PlanTimeline(plan: DayPlan?, loading: Boolean, current: SchedulePart) {
    val palette = LocalLilyPalette.current
    LilySection {
        if (loading) {
            LilyInlineNotice("正在排今天的日程…")
        } else if (plan == null || !plan.isUsable) {
            LilyInlineNotice("今天还没排出日程，回音这会儿在做什么还不知道。")
        }
        Column(Modifier.fillMaxWidth()) {
            SchedulePart.entries.forEach { part ->
                val doing = plan?.takeIf { it.isUsable }?.block(part)?.doing?.trim().orEmpty()
                val isNow = part == current
                Row(
                    Modifier.fillMaxWidth().padding(vertical = Space.lg),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(Space.lg),
                ) {
                    Box(
                        Modifier
                            .padding(top = 6.dp)
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(if (isNow) palette.accent else palette.line2),
                    )
                    Text(
                        part.label,
                        color = if (isNow) palette.accent else palette.ink3,
                        fontSize = TypeScale.caption.size,
                        lineHeight = TypeScale.caption.line,
                        fontWeight = if (isNow) FontWeight.SemiBold else FontWeight.Normal,
                        modifier = Modifier.width(44.dp),
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            doing.ifBlank { "—" },
                            color = if (isNow) palette.ink else palette.ink2,
                            fontSize = TypeScale.body.size,
                            lineHeight = TypeScale.body.line,
                        )
                        if (isNow) {
                            Text(
                                "此刻",
                                color = palette.accent,
                                fontSize = TypeScale.label.size,
                                lineHeight = TypeScale.label.line,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 回音最近的三条动态；空态不编造内容。 */
@Composable
private fun PostsPreview(posts: List<FeedStore.Post>, onOpenAll: () -> Unit) {
    val palette = LocalLilyPalette.current
    LilySection {
        if (posts.isEmpty()) {
            LilyInlineNotice("回音还没发过动态。")
        } else {
            LilyList {
                posts.take(3).forEach { post ->
                    Column(Modifier.fillMaxWidth().padding(vertical = Space.lg)) {
                        Text(
                            post.text,
                            color = palette.ink,
                            fontSize = TypeScale.body.size,
                            lineHeight = TypeScale.body.line,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            postTime(post.at),
                            color = palette.ink3,
                            fontSize = TypeScale.label.size,
                            lineHeight = TypeScale.label.line,
                            modifier = Modifier.padding(top = Space.xs),
                        )
                    }
                }
                if (posts.size > 3) {
                    LilyRow("查看全部 ${posts.size} 条", onClick = onOpenAll)
                }
            }
        }
    }
}

/** 记忆分类：只报数，详情进记忆页。 */
@Composable
private fun MemoryPreview(count: Int, onOpenAll: () -> Unit) {
    val palette = LocalLilyPalette.current
    LilySection {
        LilyCard(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().padding(Space.xl)) {
                Text(
                    if (count > 0) "记得 $count 件事" else "还没有记住什么",
                    color = palette.ink,
                    fontSize = TypeScale.headline.size,
                    lineHeight = TypeScale.headline.line,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    "来自聊天和做梦的片段，都会收在这里。",
                    color = palette.ink3,
                    fontSize = TypeScale.caption.size,
                    lineHeight = TypeScale.caption.line,
                    modifier = Modifier.padding(top = Space.xs),
                )
            }
            LilyRow("查看全部记忆", onClick = onOpenAll)
        }
    }
}

/** 动态时间：今天只给时分，更早给月日。 */
private fun postTime(at: Long): String {
    val zoned = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault())
    return if (zoned.toLocalDate() == LocalDate.now()) {
        "%02d:%02d".format(zoned.hour, zoned.minute)
    } else {
        "${zoned.monthValue} 月 ${zoned.dayOfMonth} 日"
    }
}
