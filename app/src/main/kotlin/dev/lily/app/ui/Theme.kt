package dev.lily.app.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import dev.lily.app.ChatSounds
import androidx.core.view.WindowCompat
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.material3.Typography
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

/** 当前生效的语义色；字号与颜色都以 DesignTokens 为唯一来源。 */
val LocalLilyPalette = staticCompositionLocalOf { DesignTokens.light }

/**
 * 系统「移除动画」（动画缩放为 0）时为 false。
 * 所有时长压到 0，循环动画停在静止帧；无障碍开关和系统设置都走这一条。
 */
val LocalMotionEnabled = staticCompositionLocalOf { true }

/** 全局短音：落指、转场、面板展开都走同一个 SoundPool，不在页面里各建一份。 */
val LocalUiSounds = staticCompositionLocalOf<ChatSounds?> { null }

@Composable
fun enterTween(): TweenSpec<Float> =
    if (LocalMotionEnabled.current) Motion.enter() else tween(0, easing = Motion.easing)

@Composable
fun exitTween(): TweenSpec<Float> =
    if (LocalMotionEnabled.current) Motion.exit() else tween(0, easing = Motion.easing)

@Composable
fun popTween(): TweenSpec<Float> =
    if (LocalMotionEnabled.current) Motion.pop() else tween(0, easing = Motion.easing)

/** 按压态只走 90ms；关闭动画时直接跳到终值。 */
@Composable
fun pressTween(): TweenSpec<Float> =
    if (LocalMotionEnabled.current) tween(Motion.press, easing = Motion.easing) else tween(0)

/** 列表项让位：跟进入同一条时长与曲线，但目标是位移。 */
@Composable
fun placementTween(): TweenSpec<IntOffset> =
    if (LocalMotionEnabled.current) Motion.enter() else tween(0, easing = Motion.easing)

/** 高度类变化（撤回、展开引用条）用 240ms，避免内容跳变。 */
@Composable
fun sizeTween(): TweenSpec<IntSize> =
    if (LocalMotionEnabled.current) tween(Motion.slow, easing = Motion.easing) else tween(0)

/** expandVertically / shrinkVertically 需要 IntSize 规格。 */
@Composable
fun enterSizeTween(): TweenSpec<IntSize> =
    if (LocalMotionEnabled.current) tween(Motion.base, easing = Motion.easing) else tween(0)

@Composable
fun exitSizeTween(): TweenSpec<IntSize> =
    if (LocalMotionEnabled.current) tween(Motion.fast, easing = Motion.easing) else tween(0)

/** slideIn/OutVertically 需要 IntOffset 规格。 */
@Composable
fun slideTween(): TweenSpec<IntOffset> =
    if (LocalMotionEnabled.current) tween(Motion.base, easing = Motion.easing) else tween(0)

@Composable
fun exitSlideTween(): TweenSpec<IntOffset> =
    if (LocalMotionEnabled.current) tween(Motion.fast, easing = Motion.easing) else tween(0)

/** 需要等动画结束再做事时，用这个把等待也一起静音。 */
@Composable
fun motionMillis(ms: Int): Long = if (LocalMotionEnabled.current) ms.toLong() else 0L

/** 读系统动画缩放；用户在开发者选项或无障碍里关掉动画时立即生效。 */
@Composable
fun rememberReduceMotion(): Boolean {
    val context = LocalContext.current
    val resolver = context.contentResolver
    fun read(): Boolean {
        val animator = Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        val transition = Settings.Global.getFloat(resolver, Settings.Global.TRANSITION_ANIMATION_SCALE, 1f)
        return animator == 0f || transition == 0f
    }
    var reduce by remember { mutableStateOf(read()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(resolver, lifecycle) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                reduce = read()
            }
        }
        resolver.registerContentObserver(
            Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer,
        )
        resolver.registerContentObserver(
            Settings.Global.getUriFor(Settings.Global.TRANSITION_ANIMATION_SCALE), false, observer,
        )
        val lifecycleObserver = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) reduce = read()
        }
        lifecycle.addObserver(lifecycleObserver)
        onDispose {
            resolver.unregisterContentObserver(observer)
            lifecycle.removeObserver(lifecycleObserver)
        }
    }
    return reduce
}

