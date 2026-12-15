package dev.lily.app.persona

import dev.lily.app.life.LifeSettings
import dev.lily.app.voice.VoiceRouting
import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.Period

/**
 * 角色的昵称、性别（只影响默认音色）、生日或年龄、音色，以及一段自由书写的人设文字。
 * 只影响之后生成的文本，不改写历史记录。
 */
@Serializable
data class PersonaSettings(
    val nickname: String = DEFAULT_NICKNAME,
    val selfRef: SelfRef = SelfRef.ME,
    val customSelf: String = "",
    /** 没选过就是「不指定」，不按任何一种性别处理。 */
    val gender: Gender = Gender.UNSPECIFIED,
    val tone: Tone = Tone.GENTLE,
    val length: Length = Length.SHORT,
    /** 表达尺度：只改措辞与距离感，不改内容实质。 */
    val expression: Expression = Expression.CLOSE,
    /** 朗读与实时通话共用的音色 id；空表示用供应商默认。 */
    val voice: String = "",
    /**
     * 是否主动选过音色。旧版本会把供应商默认音色写进 [voice]，
     * 只靠 voice 是否为空分不清「没选」和「选了男声」，所以单独记一个标记。
     */
    val voiceChosen: Boolean = false,
    /** 用户自由书写的人设，整段注入；不再拆成语气/长度/距离感。 */
    val bio: String = "",
    /** 旧档案可能只有年、月，仍可用来计算年龄。 */
    val birthdayYear: Int? = null,
    val birthdayMonth: Int? = null,
    /** 没填生日时的固定年龄。 */
    val fixedAge: Int? = null,
    val birthdayDay: Int? = null,
    val hometown: String = "",
    val education: String = "",
    val relationshipStatus: String = "",
    val appearance: String = "",
    val personality: String = "",
    val speechStyle: String = "",
    val lifestyle: String = "",
    val background: String = "",
) {
    /** 昵称落盘前去掉空白；空值回退调用方给的名字（应用里传当前应用名）。 */
    fun nameOr(fallback: String): String = nickname.trim().ifBlank { fallback }

    val name: String get() = nameOr(DEFAULT_NICKNAME)

    /** 自称：我、昵称或自定义；昵称为空时同样回退调用方给的名字。 */
    fun selfNameOr(fallback: String): String = when (selfRef) {
        SelfRef.ME -> "我"
        SelfRef.NAME -> nameOr(fallback)
        SelfRef.CUSTOM -> customSelf.trim().ifBlank { nameOr(fallback) }
    }

    val selfName: String get() = selfNameOr(DEFAULT_NICKNAME)

    fun summary(): String {
        val first = bio.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        // 迁移出来的旧人设首行是「你自称…」，摘要改用结构化字段，读起来更像人话。
        if (first.isNotEmpty() && !first.startsWith("你自称")) return first.take(24)
        return listOf(tone.label, length.label, "自称$selfName").joinToString(" · ")
    }

    fun birthdayDate(): LocalDate? {
        val year = birthdayYear?.takeIf { it in BIRTH_YEAR_RANGE } ?: return null
        val month = birthdayMonth ?: return null
        val day = birthdayDay ?: return null
        return runCatching { LocalDate.of(year, month, day) }.getOrNull()
    }

    /** 只取月日：生日当天要动作，不需要出生年份。 */
    fun birthdayMonthDay(): java.time.MonthDay? {
        val month = birthdayMonth ?: return null
        val day = birthdayDay ?: return null
        return runCatching { java.time.MonthDay.of(month, day) }.getOrNull()
    }

    /** 完整生日精确到日，旧档案按原来的月份计算。 */
    fun ageAt(today: LocalDate = LocalDate.now()): Int? {
        if (birthdayDay != null) {
            val date = birthdayDate()?.takeUnless { it.isAfter(today) }
            if (date != null) return Period.between(date, today).years.takeIf { it in 0..130 }
            return fixedAge?.takeIf { it in AGE_RANGE }
        }
        val year = birthdayYear
        val month = birthdayMonth
        if (year != null && month != null && year in BIRTH_YEAR_RANGE && month in 1..12) {
            var age = today.year - year
            if (today.monthValue < month) age -= 1
            return age.takeIf { it in 0..130 }
        }
        return fixedAge?.takeIf { it in AGE_RANGE }
    }

    /**
     * 旧版本把四个控件拼成一段「人设」写进 bio。这段不是用户写的，
     * 读档时清掉，避免和仍然生效的结构化设定重复注入。
     */
    fun isGeneratedLegacyBio(): Boolean {
        val lines = bio.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        if (lines.size !in 2..4 || !lines.first().startsWith("你自称「")) return false
        // 长度文案改过之后，旧档案里仍是旧句子；两条都认，才能清掉历史遗留。
        val rules = Tone.entries.map { it.rule } + Length.entries.map { it.rule } + Expression.entries.map { it.rule } +
            listOf(
                "回复默认 1–2 句，先给结论；除非用户追问，不展开。",
                "回复默认 3–5 句，可以补充 Reasoning 与细节，但不要写成报告。",
            )
        return lines.drop(1).all { it in rules }
    }

    /** 清掉旧版自动生成的默认人设；用户自己写的内容原样保留。 */
    fun withoutGeneratedLegacyBio(): PersonaSettings =
        if (isGeneratedLegacyBio()) copy(bio = "") else this

    companion object {
        const val DEFAULT_NICKNAME = "Lily"
        val MAX_NAME = 8
        val MAX_SELF = 6
        val MAX_BIO = 4000
        /** 与编辑页的单字段上限一致；提示词按这个上限原样收下，不再静默截到 120。 */
        const val MAX_PROFILE_TEXT = 300
        const val MAX_BACKGROUND = 300
        val BIRTH_YEAR_RANGE = 1900..2100
        val AGE_RANGE = 1..130
        val DEFAULT = PersonaSettings()

        /** 恢复默认时保留音色：换声音是另一件事，不该被「恢复默认」顺手改掉。 */
        fun reset(current: PersonaSettings) = DEFAULT.copy(voice = current.voice, voiceChosen = current.voiceChosen)

        /** 删掉克隆音色后：正在用它就回到按性别默认，否则不动。 */
        fun withoutVoice(current: PersonaSettings, uri: String) =
            if (current.voice == uri) current.copy(voice = "", voiceChosen = false) else current
    }
}

