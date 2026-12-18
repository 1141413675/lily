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
 * 珍珠白玻璃 + 棱镜微光：亮色是带冷调的珍珠白，暗色是石墨黑；
 * 主行动用「反色」而不是彩色块，彩虹只出现在水波、玻璃边光和转场里，
 * 层级靠半透明玻璃面、发丝高光、大圆角与慢速流动的光，而不是色块和网格。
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
    /** 最上一层容器：弹层、浮起卡片。M3 的 surfaceContainerHighest。 */
    val surface4: Color,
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
    /** 收藏的图形与填充。 */
    val gold: Color,
    /** 收藏相关文字的强调色。 */
    val goldInk: Color,
    /** 弹层遮罩。 */
    val scrim: Color,
)

data class TypeToken(val size: TextUnit, val line: TextUnit)

object DesignTokens {
    val light = LilyPalette(
        bg = Color(0xFFEAF3F6),
        // 磨砂玻璃：所有面板都是半透明白，底下的马赛克水族馆透出来。
        surface = Color(0xB3FFFFFF),
        surface2 = Color(0x80FFFFFF),
        surface3 = Color(0x99FFFFFF),
        surface4 = Color(0xE0FFFFFF),
        ink = Color(0xFF0F1318),
        ink2 = Color(0xFF3C4650),
        ink3 = Color(0xFF5A646E),
        line = Color(0xA6FFFFFF),
        line2 = Color(0xD9FFFFFF),
        accent = Color(0xFF11161C),
        accentInk = Color(0xFFF7F9FC),
        accentSoft = Color(0x8CFFFFFF),
        accentOnSoft = Color(0xFF11161C),
        bubbleUser = Color(0xD91A222B),
        bubbleUserInk = Color(0xFFF7F9FC),
        bubbleAgent = Color(0xB8FFFFFF),
        bubbleAgentInk = Color(0xFF0F1318),
        online = Color(0xFF2C7A58),
        danger = Color(0xFFB83A3A),
        dangerSoft = Color(0xD9FBE8E8),
        onDangerSoft = Color(0xFF8A2222),
        like = Color(0xFFC03F5C),
        gold = Color(0xFF9A6B1F),
        goldInk = Color(0xFF7E5718),
        scrim = Color(0x66000000),
    )

    val dark = LilyPalette(
        isDark = true,
        bg = Color(0xFF05090E),
        surface = Color(0x9E0C1218),
        surface2 = Color(0x73202A33),
        surface3 = Color(0x99222B34),
        surface4 = Color(0xE6171E26),
        ink = Color(0xFFF4F7FA),
        ink2 = Color(0xFFC2CBD4),
        ink3 = Color(0xFF94A0AB),
        line = Color(0x33FFFFFF),
        line2 = Color(0x59FFFFFF),
        accent = Color(0xFFF4F7FA),
        accentInk = Color(0xFF0A0D11),
        accentSoft = Color(0x59222B34),
        accentOnSoft = Color(0xFFF4F7FA),
        bubbleUser = Color(0xE6EDF1F5),
        bubbleUserInk = Color(0xFF0A0D11),
        bubbleAgent = Color(0xA61A2129),
        bubbleAgentInk = Color(0xFFF4F7FA),
        online = Color(0xFF6BD89A),
        danger = Color(0xFFFF7373),
        dangerSoft = Color(0xD93A1719),
        onDangerSoft = Color(0xFFFFC6C6),
        like = Color(0xFFFF86A4),
        gold = Color(0xFFE9C27B),
        goldInk = Color(0xFFE9C27B),
        scrim = Color(0x99000000),
    )

}

/**
 * 字阶：Material 3 的 15 档，字号与行高取官方值（中文不设字距，见 Theme 里的说明）。
 *
 * 页面仍按 [display] / [title] / [headline] / [body] / [caption] / [label] 六个语义名取值，
 * 这六个名字分别指向下面对应的一档；以后要调某一层的字号，只改这里的指向。
 *
 * 相对上一版（30/22/17/15/13/12）的实际变化：大标题 30→32、小节标题 17→16、
 * 正文 15→16、说明 13→14，其余不变——都是 M3 官方值，正文变大一档后更好读。
 */
/** 棱镜色：只出现在水波、玻璃边光和转场里，不承担任何文字/按钮语义。 */
object Prism {
    val cyan = Color(0xFF42D9FF)
    val blue = Color(0xFF6C8CFF)
    val violet = Color(0xFFB183FF)
    val pink = Color(0xFFFF87C8)
    val peach = Color(0xFFFFB277)
    val mint = Color(0xFF67FFC6)
    val all = listOf(cyan, blue, violet, pink, peach, mint)
}

object TypeScale {
    // Display 57 / 45 / 36
    val displayLarge = TypeToken(57.sp, 64.sp)
    val displayMedium = TypeToken(45.sp, 52.sp)
    val displaySmall = TypeToken(36.sp, 44.sp)

