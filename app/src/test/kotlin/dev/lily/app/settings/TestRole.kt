package dev.lily.app.settings

import dev.lily.app.chat.EmojiStyle
import dev.lily.app.life.LifeSettings
import dev.lily.app.persona.AgentDirectory
import dev.lily.app.persona.AgentProfile
import dev.lily.app.persona.PersonaSettings

/**
 * 测试里最常用的一份「角色设置」：全局基础设施 + 一条档案。
 *
 * 角色字段（人设、生活、关系、语速、发图）都走 [AgentProfile]，
 * 全局字段（模型、语音供应商、图片通道）留在 [AppSettings]。
 */
fun roleSettings(
    base: AppSettings = AppSettings(),
    persona: PersonaSettings = PersonaSettings(),
    life: LifeSettings = LifeSettings(),
    relation: RelationSettings = RelationSettings(),
    emojiStyle: EmojiStyle = EmojiStyle.NATURAL,
    speechSpeed: Float = VoiceSettings().speed,
    imagesEnabled: Boolean? = null,
): RoleSettings = RoleSettings(
    base = base,
    profile = AgentProfile(
        id = AgentDirectory.PRIMARY_ID,
        persona = persona,
        life = life,
        relation = relation,
        emojiStyle = emojiStyle,
        speechSpeed = speechSpeed,
        imagesEnabled = imagesEnabled,
    ),
)
