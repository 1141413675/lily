package dev.lily.app.voice

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * 豆包语音合成 3.0 的响应解析。
 *
 * 响应是 JSONL：一行一个事件，`audio` 事件里的 base64 片段要按顺序拼起来。
 * 拼错顺序、漏掉解码，出来的音频就是坏的。
 */
class DoubaoTts3Test {

    @Test
    fun audioChunksAreConcatenatedInOrder() {
        val body = """
            {"event":"ready","session_id":"abc"}
            {"event":"audio","audio":"${base64("AAA")}"}
            {"event":"audio","audio":"${base64("BBB")}"}
            {"event":"final","is_final":true,"reason":"TTS_STREAM_FINAL_REASON_CLOSED"}
        """.trimIndent()

        val audio = DoubaoTts3.parseAudioStream(body)
        assertEquals("AAABBB", String(audio, Charsets.ISO_8859_1))
    }

    @Test
    fun aChunkSplitAcrossLinesIsStillParsed() {
        // 一个 HTTP 块可能带着半行；按行拼起来再解析。
        val body = "{\"event\":\"audio\",\"audio\":\"${base64("XYZ")}\"}\n"
        assertEquals("XYZ", String(DoubaoTts3.parseAudioStream(body), Charsets.ISO_8859_1))
    }

    @Test
    fun anErrorEventIsSurfaced() {
        val body = """
            {"event":"error","error":{"type":"validation_error","code":"4001","message":"音色不存在"}}
        """.trimIndent()

        val e = assertFailsWith<Exception> { DoubaoTts3.parseAudioStream(body) }
        assertTrue("音色不存在" in (e.message ?: ""), "错误原因要能看懂：${e.message}")
    }

    @Test
    fun anEmptyStreamIsAnError() {
        val e = assertFailsWith<Exception> { DoubaoTts3.parseAudioStream("{\"event\":\"ready\"}") }
        assertTrue("没有返回音频" in (e.message ?: ""), "空结果要说清楚：${e.message}")
    }

    @Test
    fun jsonStringsAreEscaped() {
        assertEquals("\"a\\\"b\"", DoubaoTts3.jsonString("a\"b"))
        assertEquals("\"a\\nb\"", DoubaoTts3.jsonString("a\nb"))
        assertEquals("\"中文\"", DoubaoTts3.jsonString("中文"))
    }

    @Test
    fun performanceInstructionGoesIntoVoiceSettings() {
        // 切到 3.0 后情绪表达唯一的入口就是 voice_settings.instructions；
        // 漏了它，语气指令会整段丢掉。
        val config = dev.lily.app.settings.VoiceSettings(
            model = DoubaoTts3.MODEL_ID,
            voice = "multi_female_tuanzi_v3_uranus_bigtts",
        )
        val body = DoubaoTts3.requestBody(config, "晚安。", "语气温柔。")
        assertTrue(body.contains("\"instructions\":[\"语气温柔。\"]"), "指令必须进 voice_settings：$body")
        assertTrue(body.contains("\"text\":\"晚安。\""))
        assertTrue(body.contains("\"speed\""))
    }

    @Test
    fun noInstructionLeavesTheFieldOut() {
        val config = dev.lily.app.settings.VoiceSettings(model = DoubaoTts3.MODEL_ID)
        val body = DoubaoTts3.requestBody(config, "晚安。", null)
        assertTrue(!body.contains("instructions"), "没有指令时不要发空数组：$body")
        assertTrue(!DoubaoTts3.requestBody(config, "晚安。", "  ").contains("instructions"))
    }

    @Test
    fun instructionIsJsonEscaped() {
        val config = dev.lily.app.settings.VoiceSettings(model = DoubaoTts3.MODEL_ID)
        val body = DoubaoTts3.requestBody(config, "嗯。", "语气\"温柔\"\n一点点")
        assertTrue(body.contains("\"instructions\":[\"语气\\\"温柔\\\" 一点点\"]"))
    }

