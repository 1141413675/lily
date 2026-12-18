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
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.DynamicFeed
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material3.Icon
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
import dev.lily.app.persona.AgentDirectory
import dev.lily.app.schedule.SchedulePart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalTime

/** 「生活」：回音和你一起过日子的入口集合。 */
@Composable
internal fun LifeScreen(
    graph: AppGraph,
    onOpenFeed: () -> Unit,
    onOpenHome: () -> Unit,
    onOpenMemory: () -> Unit,
    onOpenRelationship: () -> Unit,
    onOpenHealth: () -> Unit,
    onOpenCalls: () -> Unit,
    onOpenDream: () -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        LilyPageHeader(title = stringResource(R.string.nav_life))
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 96.dp)) {
            LifeTodayCard(graph, onOpenHome = onOpenHome, onOpenFeed = onOpenFeed)
            LilySection("一起生活") {
                LilyList {
                    LilyRow("动态", value = "回音今天发了什么", icon = Icons.Outlined.DynamicFeed, iconTint = Prism.cyan, onClick = onOpenFeed)
                    LilyRow("回音的日程", value = "今天怎么过", icon = Icons.Outlined.CalendarMonth, iconTint = Prism.violet, onClick = onOpenHome)
                    LilyRow("关系", value = "相识天数与相处方式", icon = Icons.Outlined.FavoriteBorder, iconTint = Prism.pink, onClick = onOpenRelationship)
                    LilyRow("记忆", value = "回音记住的事", icon = Icons.Outlined.AutoStories, iconTint = Prism.peach, onClick = onOpenMemory)
                }
            }
            LilySection("身体与日子") {
                LilyList {
                    LilyRow("健康", value = "步数、睡眠与心率", icon = Icons.Outlined.MonitorHeart, iconTint = Prism.mint, onClick = onOpenHealth)
                    LilyRow("通话记录", value = "听过的每一句", icon = Icons.Outlined.Call, iconTint = Prism.cyan, onClick = onOpenCalls)
                    LilyRow("做梦", value = "夜里整理白天的事", icon = Icons.Outlined.Bedtime, iconTint = Prism.violet, onClick = onOpenDream)
                }
            }
        }
    }
}


@Composable
private fun LifeTodayCard(graph: AppGraph, onOpenHome: () -> Unit, onOpenFeed: () -> Unit) {
    val palette = LocalLilyPalette.current
    val profile by graph.agentDirectory.primary.collectAsStateWithLifecycle()
    val conversation = remember { graph.conversation(AgentDirectory.PRIMARY_ID) }
    var planText by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            planText = runCatching {
                conversation?.dayPlan?.peek()?.block(SchedulePart.at(LocalTime.now().hour))?.doing
            }.getOrNull().orEmpty()
        }
    }
    val posts by graph.feedStore.posts.collectAsStateWithLifecycle()
    val latest = remember(posts) { posts.maxByOrNull { it.at } }
    val name = profile.persona.nameOr(stringResource(R.string.app_name))

    LilySection {
        LilyCard(Modifier.fillMaxWidth().pressClickable(pressedScale = 0.99f, onClick = onOpenHome)) {
            Column(Modifier.fillMaxWidth().padding(Space.xl), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(Space.lg),
                    verticalAlignment = Alignment.CenterVertically,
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
                            planText.ifBlank { "今天还没排日程" },
                            color = palette.ink2,
                            fontSize = TypeScale.body.size,
                            lineHeight = TypeScale.body.line,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Icon(Icons.Outlined.ChevronRight, contentDescription = null, tint = palette.ink3, modifier = Modifier.size(IconSize.lg))
                }
                if (latest != null) {
                    Spacer(Modifier.height(Space.xs))
                    Row(
                        Modifier.fillMaxWidth().pressClickable(pressedScale = 0.99f, onClick = onOpenFeed),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "最近动态：${latest.text.take(34).ifBlank { "回音发了一条动态" }}",
                            color = palette.ink3,
                            fontSize = TypeScale.caption.size,
                            lineHeight = TypeScale.caption.line,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Icon(Icons.Outlined.ChevronRight, contentDescription = null, tint = palette.ink3, modifier = Modifier.size(IconSize.sm))
                    }
                }
            }
        }
    }
}
