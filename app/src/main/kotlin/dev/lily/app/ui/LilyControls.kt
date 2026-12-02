package dev.lily.app.ui

import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

/**
 * 全 app 统一的按钮与胶囊。
 *
 * 规范见 DESIGN.md §5：
 * - 「主按钮：`accent` 实心 + `accentInk` 字 + 胶囊/12 圆角，**每屏唯一**」
 * - 「次按钮：`surface2` 底 + `ink` 字」
 * - 「选中态：`accentSoft` 底 + `accentOnSoft` 字」
 * - 「触控热区 ≥48dp」
 *
 * 直接用 Material3 的 Button / OutlinedButton / TextButton / FilterChip 会同时踩四个坑：
 * 高度默认 40dp（chip 32dp）不到 48dp、圆角默认 8dp 不在刻度表里、
 * 禁用色是 `onSurface.copy(alpha = 0.38)`（叠 alpha）、暗色下没有内高光。
 */

/** 圆角：主/次按钮统一 12。 */
private val ButtonShape: Shape = RoundedCornerShape(Radius.md)

/** 唯一的主按钮：accent 实心 + accentInk 字。一屏只应有一个。 */
@Composable
internal fun LilyButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    text: String,
) {
    val palette = LocalLilyPalette.current
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = ButtonShape,
        modifier = modifier.heightIn(min = SizeTokens.touchTarget),
        colors = ButtonDefaults.buttonColors(
            containerColor = palette.accent,
            contentColor = palette.accentInk,
            disabledContainerColor = palette.surface2,
            // 禁用色用实色，不叠 alpha（外部标尺一致反对）。
            disabledContentColor = palette.ink3,
        ),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(IconSize.md))
        }
        Text(text)
    }
}

/** 次按钮：surface2 底 + ink 字。 */
@Composable
internal fun LilySecondaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    text: String,
) {
    val palette = LocalLilyPalette.current
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = ButtonShape,
        modifier = modifier.heightIn(min = SizeTokens.touchTarget),
        colors = ButtonDefaults.buttonColors(
            containerColor = palette.surface2,
            contentColor = palette.ink,
            disabledContainerColor = palette.surface2,
            disabledContentColor = palette.ink3,
        ),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(IconSize.md))
        }
        Text(text)
    }
}

/** 文字按钮：默认 ink2，点进去才是主色。 */
@Composable
internal fun LilyTextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    text: String,
) {
    val palette = LocalLilyPalette.current
    TextButton(
        onClick = onClick,
        enabled = enabled,
        shape = ButtonShape,
        modifier = modifier.heightIn(min = SizeTokens.touchTarget),
        colors = ButtonDefaults.textButtonColors(
            contentColor = palette.ink2,
            disabledContentColor = palette.ink3,
        ),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(IconSize.md))
        }
        Text(text)
    }
}

/** 危险操作的文字按钮：danger 只用于真正不可逆的动作。 */
@Composable
internal fun LilyDangerTextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    text: String,
) {
    val palette = LocalLilyPalette.current
    TextButton(
        onClick = onClick,
        enabled = enabled,
        shape = ButtonShape,
        modifier = modifier.heightIn(min = SizeTokens.touchTarget),
        colors = ButtonDefaults.textButtonColors(
            contentColor = palette.danger,
            disabledContentColor = palette.ink3,
        ),
    ) {
        Text(text)
    }
}

/** 选择胶囊：选中 accentSoft 底 + accentOnSoft 字，未选中 surface2 底 + ink 字。 */
@Composable
internal fun LilyChip(
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    label: String,
    enabled: Boolean = true,
) {
    val palette = LocalLilyPalette.current
    FilterChip(
        selected = selected,
        onClick = onClick,
        enabled = enabled,
        label = { Text(label) },
        shape = RoundedCornerShape(Radius.sm),
        modifier = modifier.heightIn(min = SizeTokens.touchTarget),
        colors = FilterChipDefaults.filterChipColors(
            containerColor = palette.surface2,
            labelColor = palette.ink,
            selectedContainerColor = palette.accentSoft,
            selectedLabelColor = palette.accentOnSoft,
        ),
    )
}

/** 胶囊里的图标按钮：视觉 20dp，热区 48dp。 */
@Composable
internal fun LilyIconAction(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: androidx.compose.ui.graphics.Color? = null,
) {
    val palette = LocalLilyPalette.current
    androidx.compose.material3.IconButton(
        onClick = onClick,
        modifier = modifier.size(SizeTokens.touchTarget),
    ) {
        Icon(
            icon,
            contentDescription = contentDescription,
            tint = tint ?: palette.ink2,
            modifier = Modifier.size(IconSize.md),
        )
    }
}