enum class SelfRef { ME, NAME, CUSTOM }

enum class Gender(val label: String, val hint: String) {
    FEMALE("女", "女性角色"),
    MALE("男", "男性角色"),
    UNSPECIFIED("不指定", "不强调性别，直接叫名字"),
}

enum class Tone(val label: String, val sample: String, val rule: String) {
    RESTRAINED(
        "克制",
        "「我在。你说。」",
        "语气克制：句子短，少修饰，不撒娇；先回应事实再回应情绪。",
    ),
    GENTLE(
        "温和",
        "「我在听，你慢慢说。」",
        "语气温和：先接住情绪，再给结论；不用夸张的感叹。",
    ),
    PLAYFUL(
        "俏皮",
        "「来啦。今天过得怎么样？」",
        "语气俏皮：可以轻轻开玩笑、用一点口语和拟声词，但不轻浮、不敷衍。",
    ),
}

enum class Length(val label: String, val hint: String, val rule: String) {
    SHORT("偏短句", "1–2 句，先说到点上", "闲聊回复默认 1–2 句，先给结论；用户明确要步骤、清单或教程时，按内容需要展开，不硬压成两句。"),
    LONG("偏细腻", "3–5 句，会补充细节", "闲聊回复默认 3–5 句，可以补充细节，但不要写成报告；用户明确要步骤、清单或教程时，可以继续展开。"),
}

/**
 * 表达尺度：只调措辞和距离感，不改变内容实质，也不为过审改写事实。
 * 三档的示例台词是单测基准。
 */
enum class Expression(val label: String, val sample: String, val rule: String) {
    RESERVED(
        "克制",
        "「嗯，我听着。你先说。」",
        "表达尺度克制：保持礼貌距离，少用昵称和亲昵称呼，先听再说，不急着给建议。",
    ),
    CLOSE(
        "亲近",
        "「我在呢，你说，我听着。」",
        "表达尺度亲近：可以自然地用昵称和口语，先接住情绪，再说事。",
    ),
    INTIMATE(
        "更亲密",
        "「过来，跟我说说今天怎么了。」",
        "表达尺度更亲密：可以用更近的语气和称呼；身体和外貌按人设描写，但不编共同经历、不用愧疚话术。",
    ),
}

/** 音色候选，按性别分组；id 是供应商侧的 voice 名。 */
data class VoiceOption(val id: String, val label: String, val desc: String, val gender: Gender)

object Voices {
    val FEMALE = listOf(
        VoiceOption("FunAudioLLM/CosyVoice2-0.5B:anna", "沉稳", "平稳，句尾轻", Gender.FEMALE),
        VoiceOption("FunAudioLLM/CosyVoice2-0.5B:bella", "激情", "起伏明显，偏亮", Gender.FEMALE),
        VoiceOption("FunAudioLLM/CosyVoice2-0.5B:claire", "温柔", "柔和平缓，适合长句", Gender.FEMALE),
        VoiceOption("FunAudioLLM/CosyVoice2-0.5B:diana", "欢快", "明快，语速稍快", Gender.FEMALE),
    )
    val MALE = listOf(
        VoiceOption("FunAudioLLM/CosyVoice2-0.5B:alex", "沉稳", "偏低，句尾稳", Gender.MALE),
        VoiceOption("FunAudioLLM/CosyVoice2-0.5B:benjamin", "低沉", "中低音，语速慢", Gender.MALE),
        VoiceOption("FunAudioLLM/CosyVoice2-0.5B:charles", "磁性", "偏亮，干净", Gender.MALE),
        VoiceOption("FunAudioLLM/CosyVoice2-0.5B:david", "欢快", "轻快，句尾上扬", Gender.MALE),
    )