/**
 * 亮色是中性白场，暗色是近黑场；全站只有灰阶，色相只出现在四处语义上。
 * 颜色与字号全部取自 DesignTokens（唯一来源），这里只做 Material 映射，不改业务逻辑。
 */
@Composable
fun LilyTheme(mode: dev.lily.app.appearance.ThemeMode = dev.lily.app.appearance.ThemeMode.SYSTEM, content: @Composable () -> Unit) {
    val dark = when (mode) {
        dev.lily.app.appearance.ThemeMode.LIGHT -> false
        dev.lily.app.appearance.ThemeMode.DARK -> true
        dev.lily.app.appearance.ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val t = (if (dark) DesignTokens.dark else DesignTokens.light).copy(isDark = dark)
    val scheme = if (dark) darkColorScheme(
        primary = t.accent, onPrimary = t.accentInk,
        primaryContainer = t.accentSoft, onPrimaryContainer = t.accentOnSoft,
        secondary = t.accent, onSecondary = t.accentInk,
        secondaryContainer = t.accentSoft, onSecondaryContainer = t.accentOnSoft,
        tertiary = t.accent, onTertiary = t.accentInk,
        tertiaryContainer = t.accentSoft, onTertiaryContainer = t.accentOnSoft,
        background = t.bg, onBackground = t.ink,
        surface = t.surface, onSurface = t.ink,
        surfaceVariant = t.surface2, onSurfaceVariant = t.ink2,
        surfaceContainerLowest = t.bg, surfaceContainerLow = t.surface2,
        surfaceContainer = t.surface2, surfaceContainerHigh = t.surface3, surfaceContainerHighest = t.surface4,
        surfaceBright = t.surface, surfaceDim = t.bg,
        inverseSurface = t.ink, inverseOnSurface = t.accentInk,
        outline = t.line, outlineVariant = t.line, scrim = t.scrim,
        error = t.danger, onError = t.accentInk,
        errorContainer = t.dangerSoft, onErrorContainer = t.onDangerSoft,
    ) else lightColorScheme(
        primary = t.accent, onPrimary = t.accentInk,
        primaryContainer = t.accentSoft, onPrimaryContainer = t.accentOnSoft,
        secondary = t.accent, onSecondary = t.accentInk,
        secondaryContainer = t.accentSoft, onSecondaryContainer = t.accentOnSoft,
        tertiary = t.accent, onTertiary = t.accentInk,
        tertiaryContainer = t.accentSoft, onTertiaryContainer = t.accentOnSoft,
        background = t.bg, onBackground = t.ink,
        surface = t.surface, onSurface = t.ink,
        surfaceVariant = t.surface2, onSurfaceVariant = t.ink2,
        surfaceContainerLowest = t.bg, surfaceContainerLow = t.surface2,
        surfaceContainer = t.surface2, surfaceContainerHigh = t.surface3, surfaceContainerHighest = t.surface4,
        surfaceBright = t.surface, surfaceDim = t.bg,
        inverseSurface = t.ink, inverseOnSurface = t.accentInk,
        outline = t.line, outlineVariant = t.line, scrim = t.scrim,
        error = t.danger, onError = t.accentInk,
        errorContainer = t.dangerSoft, onErrorContainer = t.onDangerSoft,
    )
    val typography = lilyTypography()
    val reduceMotion = rememberReduceMotion()
    // 状态栏和导航栏的图标明暗要跟着 App 自己的明暗走，不能跟着系统走：
    // 主题选了「一直亮」而系统在深色时，图标会是白的，白底上等于看不见。
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = view.context.findActivity()?.window ?: return@SideEffect
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !dark
            controller.isAppearanceLightNavigationBars = !dark
        }
    }
    CompositionLocalProvider(
        LocalLilyPalette provides t,
        LocalMotionEnabled provides !reduceMotion,
    ) {
        MaterialTheme(colorScheme = scheme, typography = typography, shapes = lilyShapes(), content = content)
    }
}

