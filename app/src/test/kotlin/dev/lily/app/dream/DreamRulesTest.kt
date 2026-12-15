package dev.lily.app.dream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** 做梦不许碰他本人的档案：差一个斜杠就是两本账。 */
class DreamRulesTest {

    @Test
    fun `only her own side can be written from a dream`() {
        // 她自己的活动、她那边的事
        assertTrue(DreamRules.isAboutHer("role/activities"))
        assertTrue(DreamRules.isAboutHer("role/activity"))
        assertTrue(DreamRules.isAboutHer("events/角色今日活动"))
        assertTrue(DreamRules.isAboutHer(" ROLE/Activities "))
    }

    @Test
    fun `his side is off limits whatever it is called`() {
        // 他的档案、换个名字的档案、她自己以外的一切
        assertFalse(DreamRules.isAboutHer("people/me"))
        assertFalse(DreamRules.isAboutHer("people/me/工作"))
        assertFalse(DreamRules.isAboutHer("people/me/体检"))
        assertFalse(DreamRules.isAboutHer("user/info"))
        assertFalse(DreamRules.isAboutHer("me/profile"))
        assertFalse(DreamRules.isAboutHer("facts/work"))
        assertFalse(DreamRules.isAboutHer("rules/work_place"))
        assertFalse(DreamRules.isAboutHer(""))
        // 前缀撞上但不是她的目录
        assertFalse(DreamRules.isAboutHer("roles/x"))
        assertFalse(DreamRules.isAboutHer("event/x"))
    }

    @Test
    fun `a rule that restates a known fact is caught`() {
        // 这条 permalink 一点问题都没有，内容却跟他档案里那句是同一件事。
        val facts = listOf("在贵阳做GEO运营", "每天早上七点起床", "下周一上午去体检")
        assertTrue(DreamRules.restatesFact("用户工作地点为贵阳，做GEO运营", facts))
        assertTrue(DreamRules.restatesFact("他通常早上七点起床", facts))
        // 长句套短句：Jaccard 只有 0.28，重叠系数能判出来
        assertTrue(DreamRules.restatesFact("下周一前可询问用户体检准备情况", facts))
    }

    @Test
    fun `a page that copies his facts under a new name is caught`() {
        // 真机上模型写过 user/info，把四条原样搬过去，绕开了「只认 people/me」那道。
        val facts = listOf("在贵阳做GEO运营", "每天早上七点起床", "下周一上午去体检", "下次要讲一件童年的事")
        listOf("在贵阳做GEO运营", "下周一上午有体检", "通常每天早上七点起床", "下次要讲一件童年的事")
            .forEach { assertTrue("没拦住：$it", DreamRules.restatesFact(it, facts)) }
    }

    @Test
    fun `a rule about how to treat him is not a fact`() {
        val facts = listOf("在贵阳做GEO运营", "每天早上七点起床")
        assertFalse(DreamRules.restatesFact("别主动问他前公司的事", facts))
        assertFalse(DreamRules.restatesFact("叫他阿安", facts))
        assertFalse(DreamRules.restatesFact("夜里别催他睡", facts))
    }

    @Test
    fun `made-up evidence is dropped`() {
        val today = LocalDate.parse("2026-12-12")
        val exists: (String) -> Boolean = { it.startsWith("people/") }
        // 真机上跑出来的原样：格式像样，日期不存在，也不是任何一页记忆
        assertTrue(
            DreamRules.realEvidence(listOf("2024-XX-XX（对话日期）"), today, exists).isEmpty(),
        )
        // 太旧、太新都算编的
        assertTrue(DreamRules.realEvidence(listOf("2024-05-01"), today, exists).isEmpty())
        assertTrue(DreamRules.realEvidence(listOf("2027-01-01"), today, exists).isEmpty())
    }

    @Test
    fun `real evidence is kept`() {
        val today = LocalDate.parse("2026-12-12")
        val exists: (String) -> Boolean = { it == "people/me" }
        assertEquals(listOf("2026-12-12"), DreamRules.realEvidence(listOf("2026-12-12"), today, exists))
        assertEquals(listOf("people/me"), DreamRules.realEvidence(listOf("people/me"), today, exists))
        // 带括号说明的也认，取前十个字符解析
        assertEquals(
            listOf("2026-12-11（对话日期）"),
            DreamRules.realEvidence(listOf("2026-12-11（对话日期）"), today, exists),
        )
        // 混着来的时候只留对的，重复的只留一条
        assertEquals(
            listOf("people/me", "2026-12-12"),
            DreamRules.realEvidence(
                listOf("people/me", "2024-XX-XX（对话日期）", "2026-12-12", "people/me"),
                today,
                exists,
            ),
        )
    }

    @Test
    fun `a rule that is really a to-do is caught`() {
        // 真机上连着跑出来的三条，都是「这周该说的一句话」，不是「怎么对他」。
        assertTrue(DreamRules.looksLikeTodo("记得提醒用户讲约定的童年的事"))
        assertTrue(DreamRules.looksLikeTodo("下周一前可询问用户体检准备情况"))
        assertTrue(DreamRules.looksLikeTodo("称呼用户时可提及相关约定内容"))
    }

    @Test
    fun `a boundary is a rule even though it is phrased the same way`() {
        // 同一套动词，加了否定就是边界——正是规则该有的样子，不能拦。
        assertFalse(DreamRules.looksLikeTodo("别主动问他前公司的事"))
        assertFalse(DreamRules.looksLikeTodo("不要询问他家里的事"))
        assertFalse(DreamRules.looksLikeTodo("叫他阿安"))
        assertFalse(DreamRules.looksLikeTodo("他难过的时候先陪着，别急着讲道理"))
    }

    @Test
    fun `short statements are never judged as duplicates`() {
        // 四个字以下比字集合会全撞上，宁可放过。
        assertFalse(DreamRules.restatesFact("七点", listOf("七点起床")))
        assertFalse(DreamRules.restatesFact("", listOf("在贵阳做GEO运营")))
    }

    @Test
    fun `no facts means nothing to collide with`() {
        assertFalse(DreamRules.restatesFact("用户工作地点为贵阳", emptyList()))
    }
}