package dev.lily.app.voice

/**
 * 一个音色 id 能用在哪些通道。克隆音色的 uri 以 `speech:` 开头，只有 SiliconFlow 的实时/朗读
 * 接口认识；豆包 3.0 全双工只接受官方 S2S 音色列表里的 id。这里只做判断，不替用户改设置。
 */
object VoiceRouting {

    const val CLONE_PREFIX = "speech:"

    fun isClone(voice: String): Boolean = voice.trim().startsWith(CLONE_PREFIX)

    /**
     * [voice] 能否直接交给 [baseUrl] 对应的实时通话通道。空值表示沿用通道默认音色。
     *
     * 豆包 S2S 的音色与豆包 TTS 2.0 是同一套 `*_uranus_bigtts` id，所以人设里选的音色
     * 可以直接用于全双工；克隆音色（`speech:` 前缀）只有 SiliconFlow 认；
     * 豆包 TTS 3.0 的音色（`*_v3_uranus_bigtts`）是第三套体系，全双工同样不认。
     */
    /**
     * 这个音色能不能配给这一代豆包语音。
     *
     * 豆包三代音色互不通用，串了就会出 404（地址里音色段不对）或
     * 「resource ID is mismatched with speaker」：
     * - 2.0 与全双工 S2S：`*_uranus_bigtts`；
     * - 3.0：`multi_xxx_v3_uranus_bigtts`。
     */
    fun doubaoTtsMatches(vendor: dev.lily.app.settings.VoiceVendor, voice: String): Boolean {
        val id = voice.trim()
        if (id.isEmpty()) return false
        return when (vendor) {
            dev.lily.app.settings.VoiceVendor.DOUBAO ->
                id.endsWith("_uranus_bigtts") && !id.contains("_v3_uranus_bigtts")
            dev.lily.app.settings.VoiceVendor.DOUBAO3 ->
                id.contains("_v3_uranus_bigtts")
            else -> true
        }
    }

    fun realtimeSupports(baseUrl: String, voice: String): Boolean {
        val id = voice.trim()
        if (id.isEmpty()) return true
        val url = baseUrl.trim().lowercase()
        return when {
            isClone(id) -> "siliconflow" in url
            // 豆包 TTS 3.0 的音色是另一套体系（`multi_xxx_v3_uranus_bigtts`），
            // 实时通道不认——虽然它同样以 `_uranus_bigtts` 结尾，得先排掉。
            "_v3_uranus_bigtts" in id -> false
            "openspeech" in url -> id.endsWith("_uranus_bigtts") || id.startsWith("ICL_uranus_")
            else -> true
        }
    }
}