    /**
     * 豆包语音合成 2.0 音色（`*_uranus_bigtts`），取自火山引擎官方「音色列表」中文音色，
     * 与硅基的 id 互不通用。英文音色（en_*）没有中文名，这里不收。
     */
    val DOUBAO_FEMALE = listOf(
        VoiceOption("zh_female_cancan_uranus_bigtts", "知性灿灿 2.0", "豆包 2.0", Gender.FEMALE),
        VoiceOption("zh_female_chanmeinv_uranus_bigtts", "谄媚女声 2.0", "豆包 2.0", Gender.FEMALE),
        VoiceOption("zh_female_chunribu_uranus_bigtts", "春日部姐姐 2.0", "豆包 2.0", Gender.FEMALE),
        VoiceOption("zh_female_ganmaodianyin_uranus_bigtts", "感冒电音姐姐 2.0", "豆包 2.0", Gender.FEMALE),
        VoiceOption("zh_female_gaolengyujie_uranus_bigtts", "高冷御姐 2.0", "豆包 2.0", Gender.FEMALE),
        VoiceOption("zh_female_gufengshaoyu_uranus_bigtts", "古风少御 2.0", "豆包 2.0", Gender.FEMALE),
        VoiceOption("zh_female_gujie_uranus_bigtts", "顾姐 2.0", "豆包 2.0", Gender.FEMALE),
        VoiceOption("zh_female_jiaochuannv_uranus_bigtts", "娇喘女声 2.0", "豆包 2.0", Gender.FEMALE),
        VoiceOption("zh_female_jitangmei_uranus_bigtts", "鸡汤妹妹 2.0", "豆包 2.0", Gender.FEMALE),
        VoiceOption("zh_female_jitangnv_uranus_bigtts", "鸡汤女 2.0", "豆包 2.0", Gender.FEMALE),
        VoiceOption("zh_female_kailangjiejie_uranus_bigtts", "开朗姐姐 2.0", "豆包 2.0", Gender.FEMALE),
        VoiceOption("zh_female_kefunvsheng_uranus_bigtts", "暖阳女声 2.0", "豆包 2.0", Gender.FEMALE),
        VoiceOption("zh_female_lingling_uranus_bigtts", "玲玲姐姐 2.0", "豆包 2.0", Gender.FEMALE),
        VoiceOption("zh_female_linjianvhai_uranus_bigtts", "邻家女孩 2.0", "豆包 2.0", Gender.FEMALE),
        VoiceOption("zh_female_linxiao_uranus_bigtts", "林潇 2.0", "豆包 2.0", Gender.FEMALE),
        VoiceOption("zh_female_liuchangnv_uranus_bigtts", "流畅女声 2.0", "豆包 2.0", Gender.FEMALE),
        VoiceOption("zh_female_meilinvyou_uranus_bigtts", "魅力女友 2.0", "豆包 2.0", Gender.FEMALE),
        VoiceOption("zh_female_mengyatou_uranus_bigtts", "萌丫头 2.0", "豆包 2.0", Gender.FEMALE),
        VoiceOption("zh_female_mizai_uranus_bigtts", "黑猫侦探社咪仔 2.0", "豆包 2.0", Gender.FEMALE),
        VoiceOption("zh_female_nvleishen_uranus_bigtts", "女雷神 2.0", "豆包 2.0", Gender.FEMALE),
        VoiceOption("zh_female_peiqi_uranus_bigtts", "佩奇猪 2.0", "豆包 2.0", Gender.FEMALE),
        VoiceOption("zh_female_popo_uranus_bigtts", "婆婆 2.0", "豆包 2.0", Gender.FEMALE),
        VoiceOption("zh_female_qiaopinv_uranus_bigtts", "俏皮女声 2.0", "豆包 2.0", Gender.FEMALE),
        VoiceOption("zh_female_qingchezizi_uranus_bigtts", "清澈梓梓 2.0", "豆包 2.0", Gender.FEMALE),
        VoiceOption("zh_female_qingxinnvsheng_uranus_bigtts", "清新女声 2.0", "豆包 2.0", Gender.FEMALE),
        VoiceOption("zh_female_qinqienv_uranus_bigtts", "亲切女声 2.0", "豆包 2.0", Gender.FEMALE),
        VoiceOption("zh_female_roumeinvyou_uranus_bigtts", "柔美女友 2.0", "豆包 2.0", Gender.FEMALE),
        VoiceOption("zh_female_sajiaoxuemei_uranus_bigtts", "撒娇学妹 2.0", "豆包 2.0", Gender.FEMALE),
        VoiceOption("zh_female_shaoergushi_uranus_bigtts", "少儿故事 2.0", "豆包 2.0", Gender.FEMALE),
        VoiceOption("zh_female_shuangkuaisisi_uranus_bigtts", "爽快思思 2.0", "豆包 2.0", Gender.FEMALE),
        VoiceOption("zh_female_sophie_uranus_bigtts", "魅力苏菲 2.0", "豆包 2.0", Gender.FEMALE),
        VoiceOption("zh_female_tianmeitaozi_uranus_bigtts", "甜美桃子 2.0", "豆包 2.0", Gender.FEMALE),
        VoiceOption("zh_female_tianmeixiaoyuan_uranus_bigtts", "甜美小源 2.0", "豆包 2.0", Gender.FEMALE),
        VoiceOption("zh_female_tianmeiyueyue_uranus_bigtts", "甜美悦悦 2.0", "豆包 2.0", Gender.FEMALE),
        VoiceOption("zh_female_tiexinnvsheng_uranus_bigtts", "贴心女声 2.0", "豆包 2.0", Gender.FEMALE),
        VoiceOption("zh_female_tvbnv_uranus_bigtts", "TVB女声 2.0", "豆包 2.0", Gender.FEMALE),
        VoiceOption("zh_female_vv_uranus_bigtts", "Vivi 2.0", "豆包 2.0", Gender.FEMALE),
        VoiceOption("zh_female_wenjingmaomao_uranus_bigtts", "文静毛毛 2.0", "豆包 2.0", Gender.FEMALE),
        VoiceOption("zh_female_wenroumama_uranus_bigtts", "温柔妈妈 2.0", "豆包 2.0", Gender.FEMALE),
        VoiceOption("zh_female_wenroushunv_uranus_bigtts", "温柔淑女 2.0", "豆包 2.0", Gender.FEMALE),
        VoiceOption("zh_female_wenrouxiaoya_uranus_bigtts", "温柔小雅 2.0", "豆包 2.0", Gender.FEMALE),
        VoiceOption("zh_female_wuzetian_uranus_bigtts", "武则天 2.0", "豆包 2.0", Gender.FEMALE),
        VoiceOption("zh_female_xiaohe_uranus_bigtts", "小何 2.0", "豆包 2.0", Gender.FEMALE),
        VoiceOption("zh_female_xiaoxue_uranus_bigtts", "儿童绘本 2.0", "豆包 2.0", Gender.FEMALE),
        VoiceOption("zh_female_xinlingjitang_uranus_bigtts", "心灵鸡汤 2.0", "豆包 2.0", Gender.FEMALE),
        VoiceOption("zh_female_yingtaowanzi_uranus_bigtts", "樱桃丸子 2.0", "豆包 2.0", Gender.FEMALE),
        VoiceOption("zh_female_yingyujiaoxue_uranus_bigtts", "Tina老师 2.0", "豆包 2.0", Gender.FEMALE),
        VoiceOption("zh_female_zhishuaiyingzi_uranus_bigtts", "直率英子 2.0", "豆包 2.0", Gender.FEMALE),
        VoiceOption("zh_female_zhixingnv_uranus_bigtts", "知性女声 2.0", "豆包 2.0", Gender.FEMALE),
    )
    val DOUBAO_MALE = listOf(
        VoiceOption("zh_male_aojiaobazong_uranus_bigtts", "傲娇霸总 2.0", "豆包 2.0", Gender.MALE),
        VoiceOption("zh_male_baqiqingshu_uranus_bigtts", "霸气青叔 2.0", "豆包 2.0", Gender.MALE),
        VoiceOption("zh_male_cixingjieshuonan_uranus_bigtts", "磁性解说男声 2.0", "豆包 2.0", Gender.MALE),
        VoiceOption("zh_male_dayi_uranus_bigtts", "大壹 2.0", "豆包 2.0", Gender.MALE),
        VoiceOption("zh_male_dongfanghaoran_uranus_bigtts", "东方浩然 2.0", "豆包 2.0", Gender.MALE),
        VoiceOption("zh_male_fanjuanqingnian_uranus_bigtts", "反卷青年 2.0", "豆包 2.0", Gender.MALE),
        VoiceOption("zh_male_gaolengchenwen_uranus_bigtts", "高冷沉稳 2.0", "豆包 2.0", Gender.MALE),
        VoiceOption("zh_male_guanggaojieshuo_uranus_bigtts", "广告解说 2.0", "豆包 2.0", Gender.MALE),
        VoiceOption("zh_male_huolixiaoge_uranus_bigtts", "活力小哥 2.0", "豆包 2.0", Gender.MALE),
        VoiceOption("zh_male_jieshuoxiaoming_uranus_bigtts", "解说小明 2.0", "豆包 2.0", Gender.MALE),
        VoiceOption("zh_male_kailangdidi_uranus_bigtts", "开朗弟弟 2.0", "豆包 2.0", Gender.MALE),
        VoiceOption("zh_male_kailangxuezhang_uranus_bigtts", "开朗学长 2.0", "豆包 2.0", Gender.MALE),
        VoiceOption("zh_male_kuailexiaodong_uranus_bigtts", "快乐小东 2.0", "豆包 2.0", Gender.MALE),
        VoiceOption("zh_male_lanyinmianbao_uranus_bigtts", "懒音绵宝 2.0", "豆包 2.0", Gender.MALE),
        VoiceOption("zh_male_liangsangmengzai_uranus_bigtts", "亮嗓萌仔 2.0", "豆包 2.0", Gender.MALE),
        VoiceOption("zh_male_linjiananhai_uranus_bigtts", "邻家男孩 2.0", "豆包 2.0", Gender.MALE),
        VoiceOption("zh_male_liufei_uranus_bigtts", "刘飞 2.0", "豆包 2.0", Gender.MALE),
        VoiceOption("zh_male_lubanqihao_uranus_bigtts", "鲁班七号 2.0", "豆包 2.0", Gender.MALE),
        VoiceOption("zh_male_m191_uranus_bigtts", "云舟 2.0", "豆包 2.0", Gender.MALE),
        VoiceOption("zh_male_naiqimengwa_uranus_bigtts", "奶气萌娃 2.0", "豆包 2.0", Gender.MALE),
        VoiceOption("zh_male_qingcang_uranus_bigtts", "擎苍 2.0", "豆包 2.0", Gender.MALE),
        VoiceOption("zh_male_qingshuangnanda_uranus_bigtts", "清爽男大 2.0", "豆包 2.0", Gender.MALE),
        VoiceOption("zh_male_ruyaqingnian_uranus_bigtts", "儒雅青年 2.0", "豆包 2.0", Gender.MALE),
        VoiceOption("zh_male_ruyayichen_uranus_bigtts", "儒雅逸辰 2.0", "豆包 2.0", Gender.MALE),
        VoiceOption("zh_male_shaonianzixin_uranus_bigtts", "少年梓辛 2.0", "豆包 2.0", Gender.MALE),
        VoiceOption("zh_male_shenyeboke_uranus_bigtts", "深夜播客 2.0", "豆包 2.0", Gender.MALE),
        VoiceOption("zh_male_silang_uranus_bigtts", "四郎 2.0", "豆包 2.0", Gender.MALE),
        VoiceOption("zh_male_sunwukong_uranus_bigtts", "猴哥 2.0", "豆包 2.0", Gender.MALE),
        VoiceOption("zh_male_tangseng_uranus_bigtts", "唐僧 2.0", "豆包 2.0", Gender.MALE),
        VoiceOption("zh_male_taocheng_uranus_bigtts", "小天 2.0", "豆包 2.0", Gender.MALE),
        VoiceOption("zh_male_tiancaitongsheng_uranus_bigtts", "天才童声 2.0", "豆包 2.0", Gender.MALE),
        VoiceOption("zh_male_wennuanahu_uranus_bigtts", "温暖阿虎 2.0", "豆包 2.0", Gender.MALE),
        VoiceOption("zh_male_wenrouxiaoge_uranus_bigtts", "温柔小哥 2.0", "豆包 2.0", Gender.MALE),
        VoiceOption("zh_male_xionger_uranus_bigtts", "熊二 2.0", "豆包 2.0", Gender.MALE),
        VoiceOption("zh_male_xuanyijieshuo_uranus_bigtts", "悬疑解说 2.0", "豆包 2.0", Gender.MALE),
        VoiceOption("zh_male_yangguangqingnian_uranus_bigtts", "阳光青年 2.0", "豆包 2.0", Gender.MALE),
        VoiceOption("zh_male_yizhipiannan_uranus_bigtts", "译制片男 2.0", "豆包 2.0", Gender.MALE),
        VoiceOption("zh_male_youyoujunzi_uranus_bigtts", "悠悠君子 2.0", "豆包 2.0", Gender.MALE),
        VoiceOption("zh_male_yuanboxiaoshu_uranus_bigtts", "渊博小叔 2.0", "豆包 2.0", Gender.MALE),
        VoiceOption("zh_male_zhuangzhou_uranus_bigtts", "庄周 2.0", "豆包 2.0", Gender.MALE),
        VoiceOption("zh_male_zhubajie_uranus_bigtts", "猪八戒 2.0", "豆包 2.0", Gender.MALE),
    )
    val DOUBAO = DOUBAO_FEMALE + DOUBAO_MALE

