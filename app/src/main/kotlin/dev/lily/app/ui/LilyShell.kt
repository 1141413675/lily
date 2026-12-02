package dev.lily.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.lily.app.R

/**
 * 全 App 只有一条顶栏。
 *
 * 高度 56、返回 48dp 热区 20dp 图标、标题 22 左对齐；内容里不再重复标题。
 */
@Composable
internal fun LilyTopBar(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    divider: Boolean = false,
    /** 二级页的副标题：关系页的「第 N 天」、记忆页的条数这类一句事实。 */
    subtitle: String? = null,
    action: (@Composable () -> Unit)? = null,
) {
    val palette = LocalLilyPalette.current
    Row(
        modifier.fillMaxWidth().height(SizeTokens.topBar).padding(horizontal = Space.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            IconButton(onClick = onBack, modifier = Modifier.size(SizeTokens.touchTarget)) {
                Icon(
                    Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = stringResource(R.string.back),
                    tint = palette.ink2,
                    modifier = Modifier.size(IconSize.lg),
                )
            }
        } else {
            Spacer(Modifier.width(Space.sm))
        }
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = TextStyle(fontSize = TypeScale.title.size, lineHeight = TypeScale.title.line),
                fontWeight = FontWeight.SemiBold,
                color = palette.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = TextStyle(fontSize = TypeScale.caption.size, lineHeight = TypeScale.caption.line),
                    color = palette.ink2,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (action != null) {
            // 高度固定 48，宽度跟动作走：单个图标、文字按钮、两个图标都能放下。
            Row(Modifier.height(SizeTokens.touchTarget), verticalAlignment = Alignment.CenterVertically) {
                action()
            }
        } else {
            Spacer(Modifier.width(Space.lg))
        }
    }
    if (divider) HorizontalDivider(color = palette.line)
}

/**
 * 一级页大标题：会话、动态、我的共用。
 *
 * 与 [LilyTopBar] 的差别只有一档：标题走 `display 28`（DESIGN.md §3「一级页标题」），
 * 高度固定 64，左对齐到页面 20dp——一级页和二级页在字号上就分得开，不靠加粗和色块。
 */
@Composable
internal fun LilyPageHeader(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    action: (@Composable () -> Unit)? = null,
) {
    val palette = LocalLilyPalette.current
    Row(
        modifier.fillMaxWidth().heightIn(min = SizeTokens.pageHeader)
            .padding(start = if (onBack != null) Space.sm else Space.page, end = Space.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            IconButton(onClick = onBack, modifier = Modifier.size(SizeTokens.touchTarget)) {
                Icon(
                    Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = stringResource(R.string.back),
                    tint = palette.ink2,
                    modifier = Modifier.size(IconSize.lg),
                )
            }
        }
        Text(
            title,
            style = TextStyle(fontSize = TypeScale.display.size, lineHeight = TypeScale.display.line),
            fontWeight = FontWeight.SemiBold,
            color = palette.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        if (action != null) {
            Row(Modifier.height(SizeTokens.touchTarget), verticalAlignment = Alignment.CenterVertically) {
                action()
            }
        } else {
            Spacer(Modifier.width(Space.sm))
        }
    }
}

/** 页内提示：权限、没配置、待确认；不用 Toast，也不占整页。 */
@Composable
internal fun LilyInlineNotice(
    text: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val palette = LocalLilyPalette.current
    Surface(
        color = palette.accentSoft,
        contentColor = palette.ink,
        shape = RoundedCornerShape(Radius.md),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(horizontal = Space.lg, vertical = Space.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.sm),
        ) {
            Text(
                text,
                style = TextStyle(fontSize = TypeScale.caption.size, lineHeight = TypeScale.caption.line),
                color = palette.ink2,
                modifier = Modifier.weight(1f),
            )
            if (actionLabel != null && onAction != null) {
                TextButton(onClick = onAction) { Text(actionLabel) }
            }
        }
    }
}
