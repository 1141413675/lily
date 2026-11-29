package dev.lily.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.lily.app.R
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * 一行式选择器：左边是字段名，右边是当前值（可带价格），点整行展开候选。
 *
 * 之前每个模型是一个占满宽度的输入框加三行说明，价格还用一个淡紫底的大色块
 * 单独占一行——一页下来全是文字和色块，看不出「我现在选的是什么、花多少钱」。
 * 改成表格一样的行，字段名、值、价格各归其位，长说明收进 (i) 里。
 */
@Composable
internal fun CompactPickerRow(
    label: String,
    value: String,
    price: String = "",
    hint: String = "",
    choices: List<String>,
    onChoiceLabel: (String) -> String = { it },
    choiceDetail: (String) -> String = { "" },
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLilyPalette.current
    var menu by remember { mutableStateOf(false) }
    var showHint by remember { mutableStateOf(false) }

    Column(modifier.fillMaxWidth()) {
        // 字段名一行，模型名与价格一行——挤在同一行时模型名会被价格挤没，
        // 用户反而看不出自己选的是哪个模型。
        Row(
            Modifier.fillMaxWidth().padding(top = Space.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.xs),
        ) {
            Text(
                label,
                style = MaterialTheme.typography.bodyMedium,
                color = palette.ink3,
            )
            if (hint.isNotBlank()) {
                IconButton(
                    onClick = { showHint = !showHint },
                    modifier = Modifier.size(20.dp),
                ) {
                    Icon(
                        Icons.Outlined.Info,
                        contentDescription = stringResource(R.string.settings_more_info),
                        tint = palette.ink3,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(enabled = choices.isNotEmpty()) { menu = true }
                .padding(bottom = Space.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.sm),
        ) {
            Text(
                value,
                style = MaterialTheme.typography.bodyLarge,
                color = palette.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (price.isNotBlank()) {
                Text(
                    price,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.ink3,
                    maxLines = 1,
                )
            }
            if (choices.isNotEmpty()) {
                Icon(
                    Icons.Filled.ArrowDropDown,
                    contentDescription = stringResource(R.string.models_pick_model),
                    tint = palette.ink3,
                )
            }
        }
        if (showHint && hint.isNotBlank()) {
            Text(
                hint,
                style = MaterialTheme.typography.bodyMedium,
                color = palette.ink2,
                modifier = Modifier.padding(bottom = Space.sm),
            )
        }
        Box {
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                choices.forEach { id ->
                    val detail = choiceDetail(id)
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(onChoiceLabel(id))
                                if (detail.isNotBlank()) {
                                    Text(
                                        detail,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = palette.ink3,
                                    )
                                }
                            }
                        },
                        onClick = {
                            menu = false
                            onChange(id)
                        },
                    )
                }
            }
        }
    }
}

/**
 * 能力体检的结果：一条条列清楚这把 Key 现在能干什么。
 *
 * 结果就放在触发它的按钮下面——用户刚点完就能看见，
 * 不用滚到别处找「到底行不行」。
 */
@Composable
internal fun CapabilityResultList(
    results: List<dev.lily.app.voice.VolcCapability.Result>,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLilyPalette.current
    Column(
        modifier
            .fillMaxWidth()
            .background(palette.accentSoft, RoundedCornerShape(Radius.md))
            .padding(horizontal = Space.lg, vertical = Space.md),
        verticalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        results.forEach { r ->
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(Space.sm),
            ) {
                Icon(
                    if (r.ok) Icons.Filled.CheckCircle else Icons.Filled.ErrorOutline,
                    contentDescription = null,
                    tint = if (r.ok) palette.online else palette.danger,
                    modifier = Modifier.size(18.dp),
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        r.title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = palette.accentOnSoft,
                    )
                    Text(
                        r.detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.accentOnSoft.copy(alpha = 0.78f),
                    )
                }
            }
        }
    }
}

/** 一行小按钮：次要操作放在相关内容旁边，别散在页面各处。 */
@Composable
internal fun InlineActions(content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        content()
    }
}