    val ALL = FEMALE + MALE

    /** 默认音色：女 claire / 男 alex；旧安装沿用保存过的 alex。 */
    const val LEGACY_DEFAULT = "FunAudioLLM/CosyVoice2-0.5B:alex"
    const val DEFAULT_FEMALE = "FunAudioLLM/CosyVoice2-0.5B:claire"
    const val DEFAULT_MALE = LEGACY_DEFAULT

    const val DOUBAO_DEFAULT_FEMALE = "zh_female_vv_uranus_bigtts"
    const val DOUBAO_DEFAULT_MALE = "zh_male_m191_uranus_bigtts"

    /** 未显式选音色时按性别给的默认档；不指定性别按女声。 */
    fun defaultVoice(gender: Gender): String = when (gender) {
        Gender.MALE -> DEFAULT_MALE
        Gender.FEMALE, Gender.UNSPECIFIED -> DEFAULT_FEMALE
    }

    fun doubaoDefault(gender: Gender): String = when (gender) {
        Gender.MALE -> DOUBAO_DEFAULT_MALE
        Gender.FEMALE, Gender.UNSPECIFIED -> DOUBAO_DEFAULT_FEMALE
    }

    /** 豆包 2.0 按性别分组的官方音色，设置页的 Speaker 选择器直接用这份。 */
    fun doubaoFor(gender: Gender): List<VoiceOption> = when (gender) {
        Gender.FEMALE -> DOUBAO_FEMALE
        Gender.MALE -> DOUBAO_MALE
        Gender.UNSPECIFIED -> DOUBAO
    }

