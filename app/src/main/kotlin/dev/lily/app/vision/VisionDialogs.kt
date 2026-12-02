package dev.lily.app.vision

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import dev.lily.app.ui.LilyConfirmDialog
import dev.lily.app.ui.LilyInputDialog

/** 第一次开启「给角色看」时的说明；确认后才开相机。 */
@Composable
fun VisionDisclosureDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    body: String = VisionPrivacy.DISCLOSURE,
) {
    LilyConfirmDialog(
        title = VisionPrivacy.DISCLOSURE_TITLE,
        text = body,
        confirmLabel = "开始看",
        dismissLabel = "先不用",
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}

/**
 * 聊天里拍完一张后问角色想看什么；默认问题就是「这是什么」。
 * 隐私说明直接放在输入框下面，不另开一层说明页。
 */
@Composable
fun VisionAskDialog(
    defaultQuestion: String,
    onSend: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    LilyInputDialog(
        title = "看这张",
        initial = defaultQuestion,
        hint = "这是什么",
        confirmLabel = "发送",
        note = VisionPrivacy.CHAT_DISCLOSURE,
        validate = { if (it.isBlank()) "写一句想问的" else null },
        dismiss = {
            TextButton(onClick = onDismiss) { Text("只看不发") }
        },
        onDismiss = onDismiss,
        onConfirm = onSend,
    )
}
