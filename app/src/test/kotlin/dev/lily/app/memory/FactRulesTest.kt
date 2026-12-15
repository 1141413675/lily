package dev.lily.app.memory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「关于他」的四条规矩：只收六类、超量丢掉、同一条不重记、注入有上限。
 */
class FactRulesTest {

    private fun fact(category: String, content: String, since: String = "2026-12-12") =
        PersonFact(category, content, since)

    @Test
    fun `only the six categories survive parsing`() {
        // 模型偶尔会自己发明类别（"性格""情绪"），这些不该进档案。
        val raw = """
            {"facts":[
              {"category":"工作","content":"在贵阳做 GEO 运营"},
              {"category":"性格","content":"内向"},
              {"category":"地点","content":""},
              {"category":"忌讳","content":"别问他前公司"}
            ]}
        """.trimIndent()
        val facts = FactRules.parse(raw, "2026-12-12")
        assertEquals(2, facts.size)
        assertEquals(listOf("工作", "忌讳"), facts.map { it.category })
    }

    @Test
    fun `a turn never adds more than three facts`() {
        val raw = """{"facts":[
          {"category":"工作","content":"a1"},
          {"category":"工作","content":"a2"},
          {"category":"地点","content":"a3"},
          {"category":"喜好","content":"a4"},
          {"category":"作息","content":"a5"}
        ]}"""
        assertEquals(3, FactRules.parse(raw, "2026-12-12").size)
    }

    @Test
    fun `broken json means nothing is remembered`() {
        // 宁可这一轮什么都不记，也不能猜出一半来写进档案。
        assertTrue(FactRules.parse("好的，我记住了", "2026-12-12").isEmpty())
        assertTrue(FactRules.parse("""{"facts":"工作"}""", "2026-12-12").isEmpty())
        assertTrue(FactRules.parse("", "2026-12-12").isEmpty())
    }

    @Test
    fun `the same fact in another wording is not stored twice`() {
        // 同一份工作他一周会提好几次，每次说法都略有不同。
        assertTrue(FactRules.same(fact("工作", "在贵阳做 GEO 运营"), fact("工作", "在贵阳做GEO运营。")))
        assertTrue(FactRules.same(fact("工作", "在贵阳做 GEO 运营"), fact("工作", "在贵阳做 GEO 运营相关工作")))
        // 不同类别各算各的：地点和工作不互相吞。
        assertFalse(FactRules.same(fact("工作", "在贵阳"), fact("地点", "在贵阳")))
        // 短句不做包含判断，避免"在贵阳"吞掉"在贵阳做运营"。
        assertFalse(FactRules.same(fact("地点", "贵阳"), fact("地点", "在贵阳上班")))
    }

    @Test
    fun `the prompt section stays short and never cuts a fact in half`() {
        val many = (1..40).map { fact("喜好", "喜欢第${it}件事", "2026-12-12") }
        val section = FactRules.section(many)
        assertTrue("要带标题", section.startsWith(FactRules.HEADER))
        assertTrue("不能超上限", section.length <= FactRules.MAX_CHARS)
        // 每条事实都完整：不会出现只有"喜欢第3件"这种半句（开头那行是说明，不算事实）
        section.lineSequence()
            .filter { it.startsWith("- ") && !it.contains("亲耳听过") }
            .forEach { line -> assertTrue("截断痕迹：$line", line.contains("件事")) }
    }

    @Test
    fun `an empty archive adds nothing to the prompt`() {
        assertEquals("", FactRules.section(emptyList()))
    }

    @Test
    fun `stored note is readable back`() {
        // 存进去的正文要能被 Basic Memory 的列表格式读回来，日期也带得上。
        val body = FactRules.render(listOf(fact("工作", "在贵阳做 GEO 运营")))
        assertTrue(body.contains("- 在贵阳做 GEO 运营（2026-12-12 他说的）"))
        assertTrue(body.contains("## 工作"))
        // 没有内容的类别不写空标题
        assertFalse(body.contains("## 忌讳"))
    }

    // ---- 承诺：说得出哪天，才到那天问 ----

    @Test
    fun `a promise with a real date keeps it`() {
        val parsed = FactRules.parse(
            """{"facts":[{"category":"承诺","content":"下周一上午去体检","due":"2026-12-14"}]}""",
            "2026-12-12",
        )
        assertEquals(1, parsed.size)
        assertEquals("2026-12-14", parsed.single().due)
    }

    @Test
    fun `a promise in the past or too far out keeps no date`() {
        val past = FactRules.parse(
            """{"facts":[{"category":"承诺","content":"昨天说好要去交材料","due":"2026-12-11"}]}""",
            "2026-12-12",
        ).single()
        assertEquals("过去的日期不算", "", past.due)
        // 事情还是记着的，只是不会到点来问
        assertEquals("昨天说好要去交材料", past.content)

        val far = FactRules.parse(
            """{"facts":[{"category":"承诺","content":"明年再说那件事","due":"2027-03-01"}]}""",
            "2026-12-12",
        ).single()
        assertEquals("太远的日子算不准", "", far.due)
    }

    @Test
    fun `only promises carry a date`() {
        val parsed = FactRules.parse(
            """{"facts":[{"category":"工作","content":"在贵阳做 GEO 运营","due":"2026-12-14"}]}""",
            "2026-12-12",
        ).single()
        assertEquals("别的类别不该有到期日", "", parsed.due)
    }

    @Test
    fun `a garbled date is dropped, not guessed`() {
        val parsed = FactRules.parse(
            """{"facts":[{"category":"承诺","content":"有空去把牙看了","due":"下礼拜"}]}""",
            "2026-12-12",
        ).single()
        assertEquals("", parsed.due)
    }

    @Test
    fun `the due date survives a save and a load`() {
        val promise = PersonFact("承诺", "下周一上午去体检", "2026-12-12", "2026-12-14")
        val stamp = FactRules.stamp(promise)
        assertEquals("2026-12-12 他说的，2026-12-14 到", stamp)
        assertEquals("2026-12-14", FactRules.dueIn(stamp))
        // 普通事实存回来也不该凭空多出一个日期
        assertEquals("", FactRules.dueIn(FactRules.stamp(fact("工作", "在贵阳做 GEO 运营"))))
    }

    @Test
    fun `the prompt shows when a promise is due`() {
        val section = FactRules.section(
            listOf(PersonFact("承诺", "下周一上午去体检", "2026-12-12", "2026-12-14")),
        )
        assertTrue("她得知道约的是哪天：$section", section.contains("下周一上午去体检（2026-12-14）"))
    }
}