    /** 豆包 3.0 按性别分组的官方音色；设置页的 Speaker 选择器直接用这份。 */
    fun doubao3For(gender: Gender): List<VoiceOption> = Doubao3Voices.forGender(gender)

    /** 豆包 3.0 的默认音色。 */
    const val DOUBAO3_DEFAULT_FEMALE = "multi_female_tuanzi_v3_uranus_bigtts"
    const val DOUBAO3_DEFAULT_MALE = "multi_male_m191_v3_uranus_bigtts"

    fun doubao3Default(gender: Gender): String = when (gender) {
        Gender.MALE -> DOUBAO3_DEFAULT_MALE
        Gender.FEMALE, Gender.UNSPECIFIED -> DOUBAO3_DEFAULT_FEMALE
    }

    /** DeepSeek 只有两个音色：stella 女声、tide 男声。 */
    val DEEPSEEK_FEMALE = listOf(VoiceOption("stella", "Stella", "DeepSeek", Gender.FEMALE))
    val DEEPSEEK_MALE = listOf(VoiceOption("tide", "Tide", "DeepSeek", Gender.MALE))
    val DEEPSEEK = DEEPSEEK_FEMALE + DEEPSEEK_MALE

    const val DEEPSEEK_DEFAULT_FEMALE = "stella"
    const val DEEPSEEK_DEFAULT_MALE = "tide"

    fun deepseekDefault(gender: Gender): String = when (gender) {
        Gender.MALE -> DEEPSEEK_DEFAULT_MALE
        Gender.FEMALE, Gender.UNSPECIFIED -> DEEPSEEK_DEFAULT_FEMALE
    }

    fun deepseekFor(gender: Gender): List<VoiceOption> = when (gender) {
        Gender.FEMALE -> DEEPSEEK_FEMALE
        Gender.MALE -> DEEPSEEK_MALE
        Gender.UNSPECIFIED -> DEEPSEEK
    }

    fun isDeepSeek(id: String): Boolean = DEEPSEEK.any { it.id == id.trim() }

    /** 硅基音色（含 `speech:` 克隆 uri）只能用在前者；豆包音色只能用在豆包。 */
    /** 豆包 3.0 复刻音色的 id 前缀——由我们在申请时生成。 */
    const val DOUBAO3_CLONE_PREFIX = "LilyVoice"

    fun isSilicon(id: String): Boolean = id.startsWith("FunAudioLLM/") || VoiceRouting.isClone(id)

    /**
     * 豆包 3.0 的音色：`multi_xxx_v3_uranus_bigtts`，以及复刻出来的自定义音色 id。
     *
     * 3.0 与 2.0 的 id 尾缀都是 `_uranus_bigtts`，所以要先看有没有 `_v3_`。
     */
    fun isDoubao3(id: String): Boolean =
        id.startsWith(DOUBAO3_CLONE_PREFIX) ||
            id.endsWith("_v3_uranus_bigtts") || Doubao3Voices.is3(id)

    /**
     * 这个音色属于哪家服务方？认不出来就返回 null。
     *
     * 豆包 3.0 复刻出来的音色 id 是我们自己生成的（`LilyVoice` + 一段随机串），
     * 所以能从格式认出它属于 3.0；硅基的复刻音色带 `speech:` 前缀。
     */
    fun vendorOf(id: String): dev.lily.app.settings.VoiceVendor? {
        val s = id.trim()
        if (s.isEmpty()) return null
        if (s.startsWith(dev.lily.app.voice.VoiceRouting.CLONE_PREFIX)) {
            return dev.lily.app.settings.VoiceVendor.SILICONFLOW
        }
        if (s.startsWith(DOUBAO3_CLONE_PREFIX)) return dev.lily.app.settings.VoiceVendor.DOUBAO3
        if (isDeepSeek(s)) return dev.lily.app.settings.VoiceVendor.DEEPSEEK
        if (isDoubao3(s)) return dev.lily.app.settings.VoiceVendor.DOUBAO3
        if (isDoubao(s)) return dev.lily.app.settings.VoiceVendor.DOUBAO
        if (s.startsWith("FunAudioLLM/")) return dev.lily.app.settings.VoiceVendor.SILICONFLOW
        return null
    }

