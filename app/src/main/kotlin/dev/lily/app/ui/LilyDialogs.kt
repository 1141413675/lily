package dev.lily.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import dev.lily.app.R

/**
 * 全 App 弹窗的唯一外壳。
 *
 * 16 圆角、`surface` 底；标题 17sp/600，正文按 8dp 节奏排；确认在右、取消在左，文案由调用方给。
 * 各页面不再直写 `AlertDialog`，只描述自己的内容和动作。
 */
@Composable
internal fun LilyDialogFrame(
    title: String,
    onDismiss: () -> Unit,
    confirm: @Composable () -> Unit,
    dismiss: (@Composable () -> Unit)? = null,
    body: @Composable ColumnScope.() -> Unit,
) {
    val palette = LocalLilyPalette.current
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(Radius.lg),
        containerColor = palette.surface,
        titleContentColor = palette.ink,
        textContentColor = palette.ink2,
        title = {
            Text(
                title,
                color = palette.ink,
                fontSize = TypeScale.headline.size,
                lineHeight = TypeScale.headline.line,
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.sm), content = body)
        },
        confirmButton = confirm,
        dismissButton = dismiss,
    )
}

/**
 * 文本输入弹窗：单行/多行、长度限制、可选校验，保存前 trim。
 *
 * [externalError] 给「保存失败」这类外部原因留位置；[dismiss] 可换掉默认的「取消」，
 * 例如地点标签弹窗把取消位直接做成「删除」。
 */
@Composable
internal fun LilyInputDialog(
    title: String,
    initial: String,
    hint: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
    maxLength: Int = Int.MAX_VALUE,
    multiline: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    visualTransformation: androidx.compose.ui.text.input.VisualTransformation =
        androidx.compose.ui.text.input.VisualTransformation.None,
    imeAction: ImeAction = ImeAction.Done,
    confirmLabel: String = "保存",
    externalError: String? = null,
    /** 附在输入框下方的常驻说明，例如隐私提示。 */
    note: String? = null,
    enabled: Boolean = true,
    onValueChange: ((String) -> Unit)? = null,
    validate: (String) -> String? = { null },
    dismiss: (@Composable () -> Unit)? = null,
) {
    var text by rememberSaveable(title) { mutableStateOf(initial) }
    var error by rememberSaveable(title) { mutableStateOf<String?>(null) }
    val focusRequester = remember { FocusRequester() }
    val submit = {
        val message = validate(text)
        if (message != null) error = message else onConfirm(text.trim())
    }
    LilyDialogFrame(
        title = title,
        onDismiss = onDismiss,
        confirm = {
            TextButton(onClick = submit, enabled = enabled) { Text(confirmLabel) }
        },
        dismiss = dismiss ?: {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    ) {
        LilyTextField(
            value = text,
            onValueChange = { raw ->
                val next = if (raw.length <= maxLength) raw else raw.take(maxLength)
                text = next
                error = null
                onValueChange?.invoke(next)
            },
            placeholder = { Text(hint, style = MaterialTheme.typography.bodyMedium) },
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = imeAction),
            keyboardActions = KeyboardActions(onDone = { submit() }),
            visualTransformation = visualTransformation,
            singleLine = !multiline,
            minLines = if (multiline) 3 else 1,
            maxLines = if (multiline) 6 else 1,
            textStyle = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
        )
        note?.let {
            Text(it, style = CaptionTextStyle, color = LocalLilyPalette.current.ink2)
        }
        (externalError ?: error)?.let { LilyErrorNotice(it) }
        LaunchedEffect(Unit) { focusRequester.requestFocus() }
    }
}

/**
 * 确认弹窗：一句后果说明 + 一组动作。
 *
 * [danger] 为 true 时确认文字用危险色；[extraLabel] 给「不保存 / 用默认名」这类第三动作，
 * 排在取消之前；[error] 让失败原因留在弹窗里，配合 [dismissOnConfirm] = false 使用。
 */
@Composable
internal fun LilyConfirmDialog(
    title: String,
    text: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    confirmLabel: String = "确定",
    dismissLabel: String? = null,
    danger: Boolean = false,
    dismissOnConfirm: Boolean = true,
    confirmEnabled: Boolean = true,
    extraLabel: String? = null,
    onExtra: (() -> Unit)? = null,
    error: String? = null,
) {
    val palette = LocalLilyPalette.current
    LilyDialogFrame(
        title = title,
        onDismiss = onDismiss,
        confirm = {
            TextButton(
                enabled = confirmEnabled,
                onClick = {
                    onConfirm()
                    if (dismissOnConfirm) onDismiss()
                },
            ) {
                Text(confirmLabel, color = if (danger) palette.danger else palette.accent)
            }
        },
        dismiss = {
            Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                if (extraLabel != null && onExtra != null) {
                    TextButton(onClick = onExtra) { Text(extraLabel, color = palette.ink2) }
                }
                TextButton(onClick = onDismiss) {
                    Text(dismissLabel ?: stringResource(R.string.cancel), color = palette.ink2)
                }
            }
        },
    ) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = palette.ink2)
        error?.let { LilyErrorNotice(it) }
    }
}
