package dev.lily.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em

/**
 * 分组：左右 20、上 20；标题是 12sp 的小灰标，不加粗。
 *
 * 页面里所有分组都用它，分组之间不再另加间距——留白已经写在 [LilySection] 的上边距里。
 */
@Composable
internal fun LilySection(
    title: String? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = LocalLilyPalette.current
    Column(
        modifier.fillMaxWidth().padding(start = Space.page, end = Space.page, top = Space.page),
    ) {
        if (title != null) {
            Text(
                title,
                color = palette.ink3,
                fontSize = TypeScale.label.size,
                lineHeight = TypeScale.label.line,
                letterSpacing = 0.04.em,
                modifier = Modifier.padding(bottom = Space.sm),
            )
        }
        content()
    }
}

/** 列表：顶上一条发丝线，每行底下一条；行与行之间不靠间距分开。 */
@Composable
internal fun LilyList(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = LocalLilyPalette.current
    Column(modifier.fillMaxWidth()) {
        HorizontalDivider(color = palette.line)
        content()
    }
}

/**
 * 列表行：单行 52dp，带副标题 64dp；标题 15、值与副标题 13。
 *
 * 危险操作用 [danger] 把标题染成危险色；不给值也不给箭头时传 [showChevron] = false。
 */
@Composable
internal fun LilyRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    value: String? = null,
    danger: Boolean = false,
    showChevron: Boolean = true,
    onClick: (() -> Unit)? = null,
    /** 整行是开关时传 Role.Switch；普通按钮保持默认 Role.Button。 */
    clickRole: Role = Role.Button,
    checked: Boolean? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val palette = LocalLilyPalette.current
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = if (subtitle != null) SizeTokens.rowDouble else SizeTokens.rowSingle)
            .then(
                if (onClick != null) {
                    Modifier.semantics {
                        role = clickRole
                        if (checked != null) {
                            toggleableState = if (checked) ToggleableState.On else ToggleableState.Off
                        }
                    }.pressClickable(pressedScale = 0.99f, onClick = onClick)
                } else {
                    Modifier
                },
            )
            .padding(vertical = Space.lg),
        horizontalArrangement = Arrangement.spacedBy(Space.lg),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading?.invoke()
        Column(Modifier.weight(1f)) {
            Text(
                title,
                color = if (danger) palette.danger else palette.ink,
                fontSize = TypeScale.body.size,
                lineHeight = TypeScale.body.line,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Text(
                    subtitle,
                    color = palette.ink3,
                    fontSize = TypeScale.caption.size,
                    lineHeight = TypeScale.caption.line,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        if (value != null) {
            Text(
                value,
                color = palette.ink3,
                fontSize = TypeScale.caption.size,
                lineHeight = TypeScale.caption.line,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        trailing?.let { content ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.sm),
                content = content,
            )
        }
        if (showChevron) {
            Icon(
                Icons.Outlined.ChevronRight,
                contentDescription = null,
                tint = palette.ink3,
                modifier = Modifier.size(IconSize.md),
            )
        }
    }
    HorizontalDivider(color = palette.line)
}

/**
 * 一块可就地编辑的资料卡：字段名 15/600，值 13 灰，右边一颗编辑图标按钮。
 *
 * 主页保持展示态：卡上不出现输入框，点编辑才弹半屏。
 */
@Composable
internal fun LilyFieldCard(
    label: String,
    value: String,
    onEdit: () -> Unit,
    modifier: Modifier = Modifier,
    editDescription: String = "编辑$label",
    placeholder: String = "还没写",
) {
    val palette = LocalLilyPalette.current
    LilyCard(modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(start = Space.xl, top = Space.sm, end = Space.xs, bottom = Space.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.lg),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    label,
                    color = palette.ink,
                    fontSize = TypeScale.body.size,
                    lineHeight = TypeScale.body.line,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    value.ifBlank { placeholder },
                    color = palette.ink3,
                    fontSize = TypeScale.caption.size,
                    lineHeight = TypeScale.caption.line,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            LilyIconButton(
                icon = Icons.Outlined.Edit,
                contentDescription = editDescription,
                onClick = onEdit,
                iconSize = IconSize.md,
            )
        }
    }
}
