package dev.lily.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect

/**
 * 卡片：`surfaceLow` 底 + `Radius.lg` + **不描边**，靠明度差与阴影浮起来。
 *
 * - **亮色**：一层柔和的落影（`Elevation.card`），让卡片从页面上"浮起一点点"。
 * - **暗色**：表面栈相邻层只有 1.00–1.16:1，明度差分不出边界，落影也几乎看不见；
 *   所以改成一道 1dp 的**顶部内高光**（白 6%）——这是暗色唯一有效的边界手段。
 *
 * 规范见 DESIGN.md §5；外部参考见 outputs/design-ref/。
 */
@Composable
internal fun LilyCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(Radius.lg),
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = LocalLilyPalette.current
    Box(
        modifier
            .then(
                if (palette.isDark) {
                    Modifier
                        // §2：暗色不用阴影立边界（明度差分不出边界，阴影也看不见）。
                        // 1dp 白 6% 的**顶部**内高光是暗色唯一有效的边界手段。
                        .drawBehind {
                            // 只画顶部一条：规范说的是「顶部内高光」，绕一圈会变成描边。
                            clipRect(top = 0f, bottom = 2.dp.toPx()) {
                                val radius = 16.dp.toPx()
                                val path = Path().apply {
                                    addRoundRect(
                                        RoundRect(
                                            left = 0.5f,
                                            top = 0.5f,
                                            right = size.width - 0.5f,
                                            bottom = size.height - 0.5f,
                                            cornerRadius = CornerRadius(radius, radius),
                                        ),
                                    )
                                }
                                drawPath(
                                    path = path,
                                    color = Color.White.copy(alpha = Elevation.darkTopHighlight),
                                    style = Stroke(width = 1f),
                                )
                            }
                        }
                } else {
                    Modifier.shadow(
                        elevation = Elevation.card,
                        shape = shape,
                        ambientColor = Color.Black.copy(alpha = 0.04f),
                        spotColor = Color.Black.copy(alpha = 0.08f),
                    )
                },
            )
            .background(palette.surfaceLow, shape),
    ) {
        Column { content() }
    }
}
