package dev.lily.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

/**
 * 全 app 统一的按钮与胶囊。
 *
 * - 主按钮：`accent` 实心 + `accentInk` 字，**每屏唯一**
 * - 次按钮：`surface2` 底 + `ink` 字
 * - 幽灵按钮：透明底 + 1dp `line-2` 描边
 * - 危险按钮：`dangerSoft` 底 + `onDangerSoft` 字
 * - 选中态：反色实心（`accent` 底 + `accentInk` 字）
 * - 触控热区 ≥48dp
 *
 * 直接用 Material3 的 Button / OutlinedButton / TextButton / FilterChip 会同时踩四个坑：
 * 高度默认 40dp（chip 32dp）不到 48dp、圆角默认 8dp 不在刻度表里、
 * 禁用色是 `onSurface.copy(alpha = 0.38)`（叠 alpha）、暗色下没有内高光。
 */

/** 圆角：主/次按钮统一胶囊，和新的卡片/底栏语言一致。 */
private val ButtonShape: Shape = RoundedCornerShape(percent = 50)

/**
 * 唯一的主按钮：实心 ink 药丸 + bg 色字。
 *
 * 以前是黑药丸，太重也太「应用自带」；现在是白面 + 发丝线 + 加粗字，
 * 不做渐变、不做发光，也不再出现整块黑色。
 */
@Composable
internal fun LilyButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    text: String,
) {
    val palette = LocalLilyPalette.current
    Row(
        modifier
            .heightIn(min = 52.dp)
            .clip(ButtonShape)
            .background(if (enabled) palette.surface else palette.surface2, ButtonShape)
            .border(SizeTokens.hairline, if (enabled) palette.line2 else palette.line, ButtonShape)
            .pressClickable(pressedScale = 0.97f, enabled = enabled, onClick = onClick)
            .padding(horizontal = Space.group),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            Icon(
                icon,
                contentDescription = null,
                tint = if (enabled) palette.ink else palette.ink3,
                modifier = Modifier.size(IconSize.md),
            )
        }
        Text(
            text,
            color = if (enabled) palette.ink else palette.ink3,
            fontSize = TypeScale.body.size,
            lineHeight = TypeScale.body.line,
            fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
        )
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
        modifier = modifier
            .heightIn(min = 52.dp)
            .background(if (enabled) palette.surface else palette.surface2, ButtonShape)
            .border(SizeTokens.hairline, palette.line, ButtonShape),
        colors = ButtonDefaults.buttonColors(
            containerColor = Color.Transparent,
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

/** 幽灵按钮：透明底 + 1dp 描边。试听、重置、停用这类不推进主流程的操作。 */
@Composable
internal fun LilyGhostButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    text: String,
) {
    val palette = LocalLilyPalette.current
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        shape = ButtonShape,
        modifier = modifier.heightIn(min = SizeTokens.touchTarget),
        border = BorderStroke(SizeTokens.hairline, if (enabled) palette.line2 else palette.line),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = Color.Transparent,
            contentColor = palette.ink,
            disabledContentColor = palette.ink3,
        ),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(IconSize.md))
        }
        Text(text)
    }
}

/** 危险按钮：dangerSoft 底 + onDangerSoft 字。删除、退回、清空这类不可逆操作。 */
@Composable
internal fun LilyDangerButton(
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
            containerColor = palette.dangerSoft,
            contentColor = palette.onDangerSoft,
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

/**
 * 卡片内的动作：一颗贴在玻璃上的小药丸，而不是悬空的一行蓝字。
 *
 * 40dp 视觉高度、48dp 热区；填充是白到透明的两层渐变，边缘是白→青→紫的棱镜细线，
 * 和卡片用同一套玻璃语言，所以放进 [LilyCard] 里不会像贴上去的。
 */
@Composable
internal fun LilyTextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    text: String,
) {
    val palette = LocalLilyPalette.current
    val dark = palette.isDark
    val fill = Brush.verticalGradient(
        listOf(
            Color.White.copy(alpha = if (dark) 0.14f else 0.58f),
            palette.surface.copy(alpha = if (dark) 0.10f else 0.30f),
        ),
    )
    val edge = Brush.linearGradient(
        listOf(
            Color.White.copy(alpha = if (dark) 0.22f else 0.88f),
            palette.line.copy(alpha = if (dark) 0.9f else 0.7f),
            Color.White.copy(alpha = if (dark) 0.12f else 0.5f),
        ),
    )
    Box(
        modifier
            .heightIn(min = SizeTokens.touchTarget)
            .clip(ButtonShape)
            .then(
                if (enabled) {
                    Modifier.pressClickable(pressedScale = 0.96f, onClick = onClick)
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier
                .height(40.dp)
                .clip(ButtonShape)
                .background(
                    if (enabled) fill else Brush.verticalGradient(listOf(palette.surface2, palette.surface2)),
                )
                .border(1.dp, if (enabled) edge else Brush.verticalGradient(listOf(palette.line, palette.line)), ButtonShape)
                .padding(horizontal = Space.xl),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.sm),
        ) {
            if (icon != null) {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = if (enabled) palette.ink2 else palette.ink3,
                    modifier = Modifier.size(IconSize.md),
                )
            }
            Text(
                text,
                color = if (enabled) palette.ink2 else palette.ink3,
                fontSize = TypeScale.body.size,
                lineHeight = TypeScale.body.line,
            )
        }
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

/** 选择胶囊：选中 = 反色实心（accent 底 + accentInk 字），未选中 surface2 底 + ink 字。 */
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
            selectedContainerColor = palette.accent,
            selectedLabelColor = palette.accentInk,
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
            tint = tint ?: palette.ink,
            modifier = Modifier.size(IconSize.lg),
        )
    }
}
