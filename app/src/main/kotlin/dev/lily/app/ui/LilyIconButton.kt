package dev.lily.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp

/**
 * 图标按钮：热区 48dp，可见部分只有 36dp 的圆，图标 20dp。
 *
 * 动作一律用图标按钮，不写文字；含义靠无障碍标签。
 * 顶栏和列表里的带框按钮都按这个尺寸，视觉重量一致。
 */
enum class IconButtonTone {
    /** 无框：顶栏和列表里最常用。 */
    PLAIN,
    /** 反色实心：保存、创建、发送这类主操作。 */
    PRIMARY,
    /** surface-2 底：次要操作。 */
    SECONDARY,
    /** 描边：编辑、试听、停用这类轻操作。 */
    GHOST,
    /** danger-soft 底：删除、退回这类不可逆操作。 */
    DANGER,
}

@Composable
internal fun LilyIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tone: IconButtonTone = IconButtonTone.PLAIN,
    enabled: Boolean = true,
    iconSize: Dp = IconSize.lg,
) {
    val palette = LocalLilyPalette.current
    Box(
        modifier
            .size(SizeTokens.touchTarget)
            .clip(CircleShape)
            .pressClick(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        val circle = Modifier.size(SizeTokens.iconButtonVisual).clip(CircleShape)
        when (tone) {
            IconButtonTone.PLAIN -> Box(circle)
            IconButtonTone.PRIMARY -> Box(circle.background(palette.accent))
            IconButtonTone.SECONDARY -> Box(circle.background(palette.surface2))
            IconButtonTone.GHOST -> Box(circle.border(SizeTokens.hairline, palette.line2, CircleShape))
            IconButtonTone.DANGER -> Box(circle.background(palette.dangerSoft))
        }
        Icon(
            icon,
            contentDescription = contentDescription,
            tint = when (tone) {
                IconButtonTone.PRIMARY -> palette.accentInk
                IconButtonTone.DANGER -> palette.onDangerSoft
                else -> palette.ink
            },
            modifier = Modifier.size(iconSize),
        )
    }
}
