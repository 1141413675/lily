package dev.lily.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape

/**
 * 卡片：`surface` 底 + `Radius.lg` + 1dp 发丝描边，没有阴影。
 *
 * 层级靠留白、字号和发丝线，不靠色块与阴影；暗色也不加内高光。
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
            .background(palette.surface, shape)
            .border(SizeTokens.hairline, palette.line, shape),
    ) {
        Column { content() }
    }
}
