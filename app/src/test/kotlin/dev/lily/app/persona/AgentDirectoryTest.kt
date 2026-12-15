package dev.lily.app.persona

import dev.lily.app.chat.EmojiStyle
import dev.lily.app.life.LifeSettings
import dev.lily.app.settings.AppSettings
import dev.lily.app.settings.RelationSettings
import dev.lily.app.settings.TtsSettings
import dev.lily.app.settings.VoiceSettings
import dev.lily.app.settings.VoiceVendor
import dev.lily.app.storage.Persistence
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AgentDirectoryTest {
    @get:Rule
    val temporary = TemporaryFolder()

    @Test fun `primary profile round trips independently while getting model credentials only at runtime`() {
        val file = File(temporary.root, "agents.json")
        val directory = AgentDirectory(file)

        val defaults = AppSettings()
        val secret = "key-kept-in-shared-settings"
        val shared = defaults.copy(
            chat = defaults.chat.copy(model = "test-model", apiKey = secret),
            realtime = defaults.realtime.copy(voice = "Jane"),
            personaVoiceNotice = true,
        )
        val cloneVoice = "speech:role-only"
        val persona = directory.primaryState().persona.copy(
            nickname = "小海",
            gender = Gender.MALE, bio = "陈述事实", voice = cloneVoice, voiceChosen = true,
            birthdayYear = 1990, birthdayMonth = 10, birthdayDay = 7, hometown = "青岛", education = "本科",
            relationshipStatus = "有伴侣", appearance = "短发", personality = "爱观察", speechStyle = "直爽",
            lifestyle = "散步", background = "写过诗",
        )
        val life = LifeSettings(city = "杭州", doing = "写作")
        assertTrue(directory.update(AgentDirectory.PRIMARY_ID) {
            it.copy(
                persona = persona,
                life = life,
                emojiStyle = EmojiStyle.RICH,
                speechSpeed = 1.2f,
            )
        })
        // 主角色也不能从索引里摘掉。
        assertFalse(directory.remove(AgentDirectory.PRIMARY_ID))
        assertFalse(secret in file.readText())

        val restored = AgentDirectory(file)
        assertEquals(1, restored.profiles.value.size)
        val effective = assertNotNull(restored.find(AgentDirectory.PRIMARY_ID)).effective(shared)
        assertEquals(persona, effective.persona)
        assertEquals(life, effective.life)
        assertEquals(EmojiStyle.RICH, effective.emojiStyle)
        assertEquals(1.2f, effective.tts.speed)
        // 音色留在角色档案里，全局朗读配置不再被角色音色覆盖。
        assertEquals(cloneVoice, effective.persona.voice)
        assertEquals(defaults.tts.active.voice, effective.tts.active.voice)
        assertEquals(cloneVoice, effective.ttsRequest.voice)
        // 实时通道的音色是全局基础设施，角色档案不再改写它。
        assertEquals(shared.realtime, effective.realtime)
        assertEquals(shared.chat, effective.chat)
        assertTrue(effective.personaVoiceNotice, "音色迁移提示只属于主角色")
    }

    @Test fun `broken snapshots are preserved and never replaced`() {
        val file = temporary.newFile("agents.json")
        val invalid = """[{"id":"../outside","persona":{"nickname":"unsafe"}}]"""
        file.writeText(invalid)
        val directory = AgentDirectory(file)

        assertTrue(directory.profiles.value.isEmpty())
        assertEquals(invalid, file.readText())
    }

    @Test fun `failed writes do not publish a change`() {
        val blocker = temporary.newFile("blocked")
        val directory = AgentDirectory(File(blocker, "agents.json"))

        assertFalse(directory.update(AgentDirectory.PRIMARY_ID) { it.copy(starred = true) })
        assertFalse(directory.starred(AgentDirectory.PRIMARY_ID))
    }

    @Test fun `primary trash restore and block survive a reload`() {
        val file = File(temporary.root, "agent-directory.json")
        val directory = AgentDirectory(file)
        assertNull(directory.primaryState().deletedAt)

        assertTrue(directory.trash(AgentDirectory.PRIMARY_ID))
        assertNotNull(AgentDirectory(file).primaryState().deletedAt)

        assertTrue(directory.restore(AgentDirectory.PRIMARY_ID))
        assertNull(AgentDirectory(file).primaryState().deletedAt)

        assertTrue(directory.setBlocked(AgentDirectory.PRIMARY_ID, true))
        assertTrue(AgentDirectory(file).primaryState().blocked)
    }

    @Test fun `legacy multi-role files still load and keep their own relation`() {
        val file = temporary.newFile("agents.json")
        val oldId = "99571761-a3b7-4f5c-afc0-89bc643766ca"
        file.writeText("""[{"id":"primary","persona":{"nickname":"她"}},{"id":"$oldId","persona":{"nickname":"旧角色","birthdayYear":2000,"birthdayMonth":2}}]""")
        val directory = AgentDirectory(file)
        val legacy = assertNotNull(directory.find(oldId))
        assertNull(legacy.persona.birthdayDay)
        // 新默认是全开：旧角色档案里没有 relation 字段，也按主动开启算。
        assertTrue(legacy.relation.proactive)
        // 主角色始终只有一条，迁移会清掉多余条目。
        assertEquals("primary", directory.primaryState().id)

        val shared = AppSettings()
        val staleEditor = legacy.effective(shared)
        assertTrue(staleEditor.relation.proactive)
        val optedIn = legacy.relation.copy(proactive = true, maxPerDay = 2, quietStart = "21:00")
        assertTrue(directory.updateRelation(oldId, optedIn))
        assertTrue(directory.update(oldId) { it.copy(persona = it.persona.copy(background = "编辑后的经历")) })
        val restored = AgentDirectory(file)
        assertEquals(optedIn, assertNotNull(restored.find(oldId)).effective(shared).relation)
        // 主角色不受旧角色关系修改影响。
        assertEquals(RelationSettings(), restored.primaryState().effective(shared).relation)
    }

    @Test fun `voice follows the persona and falls back by gender after switching engines`() {
        val directory = AgentDirectory(File(temporary.root, "agents.json"))
        val firstVoice = Voices.DOUBAO_FEMALE[0].id
        assertTrue(directory.update(AgentDirectory.PRIMARY_ID) {
            it.copy(persona = it.persona.copy(gender = Gender.FEMALE, voice = firstVoice, voiceChosen = true))
        })
        val female = directory.primaryState()

        val doubao = AppSettings(
            tts = TtsSettings(
                vendor = VoiceVendor.DOUBAO,
                byVendor = mapOf(
                    VoiceVendor.DOUBAO to VoiceSettings(
                        baseUrl = VoiceSettings.DOUBAO_BASE_URL,
                        voice = "zh_male_wennuanahu_uranus_bigtts",
                        vendor = VoiceVendor.DOUBAO,
                        resourceId = VoiceSettings.DOUBAO_RESOURCE_ID,
                    ),
                ),
            ),
        )
        assertEquals(firstVoice, female.effective(doubao).ttsRequest.voice)

        // 没选过音色时按性别取默认。
        assertTrue(directory.update(AgentDirectory.PRIMARY_ID) {
            it.copy(persona = it.persona.copy(gender = Gender.MALE, voice = "", voiceChosen = false))
        })
        val blank = directory.primaryState()
        assertEquals(Voices.doubaoDefault(Gender.MALE), blank.effective(doubao).ttsRequest.voice)

        // 切到硅基：豆包音色不通用，按性别回退。
        val silicon = AppSettings(tts = TtsSettings(vendor = VoiceVendor.SILICONFLOW))
        assertEquals(Voices.defaultVoice(Gender.FEMALE), female.effective(silicon).ttsRequest.voice)
        assertEquals(Voices.defaultVoice(Gender.MALE), blank.effective(silicon).ttsRequest.voice)
    }

    @Test fun `failed archive write keeps the old profile and can retry`() {
        Persistence.clearForTest()
        val file = File(temporary.root, "agents.json")
        val directory = AgentDirectory(file)

        // 把目标路径换成目录，下一次保存必然失败。
        assertTrue(file.delete())
        assertTrue(file.mkdirs())
        assertFalse(directory.update(AgentDirectory.PRIMARY_ID) { it.copy(starred = true) })
        assertFalse(directory.primaryState().starred, "内存保持旧档案")
        assertEquals("角色档案保存", Persistence.current?.label)

        assertTrue(file.delete())
        Persistence.retryAll()
        assertTrue(directory.primaryState().starred, "重试把同一份快照写进去")
        assertNull(Persistence.current)
        Persistence.clearForTest()
    }
}
