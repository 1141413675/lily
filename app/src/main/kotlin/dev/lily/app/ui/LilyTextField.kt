package dev.lily.app.ui

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp

/**
 * 全 app 统一的输入框：`surface-2` 底，`Radius.sm`，聚焦用 `accent` 描边。
 *
 * 之前各处直接用 Material3 的 `OutlinedTextField`，落到默认的 4dp 圆角、
 * 透明底和一圈常驻描边——输入框是设置页里最常被碰的控件，统一一下最划算。
 *
 * 标签统一画在框的上方，不再用 Material3 的浮动 label：浮动 label 在未聚焦时会压在
 * 边框线上，和「标签一行、框一行」的排版放在同一个页面里显得很乱。
 *
 * 参数与 `OutlinedTextField` 对齐，替换时不用改调用处的写法。
 */
@Composable
internal fun LilyTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: @Composable (() -> Unit)? = null,
    placeholder: @Composable (() -> Unit)? = null,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    supportingText: @Composable (() -> Unit)? = null,
    prefix: @Composable (() -> Unit)? = null,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = false,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    minLines: Int = 1,
    isError: Boolean = false,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    textStyle: TextStyle = LocalTextStyle.current,
    shape: Shape = RoundedCornerShape(Radius.sm),
    interactionSource: MutableInteractionSource? = null,
) {
    val palette = LocalLilyPalette.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        if (label != null) {
            // 标签按说明文字的规格走，别跟正文抢注意力。
            CompositionLocalProvider(
                LocalTextStyle provides MaterialTheme.typography.bodyMedium,
                LocalContentColor provides palette.ink2,
            ) {
                Box(Modifier.padding(start = Space.xs)) { label() }
            }
        }
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.fillMaxWidth(),
            enabled = enabled,
            readOnly = readOnly,
            // 标签已经画在上面了，这里不再交给 Material3。
            label = null,
            placeholder = placeholder,
            leadingIcon = leadingIcon,
            trailingIcon = trailingIcon,
            supportingText = supportingText,
            prefix = prefix,
            visualTransformation = visualTransformation,
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            singleLine = singleLine,
            maxLines = maxLines,
            minLines = minLines,
            isError = isError,
            textStyle = textStyle,
            shape = shape,
            interactionSource = interactionSource,
            colors = OutlinedTextFieldDefaults.colors(
                // 输入框用 surface-2 底，和分组底一致。
                focusedContainerColor = palette.surface2,
                unfocusedContainerColor = palette.surface2,
                disabledContainerColor = palette.surface2,
                errorContainerColor = palette.surface2,
                // 聚焦用 accent 描边；未聚焦用最弱的一档分割色。
                focusedBorderColor = palette.accent,
                unfocusedBorderColor = palette.line,
                disabledBorderColor = palette.line,
                errorBorderColor = palette.danger,
                cursorColor = palette.accent,
                focusedTextColor = palette.ink,
                unfocusedTextColor = palette.ink,
            ),
        )
    }
}