package dev.lily.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import dev.lily.app.ui.state.PermissionState
import dev.lily.app.ui.state.valueLabel
import kotlinx.coroutines.launch

/**
 * 分区级提示的语气：错误用 danger，权限这类事实用中性色。
 *
 * 不叫 `Tone`：`dev.lily.app.persona.Tone` 是角色语气，`PersonaScreen` 里正在用，同名会让读者走错片场。
 */
internal enum class InlineRetryTone { Danger, Neutral }

/**
 * 分区级失败：一行说明 + 就近的重试，不把整页打成错误态。
 *
 * 用在「今天」的每张卡、记忆的搜索栏下、Hub 的计数行下。热区走 [tapTarget]，
 * 读屏把整行当一条 polite 播报。
 */
@Composable
internal fun LilyInlineRetry(
    text: String,
    onRetry: (() -> Unit)?,
    modifier: Modifier = Modifier,
    retryLabel: String = "重试",
    tone: InlineRetryTone = InlineRetryTone.Danger,
) {
    val palette = LocalLilyPalette.current
    val color = if (tone == InlineRetryTone.Danger) palette.danger else palette.ink2
    Row(
        modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        Text(
            text,
            color = color,
            fontSize = TypeScale.caption.size,
            lineHeight = TypeScale.caption.line,
            modifier = Modifier.weight(1f),
        )
        if (onRetry != null) {
            TextButton(
                onClick = onRetry,
                modifier = Modifier.tapTarget().semantics { role = Role.Button },
            ) {
                Text(
                    retryLabel,
                    color = palette.ink,
                    fontSize = TypeScale.caption.size,
                    lineHeight = TypeScale.caption.line,
                )
            }
        }
    }
}

/**
 * 权限四态行：右侧只回答「现在怎样」，动作直接是按钮，不写成灰色假文字。
 *
 * | state | 右侧 | 点击 |
 * |---|---|---|
 * | `Unknown` | 「检查中」+ 12dp 转圈 | 无 |
 * | `Granted` | 「已开启」 | 无 |
 * | `DeniedCanAsk` | 文字按钮「允许」 | [onRequest] |
 * | `DeniedPermanent` | 文字按钮「去设置」 | [onOpenSettings] |
 */
@Composable
internal fun LilyPermissionRow(
    title: String,
    state: PermissionState,
    onRequest: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    requestLabel: String = "允许",
    settingsLabel: String = "去设置",
) {
    val palette = LocalLilyPalette.current
    val action: (() -> Unit)? = when (state) {
        PermissionState.DeniedCanAsk -> onRequest
        PermissionState.DeniedPermanent -> onOpenSettings
        else -> null
    }
    val actionLabel = when (state) {
        PermissionState.DeniedCanAsk -> requestLabel
        PermissionState.DeniedPermanent -> settingsLabel
        else -> null
    }
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = if (subtitle != null) SizeTokens.rowDouble else SizeTokens.rowSingle)
            .semantics {
                stateDescription = state.valueLabel
                if (action != null) role = Role.Button
            }
            .then(
                if (action != null) {
                    Modifier.pressClickable(pressedScale = 0.99f, onClick = action)
                } else {
                    Modifier
                },
            )
            .padding(vertical = Space.lg),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.lg),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                color = palette.ink,
                fontSize = TypeScale.body.size,
                lineHeight = TypeScale.body.line,
            )
            if (subtitle != null) {
                Text(
                    subtitle,
                    color = palette.ink3,
                    fontSize = TypeScale.caption.size,
                    lineHeight = TypeScale.caption.line,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        when (state) {
            PermissionState.Unknown -> Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.sm),
            ) {
                SpinningArc(size = 12.dp, color = palette.ink3, description = "正在检查权限")
                Text(
                    state.valueLabel,
                    color = palette.ink3,
                    fontSize = TypeScale.caption.size,
                    lineHeight = TypeScale.caption.line,
                )
            }
            PermissionState.Granted -> Text(
                state.valueLabel,
                color = palette.ink3,
                fontSize = TypeScale.caption.size,
                lineHeight = TypeScale.caption.line,
            )
            else -> if (action != null && actionLabel != null) {
                LilyTextButton(text = actionLabel, onClick = action)
            }
        }
    }
}

/**
 * 带回滚的开关行。
 *
 * 点击先乐观切换，写失败就回到 [checked]（已落盘的真实值）并在行下说明原因；
 * 重试沿用同一个目标值，不会因为回滚而把用户的意思改掉。
 * 写入期间不可再点，开关压到 60% 并读「正在保存」。
 */
@Composable
internal fun LilyToggleRow(
    title: String,
    checked: Boolean,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    onWrite: suspend (Boolean) -> Boolean,
    failureText: String = "没能保存，已恢复原来的设置。",
    retryLabel: String = "再试一次",
) {
    val scope = rememberCoroutineScope()
    var shown by remember(checked) { mutableStateOf(checked) }
    var running by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var target by remember { mutableStateOf<Boolean?>(null) }

    // 外部落盘值变了就跟随；写入进行中不抢乐观值。
    LaunchedEffect(checked) {
        if (!running) shown = checked
    }

    fun write(next: Boolean) {
        if (!enabled || running) return
        shown = next
        target = next
        running = true
        failed = false
        scope.launch {
            val ok = runCatching { onWrite(next) }.getOrDefault(false)
            running = false
            if (ok) {
                target = null
            } else {
                shown = checked
                failed = true
            }
        }
    }

    Column(modifier) {
        LilyRow(
            title = title,
            subtitle = subtitle,
            icon = icon,
            showChevron = false,
            clickRole = Role.Switch,
            checked = shown,
            onClick = { write(!shown) },
            modifier = Modifier
                .alpha(if (running) 0.6f else 1f)
                .semantics { if (running) stateDescription = "正在保存" },
            trailing = {
                LilySwitch(
                    checked = shown,
                    onCheckedChange = if (enabled && !running) {
                        { next: Boolean -> write(next) }
                    } else {
                        null
                    },
                )
            },
        )
        if (failed) {
            LilyInlineRetry(
                text = failureText,
                onRetry = { write(target ?: !shown) },
                retryLabel = retryLabel,
            )
        }
    }
}

/**
 * 未知值：显示「—」，读屏读「未知」。
 *
 * 计数场景直接用 `metric(value)` 生成字符串，不需要组这个组件。
 */
@Composable
internal fun LilyUnknown(modifier: Modifier = Modifier) {
    Text(
        "—",
        modifier = modifier.semantics { contentDescription = "未知" },
        color = LocalLilyPalette.current.ink3,
        fontSize = TypeScale.caption.size,
        lineHeight = TypeScale.caption.line,
    )
}
