package dev.lily.app.voice

/** 合成结果可能是 MP3（硅基/豆包）也可能是 WAV（DeepSeek）；落文件前按内容选扩展名。 */
internal fun ByteArray.isWavContainer(): Boolean =
    size >= 12 &&
        this[0] == 'R'.code.toByte() && this[1] == 'I'.code.toByte() &&
        this[2] == 'F'.code.toByte() && this[3] == 'F'.code.toByte() &&
        this[8] == 'W'.code.toByte() && this[9] == 'A'.code.toByte() &&
        this[10] == 'V'.code.toByte() && this[11] == 'E'.code.toByte()

internal fun ByteArray.audioSuffix(): String = if (isWavContainer()) ".wav" else ".mp3"
