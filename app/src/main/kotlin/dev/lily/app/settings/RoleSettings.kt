package dev.lily.app.settings

import dev.lily.app.appearance.ChatBackground
import dev.lily.app.chat.EmojiStyle
import dev.lily.app.life.LifeSettings
import dev.lily.app.persona.AgentProfile
import dev.lily.app.persona.PersonaSettings
import dev.lily.app.persona.Voices

/**
 * 一个角色此刻生效的设置：整台设备的连接与偏好（[base]）+ 这个角色自己的档案（[profile]）。
 *
 * 唯一来源是 [AgentProfile]；这里只是把两边拼成调用方要的那一份，不改写任何一边。
 * 主角色和加进来的人走同一份逻辑，没有任何分支。
 */
class RoleSettings(
    val base: AppSettings,
    val profile: AgentProfile,
) {
    val persona: PersonaSettings get() = profile.persona
    val life: LifeSettings get() = profile.life
    val emojiStyle: EmojiStyle get() = profile.emojiStyle
    val relation: RelationSettings get() = profile.relation
    val speechSpeed: Float get() = profile.speechSpeed
    val imagesEnabled: Boolean? get() = profile.imagesEnabled

    val chat get() = base.chat
    val operator get() = base.operator
    val chatVendors get() = base.chatVendors
    val operatorVendors get() = base.operatorVendors
    val asr get() = base.asr
    val provisioning get() = base.provisioning
    val unified get() = base.unified
    val realtime get() = base.realtime
    val realtimeEnabled get() = base.realtimeEnabled
    val replyMode get() = base.replyMode
    val replyModeChosen get() = base.replyModeChosen
    val replyModeNotice get() = base.replyModeNotice
    /** 音色迁移提示只属于主角色；别人从来没住过全局设置。 */
    val personaVoiceNotice get() =
        base.personaVoiceNotice && profile.id == dev.lily.app.persona.AgentDirectory.PRIMARY_ID
    val maxSteps get() = base.maxSteps
    val learnFromSuccess get() = base.learnFromSuccess
    val memoryEmbedding get() = base.memoryEmbedding

    /** 朗读语速跟着角色走；供应商与各家配置仍是全局的。 */
    val tts: TtsSettings get() = base.tts.withSpeed(profile.speechSpeed)

    /** 发图：整包/Key 是全局的，开关是这个角色的（没单独定过就跟全局默认）。 */
    val image: ImageSettings get() = base.image.copy(enabled = imagesEnabled ?: base.image.enabled)

    /**
     * `send_image` 会不会真的挂上。
     *
     * 工具注入、提示词里的能力说明和主动开口的「顺手发一张图」都只认这一个判据：
     * 开关开着，且运行时确实有生图模型和密钥；缺一项就当这个能力不存在。
     */
    val canSendImage: Boolean get() = image.enabled && runtime.of(VendorCapability.IMAGE).available

    /** 明暗主题是全局的，聊天背景可以按角色各自一份。 */
    val appearance: dev.lily.app.appearance.AppearanceSettings
        get() = profile.chatBackground?.let { local ->
            base.appearance.copy(background = local)
        } ?: base.appearance

    val configured get() = base.configured
    val usesVendorPack get() = base.usesVendorPack
    val capabilityPack get() = base.capabilityPack
    val vision get() = base.vision
    val secrets get() = base.secrets

    fun agentConfig() = base.agentConfig()

    /** 实际用于朗读/语音消息的音色：人格设定里留空时按性别默认；豆包音色不送进硅基实时通道。 */
    val speechVoice: String
        get() = when {
            tts.vendor == VoiceVendor.DEEPSEEK -> Voices.doubaoDefault(persona.gender)
            Voices.isDoubao(persona.voice.trim()) -> Voices.defaultVoice(persona.gender)
            else -> Voices.effective(persona.voice, persona.gender)
        }

    /** 本次朗读要用的接口配置（含供应商、音色、Resource ID）。 */
    val ttsRequest: VoiceSettings get() = tts.request(persona.voice, persona.gender)

    /**
     * 朗读出错时的兜底。
     *
     * - 豆包 3.0 出错：先回 2.0（同一个声音尽量保住），2.0 也不行再退硅基；
     * - 豆包 2.0 出错：硅基还配着就用它；
     * - DeepSeek 出错或超时：先回豆包，豆包没配再退硅基，保证通话不会整段没声音。
     */
    val ttsFallback: VoiceSettings?
        get() = when (tts.vendor) {
            VoiceVendor.DOUBAO3 -> sequenceOf(
                tts.doubao2Fallback(persona.voice, persona.gender),
                tts.copy(vendor = VoiceVendor.SILICONFLOW)
                    .request(persona.voice, persona.gender)
                    .takeIf { it.configured },
            ).firstOrNull { it != null }
            VoiceVendor.DEEPSEEK -> sequenceOf(VoiceVendor.DOUBAO, VoiceVendor.SILICONFLOW)
                .map { alt -> tts.copy(vendor = alt).request(persona.voice, persona.gender) }
                .firstOrNull { it.configured }
            VoiceVendor.DOUBAO -> tts.copy(vendor = VoiceVendor.SILICONFLOW)
                .request(persona.voice, persona.gender)
                .takeIf { it.configured }
            else -> null
        }

    val runtime: RuntimeCapabilities get() = RuntimeCapabilities(base, persona)

    /** 只改角色自己的那一份；全局基础设施原样带着。 */
    fun copy(
        base: AppSettings = this.base,
        profile: AgentProfile = this.profile,
        persona: PersonaSettings = this.profile.persona,
        life: LifeSettings = this.profile.life,
        emojiStyle: EmojiStyle = this.profile.emojiStyle,
        relation: RelationSettings = this.profile.relation,
        speechSpeed: Float = this.profile.speechSpeed,
        imagesEnabled: Boolean? = this.profile.imagesEnabled,
        chatBackground: ChatBackground? = this.profile.chatBackground,
    ): RoleSettings = RoleSettings(
        base = base,
        profile = profile.copy(
            persona = persona,
            life = life,
            emojiStyle = emojiStyle,
            relation = relation,
            speechSpeed = speechSpeed,
            imagesEnabled = imagesEnabled,
            chatBackground = chatBackground,
        ),
    )

    override fun equals(other: Any?): Boolean =
        other is RoleSettings && base == other.base && profile == other.profile

    override fun hashCode(): Int = 31 * base.hashCode() + profile.hashCode()

    override fun toString() = "RoleSettings(id=${profile.id}, base=$base, profile=$profile)"
}
