package dev.lily.app.ui

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp

/**
 * 全 app 统一的输入框。
 *
 * 规范见 DESIGN.md §5：「输入框：`surface` 底，`Radius.sm 10`，聚焦用 `accent` 描边」。
 * 之前各处直接用 Material3 的 `OutlinedTextField`，落到默认的 4dp 圆角、
 * 透明底和一圈常驻描边——输入框是设置页里最常被碰的控件，统一一下最划算。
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
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        enabled = enabled,
        readOnly = readOnly,
        label = label,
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
            // §5：surface 底。
            focusedContainerColor = palette.surface,
            unfocusedContainerColor = palette.surface,
            disabledContainerColor = palette.surface,
            errorContainerColor = palette.surface,
            // §5：聚焦用 accent 描边；未聚焦用最弱的一档分割色。
            focusedBorderColor = palette.accent,
            unfocusedBorderColor = palette.line,
            disabledBorderColor = palette.line,
            errorBorderColor = palette.danger,
            focusedLabelColor = palette.accent,
            unfocusedLabelColor = palette.ink2,
            disabledLabelColor = palette.ink3,
            errorLabelColor = palette.danger,
            cursorColor = palette.accent,
            focusedTextColor = palette.ink,
            unfocusedTextColor = palette.ink,
        ),
    )
}