    // Headline 32 / 28 / 24
    val headlineLarge = TypeToken(32.sp, 40.sp)
    val headlineMedium = TypeToken(28.sp, 36.sp)
    val headlineSmall = TypeToken(24.sp, 32.sp)

    // Title 22 / 16 / 14
    val titleLarge = TypeToken(22.sp, 28.sp)
    val titleMedium = TypeToken(16.sp, 24.sp)
    val titleSmall = TypeToken(14.sp, 20.sp)

    // Body 16 / 14 / 12
    val bodyLarge = TypeToken(16.sp, 24.sp)
    val bodyMedium = TypeToken(14.sp, 20.sp)
    val bodySmall = TypeToken(12.sp, 16.sp)

    // Label 14 / 12 / 11
    val labelLarge = TypeToken(14.sp, 20.sp)
    val labelMedium = TypeToken(12.sp, 16.sp)
    val labelSmall = TypeToken(11.sp, 16.sp)

    /** 一级页大标题（聊天 / 动态 / 我的）。M3 headlineLarge。 */
    val display = headlineLarge

    /** 二级页标题、卡片标题。M3 titleLarge。 */
    val title = titleLarge

    /** 小节标题、列表主文字。M3 titleMedium。 */
    val headline = titleMedium

    /** 正文、消息。M3 bodyLarge。 */
    val body = bodyLarge

    /** 说明、时间、来源。M3 bodyMedium。 */
    val caption = bodyMedium

    /** 标签、角标。M3 labelMedium。 */
    val label = labelMedium
}

/** 间距刻度：4 / 8 / 12 / 16，页面 20、分组 24、大区块 32。 */
/**
 * 布局断点：对齐 M3 窗口宽度分级（compact <600dp / medium 600–839 / expanded ≥840）。
 *
 * 目前只落一条规则：到 [wide] 就把整页收进 [page] 宽度并居中。手机永远走不到这条分支，
 * 所以它只影响平板、横屏和折叠屏展开，不会改动手机上的观感。
 */
object LayoutBreakpoints {
    val wide = 600.dp
    val page = 600.dp

    /** 双栏的起点；比 [wide] 更宽才值得并排，否则两栏都太窄。 */
    val twoPane = 840.dp
}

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

/** 圆角：按钮与输入框 14、中卡 16、卡片 20、气泡 20（贴角 6）、底部弹层 28。 */
object Radius {
    /** 图片小件、卡面图元：比 sm 再紧一档，只给贴图边缘用。 */
    val xs = 4.dp
    val sm = 8.dp
    val md = 14.dp
    val lg = 20.dp
    /** 等距房间与画框的取景框：比 lg 紧一档，之前有 8 处在用裸值 14。 */
    val panel = 14.dp
    val bubble = 20.dp
    val bubbleTail = 6.dp
    val sheet = 28.dp
    /** 等距场景的取景容器：场景画布专用，跟 UI 卡片不是一回事。 */
    val stage = 20.dp
    /** 全屏弹层；M3 的 extraLarge。 */
    val xl = 28.dp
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

    /** 底栏高度。M3 导航栏标准是 80dp：图标 24 + 间距 4 + 标签 16，上下各留 18 的呼吸。 */
    val navHeight = 80.dp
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
    /** 表情图统一边长。 */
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

/**
 * 动效：时长与曲线取 Material 3 的 motion token。
 *
 * - 时长：short3 150 / medium1 250 / medium2 300 / short2 100（按压）。
 * - 曲线：emphasized 用于有意义的位移与转场，进出各配一条加减速变体。
 *
 * [fast] / [base] / [slow] 是历史名字，指向上面的 token，页面不用改。
 */
object Motion {
    const val short2 = 100
    const val short3 = 150
    const val short4 = 200
    const val medium1 = 250
    const val medium2 = 300

    /** 淡出、收起这类要「快」的收尾。 */
    const val fast = short3

    /** 默认进出场。 */
    const val base = medium1

    /** 整页转场、大面积位移。 */
    const val slow = medium2

    /** 按压态，比 fast 更快。 */
    const val press = short2

    /** 环境动画周期（呼吸、渐变）与循环节拍，不属于 M3 token，是场景自己的节奏。 */
    const val ambient = 4_000
    const val loop = 1_200

    val emphasized: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    val emphasizedDecelerate: Easing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    val emphasizedAccelerate: Easing = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)

    /** 历史名：页面里写 [easing] 的地方都是 emphasized。 */
    val easing: Easing = emphasized

    fun <T> enter(): TweenSpec<T> = tween(base, easing = emphasizedDecelerate)
    fun <T> exit(): TweenSpec<T> = tween(fast, easing = emphasizedAccelerate)
    fun <T> pop(): TweenSpec<T> = tween(slow, easing = emphasized)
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