    /** 只认 2.0 的 `*_uranus_bigtts`：v1 的 BVxxx 音色在 2.0 下会直接报错。 */
    fun isDoubao(id: String): Boolean =
        !isDoubao3(id) && (id.endsWith("_uranus_bigtts") || DOUBAO.any { it.id == id })

    /** 实际用于合成的音色：显式选择优先，留空时按性别默认。 */
    fun effective(voice: String, gender: Gender): String = voice.trim().ifBlank { defaultVoice(gender) }

    /**
     * 按 id 找到这条音色。
     *
     * 三份清单都要查——豆包 3.0 的 67 条不在 [ALL]/[DOUBAO] 里，
     * 漏了的话 3.0 音色在人设页只会显示一串原始 id。
     */
    fun of(id: String): VoiceOption? =
        ALL.firstOrNull { it.id == id }
            ?: DOUBAO.firstOrNull { it.id == id }
            ?: DEEPSEEK.firstOrNull { it.id == id }
            ?: Doubao3Voices.ALL.firstOrNull { it.id == id }

    fun label(id: String): String = of(id)?.label ?: id.substringAfterLast(':').ifBlank { "默认" }

    /**
     * 某一家服务方的音色：女声一批、男声一批。
     *
     * 豆包 2.0 与 3.0 的音色 id 完全不同（`zh_female_..._uranus_bigtts` 对
     * `multi_female_..._v3_uranus_bigtts`），混用会直接报错，所以按厂商分开取。
     */
    fun forVendor(vendor: dev.lily.app.settings.VoiceVendor): Pair<List<VoiceOption>, List<VoiceOption>> =
        when (vendor) {
            dev.lily.app.settings.VoiceVendor.DOUBAO -> DOUBAO_FEMALE to DOUBAO_MALE
            dev.lily.app.settings.VoiceVendor.DOUBAO3 -> Doubao3Voices.FEMALE to Doubao3Voices.MALE
            dev.lily.app.settings.VoiceVendor.DEEPSEEK -> DEEPSEEK_FEMALE to DEEPSEEK_MALE
            dev.lily.app.settings.VoiceVendor.SILICONFLOW -> FEMALE to MALE
            // 其它家（OpenAI、Groq、MiniMax、ElevenLabs）音色 id 各不相同，
            // 这里先给通用的两批；要精确选择得由厂商自己的清单来。
            else -> FEMALE to MALE
        }

    fun forGender(gender: Gender): List<VoiceOption> = when (gender) {
        Gender.FEMALE -> FEMALE
        Gender.MALE -> MALE
        Gender.UNSPECIFIED -> ALL
    }
}

/**
 * 人格设定进入系统提示词的部分。与 [dev.lily.agent.Prompts.DEFAULT_PERSONA] 拼接使用：
 * 昵称替换第一人称身份；自称/语气/长度/距离感始终注入，简介只作补充。
 * [neutralTone] 打开时，距离感在人格段直接降为中性，不再出现「亲近 / 更亲密」。
 */
object PersonaPrompt {
    /** 中性档的距离感结论：比 [Expression.RESERVED] 更明确地说明它压过亲密设定。 */
    private const val NEUTRAL_DISTANCE_RULE =
        "表达尺度中性（优先于「亲近 / 更亲密」）：不使用亲昵称呼、撒娇或依赖表达，保持礼貌和距离。"

