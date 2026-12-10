package dev.lily.app.world.render

/**
 * 遮挡见切。
 *
 * 规则（用户已经拍板过的版本）：
 *  - 只处理「挡住人物的东西」：纵深比人物靠前，且屏幕框和人物框有交叠；
 *  - 挡住的东西整块**自然淡化**（降低不透明度），不画轮廓线、不做网点；
 *  - 人物本身也压暗一档，告诉玩家「他在墙后面」，但不改变他的轮廓。
 *
 * 纯计算，不碰 Canvas，方便单测。
 */
object Occlusion {

    /** 挡住人物时的填充不透明度：90/255 ≈ 35%，刚好能透过墙看见人又不糊 */
    const val FADED_ALPHA = 90

    /** 人物被挡住时的压暗覆盖不透明度 */
    const val DIMMED_ACTOR_ALPHA = 60

    data class Decision(val fade: Boolean, val dimActor: Boolean)

    /** 一件道具要不要淡化、站在它后面的人要不要压暗 */
    fun decide(propDepth: Float, propRect: ScreenRect, propOccludes: Boolean, actors: List<ActorDraw>): Decision {
        if (!propOccludes) return Decision(false, false)
        var fade = false
        var dim = false
        actors.forEach { actor ->
            if (propDepth > depthOf(actor.i, actor.j)) {
                val r = PropsDraw.charRect(actor)
                if (propRect.overlaps(r)) {
                    fade = true
                    dim = true
                }
            }
        }
        return Decision(fade, dim)
    }

    /** 某个具体的人是否正被前面的东西挡着（用于决定他自己要不要压暗） */
    fun actorHidden(actor: ActorDraw, props: List<BakedProp>): Boolean {
        val r = PropsDraw.charRect(actor)
        val ad = depthOf(actor.i, actor.j)
        return props.any { it.occluder && it.depth > ad && it.rect.overlaps(r) }
    }
}