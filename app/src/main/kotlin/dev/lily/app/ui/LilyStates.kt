package dev.lily.app.ui
import androidx.compose.ui.res.stringResource
import dev.lily.app.R

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** 「最近删除」的保留期：启动清理与降级卡共用同一套口径。 */
internal const val TRASH_KEEP_MS = 15L * 24L * 60L * 60L * 1000L

/** 离彻底清空还有几天：向上取整，到期当天是 0。 */
internal fun trashRemainingDays(deletedAt: Long?): Int {
    val since = deletedAt ?: return 0
    val left = TRASH_KEEP_MS - (System.currentTimeMillis() - since)
    return ((left + 86_399_999L) / 86_400_000L).toInt().coerceAtLeast(0)
}

/**
 * 角色在「最近删除」时，今天 / 聊天 / 动态 / 角色 Hub 四处共用的同一张降级卡。
 *
 * 一句话说清状态与剩余天数，只给一个动作：去恢复（一次点击就把时间戳抹掉）。
 */
@Composable
internal fun DeletedAgentCard(
    name: String,
    deletedAt: Long?,
    onRestore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLilyPalette.current
    LilySection {
        LilyCard(modifier.fillMaxWidth()) {
            Column(
                Modifier.fillMaxWidth().padding(Space.xl),
                verticalArrangement = Arrangement.spacedBy(Space.sm),
            ) {
                Text(
                    "$name 在最近删除里，还有 ${trashRemainingDays(deletedAt)} 天",
                    color = palette.ink,
                    fontSize = TypeScale.body.size,
                    lineHeight = TypeScale.body.line,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    "这期间对话、照片和记忆都还在；到期后才会真正清空。",
                    color = palette.ink3,
                    fontSize = TypeScale.caption.size,
                    lineHeight = TypeScale.caption.line,
                )
                LilyButton(
                    onClick = onRestore,
                    text = "去恢复",
                    modifier = Modifier.padding(top = Space.sm),
                )
            }
        }
    }
}

/** 整页降级：页头 + 降级卡。角色不在时，聊天与动态只显示这一张卡。 */
@Composable
internal fun DeletedAgentScreen(
    title: String,
    name: String,
    deletedAt: Long?,
    onRestore: () -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        LilyPageHeader(title = title)
        DeletedAgentCard(
            name = name,
            deletedAt = deletedAt,
            onRestore = onRestore,
            modifier = Modifier.padding(top = Space.sm),
        )
    }
}

/**
 * 统一空态：可选图标 + 一句说明 + 可选操作。
 *
 * 各页面此前各写一套（纯文字、圆底图标、卡片），这里只保留一种结构；
 * [card] 给需要独立成块的页面（如梦境）。
 */
@Composable
internal fun LilyEmptyState(
    text: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    card: Boolean = false,
    /** 第二句补充说明；有就按 bodySmall 挂在主句下面，不用另起一套空态。 */
    detail: String? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val palette = LocalLilyPalette.current
    val content: @Composable ColumnScope.() -> Unit = {
        if (icon != null) {
            Box(
                Modifier.size(SizeTokens.touchTarget).background(palette.accentSoft, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = palette.accentOnSoft, modifier = Modifier.size(IconSize.nav))
            }
        }
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = palette.ink,
            textAlign = TextAlign.Center,
        )
        if (detail != null) {
            Text(
                detail,
                style = MaterialTheme.typography.bodySmall,
                color = palette.ink2,
                textAlign = TextAlign.Center,
            )
        }
        if (onAction != null && actionLabel != null) {
            // 空态里的动作原来用 TextButton，主色就是 ink，看着跟正文一样，不像能点的。
            // 换成次级按钮：surface2 底 + 48dp 高，一眼看出是按钮。
            LilySecondaryButton(onClick = onAction, text = actionLabel, modifier = Modifier.padding(top = Space.xs))
        }
    }
    if (card) {
        Surface(modifier = modifier, shape = RoundedCornerShape(Radius.lg), color = palette.surface) {
            Column(
                Modifier.fillMaxWidth().padding(Space.xxl),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Space.sm),
                content = content,
            )
        }
    } else {
        Column(
            modifier,
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Space.sm),
            content = content,
        )
    }
}

/** 统一错误态：说明 + 可选「重试」，与空态同一骨架，图标用危险色。 */
@Composable
internal fun LilyErrorState(
    text: String,
    modifier: Modifier = Modifier,
    onRetry: (() -> Unit)? = null,
    card: Boolean = false,
    /** 覆盖默认的「重试」文案；替代路径（如「去配置」）在这里改。 */
    retryLabel: String? = null,
) {
    val palette = LocalLilyPalette.current
    val content: @Composable ColumnScope.() -> Unit = {
        Box(
            Modifier.size(SizeTokens.touchTarget).background(palette.dangerSoft, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.ErrorOutline, contentDescription = null, tint = palette.onDangerSoft)
        }
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = palette.ink2,
            textAlign = TextAlign.Center,
        )
        if (onRetry != null) {
            TextButton(onClick = onRetry, modifier = Modifier.tapTarget()) {
                Text(retryLabel ?: stringResource(R.string.ui_auto_e2d53a6d3a))
            }
        }
    }
    if (card) {
        Surface(modifier = modifier, shape = RoundedCornerShape(Radius.lg), color = palette.surface) {
            Column(
                Modifier.fillMaxWidth().padding(Space.xxl),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Space.sm),
                content = content,
            )
        }
    } else {
        Column(
            modifier,
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Space.sm),
            content = content,
        )
    }
}

/**
 * 设置页与长文案的唯一错误块：`errorContainer` 底 + `onErrorContainer` 字。
 *
 * 页面里的错误只有这一条通道，不再用 `SettingsNote` 冒充错误，也不用 Toast 报失败。
 */
@Composable
internal fun LilyErrorNotice(text: String, modifier: Modifier = Modifier) {
    val palette = LocalLilyPalette.current
    Box(
        modifier
            .fillMaxWidth()
            .background(palette.dangerSoft, RoundedCornerShape(Radius.sm))
            .padding(horizontal = Space.lg, vertical = Space.sm),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = palette.onDangerSoft,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}


/** 首屏分区入场：淡入 + 轻微上浮，按 delayMillis 错开，避免整页同时出现。 */
@Composable
internal fun StaggerIn(
    delayMillis: Int = 0,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val motion = LocalMotionEnabled.current
    val state = remember {
        MutableTransitionState(false).apply { targetState = true }
    }
    val duration = if (motion) 420 else 0
    AnimatedVisibility(
        visibleState = state,
        modifier = modifier,
        enter = fadeIn(tween(duration, delayMillis = if (motion) delayMillis else 0)) +
            slideInVertically(tween(duration, delayMillis = if (motion) delayMillis else 0)) { it / 7 },
    ) {
        content()
    }
}
