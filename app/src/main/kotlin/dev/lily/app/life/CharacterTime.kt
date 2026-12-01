package dev.lily.app.life

import java.time.Instant
import java.time.ZoneId

/**
 * 她的时间按她所在的地方算，不跟设备时区。
 *
 * 优先级：临时所在地（此刻在哪）→ 常驻城市 → 设备时区（认不出就老实退回，不猜）。
 * 境外城市可以用常见中文/英文名，也可以直接填 IANA 时区（如 `Europe/Berlin`），
 * 夏令时交给 IANA 自己处理。
 */
object CharacterTime {

    /** 主页/关系页那行小字；只有双方当前时差不为 0 时才显示。 */
    const val AWAY_LABEL = "她那边"

    private val CHINA = setOf(
        "beijing", "shanghai", "guangzhou", "shenzhen", "hangzhou", "chengdu", "chongqing",
        "wuhan", "xian", "nanjing", "tianjin", "suzhou", "changsha", "zhengzhou", "qingdao",
        "shenyang", "dalian", "xiamen", "fuzhou", "jinan", "hefei", "kunming", "harbin",
        "changchun", "shijiazhuang", "taiyuan", "nanchang", "guiyang", "nanning", "haikou",
        "lanzhou", "xining", "yinchuan", "urumqi", "lhasa", "hohhot", "ningbo", "wuxi",
        "dongguan", "foshan", "zhuhai", "sanya", "wenzhou", "changzhou", "nantong", "xuzhou",
    )