    private fun base64(text: String): String =
        android.util.Base64.encodeToString(text.toByteArray(), android.util.Base64.NO_WRAP)

    @Test
    fun languageFollowsTheSelectedVoice() {
        assertEquals("zh", DoubaoTts3.languageCode("multi_female_tuanzi_v3_uranus_bigtts"))
        assertEquals("en", DoubaoTts3.languageCode("multi_male_jamie_v3_uranus_bigtts"))
        assertEquals("en-GB", DoubaoTts3.languageCode("multi_male_benukaudiobook_v3_uranus_bigtts"))
        assertEquals("yue", DoubaoTts3.languageCode("multi_female_cantonesefemalevoicedb_4_v3_uranus_bigtts"))
        assertEquals("zh-CN-x-sichuan", DoubaoTts3.languageCode("multi_female_sichuandialectfemalevoicedb_3_v3_uranus_bigtts"))
        assertEquals("auto", DoubaoTts3.languageCode("LilyVoice12345678"))
    }

    @Test
    fun cloneAndDialectGetTheirExtraBoosts() {
        val clone = dev.lily.app.settings.VoiceSettings(
            model = DoubaoTts3.MODEL_ID,
            voice = "LilyVoice12345678",
        )
        val cloneBody = DoubaoTts3.requestBody(clone, "晚安。", "语气温柔。")
        assertTrue(cloneBody.contains("\"similarity_boost\":true"), cloneBody)
        assertTrue(cloneBody.contains("\"language_code\":\"auto\""), cloneBody)

        val dialect = dev.lily.app.settings.VoiceSettings(
            model = DoubaoTts3.MODEL_ID,
            voice = "multi_female_sichuandialectfemalevoicedb_3_v3_uranus_bigtts",
        )
        val dialectBody = DoubaoTts3.requestBody(dialect, "巴适得板。", "用四川话。")
        assertTrue(dialectBody.contains("\"dialect_boost\":true"), dialectBody)
        assertTrue(dialectBody.contains("\"language_code\":\"zh-CN-x-sichuan\""), dialectBody)
        // 首包优先：聊天里不能等完整句子的最高质量合成。
        assertTrue(dialectBody.contains("\"fidelity_boost\":false"), dialectBody)
    }

    @Test
    fun audioChunksAreHandedOverAsTheyArrive() {
        val body = """
            {"event":"audio","audio":"${base64("AAA")}"}
            {"event":"audio","audio":"${base64("BBB")}"}
            {"event":"final","is_final":true,"reason":"TTS_STREAM_FINAL_REASON_CLOSED"}
        """.trimIndent()
        val chunks = mutableListOf<String>()
        val audio = DoubaoTts3.parseAudioStream(body) { chunks += String(it, Charsets.ISO_8859_1) }
        assertEquals(listOf("AAA", "BBB"), chunks)
        assertEquals("AAABBB", String(audio, Charsets.ISO_8859_1))
    }

    @Test
    fun conversationSessionIdIsForwarded() {
        val config = dev.lily.app.settings.VoiceSettings(
            model = DoubaoTts3.MODEL_ID,
            voice = "multi_female_tuanzi_v3_uranus_bigtts",
        )
        val body = DoubaoTts3.requestBody(config, "晚安。", null, "sess-1")
        assertTrue(body.contains("\"session_id\":\"sess-1\""), body)
        assertTrue(!DoubaoTts3.requestBody(config, "晚安。", null).contains("session_id"))
    }

    @Test
    fun pcmRequestAsksForRawPcmWithoutBitrate() {
        val config = dev.lily.app.settings.VoiceSettings(
            model = DoubaoTts3.MODEL_ID,
            voice = "multi_female_tuanzi_v3_uranus_bigtts",
        )
        val body = DoubaoTts3.requestBody(config, "晚安。", null, pcm = true)
        assertTrue(body.contains("\"format\":\"pcm\""), body)
        assertTrue(!body.contains("bit_rate"), body)
        assertTrue(body.contains("\"sample_rate\":24000"), body)
    }
}