/**
 * 全 app 的字号档位：30 / 22 / 17 / 15 / 13 / 12，六档，行高成对。
 *
 * 抽成顶层函数是为了让守卫测试（`DesignTokenGuardTest`）能直接检查它——
 * 规范要能失败，而不是只写在文档里。
 * M3 的槽位是别名，不是新档位。
 */
/**
 * M3 的五个圆角槽位，值全部取自 [Radius]。
 *
 * 之前 MaterialTheme 只传了配色和字阶，没传 shapes，于是 Material 组件走
 * 4/8/12/16/28 的默认值，自绘组件走 Radius 的 8/12/16/18/24——同一个屏幕上
 * 能看到两套圆角。接上之后，弹层、对话框、输入框和自绘卡片统一到一套。
 */
internal fun lilyShapes(): Shapes = Shapes(
    extraSmall = RoundedCornerShape(Radius.sm),
    small = RoundedCornerShape(Radius.md),
    medium = RoundedCornerShape(Radius.lg),
    large = RoundedCornerShape(Radius.sheet),
    extraLarge = RoundedCornerShape(Radius.xl),
)

internal fun lilyTypography(): Typography {
    // 15 个槽位一一对上 M3 的字号与行高；中文不设字距（见 DesignTokenGuardTest）。
    // 字重是品牌选择而非 M3 默认：M3 里 display / headline / title 是 400，
    // Lily 统一用 600 让标题更「实」，body 400、label 500 与 M3 一致。
    fun slot(token: TypeToken, weight: FontWeight?) = TextStyle(
        fontFamily = LilySans,
        fontSize = token.size,
        lineHeight = token.line,
        fontWeight = weight,
    )

    return Typography(
        displayLarge = slot(TypeScale.displayLarge, FontWeight.SemiBold),
        displayMedium = slot(TypeScale.displayMedium, FontWeight.SemiBold),
        displaySmall = slot(TypeScale.displaySmall, FontWeight.SemiBold),
        headlineLarge = slot(TypeScale.headlineLarge, FontWeight.SemiBold),
        headlineMedium = slot(TypeScale.headlineMedium, FontWeight.SemiBold),
        headlineSmall = slot(TypeScale.headlineSmall, FontWeight.SemiBold),
        titleLarge = slot(TypeScale.titleLarge, FontWeight.SemiBold),
        titleMedium = slot(TypeScale.titleMedium, FontWeight.SemiBold),
        titleSmall = slot(TypeScale.titleSmall, FontWeight.SemiBold),
        bodyLarge = slot(TypeScale.bodyLarge, FontWeight.Normal),
        bodyMedium = slot(TypeScale.bodyMedium, FontWeight.Normal),
        bodySmall = slot(TypeScale.bodySmall, FontWeight.Normal),
        labelLarge = slot(TypeScale.labelLarge, FontWeight.Medium),
        labelMedium = slot(TypeScale.labelMedium, FontWeight.Medium),
        labelSmall = slot(TypeScale.labelSmall, FontWeight.Medium),
    )
}

/** 数字与计时用等宽，避免通话秒数跳动。 */
val MonoDigits = FontFamily.Monospace

/** 文字型操作补到 48dp 最小热区：只扩大可点范围，不改视觉高度。 */
fun Modifier.tapTarget(): Modifier = heightIn(min = SizeTokens.touchTarget)

/**
 * 按压缩放：只跟同一个 interactionSource 的按下态，90ms 沉下去、松手 90ms 回来。
 * 图标 0.90–0.92，整卡 0.98，避免「过重」。
 */
@Composable
fun Modifier.pressScale(interactionSource: InteractionSource, pressedScale: Float = 0.92f): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = pressTween(),
        label = "pressScale",
    )
    return graphicsLayer { scaleX = scale; scaleY = scale }
}

/** 可点 + 按压缩放，替代裸 clickable：涟漪仍在，多一层轻微下沉。 */
@Composable
fun Modifier.pressClick(
    enabled: Boolean = true,
    pressedScale: Float = 0.92f,
    onClick: () -> Unit,
): Modifier = pressClickable(enabled, pressedScale, onClick = onClick)