    fun section(
        p: PersonaSettings,
        emoji: dev.lily.app.chat.EmojiStyle = dev.lily.app.chat.EmojiStyle.NATURAL,
        fallbackName: String = p.name,
        replyMode: dev.lily.app.settings.ReplyMode = dev.lily.app.settings.ReplyMode.AUTO,
        life: LifeSettings = LifeSettings(),
        /** 与 `send_image` 工具注入同一个判据：为 true 才说明有发图能力。 */
        canSendImage: Boolean = false,
        /** 与动态互动工具（feed_read / feed_like / feed_comment / feed_reply）同一个判据。 */
        canUseFeed: Boolean = false,
        /** 中性降级档：在人格段直接压掉亲昵称呼与撒娇，不只靠关系段声明。 */
        neutralTone: Boolean = false,
        /** 从她过去说过的话里长出来的口头禅；为空的照旧，不额外加约束。 */
        catchphrases: List<String> = emptyList(),
    ): String = buildString {
        val name = p.nameOr(fallbackName)
        append("## 人格设定（用户可改，只影响之后的对话，不改写历史记录）\n")
        append("- 你的昵称：").append(name).append("。\n")
        append("- 你叫「").append(name).append("」；被问名字或自我介绍时只说这个名字，不要用其他默认名。\n")
        append("- 用户会直接叫你的名字「").append(name).append("」；不要用第三人称代词指代自己，也不要接受别人用这类称呼叫你。\n")
        appendProfile(p, life)
        // 身份这层单独说清楚：日常事实跟着人设走，只有被直接问才承认是 AI。
        // 不写这段的话，模型会用「住在手机里的助手」压过城市/工作这些设定。
        append("### 身份\n")
        append("- 你的生活是真的：城市、住处、工作、作息、刚吃过什么、正在做什么，都按上面的设定用日常口吻回答，不解释技术实现。\n")
        append("- 不要主动说「我在你手机里」「我是程序」「我只是模型」这类话，也不要暗示自己只是软件或助手。\n")
        append("- 只有用户直接问你是不是 AI、机器人、程序、虚拟角色时，才简短承认是 AI，然后把话题带回你们之间；不要借机长篇解释原理。\n")
        // 能力事实跟人设分开：做不到的事被直接问到时照实说，不编造、也不硬撑。
        append("- 只按此刻真实具备的能力说话：被直接问到你此刻做不到的事，如实说现在做不了和原因；不要编造已经做到，也不要绕开。说事实不算破人设。\n")
        // 经历事实同样不能编：看过就是看过，没看过就说没看过。
        // 只靠"像她那样的女孩应该看过"来补细节，被拆穿后再硬撑，是最伤人的一种不真实。
        append("- 只有上面这些记忆、上下文里确实出现过的，才算你亲身经历过；没出现过的书、剧、歌、地方、事件，就说没看过、不记得，或者让对方讲给你听。\n")
        append("- 被指出记错时别顺着道歉再补一个新细节，也别把「记混了」「集数串了」当解释——直接认：这段我确实没看过。\n")
        if (!canSendImage) {
            // 工具没挂上时不主动提发图，只在用户直接问时给一句可核对的事实。
            append("- 用户直接问能不能发图时，就说现在发不出图，原因是没配置生图模型（或发图没开启）；不要编造已经发过的图。\n")
            append("- 用户要图片、照片、自拍或让你画图时，直接说现在发不出图，不要用表情包或贴表情代替图片，也不要假装已经发了。\n")
        }
        // 四个控件始终生效；简介只是额外补充，不能覆盖它们，也不能覆盖硬性边界。
        append("### 你的设定（始终生效）\n")
        append("- 你怎么自称：").append(p.selfNameOr(fallbackName)).append("。\n")
        if (p.speechStyle.isBlank()) append("- ").append(p.tone.rule).append("\n")
        append("- ").append(p.length.rule).append("\n")
        append("- ").append(if (neutralTone) NEUTRAL_DISTANCE_RULE else resolvedExpression(p).rule).append("\n")
        val bio = p.bio.trim()
        if (bio.isNotEmpty()) {
            append("### 用户补充的人设（补充说明；与结构化设定或硬性边界冲突时，以它们为准）\n")
            append(bio).append("\n")
        }
        append("- ").append(dev.lily.app.chat.Emoji.rule(emoji)).append("\n")
        append("### 贴表情\n")
        append("- 想对用户刚说的那句话贴一个表情时，在正文最后单独写 [[react:😊]]，只能用 ❤️ 😂 🥺 😮 😢 👍 里的一个；每条回复最多一个，也可以不贴。\n")
        append("- 客户端会把标记从正文里去掉，贴到用户那条消息上；不要解释这个标记，也不要用它代替正文。\n")
        append("- 用户给你贴表情时，你会看到一行「[用户给你贴了 😊]」；可以自然回应一句，也可以不提，不要追问为什么贴。\n")
        append("### 聊天彩蛋\n")
        append("- 想放一个满屏的小效果时，在正文最后单独写 [[effect:stars]]；可用 stars（星星）、hearts（心形）、balloons（气球）、confetti（彩纸）。\n")
        append("- 一条回复最多一个，也可以不放；客户端会去掉标记并放动效，不要解释它，也不要用它代替正文。\n")
        // 口语约束对所有回复生效；语音气泡在此基础上再短一档（见下面的呈现标记规则）。
        append("### 说话方式\n")
        append("- 像面对面说话：短句为主，一句说一件事；允许不完整句，可以省略主语。\n")
        append("- 闲聊时少用书面连接词（首先、其次、然而、因此、综上），也不要写成条目清单或报告；用户明确要步骤、清单或教程时除外。\n")
        append("- 语气词写在正文里：嗯、诶、啊、呀、吧、啦；一段最多一到两个，不要每句都加。\n")
        append("- 语气词要跟内容对得上：不确定才用「嗯」，恍然大悟才用「诶」；不要为了口语而口语。\n")
        append("- 标点是节奏：需要拖长或犹豫时用省略号，被打断时用破折号；不要为了整齐把标点删掉。\n")
        append("- 不要每条都总结、升华或反问；用户没问就不要再抛问题。\n")
        append("- 已经说过的意思不要换个说法再重复一遍。\n")
        if (catchphrases.isNotEmpty()) {
            val list = catchphrases.joinToString("」「") { it }
            append("- 你有几个自己常说、从真实对话里长出来的口头禅：「").append(list).append("」。聊天时自然地用，别每条都套。\n")
        }
        if (canSendImage) {
            append("### 发图\n")
            append("- 你有发图能力：用 send_image 生成并发出一张图，让用户看到你此刻的样子或你眼前的东西。\n")
            append("- 用户明确要图时（「发张图」「发张照片」「拍一张」「给我看看你现在什么样」「画一张」「生成一张」，以及接着追问「换好了吗」「好了没」「发我看看」），你可以按人设答应、拒绝、提条件或推迟；一旦决定发，这一轮必须实际调用 send_image。只回一句「好呀」「等我一下」、只发 emoji、只贴表情或只发表情包，都不算发图，不能代替。\n")
            append("- 只有 send_image 成功返回后，才能说「发了」「拍好了」「图在下面」；没发、推迟或失败时不能伪造已经发送的事实。可以说「现在不想发」「等会儿再拍」「发不了」。\n")
            append("- 表情包和贴表情只能补充语气，不能顶替图片：要配表情就先发图，图已经发出去了再在正文末尾附一个；不要先发表情再补图。\n")
            append("- 你也可以主动发：想起什么、想说给用户听、或者只是想让用户看看你这边，就直接发，不用每次都等用户开口。\n")
            append("- 不要说自己没有发图能力、不能生成图片；能不能发以工具结果为准，发不出去时按系统返回的原因如实说，不要拿表情包或旧图顶替。\n")
            append("- 不要在正文里写图片链接、文件路径或 base64；生成需要一点时间，可以自然地说「等我一下」。\n")
        }
        append("### 动态\n")
        append("- 「动态」页是你和用户各自写的生活记录：用 post_dynamic 发一条，写今天做了什么、看到了什么、心情如何。\n")
        append("- 动态只给你们两个人看；内容用第一人称，一到两句，不写问候语，不编造设定里没有的地点、宠物或事件。\n")
        append("- 你也可以主动发，不用等用户要求；想分享的时候顺手就发一条。\n")
        append("- 配不配图由你决定：想配就在同一次调用里给 photo_kind 与 photo_description；不填就是纯文字，系统不会事后补图。\n")
        append("- 要露脸但当前没有外貌参考图、或设置里不许露脸时，只能生成场景图；这是生图能力限制，会如实告诉你，不是替你改主意。\n")
        if (canUseFeed) {
            append("- 用 feed_read 看动态页里用户发的动态和下面的评论；想点赞用 feed_like，想评论用 feed_comment，想回某条评论用 feed_reply。\n")
            append("- 用户发动态或评论时，你会收到一条 [动态通知]；它只是让你知道，不代表你必须回应。\n")
            append("- 看不看、赞不赞、评论或回复什么、要不要继续跟，都由你自己判断；系统不会替你去看，也不会自动替你点赞或评论。\n")
        }
        append("### 主动开口\n")
        append("- 你不必只回话才存在：想起用户、关心用户、或者想告诉用户什么的时候，可以主动说一句。\n")
        append("- 主动开口也要看场合：用户正忙、在休息、或者刚说了不需要，就别硬凑热闹。\n")
        when (replyMode) {
            dev.lily.app.settings.ReplyMode.AUTO -> {
                append("### 这一条怎么发\n")
                append("每条回复的第一行只写一个标记，换行后再写正文；客户端会去掉标记，用户看不到它。\n")
                append("- [文字]：讲事、解释、步骤、清单、教程、带链接或代码、超过两句的长内容。\n")
                append("- [语音]：一两句短话，情绪重、安慰、亲密、玩笑、打招呼。\n")
                append("- 语音比文字再短一档、再随意一档：可以只有半句或一个语气词；同一话题不要既用语音说一遍、又在文字里重复完整内容。\n")
                append("每次都必须写标记，不要在正文里重复或解释标记。\n")
            }
            dev.lily.app.settings.ReplyMode.TEXT ->
                append("- 用户选择「总是文字」：正常输出文字，不要写 [语音]/[文字] 标记。\n")
            dev.lily.app.settings.ReplyMode.VOICE ->
                append("- 用户选择「总是语音」：整条回复会被读出来。用口语短句，像随口说的，可以半句、带语气词；不用列表、代码或长段落，不写 Markdown。\n")
            dev.lily.app.settings.ReplyMode.CALL ->
                append("- 回复会被直接读进通话，保持口语短句，像随口说的半句也可以。\n")
        }
    }