    private val CITY_ZONES: Map<String, String> = buildMap {
        CHINA.forEach { put(it, "Asia/Shanghai") }
        mapOf(
            "hongkong" to "Asia/Hong_Kong", "macau" to "Asia/Macau", "macao" to "Asia/Macau",
            "taipei" to "Asia/Taipei", "taichung" to "Asia/Taipei", "kaohsiung" to "Asia/Taipei",
            "tokyo" to "Asia/Tokyo", "osaka" to "Asia/Tokyo", "kyoto" to "Asia/Tokyo",
            "seoul" to "Asia/Seoul", "busan" to "Asia/Seoul",
            "singapore" to "Asia/Singapore", "bangkok" to "Asia/Bangkok",
            "kualalumpur" to "Asia/Kuala_Lumpur", "jakarta" to "Asia/Jakarta",
            "manila" to "Asia/Manila", "hanoi" to "Asia/Ho_Chi_Minh", "hochiminh" to "Asia/Ho_Chi_Minh",
            "dubai" to "Asia/Dubai", "abudhabi" to "Asia/Dubai",
            "newdelhi" to "Asia/Kolkata", "delhi" to "Asia/Kolkata", "mumbai" to "Asia/Kolkata",
            "london" to "Europe/London", "paris" to "Europe/Paris", "berlin" to "Europe/Berlin",
            "munich" to "Europe/Berlin", "frankfurt" to "Europe/Berlin", "rome" to "Europe/Rome",
            "milan" to "Europe/Rome", "madrid" to "Europe/Madrid", "barcelona" to "Europe/Madrid",
            "lisbon" to "Europe/Lisbon", "amsterdam" to "Europe/Amsterdam",
            "brussels" to "Europe/Brussels", "zurich" to "Europe/Zurich", "vienna" to "Europe/Vienna",
            "prague" to "Europe/Prague", "warsaw" to "Europe/Warsaw", "stockholm" to "Europe/Stockholm",
            "oslo" to "Europe/Oslo", "copenhagen" to "Europe/Copenhagen", "helsinki" to "Europe/Helsinki",
            "moscow" to "Europe/Moscow", "istanbul" to "Europe/Istanbul", "athens" to "Europe/Athens",
            "cairo" to "Africa/Cairo", "johannesburg" to "Africa/Johannesburg", "nairobi" to "Africa/Nairobi",
            "newyork" to "America/New_York", "losangeles" to "America/Los_Angeles",
            "sanfrancisco" to "America/Los_Angeles", "seattle" to "America/Los_Angeles",
            "lasvegas" to "America/Los_Angeles", "chicago" to "America/Chicago",
            "boston" to "America/New_York", "washington" to "America/New_York",
            "miami" to "America/New_York", "houston" to "America/Chicago", "austin" to "America/Chicago",
            "denver" to "America/Denver", "toronto" to "America/Toronto",
            "vancouver" to "America/Vancouver", "montreal" to "America/Toronto",
            "mexicocity" to "America/Mexico_City", "saopaulo" to "America/Sao_Paulo",
            "riodejaneiro" to "America/Sao_Paulo", "buenosaires" to "America/Argentina/Buenos_Aires",
            "santiago" to "America/Santiago", "sydney" to "Australia/Sydney",
            "melbourne" to "Australia/Melbourne", "brisbane" to "Australia/Brisbane",
            "perth" to "Australia/Perth", "auckland" to "Pacific/Auckland",
            "honolulu" to "Pacific/Honolulu",
        ).forEach { (key, zone) -> put(key, zone) }
        // 中文城市名：归一化后会保留汉字。
        mapOf(
            "北京" to "Asia/Shanghai", "上海" to "Asia/Shanghai", "广州" to "Asia/Shanghai",
            "深圳" to "Asia/Shanghai", "杭州" to "Asia/Shanghai", "成都" to "Asia/Shanghai",
            "重庆" to "Asia/Shanghai", "武汉" to "Asia/Shanghai", "西安" to "Asia/Shanghai",
            "南京" to "Asia/Shanghai", "天津" to "Asia/Shanghai", "苏州" to "Asia/Shanghai",
            "长沙" to "Asia/Shanghai", "郑州" to "Asia/Shanghai", "青岛" to "Asia/Shanghai",
            "沈阳" to "Asia/Shanghai", "大连" to "Asia/Shanghai", "厦门" to "Asia/Shanghai",
            "福州" to "Asia/Shanghai", "济南" to "Asia/Shanghai", "合肥" to "Asia/Shanghai",
            "昆明" to "Asia/Shanghai", "哈尔滨" to "Asia/Shanghai", "长春" to "Asia/Shanghai",
            "石家庄" to "Asia/Shanghai", "太原" to "Asia/Shanghai", "南昌" to "Asia/Shanghai",
            "贵阳" to "Asia/Shanghai", "南宁" to "Asia/Shanghai", "海口" to "Asia/Shanghai",
            "兰州" to "Asia/Shanghai", "西宁" to "Asia/Shanghai", "银川" to "Asia/Shanghai",
            "乌鲁木齐" to "Asia/Shanghai", "拉萨" to "Asia/Shanghai", "呼和浩特" to "Asia/Shanghai",
            "宁波" to "Asia/Shanghai", "无锡" to "Asia/Shanghai", "东莞" to "Asia/Shanghai",
            "佛山" to "Asia/Shanghai", "珠海" to "Asia/Shanghai", "三亚" to "Asia/Shanghai",
            "香港" to "Asia/Hong_Kong", "澳门" to "Asia/Macau",
            "台北" to "Asia/Taipei", "台中" to "Asia/Taipei", "高雄" to "Asia/Taipei",
            "东京" to "Asia/Tokyo", "大阪" to "Asia/Tokyo", "京都" to "Asia/Tokyo",
            "首尔" to "Asia/Seoul", "釜山" to "Asia/Seoul",
            "新加坡" to "Asia/Singapore", "曼谷" to "Asia/Bangkok",
            "吉隆坡" to "Asia/Kuala_Lumpur", "雅加达" to "Asia/Jakarta",
            "马尼拉" to "Asia/Manila", "河内" to "Asia/Ho_Chi_Minh", "胡志明" to "Asia/Ho_Chi_Minh",
            "迪拜" to "Asia/Dubai", "阿布扎比" to "Asia/Dubai",
            "新德里" to "Asia/Kolkata", "孟买" to "Asia/Kolkata",
            "伦敦" to "Europe/London", "巴黎" to "Europe/Paris", "柏林" to "Europe/Berlin",
            "慕尼黑" to "Europe/Berlin", "法兰克福" to "Europe/Berlin",
            "罗马" to "Europe/Rome", "米兰" to "Europe/Rome",
            "马德里" to "Europe/Madrid", "巴塞罗那" to "Europe/Madrid", "里斯本" to "Europe/Lisbon",
            "阿姆斯特丹" to "Europe/Amsterdam", "布鲁塞尔" to "Europe/Brussels",
            "苏黎世" to "Europe/Zurich", "维也纳" to "Europe/Vienna", "布拉格" to "Europe/Prague",
            "华沙" to "Europe/Warsaw", "斯德哥尔摩" to "Europe/Stockholm", "奥斯陆" to "Europe/Oslo",
            "哥本哈根" to "Europe/Copenhagen", "赫尔辛基" to "Europe/Helsinki",
            "莫斯科" to "Europe/Moscow", "伊斯坦布尔" to "Europe/Istanbul", "雅典" to "Europe/Athens",
            "开罗" to "Africa/Cairo", "约翰内斯堡" to "Africa/Johannesburg", "内罗毕" to "Africa/Nairobi",
            "纽约" to "America/New_York", "洛杉矶" to "America/Los_Angeles",
            "旧金山" to "America/Los_Angeles", "西雅图" to "America/Los_Angeles",
            "拉斯维加斯" to "America/Los_Angeles", "芝加哥" to "America/Chicago",
            "波士顿" to "America/New_York", "华盛顿" to "America/New_York",
            "迈阿密" to "America/New_York", "休斯顿" to "America/Chicago", "奥斯汀" to "America/Chicago",
            "丹佛" to "America/Denver", "多伦多" to "America/Toronto",
            "温哥华" to "America/Vancouver", "蒙特利尔" to "America/Toronto",
            "墨西哥城" to "America/Mexico_City", "圣保罗" to "America/Sao_Paulo",
            "里约热内卢" to "America/Sao_Paulo", "布宜诺斯艾利斯" to "America/Argentina/Buenos_Aires",
            "圣地亚哥" to "America/Santiago", "悉尼" to "Australia/Sydney",
            "墨尔本" to "Australia/Melbourne", "布里斯班" to "Australia/Brisbane",
            "珀斯" to "Australia/Perth", "奥克兰" to "Pacific/Auckland",
            "檀香山" to "Pacific/Honolulu",
        ).forEach { (key, zone) -> put(key, zone) }
    }