/**
 * 按下有缩放反馈的点击；带长按时也走同一套缩放。
 *
 * 长按用来露出「收藏 / 删除」这类不常用但不能没有的操作——
 * 微信、QQ 都是在会话列表上长按出菜单。
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun Modifier.pressClickable(
    enabled: Boolean = true,
    pressedScale: Float = 0.92f,
    onClick: () -> Unit = {},
    onLongClick: (() -> Unit)? = null,
): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val haptic = LocalHapticFeedback.current
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = pressTween(),
        label = "pressClick",
    )
    return graphicsLayer { scaleX = scale; scaleY = scale }
        .combinedClickable(
            interactionSource = source,
            indication = LocalIndication.current,
            enabled = enabled,
            onLongClick = onLongClick,
            onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            },
        )
}

/**
 * 二级页统一入场：180ms 淡入 + 8dp 上移，与底栏、页面转场同一曲线。
 * 返回不做退出动画：返回要跟手，宁可即时。
 */
@Composable
fun SubpageEnter(content: @Composable () -> Unit) {
    val appear = remember { MutableTransitionState(false).apply { targetState = true } }
    val lift = with(LocalDensity.current) { 8.dp.roundToPx() }
    AnimatedVisibility(
        visibleState = appear,
        enter = fadeIn(enterTween()) + slideInVertically(slideTween()) { lift },
        exit = fadeOut(exitTween()),
    ) {
        content()
    }
}

/** 全局开关：关闭态也给出可见的轨道与滑块，浅色卡片上不再「消失」。 */
@Composable
fun LilySwitch(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?) {
    val palette = LocalLilyPalette.current
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        colors = SwitchDefaults.colors(
            checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
            checkedTrackColor = MaterialTheme.colorScheme.primary,
            uncheckedThumbColor = palette.ink2,
            uncheckedTrackColor = palette.surface2,
            // §2：line2 的用途就是「未选中描边」。叠 alpha 后边界几乎看不见，
            // 外部标尺一致要求边界用实色发丝线。
            uncheckedBorderColor = palette.line2,
        ),
    )
}

/** 信息性辅助说明（时间戳、状态句、占位文字）：比 label 大一档，行高更松。 */
val CaptionTextStyle = TextStyle(
    fontFamily = LilySans,
    fontSize = TypeScale.caption.size,
    lineHeight = TypeScale.caption.line,
)

/**
 * 统一的内联错误行：错误留在页面里，用户看得到、也能重试；Toast 只留给纯确认类提示。
 */
@Composable
fun InlineError(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
        color = MaterialTheme.colorScheme.error,
        style = CaptionTextStyle,
    )
}

/**
 * 破坏性操作统一二次确认：标题 + 后果说明 + 危险色确认，取消固定用「取消」。
 * 不可恢复的操作要在 [text] 里写清楚「无法恢复」。
 *
 * [running] 为 true 时确认按钮置灰并写「…中」，用于写操作在途；
 * [error] 让失败原因留在弹窗里，配合 [dismissOnConfirm] = false 使用。
 * 默认值暂保持 `dismissOnConfirm = true`（与现有调用点行为一致），
 * 逐页迁移到「失败留在弹窗」时再按页显式传 false。
 */
@Composable
fun ConfirmDangerDialog(
    title: String,
    text: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    confirmLabel: String = "删除",
    /** 失败时要留在弹窗里说明原因，由调用方自己关。 */
    dismissOnConfirm: Boolean = true,
    confirmEnabled: Boolean = true,
    error: String? = null,
    running: Boolean = false,
) {
    LilyConfirmDialog(
        title = title,
        text = text,
        confirmLabel = if (running) "${confirmLabel}中…" else confirmLabel,
        danger = true,
        dismissOnConfirm = dismissOnConfirm,
        confirmEnabled = confirmEnabled && !running,
        error = error,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}

/** 从 Compose 的 context 往上找 Activity：Theme 里拿到的是 ContextThemeWrapper，不是 Activity。 */
private fun Context.findActivity(): Activity? {
    var context: Context = this
    while (context is ContextWrapper) {
        if (context is Activity) return context
        context = context.baseContext
    }
    return null
}
