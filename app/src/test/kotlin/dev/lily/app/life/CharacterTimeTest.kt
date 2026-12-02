package dev.lily.app.life

import dev.lily.app.persona.AgentProfile
import dev.lily.app.persona.PersonaSettings
import dev.lily.app.settings.AppSettings
import dev.lily.app.settings.RoleSettings
import java.time.Instant
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 角色的时间跟着角色所在地走：常驻城市 → 临时所在地 → 设备时区兜底。
 *
 * 用固定时刻测，不依赖跑测试的那台机器在哪个时区。
 */
class CharacterTimeTest {

    private val device = ZoneId.of("UTC")

    @Test
    fun `maps chinese and overseas cities`() {
        assertEquals(ZoneId.of("Asia/Shanghai"), CharacterTime.zoneOf("上海"))
        assertEquals(ZoneId.of("Asia/Shanghai"), CharacterTime.zoneOf("上海市"))
        assertEquals(ZoneId.of("Asia/Shanghai"), CharacterTime.zoneOf(" Shanghai "))
        assertEquals(ZoneId.of("Asia/Tokyo"), CharacterTime.zoneOf("东京"))
        assertEquals(ZoneId.of("America/New_York"), CharacterTime.zoneOf("纽约"))
        // 境外也接受直接填 IANA。
        assertEquals(ZoneId.of("Europe/Berlin"), CharacterTime.zoneOf("Europe/Berlin"))
        // 认不出就是认不出，不瞎猜。
        assertNull(CharacterTime.zoneOf("火星"))
        assertNull(CharacterTime.zoneOf(""))
    }

    @Test
    fun `temporary city wins and unknown falls back`() {
        val home = LifeSettings(city = "上海")
        assertEquals(ZoneId.of("Asia/Shanghai"), CharacterTime.zone(home, device))
        // 出差：这段时间按目的地走。
        assertEquals(ZoneId.of("America/New_York"), CharacterTime.zone(home.copy(currentCity = "纽约"), device))
        // 临时城市认不出 → 回常驻城市。
        assertEquals(ZoneId.of("Asia/Shanghai"), CharacterTime.zone(home.copy(currentCity = "火星"), device))
        // 两边都认不出 → 设备时区。
        assertEquals(device, CharacterTime.zone(LifeSettings(city = "火星"), device))
    }

    @Test
    fun `away line only when offsets differ`() {
        val instant = Instant.parse("2026-12-01T06:00:00Z")
        val shown = CharacterTime.clockLine(LifeSettings(city = "上海"), instant.toEpochMilli(), device)
        assertNotNull(shown)
        assertEquals("当地 14:00", shown)

        // 同偏移不显示；不同名字（台北）但同一时刻一样，也不显示。
        assertNull(CharacterTime.clockLine(LifeSettings(city = "上海"), instant.toEpochMilli(), ZoneId.of("Asia/Shanghai")))
        assertNull(CharacterTime.clockLine(LifeSettings(city = "台北"), instant.toEpochMilli(), ZoneId.of("Asia/Shanghai")))
    }

    @Test
    fun `dst follows iana`() {
        val ny = CharacterTime.zoneOf("纽约")!!
        val summer = ny.rules.getOffset(Instant.parse("2026-07-01T00:00:00Z")).totalSeconds / 3600L
        val winter = ny.rules.getOffset(Instant.parse("2026-12-01T00:00:00Z")).totalSeconds / 3600L
        assertEquals(-4L, summer)
        assertEquals(-5L, winter)
    }

    @Test
    fun `life state uses her clock not device`() {
        val instant = Instant.parse("2026-12-01T06:00:00Z") // 上海 14:00，UTC 06:00
        val life = LifeSettings(city = "上海", wakeAt = "07:00", sleepAt = "23:30", workHours = "09:00-18:00")

        val hers = LifeClock.at(instant.toEpochMilli(), life, CharacterTime.zone(life, device))
        assertEquals(LifeMoment.WORKING, hers!!.moment)

        // 同一份作息如果错用设备时区，会误判成还在睡。
        val onDevice = LifeClock.at(instant.toEpochMilli(), life, device)
        assertEquals(LifeMoment.ASLEEP, onDevice!!.moment)
        assertTrue(hers.line.contains("上班"))
    }

    /**
     * 两个角色设了不同城市：各自的「当地」和作息判断必须不同。
     *
     * 这条盯的是结构：时间只能从角色自己的 life 里取，
     * 任何一处又回头读全局设置，这里就会两个角色一样。
     */
    @Test
    fun `two roles in different cities keep their own time and routine`() {
        val instant = Instant.parse("2026-12-01T06:00:00Z")
        val base = AppSettings()

        fun role(city: String) = RoleSettings(
            base,
            AgentProfile(
                id = city,
                persona = PersonaSettings(nickname = city),
                life = LifeSettings(city = city, wakeAt = "07:00", sleepAt = "23:30", workHours = "09:00-18:00"),
            ),
        )

        val shanghai = role("上海")
        val newYork = role("纽约")

        // UTC 06:00：上海 14:00，纽约 01:00。
        assertEquals("当地 14:00", CharacterTime.clockLine(shanghai.life, instant.toEpochMilli(), device))
        assertEquals("当地 01:00", CharacterTime.clockLine(newYork.life, instant.toEpochMilli(), device))

        val shanghaiMoment = LifeClock.at(
            instant.toEpochMilli(),
            shanghai.life,
            CharacterTime.zone(shanghai.life, device),
        )!!.moment
        val newYorkMoment = LifeClock.at(
            instant.toEpochMilli(),
            newYork.life,
            CharacterTime.zone(newYork.life, device),
        )!!.moment

        assertEquals(LifeMoment.WORKING, shanghaiMoment)
        assertEquals(LifeMoment.ASLEEP, newYorkMoment)
        assertNotEquals(shanghaiMoment, newYorkMoment)
    }
}
