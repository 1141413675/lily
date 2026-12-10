package dev.lily.app.ui

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 设计 token 的唯一来源。
 *
 * 全站只有中性灰阶，色相只出现在四处且必须和功能对应：
 * 在线与已完成（绿）、危险与未读（红）、已点赞（红）、金币与礼物与收藏（金）。
 * 强调靠反色，不靠色相；层级靠留白、字号和发丝线，不靠色块与阴影。
 * 黑金（[LuxPalette]）是唯一的金属渐变，只用在钱上：转账支票、礼盒、钱包余额卡。
 */
data class LilyPalette(
    /** 当前是不是暗色主题。 */
    val isDark: Boolean = false,
    val bg: Color,
    val surface: Color,
    /** 分组底、输入框、角色气泡。 */
    val surface2: Color,
    /** 按压态、占位块、骨架。 */
    val surface3: Color,
    val ink: Color,
    val ink2: Color,
    val ink3: Color,
    val line: Color,
    val line2: Color,
    /** 强调 = 反色：值等于 ink。 */
    val accent: Color,
    val accentInk: Color,
    val accentSoft: Color,
    val accentOnSoft: Color,
    val bubbleUser: Color,
    val bubbleUserInk: Color,
    val bubbleAgent: Color,
    val bubbleAgentInk: Color,
    /** 在线与已完成：只做图形，不做文字。 */
    val online: Color,
    val danger: Color,
    /** 错误提示卡专用：底色与正文成对给出，暗色下也不会出现深底深字。 */
    val dangerSoft: Color,
    val onDangerSoft: Color,
    /** 已点赞的爱心。 */
    val like: Color,
    /** 金币、礼物、收藏的图形与填充。 */
    val gold: Color,
    /** 金币与礼物价格文字。 */
    val goldInk: Color,
    /** 弹层遮罩。 */
    val scrim: Color,
)

/** 黑金卡一套：转账支票、礼盒、钱包余额卡共用。黑不用纯黑，金只给金额、一条发丝线和 1px 描边。 */
data class LuxPalette(
    val bg: Color,
    /** 漆面高光。 */
    val bg2: Color,
    /** 金色发丝线与描边。 */
    val line: Color,
    val goldHi: Color,
    val gold: Color,
    val goldLo: Color,
    val ink: Color,
    val ink2: Color,
    /** 卡面上一道极淡的白高光。 */
    val hi: Color,
)

data class TypeToken(val size: TextUnit, val line: TextUnit)

object DesignTokens {
    val light = LilyPalette(
        bg = Color(0xFFFFFFFF),
        surface = Color(0xFFFFFFFF),
        surface2 = Color(0xFFF5F5F5),
        surface3 = Color(0xFFEBEBEB),
        ink = Color(0xFF111111),
        ink2 = Color(0xFF555555),
        ink3 = Color(0xFF696969),
        line = Color(0xFFE6E6E6),
        line2 = Color(0xFFD2D2D2),
        accent = Color(0xFF111111),
        accentInk = Color(0xFFFFFFFF),
        accentSoft = Color(0xFFF5F5F5),
        accentOnSoft = Color(0xFF111111),
        // 用户气泡比设计稿的 #111 略浅一档：让白色按压波纹可见，也保留黑白倒挂的关系。
        bubbleUser = Color(0xFF2B2B30),
        bubbleUserInk = Color(0xFFFFFFFF),
        bubbleAgent = Color(0xFFF5F5F5),
        bubbleAgentInk = Color(0xFF111111),
        online = Color(0xFF2E8B57),
        danger = Color(0xFFB3261E),
        dangerSoft = Color(0xFFFBECEA),
        onDangerSoft = Color(0xFF8C1D18),
        like = Color(0xFFE5484D),
        gold = Color(0xFFC26A00),
        goldInk = Color(0xFF8F5A00),
        scrim = Color(0x66000000),
    )

    val dark = LilyPalette(
        isDark = true,
        bg = Color(0xFF0A0A0A),
        surface = Color(0xFF0A0A0A),
        surface2 = Color(0xFF1A1A1A),
        surface3 = Color(0xFF262626),
        ink = Color(0xFFF2F2F2),
        ink2 = Color(0xFFB0B0B0),
        ink3 = Color(0xFF8C8C8C),
        line = Color(0xFF242424),
        line2 = Color(0xFF3A3A3A),
        accent = Color(0xFFF2F2F2),
        accentInk = Color(0xFF0A0A0A),
        accentSoft = Color(0xFF1A1A1A),
        accentOnSoft = Color(0xFFF2F2F2),
        bubbleUser = Color(0xFFF2F2F2),
        bubbleUserInk = Color(0xFF0A0A0A),
        bubbleAgent = Color(0xFF1A1A1A),
        bubbleAgentInk = Color(0xFFF2F2F2),
        online = Color(0xFF5FBF8F),
        danger = Color(0xFFE0736B),
        dangerSoft = Color(0xFF2E1A19),
        onDangerSoft = Color(0xFFF2C6C2),
        like = Color(0xFFFF6369),
        gold = Color(0xFFF5A524),
        goldInk = Color(0xFFF5A524),
        scrim = Color(0x99000000),
    )

    /** 黑金：两套主题共用同一组金色，只换底色与发丝线浓度。 */
    val luxLight = LuxPalette(
        bg = Color(0xFF0E0E10),
        bg2 = Color(0xFF1D1D21),
        line = Color(0x85D4AF6A),
        goldHi = Color(0xFFF3DDA6),
        gold = Color(0xFFD4AF6A),
        goldLo = Color(0xFFA8823A),
        ink = Color(0xFFFFFFFF),
        ink2 = Color(0x99FFFFFF),
        hi = Color(0x14FFFFFF),
    )

