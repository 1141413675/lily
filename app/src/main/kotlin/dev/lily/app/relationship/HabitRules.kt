package dev.lily.app.relationship

/**
 * 「你们的小习惯」怎么从他的话里挑一条出来建议。
 *
 * 这一节一直没人填，而 `ProactiveEngine` 里那一整套"断几天没做就催一句"
 * 早就写好了，挂在一个永远空的列表上——等于死代码。让它自己长一条，机制才活。
 *
 * 但**只建议，不代填**：习惯是他对自己的承诺，回音替他写就成了"回音给你安排任务"。
 * 点一下才加进去，这个动作必须是他的。
 */
internal object HabitRules {

    /** 只从「作息」类里挑：几点起、几点睡、什么时候上班，这些才像能一起坚持的事。 */
    const val ROUTINE = "作息"

    /** 习惯名要短到能当一行标题念；事实里那种一整句的作息不适合直接搬过来。 */
    const val MAX_CHARS = 16

    /**
     * 挑一条可以建议的习惯；没有就返回 null。
     *
     * 取最近记下的那条——他刚说的作息最可能是他现在真在过的日子。
     * 已经有的习惯（字面重合即算同一条）不再建议，免得加完还挂在页面上。
     */
    fun suggest(routines: List<String>, habits: List<Habit>): String? = routines
        .asReversed()
        .firstOrNull { text ->
            val value = text.trim()
            value.isNotEmpty() &&
                value.length <= MAX_CHARS &&
                habits.none { BondRules.same(it.name, value) }
        }
        ?.trim()
}