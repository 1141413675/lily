package dev.lily.app.persona

import dev.lily.app.settings.VoiceVendor

/**
 * 豆包语音 2.0 与 3.0 的音色映射。
 *
 * 两代音色是两套 id，串用会 404 或返回 resource ID mismatch：
 * - 2.0：`zh_<female|male>_<name>_uranus_bigtts`
 * - 3.0：`multi_<female|male>_<name>_v3_uranus_bigtts`
 *
 * 只有 3.0 官方音色表里真的存在同名款才算映射成功；映射不到时返回可读提示，
 * 不静默把音色换掉。
 */
object DoubaoVoiceMap {

    /** 解析结果：[voice] 是实际要用的音色，[notice] 非空表示需要告诉用户。 */
    data class Resolved(val voice: String, val notice: String? = null)

    private val V2 = Regex("""^zh_(female|male)_(.+)_uranus_bigtts$""")
    private val V3 = Regex("""^multi_(female|male)_(.+)_v3_uranus_bigtts$""")

    /** 2.0 音色对应的 3.0 同名款；没有返回 null。 */
    fun to3(voice: String): String? {
        val match = V2.find(voice.trim()) ?: return null
        val candidate = "multi_${match.groupValues[1]}_${match.groupValues[2]}_v3_uranus_bigtts"
        return candidate.takeIf { Doubao3Voices.is3(it) }
    }

    /** 3.0 音色对应的 2.0 同名款；没有返回 null（回落 2.0 时尽量保持同一个声音）。 */
    fun to2(voice: String): String? {
        val match = V3.find(voice.trim()) ?: return null
        val candidate = "zh_${match.groupValues[1]}_${match.groupValues[2]}_uranus_bigtts"
        return candidate.takeIf { id -> Voices.DOUBAO.any { it.id == id } }
    }

    /**
     * 按 3.0 解析人设里的音色。
     *
     * [notice] 只在「人设选的是 2.0 音色、3.0 又没有同名款」时给出；
     * 其它引擎的音色仍按原有规则静默回落到 3.0 默认音色。
     */
    fun resolve3(voice: String, gender: Gender): Resolved {
        val id = voice.trim()
        if (id.isEmpty()) return Resolved(Voices.doubao3Default(gender))
        return when (Voices.vendorOf(id)) {
            VoiceVendor.DOUBAO3 -> Resolved(id)
            VoiceVendor.DOUBAO -> to3(id)?.let { Resolved(it) }
                ?: missingIn3(id, gender)
            else -> Resolved(Voices.doubao3Default(gender))
        }
    }

    /** 按 2.0 解析音色；回落 2.0 时用来尽量保住同一个声音。 */
    fun resolve2(voice: String, gender: Gender): Resolved {
        val id = voice.trim()
        if (id.isEmpty()) return Resolved(Voices.doubaoDefault(gender))
        return when (Voices.vendorOf(id)) {
            VoiceVendor.DOUBAO -> Resolved(id)
            VoiceVendor.DOUBAO3 -> Resolved(to2(id) ?: Voices.doubaoDefault(gender))
            else -> Resolved(Voices.doubaoDefault(gender))
        }
    }

    private fun missingIn3(id: String, gender: Gender): Resolved {
        val fallback = Voices.doubao3Default(gender)
        return Resolved(
            voice = fallback,
            notice = "音色「${Voices.label(id)}」在豆包 3.0 没有同名款，这次先用" +
                "「${Voices.label(fallback)}」。可在人设页换一个 3.0 的音色。",
        )
    }
}