    val luxDark = LuxPalette(
        bg = Color(0xFF17171A),
        bg2 = Color(0xFF26262B),
        line = Color(0x75D4AF6A),
        goldHi = Color(0xFFF3DDA6),
        gold = Color(0xFFD4AF6A),
        goldLo = Color(0xFFA8823A),
        ink = Color(0xFFFFFFFF),
        ink2 = Color(0x9EFFFFFF),
        hi = Color(0x1AFFFFFF),
    )
}

/**
 * 字号固定六档：30 / 22 / 17 / 15 / 13 / 12，行高成对给出。
 *
 * 辅助文字不再低于 AA；装饰性小字不再承载信息，所以没有 micro。
 */
object TypeScale {
    val display = TypeToken(30.sp, 36.sp)
    val title = TypeToken(22.sp, 28.sp)
    val headline = TypeToken(17.sp, 24.sp)
    val body = TypeToken(15.sp, 22.sp)
    /** 说明、时间、来源。 */
    val caption = TypeToken(13.sp, 18.sp)
    /** 标签、角标。 */
    val label = TypeToken(12.sp, 16.sp)

    // M3 槽位的别名，不是新档位：页面按语义名取值，迁移完成后逐个换掉。
    val titleLarge = title
    val titleMedium = body
    val titleSmall = caption
    val labelMedium = label
    val labelSmall = label
}

/** 间距刻度：4 / 8 / 12 / 16，页面 20、分组 24、大区块 32。 */
object Space {
    val xs = 4.dp
    val sm = 8.dp
    val lg = 12.dp
    val xl = 16.dp
    val page = 20.dp
    /** 设置/资料页分组之间的间距。 */
    val group = 24.dp
    /** 大区块之间、空态上下。 */
    val xxl = 32.dp
    /** 多图拼接的细缝；图片统一裁切后不再按原图尺寸让步。 */
    val imageGap = 2.dp
}

/** 圆角：按钮与输入框 8、中卡 12、卡片与对话框 16、气泡 18（贴角 6）、底部弹层 24。 */
object Radius {
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val bubble = 18.dp
    val bubbleTail = 6.dp
    val sheet = 24.dp
    val pill = 999.dp
}

/** 常用尺寸：头像、气泡最大宽度、导航与输入区高度。 */
object SizeTokens {
    /**
     * 头像只有四档：头部 28、列表 40、资料 72、通话舞台 112。
     * 旧名保留为别名，页面迁移期间取值一致。
     */
    val avatarHeader = 28.dp
    val avatarRow = 40.dp
    val avatarProfile = 72.dp
    val avatarStage = 112.dp
    /** 来电头像的环底：比舞台小一档，环才露得出来。 */
    val avatarRing = 96.dp

    val avatarFeed = avatarHeader
    val avatarSm = avatarHeader
    val avatarMd = avatarRow
    val avatarEntry = avatarRow
    val avatarLg = avatarRow

    val navHeight = 56.dp
    /** 顶栏高度：二级页统一 56。 */
    val topBar = 56.dp
    /** 一级页（会话、动态、我的）的大标题栏，固定 64。 */
    val pageHeader = 64.dp
    /** 行内转圈：只用于紧贴文字的小号忙碌提示。 */
    val inlineSpinner = 14.dp
    /** 未读：8dp 红点，外加 2dp 底色环；不显示数字。 */
    val unreadDot = 8.dp
    val unreadRing = 2.dp
    /** 选择器里的格子最小高：音色、供应商这类带说明的选项。 */
    val optionCard = 72.dp
    /** 底部选择器内容的最大高：超过后内部滚动。 */
    val sheetMaxHeight = 460.dp
    /** 所有可点元素的最小热区，视觉图标仍按 IconSize 取 18–20dp。 */
    val touchTarget = 48.dp
    /** 带框图标按钮的可见圆：热区仍是 48。 */
    val iconButtonVisual = 36.dp
    /** 列表行最小高：单行、双行（带说明）、会话列表。 */
    val rowSingle = 52.dp
    val rowDouble = 64.dp
    val rowConversation = 72.dp
    /** 表情图统一边长：单聊、群聊同尺寸。 */
    val sticker = 104.dp
    /** 发丝线：分隔线、描边统一 1dp，不写裸值。 */
    val hairline = 1.dp
    /** 气泡最多占内容宽度的 80%，给对侧和留白留出呼吸。 */
    const val bubbleMaxWidth = 0.80f
    /** 气泡内边距：文字/图片统一 14×10，语音略高 13。 */
    val bubblePadX = 14.dp
    val bubblePadY = 10.dp
    val bubblePadVoiceY = 13.dp
    /** 单图最高按 4:5 竖图展示；更长的竖图上下留白，不裁切。 */
    const val feedImageMaxAspect = 4f / 5f
}

/** 动效只有三档时长和一条曲线；另有按压与环境动画的节拍。 */
object Motion {
    const val fast = 120
    const val base = 180
    const val slow = 240
    /** 按压态，比 fast 更快。 */
    const val press = 80
    /** 环境动画周期（呼吸、渐变）。 */
    const val ambient = 4_000
    /** 循环小动画（在线点、播放波形）的节拍。 */
    const val loop = 1_200

    val easing: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    fun <T> enter(): TweenSpec<T> = tween(base, easing = easing)
    fun <T> exit(): TweenSpec<T> = tween(fast, easing = easing)
    fun <T> pop(): TweenSpec<T> = tween(slow, easing = easing)
}

/** 图标尺寸统一四档，新页面不再随手写 dp。 */
object IconSize {
    val sm = 16.dp
    val md = 18.dp
    val lg = 20.dp
    /** 底栏图标。 */
    val nav = 24.dp
    val xl = 24.dp
}
