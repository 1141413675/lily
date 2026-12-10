package dev.lily.app.world.render

/**
 * 昼夜：跟随手机时钟，四个时段。
 *
 * 做法和 towniso 第十三轮一致：整屏用正片叠底压一层环境色，
 * 再给路灯和窗户加菱形光池。不用渐变、不用模糊——像素画里渐变会脏。
 */
enum class DayPhase { MORNING, DAY, DUSK, NIGHT }

object Daylight {

    /** 5:00 起晨光，8:00 转白天，17:00 起落日起，20:00 入夜 */
    fun phaseAt(hour: Float): DayPhase {
        val h = ((hour % 24f) + 24f) % 24f
        return when {
            h < 5f -> DayPhase.NIGHT
            h < 8f -> DayPhase.MORNING
            h < 17f -> DayPhase.DAY
            h < 20f -> DayPhase.DUSK
            else -> DayPhase.NIGHT
        }
    }

    /** 环境压暗色；白天不压，直接返回 null */
    fun ambient(phase: DayPhase): Int? = when (phase) {
        DayPhase.DAY -> null
        DayPhase.MORNING -> 0xFFFFE3CE.toInt()
        DayPhase.DUSK -> 0xFFF0B48C.toInt()
        DayPhase.NIGHT -> 0xFF6C7AA8.toInt()
    }

    /** 灯光强度 0~1：白天全灭，深夜最亮 */
    fun lightStrength(phase: DayPhase): Float = when (phase) {
        DayPhase.DAY -> 0f
        DayPhase.MORNING -> 0.35f
        DayPhase.DUSK -> 0.7f
        DayPhase.NIGHT -> 1f
    }

    /** 光照影响哪些东西：只有路灯和窗，别给整屏加光 */
    fun lightsOn(phase: DayPhase): Boolean = lightStrength(phase) > 0.2f
}