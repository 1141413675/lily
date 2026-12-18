package dev.lily.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.lily.app.R

/**
 * 二级页顶栏：高度 56，标题绝对居中，走 headline 16sp/600，不受两侧按钮数量影响。
 *
 * 标题左右各留 56dp（一个按钮的宽度）；两侧各有两个按钮时传 [wide]，留 104dp。
 * 返回键热区 48dp、图标 20dp。底部一条发丝线。
 */
@Composable
internal fun LilyTopBar(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    divider: Boolean = true,
    /** 顶部底色；默认页面背景。通话页传舞台同色，避免出现一条突兀的白栏。 */
    background: Color? = null,
    /** 一句事实：关系页的「第 N 天」、记忆页的条数。 */
    subtitle: String? = null,
    wide: Boolean = false,
    action: (@Composable () -> Unit)? = null,
) {
    val palette = LocalLilyPalette.current
    val barBrush = if (background != null) {
        Brush.verticalGradient(listOf(background, background))
    } else {
        Brush.verticalGradient(
            listOf(
                palette.surface.copy(alpha = if (palette.isDark) 0.56f else 0.72f),
                palette.surface.copy(alpha = if (palette.isDark) 0.38f else 0.44f),
            ),
        )
    }
    Column(modifier.fillMaxWidth().background(barBrush)) {
        Box(
            Modifier.fillMaxWidth().height(SizeTokens.topBar).padding(horizontal = Space.sm),
        ) {
            Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                if (onBack != null) {
                    LilyIconButton(
                        icon = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = stringResource(R.string.back),
                        onClick = onBack,
                    )
                } else {
                    Spacer(Modifier.width(SizeTokens.touchTarget))
                }
                Spacer(Modifier.weight(1f))
                if (action != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) { action() }
                } else {
                    Spacer(Modifier.width(SizeTokens.touchTarget))
                }
            }
            // 空标题不渲染节点：留给只放动作的顶栏，避免读屏念一个空标题。
            if (title.isNotBlank()) {
                Column(
                    Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = if (wide) 104.dp else 56.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        title,
                        color = palette.ink,
                        fontSize = TypeScale.headline.size,
                        lineHeight = TypeScale.headline.line,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { heading() },
                    )
                    if (subtitle != null) {
                        Text(
                            subtitle,
                            color = palette.ink3,
                            fontSize = TypeScale.caption.size,
                            lineHeight = TypeScale.caption.line,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        if (divider) {
            // 一条普通的发丝线，两端化掉；不在边缘再加一道彩光。
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(SizeTokens.hairline)
                    .background(
                        Brush.horizontalGradient(
                            listOf(
                                Color.Transparent,
                                palette.line.copy(alpha = 0.85f),
                                palette.line.copy(alpha = 0.85f),
                                Color.Transparent,
                            ),
                        ),
                    ),
            )
        }
    }
}

/**
 * 一级页大标题：会话、动态、我的共用。
 *
 * 标题走 display 32sp/600，高度固定 64，左对齐到页面 20dp；
 * 一级页和二级页在字号上就分得开，不靠加粗和色块。
 */
@Composable
internal fun LilyPageHeader(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    subtitle: String? = null,
    action: (@Composable () -> Unit)? = null,
) {
    val palette = LocalLilyPalette.current
    Row(
        modifier.fillMaxWidth().heightIn(min = SizeTokens.pageHeader)
            .padding(start = if (onBack != null) Space.sm else Space.page, end = Space.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            LilyIconButton(
                icon = Icons.AutoMirrored.Outlined.ArrowBack,
                contentDescription = stringResource(R.string.back),
                onClick = onBack,
            )
        }
        Column(Modifier.weight(1f)) {
            Text(
                title,
                color = palette.ink,
                fontSize = TypeScale.display.size,
                lineHeight = TypeScale.display.line,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            if (subtitle != null) {
                Text(
                    subtitle,
                    color = palette.ink3,
                    fontSize = TypeScale.caption.size,
                    lineHeight = TypeScale.caption.line,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (action != null) {
            Row(Modifier.height(SizeTokens.touchTarget), verticalAlignment = Alignment.CenterVertically) {
                action()
            }
        } else {
            Spacer(Modifier.width(Space.sm))
        }
    }
}

/**
 * 二级页外壳：56dp 顶栏 + 内容区。
 *
 * 内容区默认竖向滚动，但**不带左右边距**：分组自己用 [LilySection] 的 20dp 边距，
 * 列表的发丝线才能一直顶到屏幕两侧。要放 LazyColumn / LazyVerticalGrid 时传
 * [scroll] = false，由内容自己滚——两层竖向滚动套在一起会拿到无限高度约束。
 */
@Composable
internal fun LilySubpage(
    title: String,
    onBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    scroll: Boolean = true,
    action: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (onBack != null) BackHandler(onBack = onBack)
    Column(modifier.fillMaxSize()) {
        LilyTopBar(title = title, onBack = onBack, action = action)
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .then(if (scroll) Modifier.verticalScroll(rememberScrollState()) else Modifier),
            content = content,
        )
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
        color = palette.surface2,
        contentColor = palette.ink,
        shape = RoundedCornerShape(Radius.md),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(horizontal = Space.xl, vertical = Space.lg),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.sm),
        ) {
            Text(
                text,
                color = palette.ink2,
                fontSize = TypeScale.caption.size,
                lineHeight = TypeScale.caption.line,
                modifier = Modifier.weight(1f),
            )
            if (actionLabel != null && onAction != null) {
                TextButton(onClick = onAction) { Text(actionLabel) }
            }
        }
    }
}
