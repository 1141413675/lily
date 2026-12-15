package dev.lily.app.session

import dev.lily.app.MessageSource

/** 聊天批次提示词与上下文恢复用的纯函数。 */

/** 多条按发送顺序编号；每条保留自己的引用。单条文本保持原样。 */
internal fun buildBatchPrompt(rows: List<ChatItem>): String {
    val segments = rows.sortedBy { it.id }.mapNotNull { item ->
        when (item) {
            is ChatItem.User -> if (item.recalled || item.text.isBlank()) null else {
                item.text.trim() + quoteLine(item.quote)
            }
            is ChatItem.UserVoice -> {
                val text = item.transcript.trim().ifEmpty {
                    if (item.transcriptionError != null) "语音转写失败，没有识别出内容" else "语音尚未转写清楚"
                }
                text + quoteLine(item.quote)
            }
            is ChatItem.UserSticker -> item.promptText() + quoteLine(item.quote)
            is ChatItem.UserImage -> {
                val description = item.description?.trim().orEmpty()
                "（我发了一张图片，画面内容：${description.ifEmpty { "图片尚未识别清楚，请如实说明没看清" }}）" +
                    quoteLine(item.quote)
            }
            else -> null
        }
    }.filter { it.isNotBlank() }
    return if (segments.size <= 1) {
        segments.singleOrNull().orEmpty()
    } else {
        buildString {
            append("以下是我连续发送的几段消息，请把它们当成同一句话的不同部分，理解完整意思后统一回复，不要逐条机械回复：\n")
            segments.forEachIndexed { index, text ->
                append(index + 1).append(". ").append(text)
                if (index != segments.lastIndex) append('\n')
            }
        }
    }
}

internal fun quoteLine(quote: ChatItem.Quote?): String =
    if (quote == null) "" else "\n（这一段回复引用：${quote.text}）"

/** 恢复历史时只取真正进过模型上下文的那几类行；过程行、撤回、半截回复都不算。 */
internal fun seedMessage(item: ChatItem): dev.lily.api.ChatMessage? = when (item) {
    is ChatItem.User -> if (item.recalled || item.text.isBlank()) null else dev.lily.api.ChatMessage.user(item.text)
    is ChatItem.Assistant ->
        if (item.streaming || item.source != MessageSource.REPLY || item.text.isBlank()) null
        else dev.lily.api.ChatMessage.assistant(item.text)
    // 用户发的表情也是一句话：重启后上下文里不能只剩一个本地文件路径。
    is ChatItem.UserSticker -> dev.lily.api.ChatMessage.user(item.promptText())
    is ChatItem.UserVoice -> item.transcript.takeIf { it.isNotBlank() }?.let(dev.lily.api.ChatMessage::user)
    is ChatItem.UserImage -> item.description?.takeIf { it.isNotBlank() }?.let {
        dev.lily.api.ChatMessage.user("（我发了一张图片，画面内容：$it）")
    }
    else -> null
}