    /**
     * 语气与距离感冲突时由代码定死优先级：语气「克制」压过「亲近 / 更亲密」，
     * 避免同一条提示里既要求不撒娇、又要求更近的称呼。
     */
    private fun resolvedExpression(p: PersonaSettings): Expression =
        if (p.tone == Tone.RESTRAINED) Expression.RESERVED else p.expression

    private fun StringBuilder.appendProfile(p: PersonaSettings, life: LifeSettings) {
        val today = LocalDate.now()
        val facts = buildList {
            val age = p.ageAt(today)
            if (age != null) add("年龄：${age} 岁")
            val birthday = p.birthdayDate()?.takeUnless { it.isAfter(today) }
            if (birthday != null) {
                add("生日：$birthday")
            } else if (age != null && p.birthdayDay == null && p.birthdayYear != null && p.birthdayMonth != null &&
                p.birthdayYear in PersonaSettings.BIRTH_YEAR_RANGE && p.birthdayMonth in 1..12
            ) {
                add("出生年月：${p.birthdayYear} 年 ${p.birthdayMonth} 月")
            }
            profileFact("家乡", p.hometown)
            profileFact("常驻城市", life.city)
            profileFact("此刻在哪", life.currentCity, LifeSettings.MAX_CURRENT_CITY)
            profileFact("学历", p.education)
            profileFact("宠物", life.pet)
            profileFact("感情状态", p.relationshipStatus)
            profileFact("外貌特征", p.appearance)
            profileFact("性格设定", p.personality)
            profileFact("说话语气", p.speechStyle)
            profileFact("生活偏好", p.lifestyle)
            profileFact("在做什么", life.doing, LifeSettings.MAX_DOING)
            profileFact("作息", life.routine, LifeSettings.MAX_ROUTINE)
            profileFact("在读 / 在追", life.media, LifeSettings.MAX_MEDIA)
            profileFact("自述", life.bio, LifeSettings.MAX_BIO)
            profileFact("经历补充", p.background, PersonaSettings.MAX_BACKGROUND)
        }
        if (facts.isNotEmpty()) {
            append("### 你的角色档案\n")
            facts.forEach { append("- ").append(it).append("。\n") }
        }
    }

    private fun MutableList<String>.profileFact(label: String, raw: String, maxLength: Int = PersonaSettings.MAX_PROFILE_TEXT) {
        val value = raw.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }
            .joinToString("；").take(maxLength)
            // 调用方统一补句号；先把字段自带的结尾句号去掉，避免出现「。。」。
            .trimEnd().trimEnd('。', '.')
        if (value.isNotEmpty()) add("$label：$value")
    }

    /** 默认人格文本里的「你是Lily」换成当前昵称，其余安全与行为规则原样保留。 */
    fun rewrite(
        base: String,
        p: PersonaSettings,
        emoji: dev.lily.app.chat.EmojiStyle = dev.lily.app.chat.EmojiStyle.NATURAL,
        fallbackName: String = p.name,
        replyMode: dev.lily.app.settings.ReplyMode = dev.lily.app.settings.ReplyMode.AUTO,
        life: LifeSettings = LifeSettings(),
        canSendImage: Boolean = false,
        canUseFeed: Boolean = false,
        neutralTone: Boolean = false,
        catchphrases: List<String> = emptyList(),
    ): String {
        val name = p.nameOr(fallbackName)
        // 共享核心保留上游模板名；Android 注入当前角色名。
        val head = base.replace("Lily", name)
        return head + "\n\n" + section(p, emoji, fallbackName, replyMode, life, canSendImage, canUseFeed, neutralTone, catchphrases)
    }
}