    /** 认不出就返回 null，由调用方退回设备时区。 */
    fun zoneOf(city: String): ZoneId? {
        val raw = city.trim()
        if (raw.isEmpty()) return null
        // 直接给了 IANA 时区（大小写敏感，交给 JDK 校验）。
        if (raw.contains('/')) return runCatching { ZoneId.of(raw) }.getOrNull()
        return CITY_ZONES[normalize(raw)]?.let { runCatching { ZoneId.of(it) }.getOrNull() }
    }

    /** 她此刻所在的时区：临时所在地优先，其次常驻城市，最后设备时区。 */
    fun zone(life: LifeSettings, device: ZoneId = ZoneId.systemDefault()): ZoneId =
        zoneOf(life.currentCity) ?: zoneOf(life.city) ?: device

    /**
     * 主页/关系页那句「她那边 21:40」；双方当前时差为 0 时返回 null（不显示）。
     *
     * 用「此刻的 UTC 偏移」比较，而不是 ZoneId 名字：Asia/Shanghai 和 Asia/Taipei 时间一样，就不该多一行。
     */
    fun clockLine(
        life: LifeSettings,
        nowMillis: Long = System.currentTimeMillis(),
        device: ZoneId = ZoneId.systemDefault(),
    ): String? {
        val hers = zone(life, device)
        val instant = Instant.ofEpochMilli(nowMillis)
        if (hers.rules.getOffset(instant) == device.rules.getOffset(instant)) return null
        val local = instant.atZone(hers)
        return "$AWAY_LABEL %02d:%02d".format(local.hour, local.minute)
    }

    private fun normalize(raw: String): String = raw
        .lowercase()
        .replace(" ", "")
        .replace("-", "")
        .replace("_", "")
        .replace("·", "")
        .removeSuffix("特别行政区")
        .removeSuffix("市")
        .removeSuffix("省")
        .removeSuffix("china")
        .removeSuffix("prc")
}
