package dev.lily.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.lily.app.AppGraph
import dev.lily.app.R

/** 「生活」：她和你一起过日子的入口集合。 */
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
    onOpenDevice: () -> Unit,
    onOpenMcp: () -> Unit,
    onOpenSkills: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        LilyPageHeader(title = stringResource(R.string.nav_life))
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 96.dp)) {
            LilySection("一起生活") {
                LilyList {
                    LilyRow("动态", value = "她今天发了什么", onClick = onOpenFeed)
                    LilyRow("她的日程", value = "今天怎么过", onClick = onOpenHome)
                    LilyRow("关系", value = "相识天数与相处方式", onClick = onOpenRelationship)
                    LilyRow("记忆", value = "她记住的事", onClick = onOpenMemory)
                }
            }
            LilySection("身体与日子") {
                LilyList {
                    LilyRow("健康", value = "步数、睡眠与心率", onClick = onOpenHealth)
                    LilyRow("通话记录", value = "听过的每一句", onClick = onOpenCalls)
                    LilyRow("做梦", value = "夜里整理白天的事", onClick = onOpenDream)
                }
            }
            LilySection("她能做到的") {
                LilyList {
                    LilyRow("设备与无障碍", value = "让她替你操作手机", onClick = onOpenDevice)
                    LilyRow("外部服务（MCP）", value = "地图、出行等", onClick = onOpenMcp)
                    LilyRow("技能", value = "她能执行的工作流", onClick = onOpenSkills)
                }
            }
            LilySection("设置") {
                LilyList {
                    LilyRow("她与我的设置", onClick = onOpenSettings)
                }
            }
        }
    }
}
