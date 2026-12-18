package dev.lily.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

/**
 * 玻璃卡片：一块半透明珍珠白玻璃。
 *
 * 只做三件事：半透明的面、一道发丝边、一层很轻的阴影。
 * 之前那版叠了棱镜边、左上高光、角落泛光、7 秒扫光四层，远看像贴了膜的装饰品；
 * 卡片是装内容的容器，不是展品——水光从 alpha 里透上来就够了。
 */
@Composable
internal fun LilyCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(Radius.lg),
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = LocalLilyPalette.current
    val dark = palette.isDark
    // 磨砂玻璃：面本身半透明，靠上缘一条更亮的高光和发丝边立住，而不是靠不透明底色。
    val top = palette.surface.copy(alpha = if (dark) 0.62f else 0.74f)
    val bottom = palette.surface.copy(alpha = if (dark) 0.52f else 0.60f)
    Box(
        modifier
            .shadow(
                elevation = if (dark) 4.dp else 6.dp,
                shape = shape,
                ambientColor = palette.ink.copy(alpha = if (dark) 0.28f else 0.06f),
                spotColor = palette.ink.copy(alpha = if (dark) 0.24f else 0.07f),
            )
            .clip(shape)
            .background(Brush.verticalGradient(listOf(top, bottom)), shape)
            .border(
                SizeTokens.hairline,
                Color.White.copy(alpha = if (dark) 0.16f else 0.88f),
                shape,
            ),
    ) {
        Column { content() }
    }
}
