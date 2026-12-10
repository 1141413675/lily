package dev.lily.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** 弹层顶部的抓手：36×4，`surface-3`。 */
@Composable
internal fun LilySheetGrab(modifier: Modifier = Modifier) {
    val palette = LocalLilyPalette.current
    Box(
        modifier
            .size(width = 36.dp, height = 4.dp)
            .clip(CircleShape)
            .background(palette.surface3),
    )
}

/** 弹层标题：17sp / 600。 */
@Composable
internal fun LilySheetTitle(text: String, modifier: Modifier = Modifier) {
    val palette = LocalLilyPalette.current
    Text(
        text,
        color = palette.ink,
        fontSize = TypeScale.headline.size,
        lineHeight = TypeScale.headline.line,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

/**
 * 底部弹层：24 圆角 + 40% 遮罩，最高占屏 76%，内容超出内部滚动。
 *
 * 需要手势（拖动签名、拉丝带）时用这个：弹层不裁内容，丝带可以画到弹层外面。
 */
@Composable
internal fun LilySheet(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = LocalLilyPalette.current
    val scrimSource = remember { MutableInteractionSource() }
    BoxWithConstraints(modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(palette.scrim)
                .clickable(interactionSource = scrimSource, indication = null, onClick = onDismiss),
        )
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .heightIn(max = maxHeight * 0.76f)
                .clip(RoundedCornerShape(topStart = Radius.sheet, topEnd = Radius.sheet))
                .background(palette.bg)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Space.page)
                .padding(top = Space.lg, bottom = Space.page),
        ) {
            LilySheetGrab(Modifier.align(Alignment.CenterHorizontally))
            Spacer(Modifier.height(Space.lg))
            if (title != null) {
                LilySheetTitle(title, Modifier.padding(bottom = Space.lg))
            }
            content()
        }
    }
}

/**
 * Material3 底部弹层的统一外壳：形状、遮罩、抓手、底色都取自设计 token。
 *
 * 现有页面把 `ModalBottomSheet(` 换成 `LilyModalSheet(` 即可，不用各自再写形状和遮罩。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LilyModalSheet(
    onDismissRequest: () -> Unit,
    sheetState: SheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    modifier: Modifier = Modifier,
    containerColor: Color = LocalLilyPalette.current.bg,
    contentColor: Color = LocalLilyPalette.current.ink,
    dragHandle: (@Composable () -> Unit)? = { LilySheetGrab(Modifier.padding(vertical = Space.lg)) },
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = LocalLilyPalette.current
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        modifier = modifier,
        shape = RoundedCornerShape(topStart = Radius.sheet, topEnd = Radius.sheet),
        containerColor = containerColor,
        contentColor = contentColor,
        scrimColor = palette.scrim,
        dragHandle = dragHandle,
        content = content,
    )
}
