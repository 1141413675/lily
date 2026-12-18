package dev.lily.app.persona

import dev.lily.agent.Prompts
import dev.lily.app.life.LifeSettings
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PersonaTest {

    @Test
    fun blankNicknameFallsBackToAppNameInsteadOfHardcodedDefault() {
        val p = PersonaSettings(nickname = "")
        val prompt = PersonaPrompt.rewrite(Prompts.DEFAULT_PERSONA, p, fallbackName = "Lily")
        assertTrue(prompt.contains("你是Lily"))
        assertTrue(prompt.contains("你的昵称：Lily"))
        // 改名后默认名与 App 名同为 Lily，无法再用「不含旧默认名」区分；
        // 这里只校验兜底名确实写进了人格提示。
    }

    @Test
    fun nicknameAndRulesEnterThePrompt() {
        val p = PersonaSettings(nickname = "阿岚")
        val prompt = PersonaPrompt.rewrite(Prompts.DEFAULT_PERSONA, p)
        assertTrue(prompt.contains("你是阿岚"))
        assertFalse(prompt.contains("你是Lily"))
        assertTrue(prompt.contains("你的昵称：阿岚"))
        // 去代词：提示词里不再写「她」，改为明确要求不用第三人称代词。
        assertTrue(prompt.contains("不要用第三人称代词指代自己"))
        // 安全与行为规则仍然在。
        assertTrue(prompt.contains("付款、转账"))
    }

    @Test
    fun toneAndLengthChangeThePrompt() {
        val restrained = PersonaPrompt.rewrite(Prompts.DEFAULT_PERSONA, PersonaSettings(tone = Tone.RESTRAINED, length = Length.SHORT))
        val playful = PersonaPrompt.rewrite(Prompts.DEFAULT_PERSONA, PersonaSettings(tone = Tone.PLAYFUL, length = Length.LONG))
        assertTrue(restrained.contains(Tone.RESTRAINED.rule))
        assertTrue(restrained.contains(Length.SHORT.rule))
        assertTrue(playful.contains(Tone.PLAYFUL.rule))
        assertTrue(playful.contains(Length.LONG.rule))
        assertNotEquals(restrained, playful)
    }

    @Test
    fun genderNeverEntersThePrompt() {
        Gender.entries.forEach {
            val prompt = PersonaPrompt.section(PersonaSettings(gender = it))
            assertFalse(prompt.contains("用「她」"))
            assertFalse(prompt.contains("用「他」"))
            assertFalse(prompt.contains("TA"))
        }
    }

    @Test
    fun selfReferenceFollowsTheChoice() {
        assertEquals("我", PersonaSettings(selfRef = SelfRef.ME).selfName)
        assertEquals(PersonaSettings.DEFAULT_NICKNAME, PersonaSettings(selfRef = SelfRef.NAME).selfName)
        assertEquals("本人", PersonaSettings(selfRef = SelfRef.CUSTOM, customSelf = "本人").selfName)
        // 自定义留空时回退昵称，不出现空自称。
        assertEquals("阿岚", PersonaSettings(nickname = "阿岚", selfRef = SelfRef.CUSTOM, customSelf = "  ").selfName)
    }

    @Test
    fun resetReturnsDefaultsButKeepsTheVoice() {
        val changed = PersonaSettings(nickname = "阿岚", gender = Gender.MALE, tone = Tone.PLAYFUL, length = Length.LONG, voice = "v-1")
        val reset = PersonaSettings.reset(changed)
        assertEquals(PersonaSettings.DEFAULT_NICKNAME, reset.nickname)
        assertEquals(Gender.UNSPECIFIED, reset.gender)
        assertEquals(Tone.GENTLE, reset.tone)
        assertEquals(Length.SHORT, reset.length)
        assertEquals("v-1", reset.voice)
    }

    @Test
    fun blankNicknameFallsBackInsteadOfEmpty() {
        assertEquals(PersonaSettings.DEFAULT_NICKNAME, PersonaSettings(nickname = "   ").name)
    }

    @Test
    fun expressionScaleChangesWordingAndDefaultsToClose() {
        val reserved = PersonaPrompt.rewrite(Prompts.DEFAULT_PERSONA, PersonaSettings(expression = Expression.RESERVED))
        val intimate = PersonaPrompt.rewrite(Prompts.DEFAULT_PERSONA, PersonaSettings(expression = Expression.INTIMATE))
        assertTrue(reserved.contains(Expression.RESERVED.rule))
        assertTrue(intimate.contains(Expression.INTIMATE.rule))
        assertNotEquals(reserved, intimate)
        assertEquals(Expression.CLOSE, PersonaSettings.DEFAULT.expression)
        // 三档示例台词必须彼此不同，作为「看得出差别」的基准。
        assertEquals(3, Expression.entries.map { it.sample }.distinct().size)
    }

    @Test
    fun bioIsSupplementAndDoesNotDisableTheFourControls() {
        val p = PersonaSettings(
            nickname = "阿岚",
            selfRef = SelfRef.NAME,
            tone = Tone.PLAYFUL,
            length = Length.LONG,
            expression = Expression.INTIMATE,
            bio = "她喜欢雨天，养了一只叫团子的猫。",
        )
        val prompt = PersonaPrompt.section(p, fallbackName = "阿岚")
        assertTrue(prompt.contains("- 你怎么自称：阿岚。"))
        assertTrue(prompt.contains(Tone.PLAYFUL.rule))
        assertTrue(prompt.contains(Length.LONG.rule))
        assertTrue(prompt.contains(Expression.INTIMATE.rule))
        assertTrue(prompt.contains("她喜欢雨天"))
        // 简介只作补充，不再宣称「与默认描述冲突时以此为准」。
        assertFalse(prompt.contains("与默认描述冲突时以此为准"))
        assertTrue(prompt.contains("用户补充的人设"))
    }

    @Test
    fun neutralToneSuppressesCloseAndIntimateDistanceInThePersonaSection() {
        val intimate = PersonaSettings(expression = Expression.INTIMATE)
        val neutral = PersonaPrompt.section(intimate, neutralTone = true)
        assertTrue(neutral.contains("表达尺度中性"))
        assertTrue(neutral.contains("不使用亲昵称呼、撒娇或依赖表达"))
        assertFalse(neutral.contains(Expression.INTIMATE.rule))
        assertFalse(neutral.contains("更近的语气和称呼"))
        // rewrite 也要把中性档带进人格段，而不是只在关系段声明优先级。
        assertTrue(PersonaPrompt.rewrite(Prompts.DEFAULT_PERSONA, intimate, neutralTone = true).contains("表达尺度中性"))
        // 默认关闭时，用户选的亲近尺度仍然生效。
        assertTrue(PersonaPrompt.section(intimate).contains(Expression.INTIMATE.rule))
    }

    @Test
    fun conflictingToneAndDistanceKeepOnlyTheCodedWinner() {
        val prompt = PersonaPrompt.section(PersonaSettings(tone = Tone.RESTRAINED, expression = Expression.INTIMATE))
        assertTrue(prompt.contains(Tone.RESTRAINED.rule))
        assertTrue(prompt.contains(Expression.RESERVED.rule))
        assertFalse(prompt.contains(Expression.INTIMATE.rule))
        // 不并列「不撒娇」与「更近的称呼」两条相反指令。
        assertFalse(prompt.contains("更近的语气和称呼"))
    }

    @Test
    fun shortRepliesStillAllowExplicitTutorialsAndLists() {
        val prompt = PersonaPrompt.section(PersonaSettings(length = Length.SHORT))
        assertTrue(prompt.contains("步骤、清单或教程"))
        assertFalse(prompt.contains("除非用户追问，不展开"))
    }

    @Test
    fun profileTextKeepsEverythingTheEditorAllows() {
        val text = "记".repeat(PersonaSettings.MAX_PROFILE_TEXT)
        val prompt = PersonaPrompt.section(PersonaSettings(personality = text))
        assertTrue(prompt.contains("性格设定：$text"))
        assertEquals(PersonaSettings.MAX_PROFILE_TEXT, text.length)
    }

    @Test
    fun profileFactsDoNotDoubleTheSentencePeriod() {
        val prompt = PersonaPrompt.section(PersonaSettings(hometown = "杭州。", personality = "爱观察."))
        assertTrue(prompt.contains("家乡：杭州。\n"))
        assertFalse(prompt.contains("。。"))
        assertFalse(prompt.contains("。.\n"))
    }

    @Test
    fun generatedLegacyBioIsDroppedWhileUserBioIsKept() {
        // 旧版把四个控件拼成 bio；长度文案虽然后来改过，旧句子也要认出来。
        val legacyText = "你自称「我」。\n" +
            "语气温和：先接住情绪，再给结论；不用夸张的感叹。\n" +
            "回复默认 1–2 句，先给结论；除非用户追问，不展开。\n" +
            "表达尺度亲近：可以自然地用昵称和口语，先接住情绪，再说事。"
        val legacy = PersonaSettings(bio = legacyText)
        assertTrue(legacy.isGeneratedLegacyBio())
        assertEquals("", legacy.withoutGeneratedLegacyBio().bio)

        val mine = PersonaSettings(bio = "她喜欢雨天，养了一只叫团子的猫。")
        assertFalse(mine.isGeneratedLegacyBio())
        assertEquals(mine, mine.withoutGeneratedLegacyBio())
    }

    @Test
    fun voiceListIsGroupedByGenderAndKeepsLegacyDefault() {
        assertTrue(Voices.forGender(Gender.FEMALE).all { it.gender == Gender.FEMALE })
        assertTrue(Voices.forGender(Gender.MALE).all { it.gender == Gender.MALE })
        assertEquals(Voices.ALL.size, Voices.forGender(Gender.UNSPECIFIED).size)
        assertTrue(Voices.of(Voices.LEGACY_DEFAULT) != null)
    }

    @Test
    fun defaultVoiceIsClaireForHerAndAlexForHim() {
        assertEquals(Voices.DEFAULT_FEMALE, Voices.defaultVoice(Gender.FEMALE))
        assertEquals(Voices.DEFAULT_MALE, Voices.defaultVoice(Gender.MALE))
        assertEquals(Voices.DEFAULT_FEMALE, Voices.defaultVoice(Gender.UNSPECIFIED))
        // 显式选择优先，切换性别不会静默改掉已有音色。
        val male = PersonaSettings(gender = Gender.MALE, voice = Voices.DEFAULT_FEMALE)
        assertEquals(Voices.DEFAULT_FEMALE, male.voice)
        assertEquals(Voices.DEFAULT_FEMALE, Voices.effective(male.voice, male.gender))
        assertEquals(Voices.DEFAULT_FEMALE, Voices.effective("", Gender.FEMALE))
        assertEquals(Voices.DEFAULT_MALE, Voices.effective("  ", Gender.MALE))
    }

    @Test
    fun deletingACloneFallsBackToTheGenderDefault() {
        val clone = "speech:mine:a:b"
        val using = PersonaSettings(gender = Gender.FEMALE, voice = clone)
        assertEquals("", PersonaSettings.withoutVoice(using, clone).voice)
        // 不在用的音色被删时不动当前选择。
        assertEquals(clone, PersonaSettings.withoutVoice(using, "speech:other").voice)
        assertEquals(Voices.DEFAULT_FEMALE, Voices.effective(PersonaSettings.withoutVoice(using, clone).voice, Gender.FEMALE))
    }

    @Test
    fun exactBirthdayUsesTheDayAndLegacyBirthdayKeepsMonthPrecision() {
        val legacy = PersonaSettings(birthdayYear = 2000, birthdayMonth = 2)
        val exact = legacy.copy(birthdayDay = 29)
        val beforeBirthday = LocalDate.of(2028, 2, 28)
        assertEquals(null, legacy.birthdayDate())
        assertEquals(28, legacy.ageAt(beforeBirthday))
        assertEquals(LocalDate.of(2000, 2, 29), exact.birthdayDate())
        assertEquals(27, exact.ageAt(beforeBirthday))
        assertEquals(28, exact.ageAt(LocalDate.of(2028, 2, 29)))
        assertEquals(null, legacy.copy(birthdayDay = 30).birthdayDate())
    }

    @Test
    fun rolePromptUsesItsOwnProfileAndLifeFields() {
        val role = PersonaSettings(
            nickname = "海风",
            birthdayYear = 1997,
            birthdayMonth = 3,
            birthdayDay = 5,
            hometown = "苏州",
            education = "本科",
            relationshipStatus = "有伴侣",
            appearance = "短发",
            personality = "爱观察",
            speechStyle = "直爽",
            lifestyle = "爱逛旧书店",
            background = "修过旧书",
        )
        val prompt = PersonaPrompt.rewrite(Prompts.DEFAULT_PERSONA, role, life = LifeSettings(city = "杭州", pet = "猫"))
        for (fact in listOf(
            "生日：1997-03-05", "家乡：苏州", "学历：本科", "感情状态：有伴侣", "外貌特征：短发",
            "性格设定：爱观察", "说话语气：直爽", "生活偏好：爱逛旧书店", "经历补充：修过旧书",
            "常驻城市：杭州", "宠物：猫",
        )) {
            assertTrue(prompt.contains(fact))
        }
        assertFalse(prompt.contains(Tone.GENTLE.rule))
        assertFalse(PersonaPrompt.section(PersonaSettings()).contains("你的角色档案"))
    }

    @Test
    fun imageRequestMustUseTheToolAndNeverBeReplacedByASticker() {
        val on = PersonaPrompt.rewrite(Prompts.DEFAULT_PERSONA, PersonaSettings(), canSendImage = true)
        // 用户明确要图时，必须真的调用工具；只说话/emoji/表情包都不算。
        assertTrue(on.contains("这一轮必须实际调用 send_image"))
        assertTrue(on.contains("不算发图，不能代替"))
        // 表情只能在图之后补，不能先发表情再补图。
        assertTrue(on.contains("先发图"))
        assertTrue(on.contains("不要先发表情再补图"))
        assertTrue(on.contains("不要拿表情包或旧图顶替"))

        // 没有发图能力时也不能拿表情顶替，而是如实说发不了。
        val off = PersonaPrompt.rewrite(Prompts.DEFAULT_PERSONA, PersonaSettings(), canSendImage = false)
        assertTrue(off.contains("不要用表情包或贴表情代替图片"))
    }

    @Test
    fun imageAbilityIsDeclaredOnlyWhenTheToolIsActuallyAvailable() {
        val on = PersonaPrompt.rewrite(Prompts.DEFAULT_PERSONA, PersonaSettings(), canSendImage = true)
        assertTrue(on.contains("### 发图"))
        assertTrue(on.contains("你有发图能力"))

        // 工具不在时：能力段整段不出现，也不能反过来写「你不能发图」。
        val off = PersonaPrompt.rewrite(Prompts.DEFAULT_PERSONA, PersonaSettings(), canSendImage = false)
        assertFalse(off.contains("### 发图"))
        assertFalse(off.contains("你有发图能力"))
        assertFalse(off.contains("不要说自己不能发图"))
        assertFalse(off.contains("不能生成图片"))
        assertFalse(off.contains("你没有发图能力"))
        // 被直接问到时仍要有一句可核对的事实，避免她编造或回避。
        assertTrue(off.contains("没配置生图模型"))
    }
}
