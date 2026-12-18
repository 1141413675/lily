package dev.lily.app.privacy

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.lily.app.ui.LocalLilyPalette
import dev.lily.app.ui.SettingsGroup
import dev.lily.app.ui.SettingsNote
import dev.lily.app.ui.SettingsSubpage
import dev.lily.app.ui.Space

/**
 * 一页读得完的隐私说明。
 *
 * 设置里各处零散写着「只在本机、不上传」，拼起来不完整。这里按
 * 存在哪、什么时候会发出去、怎么导出、怎么删、卸载丢什么来讲，
 * 只说实际行为，不写没法兑现的承诺。
 */
@Composable
internal fun PrivacyDocScreen(onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    SettingsSubpage("隐私说明", onBack) {
        SettingsNote("这份说明讲实际发生的事，不用法律套话。")

        SettingsGroup("数据存在哪") {
            SettingsNote("聊天记录、记下来的事、照片、语音、动态、你填的资料和使用统计，都放在这台手机里 App 自己的目录。")
            SettingsNote("App 不需要注册账号，也没有把数据同步到云端的开关：聊天请求直接发给你在「模型」里填的服务地址。系统备份是关着的，换手机或刷机不会把这些自动带过去。")
        }

        SettingsGroup("用模型时会发出去什么") {
            SettingsNote("服务商要拿到内容才能生成结果。具体会发这些：")
            DocList(
                listOf(
                    "聊天：你发的话、最近一段对话、角色的人设、你说过的资料、关系状态和检索到的相关记忆。",
                    "拍照提问：压缩后的一张图片。",
                    "看屏幕或操作手机：当前屏幕的压缩截图，用来判断看到了什么、下一步点哪里。",
                    "语音：你说话的录音发给语音识别服务商；回复的文字发给语音合成服务商。",
                    "画图：描述文字、参考图和少量上下文。",
                    "做梦、写动态、整理记忆：相关的聊天片段和记忆。",
                    "记忆检索：开启语义检索后，记下的内容会发给向量模型服务商，用来建索引。",
                    "健康数据：接上以后，步数、睡眠、心率这些会作为背景每轮带过去；你要求查某一项时，查到的结果也会发出去。",
                    "日程：授权日历后，近期的日程会作为背景带过去。",
                    "联网搜索、读链接：搜索词或网址。",
                    "你自己接的 MCP 服务或其他外部工具：按那个服务要求发送，不一定是模型服务商。",
                ),
            )
            SettingsNote("分享音乐链接、查歌名时会访问对应音乐平台的公开接口，发出去的是歌名或链接，不是聊天内容。")
            SettingsNote("这些内容对方怎么保存、保存多久，由服务商的隐私政策决定，这台手机管不了，也没法替你删掉已经发出去的部分。")
        }

        SettingsGroup("只留在本机的") {
            DocList(
                listOf(
                    "使用时长、token 用量、收藏、未读状态、最近删除、应用锁和通知设置。",
                    "照片、语音、头像的原文件。",
                    "模型配置存在本机；API Key 另外加密后保存。",
                ),
            )
            SettingsNote("要分清一件事：聊天记录本身存在本机，但聊天时上面说的那部分内容会被发给模型服务商。所以「存在本机」不等于「从不出手机」。")
        }

        SettingsGroup("怎么备份与导出") {
            SettingsNote("去「我的 → 使用与陪伴 → 完整备份（含图片语音）」。会把聊天、记忆、照片、语音、角色资料和设置打成一个包，可选择设置密码加密，再用系统分享保存。")
            SettingsNote("换机后选「导入 / 恢复数据」就能读回；API Key 是加密凭据，不导出，换机后需要重新填写。")
            SettingsNote("「导出交互数据」另外提供一份文字 JSON，方便自己查看；图片和语音只登记，不打包。")
        }

        SettingsGroup("权限说明") {
            DocList(
                listOf(
                    "麦克风：只在按住说话、语音通话和音色复刻时使用；不录音时不会采集。",
                    "相机：只在通话里你主动「给回音看」或拍一张照片时使用。",
                    "通知：用于回音的主动消息、提醒和通话常驻通知；不授权不影响聊天。",
                    "日历：授只读权限后，近期日程会作为聊天背景；不授权就不读。",
                    "健康数据：Health Connect 授权后读取步数、心率、睡眠等，用于聊天背景；可随时在系统里撤销。",
                    "悬浮窗：只在通话切到后台时显示悬浮胶囊；不授权就退回普通通知。",
                    "安装 APK：只在应用内更新时使用，安装前仍会由系统确认。",
                    "闹钟/提醒：用于角色替你设置的提醒，不读取你的其他闹钟。",
                ),
            )
            SettingsNote("权限都在功能真正用到时才申请；拒绝某项只会让对应功能不可用，不会影响聊天本身。")
        }

        SettingsGroup("怎么彻底删除") {
            SettingsNote("去「我的 → 使用与陪伴 → 彻底删除所有交互数据」，二次确认后删掉聊天、记忆、照片、语音、动态、资料和使用统计。删了不能恢复。")
            SettingsNote("模型配置和 API Key 不在这项里。要清掉，去「模型」把填过的地址和 Key 清空保存，或者卸载 App。")
            SettingsNote("应用锁、通知设置和年龄声明也不属于交互数据，会保留。")
        }

        SettingsGroup("卸载会丢什么") {
            SettingsNote("卸载会把 App 私有目录整个清空：聊天、记忆、照片、语音、动态、资料、设置和 API Key 都没了。没有云端备份，卸载后找不回来。")
            SettingsNote("想留一份，卸载前先导出。你手动保存到系统相册的图片不在 App 目录里，卸载不影响。")
        }

        SettingsGroup("年龄与未成年人模式") {
            SettingsNote("第一次打开会确认一次年龄，选完记住。选「未满 18 岁」会打开未成年人模式：每天有固定使用时长，到点锁住，第二天恢复，之后可以在「使用与陪伴」里调整。")
        }
    }
}

@Composable
private fun DocList(items: List<String>) {
    val palette = LocalLilyPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        items.forEach { line ->
            Text(
                "· $line",
                style = MaterialTheme.typography.bodyMedium,
                color = palette.ink2,
                modifier = Modifier,
            )
        }
    }
}
