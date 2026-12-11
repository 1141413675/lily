package dev.lily.app.towniso

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Rect
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.lily.app.town.Facing
import dev.lily.app.town.LpcSheet
import java.time.LocalTime
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 等距小镇：全部在 360×520 的低分辨率画布上按规则画，再整数倍放大。
 * 交互：点地面走、点她说话、切时段看光、开网格对位。
 */

/** 被建筑挡住时补画的那一遍：压暗成冷色，表示"人在后面" */
private val dimPaint = Paint().apply {
    isAntiAlias = false
    isFilterBitmap = false
    colorFilter = ColorMatrixColorFilter(
        ColorMatrix().apply { setScale(0.60f, 0.60f, 0.72f, 1f) }
    )
}

private const val ACTOR = 44f          // 64px 图集内容高 47px，44 下采样≈1.6 米

private fun loadSheet(bytes: ByteArray, cols: Int): LpcSheet {
    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size).asImageBitmap()
    return LpcSheet(bmp, cols, 4)
}

private fun periodName(hour: Int): String = when (hour) {
    in 5..8 -> "清晨"
    in 9..11 -> "上午"
    in 12..15 -> "午后"
    in 16..18 -> "黄昏"
    in 19..21 -> "夜里"
    else -> "深夜"
}

private val lines = listOf(
    "你来啦，我正要去找你。",
    "风很软，陪我走一段？",
    "面包店刚出炉，你闻到没有。",
    "广场的灯亮了，去看看？"
)

@Composable
internal fun IsoTownScreen(onExit: () -> Unit = {}) {
    val ctx = LocalContext.current
    val playerWalk = remember { loadSheet(ctx.assets.open("town/lpc/player_walk.png").readBytes(), 9) }
    val playerIdle = remember { loadSheet(ctx.assets.open("town/lpc/player_idle.png").readBytes(), 2) }
    val girlWalk = remember { loadSheet(ctx.assets.open("town/lpc/girl_walk.png").readBytes(), 9) }
    val girlIdle = remember { loadSheet(ctx.assets.open("town/lpc/girl_idle.png").readBytes(), 2) }
    val playerSit = remember { loadSheet(ctx.assets.open("town/lpc/player_sit.png").readBytes(), 3) }
    val girlSit = remember { loadSheet(ctx.assets.open("town/lpc/girl_sit.png").readBytes(), 3) }

    val frame = remember { Bitmap.createBitmap(CW, CH, Bitmap.Config.ARGB_8888) }
    val canvas = remember { Canvas(frame) }
    val paint = remember { Paint().apply { isAntiAlias = false; isFilterBitmap = false } }
    val rect = remember { Rect() }

    // 小镇状态存档：下次进来还在原地，不每次都从镇口重生。
    val store = remember { ctx.getSharedPreferences("town-state", android.content.Context.MODE_PRIVATE) }
    // 同住的人：小镇里那位是谁，就记在谁的聊天里。
    // 优先用手上选定的角色；没有就取第一个不是默认角色的活跃角色。
    val companion = remember {
        val dir = (ctx.applicationContext as? dev.lily.app.LilyApp)?.graph?.agentDirectory
        val all = dir?.profiles?.value.orEmpty()
        val saved = store.getString("companion", null)
        val picked = all.firstOrNull { it.id == saved }
            ?: all.firstOrNull {
                it.id != dev.lily.app.persona.AgentDirectory.PRIMARY_ID && it.deletedAt == null
            }
            ?: all.firstOrNull()
        if (picked != null && picked.id != saved) {
            store.edit().putString("companion", picked.id).apply()
        }
        picked
    }
    val companionName = companion?.persona?.nickname?.takeIf { it.isNotBlank() } ?: "她"
    // 小镇里的对话也要进聊天记录：同一个人，换个地方开口
    val session = remember(companion) {
        val graph = (ctx.applicationContext as? dev.lily.app.LilyApp)?.graph
        companion?.let { graph?.conversation(it.id)?.session }
    }
    var lastPosted by remember { mutableStateOf("") }
    var hour by remember { mutableIntStateOf(store.getInt("hour", LocalTime.now().hour)) }
    // 手动「换时段」之后暂停跟真实时钟 60 秒，避免刚切完又被拽回去。
    var hourHoldUntil by remember { mutableLongStateOf(0L) }
    // 天气：按日期+时段算出来，雨会连着下几个钟头；手动切换只管 60 秒
    var skyHoldUntil by remember { mutableLongStateOf(0L) }
    var sky by remember { mutableStateOf(skyAt(hour, java.time.LocalDate.now().toEpochDay())) }
    // 口袋里买到/拿到的东西，跨进程存下来
    var bagState by remember { mutableStateOf(store.getString("bag", "") ?: "") }
    var tick by remember { mutableIntStateOf(0) }
    var pi by remember { mutableFloatStateOf(store.getFloat("pi", 8f)) }
    var pj by remember { mutableFloatStateOf(store.getFloat("pj", 11f)) }
    var moving by remember { mutableStateOf(false) }
    var facing by remember { mutableStateOf(Facing.RIGHT) }
    var gi by remember { mutableFloatStateOf(store.getFloat("gi", 10.2f)) }
    var gj by remember { mutableFloatStateOf(store.getFloat("gj", 11.4f)) }
    var gFacing by remember { mutableStateOf(Facing.RIGHT) }
    var gMoving by remember { mutableStateOf(false) }
    var gAct by remember { mutableStateOf("在镇口发呆") }
    val brain = remember { NpcBrain() }
    // 她今天的日记按天存着，退出重进还接得上
    val diaryKey = remember { "diary-" + java.time.LocalDate.now() }
    val diary = remember {
        Diary().also { d ->
            store.getString(diaryKey, null)?.split("\n")?.let { d.restore(it) }
        }
    }
    var lastTalkAt by remember { mutableFloatStateOf(0f) }
    // 她也会主动来找你：别人在旁边忙，她会绕过来站一会儿
    var lastApproachAt by remember { mutableFloatStateOf(0f) }
    // 最近说过的话：同一个地点连着说同一句，会很像复读机
    val recentSaid = remember { ArrayDeque<String>() }
    var typing by remember { mutableStateOf(false) }
    var readingDay by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    // 你在镇里说了一句之后，等她这一轮回话（值是她说话前的最后一条 id）
    var replyAfter by remember { mutableLongStateOf(0L) }
    var bubbleAt by remember { mutableFloatStateOf(0f) }

    // 可走图：房子、池塘、喷泉、摊子、长椅、花坛都进网格，点哪儿都得绕
    val nav = remember { buildNav() }
    var inside by remember { mutableStateOf<Place?>(null) }
    var insideWithHer by remember { mutableStateOf(false) }
    // 点了门之后先走过去，走到才推门，不能凭空瞬移进店
    var pendingDoor by remember { mutableStateOf<Place?>(null) }
    // 站到门口再推门：给她两三秒走过来，别一个人在店里干站着
    var doorDwell by remember { mutableFloatStateOf(0f) }
    var pPath by remember { mutableStateOf<List<Pair<Float, Float>>>(emptyList()) }
    var pWp by remember { mutableIntStateOf(0) }
    var gPath by remember { mutableStateOf<List<Pair<Float, Float>>>(emptyList()) }
    var gWp by remember { mutableIntStateOf(0) }
    var bubble by remember { mutableStateOf<String?>(null) }
    val log = remember {
        mutableStateListOf<Pair<String, Boolean>>(
            "你今天来得早，我还没吃完早饭。" to false,
            "那正好，一起。" to true,
        )
    }
    val logScroll = rememberScrollState()
    LaunchedEffect(diary.count()) {
        store.edit().putString(diaryKey, diary.lines().joinToString("\n")).apply()
    }
    // 她每开口一次就进聊天记录，并自动滚到最新一句
    LaunchedEffect(bubble) {
        bubble?.takeIf { it.isNotBlank() }?.let { log.add(it to false) }
    }
    LaunchedEffect(log.size) {
        if (log.size > 0) {
            kotlinx.coroutines.delay(80)
            logScroll.animateScrollTo(logScroll.maxValue)
        }
    }
    // 镇里说的话走同一个会话：她回的那句捞回来，挂在头上、也进下面的记录
    LaunchedEffect(session) {
        val live = session ?: return@LaunchedEffect
        live.items.collect { rows ->
            val mark = replyAfter
            if (mark == 0L) return@collect
            val hit = rows.filterIsInstance<dev.lily.app.session.ChatItem.Assistant>()
                .lastOrNull { it.id > mark && !it.streaming && it.text.isNotBlank() }
            if (hit != null) {
                replyAfter = 0L
                bubble = hit.text
                bubbleAt = (System.nanoTime() / 1_000_000_000.0).toFloat()
                gFacing = faceOf(pi - gi, pj - gj)
            }
        }
    }
    var sayIdx by remember { mutableIntStateOf(-1) }
    var showGrid by remember { mutableStateOf(false) }
    // 长椅座位：坐标与 IsoTownScene 里 bench(i, j) 的调用一一对应
    val seats = remember {
        listOf(
            21f to 21f,      // 广场东侧长椅
            17f to 21.5f,    // 广场西侧长椅
            22f to 30.2f,    // 街道长椅
            27.2f to 34f,    // 街尾长椅
        )
    }
    var pSitting by remember { mutableStateOf(false) }

    // 她说一句：屏幕上冒气泡，同时写进聊天记录。
    // 同一句不重复写（她在喷泉边会反复说水声）。
    fun speak(text: String) {
        val line = text.trim()
        if (line.isEmpty()) return
        bubble = line
        recentSaid.addLast(line)
        while (recentSaid.size > 6) recentSaid.removeFirst()
        if (line != lastPosted) {
            lastPosted = line
            session?.postAssistant(line, dev.lily.app.MessageSource.PROACTIVE, mapOf("where" to "town"))
        }
    }
    var seatTarget by remember { mutableStateOf<Pair<Float, Float>?>(null) }

    // 读档可能把人塞进房子/长椅里，先落到最近的空位，否则寻路永远返回空、她一动不动
    LaunchedEffect(Unit) {
        val pp = nav.nearestFree(pi, pj)
        if (hypot(pp.first - pi, pp.second - pj) > 0.05f) { pi = pp.first; pj = pp.second }
        val gp = nav.nearestFree(gi, gj)
        if (hypot(gp.first - gi, gp.second - gj) > 0.05f) { gi = gp.first; gj = gp.second }

        // 你不在的时候她也过了：把这段时间按日程补进日记，回来能看见
        val lastSeen = store.getLong("lastSeen", 0L)
        if (lastSeen > 0L && System.currentTimeMillis() - lastSeen > 2 * 3600_000L) {
            val added = catchUpDiary(diary, lastSeen, System.currentTimeMillis())
            if (added >= 2) {
                // 她先开口：不只是在镇里说一句，也真的发进你们的聊天里
                val lastAct = diary.lines().lastOrNull()?.substringAfter("，")
                val line = if (lastAct.isNullOrBlank()) {
                    "你不在的这会儿，我自己过了一天。"
                } else {
                    "你不在的这会儿，我自己过了一天。$lastAct。"
                }
                bubble = line
                if (log.lastOrNull()?.first != line) log.add(line to false)
                speak(line)
            }
        }
    }

    // 时间跟着现实走：晚上进来就是夜景，不用手动切。
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(20_000)
            if (System.currentTimeMillis() > hourHoldUntil) {
                hour = LocalTime.now().hour
                if (System.currentTimeMillis() > skyHoldUntil) {
                    sky = skyAt(hour, java.time.LocalDate.now().toEpochDay())
                }
            }
        }
    }
    // 每 3 秒把位置写盘；退出时再写一次。
    LaunchedEffect(pi, pj, gi, gj, hour) {
        while (true) {
            kotlinx.coroutines.delay(3_000)
            store.edit().putFloat("pi", pi).putFloat("pj", pj)
                .putFloat("gi", gi).putFloat("gj", gj).putInt("hour", hour)
                .putLong("lastSeen", System.currentTimeMillis())
                .apply()
        }
    }

    LaunchedEffect(Unit) {
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                val dt = if (last == 0L) 0f else ((now - last) / 1_000_000_000f).coerceAtMost(0.05f)
                last = now
                tick++
                val step = 2.6f * dt       // 米/秒，走到 1 米大约 0.4 秒

                // 玩家：顺着 A* 给出的路点一格一格走
                if (pWp < pPath.size) {
                    val wx = pPath[pWp].first
                    val wy = pPath[pWp].second
                    val di = wx - pi
                    val dj = wy - pj
                    val dist = hypot(di, dj)
                    if (dist <= step || dist < 0.05f) {
                        pi = wx; pj = wy; pWp++
                        if (pWp >= pPath.size) {
                            moving = false
                            if (pendingDoor != null) doorDwell = 0f
                            seatTarget?.let { (si, sj) ->
                                // 坐进长椅：位置对齐椅面中心，朝向镇里
                                pi = si + 0.8f
                                pj = sj + 0.22f
                                pSitting = true
                                facing = Facing.DOWN
                                android.util.Log.d("town", "sit at (${pi.format1()},${pj.format1()})")
                            }
                        }
                    } else {
                        pi += di / dist * step
                        pj += dj / dist * step
                        moving = true
                        facing = faceOf(di - dj, di + dj)
                    }
                } else {
                    moving = false
                }

                // 站在门口等一会儿再推门，她正好走过来
                pendingDoor?.let { d ->
                    if (pWp >= pPath.size) {
                        doorDwell += dt
                        // 她走过来就一起进；最多在门口等 6 秒
                        // 深夜她已经回家了，推门进去她就在屋里
                        val asleep = hour !in 6..22
                        val sheIsHere = hypot(gi - pi, gj - pj) < 12f || asleep
                        if (sheIsHere || doorDwell > 6f) {
                            insideWithHer = sheIsHere
                            inside = d
                            pendingDoor = null
                        }
                    }
                }

                // 主动搭话：走到你身边才开口，说的都是她自己今天做过的事
                val bothIdle = gWp >= gPath.size && pWp >= pPath.size
                if (bothIdle && bubble == null) {
                    val nowSec = (now / 1_000_000_000.0).toFloat()
                    val apart = hypot(gi - pi, gj - pj)
                    // 你走远了，她自己走过来找你（雨天、深夜、正被你叫住时不来）
                    if (bubble == null && apart > 9f && sky != Sky.RAIN &&
                        hour in 7..21 && nowSec - lastApproachAt > 55f
                    ) {
                        val cands = listOf(
                            1.2f to -1.2f, -1.2f to 1.2f, 1.6f to 0f,
                            0f to -1.6f, 1.8f to -0.4f, 0.4f to -1.8f,
                        )
                        for ((dx, dz) in cands) {
                            val spot = nav.nearestFree(
                                (pi + dx).coerceIn(0.5f, MAP_I - 0.5f),
                                (pj + dz).coerceIn(6.3f, MAP_J - 0.5f)
                            )
                            val path = nav.path(gi, gj, spot.first, spot.second)
                            if (path.isNotEmpty()) {
                                gPath = path
                                gWp = 0
                                gAct = "朝你走过来"
                                lastApproachAt = nowSec
                                break
                            }
                        }
                    }
                    val near = hypot(gi - pi, gj - pj) < 6.0f
                    // 走到你身边就停一会儿，别一到就转身赶下一场
                    if (near && gAct == "朝你走过来") {
                        gAct = "在你旁边站着"
                        brain.manual = 25f
                        diary.note(hour, "走到你旁边站了一会儿")
                    }
                    val nowMs = (now / 1_000_000_000.0).toFloat()
                    if (near && hour in 7..22 && nowMs - lastTalkAt > 75f) {
                        speak(
                            smallTalk(
                                slotFor(hour, sky), diary, nearPlayer = true,
                                recent = recentSaid.toList(), sky = sky,
                            )
                        )
                        lastTalkAt = nowMs
                        bubbleAt = nowMs
                        gFacing = faceOf(pi - gi, pj - gj)
                        brain.manual = 5f
                    }
                }
                // 气泡自己收，别一直挂在她头上
                if (bubble != null && now / 1_000_000_000.0f - bubbleAt > 7f) {
                    bubble = null
                }

                // 她：同一套寻路，叫她过来才动
                if (gWp < gPath.size) {
                    val wx = gPath[gWp].first
                    val wy = gPath[gWp].second
                    val di = wx - gi
                    val dj = wy - gj
                    val dist = hypot(di, dj)
                    if (dist <= step || dist < 0.05f) {
                        gi = wx; gj = wy; gWp++
                        if (gWp >= gPath.size) gMoving = false
                    } else {
                        gi += di / dist * step
                        gj += dj / dist * step
                        gMoving = true
                        gFacing = faceOf(di - dj, di + dj)
                    }
                } else {
                    gMoving = false
                    // 到了就站一会儿，然后自己挑下一个去处
                    if (brain.manual > 0f) {
                        brain.manual -= dt
                    } else {
                        brain.wait -= dt
                        if (brain.wait <= 0f) {
                            // 有日程就按日程走，日程空着才用效用打分随便逛
                            val slot = slotFor(hour, sky)
                            val poi = poiByName(slot.poi)
                            val spot = nav.nearestFree(poi.i, poi.j)
                            val path = nav.path(gi, gj, spot.first, spot.second)
                            if (path.isNotEmpty()) {
                                gPath = path
                                gWp = 0
                                gAct = slot.act
                                diary.note(hour, slot.act)
                            }
                            brain.rest()
                        }
                    }
                }
            }
        }
    }

    inside?.let { place ->
        IsoInteriorScreen(
            place = place,
            hour = hour,
            money = store.getInt("money", 150),
            onSpend = { c ->
                store.edit().putInt("money", store.getInt("money", 150) - c).apply()
            },
            bag = bagState,
            onBag = { b ->
                bagState = b
                store.edit().putString("bag", b).apply()
            },
            playerIdle = playerIdle,
            playerWalk = playerWalk,
            girlIdle = girlIdle,
            companion = insideWithHer,
            companionName = companionName,
            onSleep = {
                // 睡到第二天早上七点：屋子关掉，人站在家门口
                inside = null
                pendingDoor = null
                hour = 7
                hourHoldUntil = System.currentTimeMillis() + 60_000
                if (System.currentTimeMillis() > skyHoldUntil) {
                    sky = skyAt(7, java.time.LocalDate.now().toEpochDay())
                }
                val spot = nav.nearestFree(place.standI, place.standJ)
                pi = spot.first
                pj = spot.second
                pSitting = false
                diary.note(7, "你睡了一觉，她一早就在门口等你")
                // 钱不是凭空来的：她替邻居守了半宿店，工钱塞你口袋
                val m = store.getInt("money", 150) + 20
                store.edit().putInt("money", m).apply()
                log.add("（她替隔壁看店，把 20 元塞进你口袋。钱包 $m 元。）" to false)
            },
            onExit = {
                inside = null
                pendingDoor = null
                // 出门站在门口的台阶上，不从屋子中间冒出来
                val spot = nav.nearestFree(place.standI, place.standJ)
                pi = spot.first
                pj = spot.second
                pSitting = false
                bubble = null
            }
        )
        return
    }

    BoxWithConstraints(
        Modifier.fillMaxSize().background(Color(0xFF171720)).systemBarsPadding()
    ) {
        val unit = maxWidth / CW                    // dp per 虚拟像素
        val townH = unit * CH
        val dpPerPx = maxWidth.value / CW
        val dens = LocalDensity.current.density

        Column(Modifier.fillMaxSize()) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(townH)
                    .pointerInput(Unit) {
                        detectTapGestures { pt ->
                            val widthPx = size.width.toFloat()
                            val heightPx = size.height.toFloat()
                            val vx = pt.x / widthPx * CW
                            val vy = pt.y / heightPx * CH
                            val cam = camXOf(pi, pj)
                            val wx = vx - CW / 2f + cam
                            // 门是最要紧的热区：点到门就走过去推门
                            val door = PLACES.firstOrNull { p ->
                                hypot(sx(p.doorI, p.doorJ) - wx, sy(p.doorI, p.doorJ, 1.0f) - vy) < 42f
                            }
                            if (door != null) {
                                val spot = nav.nearestFree(door.standI, door.standJ)
                                pPath = nav.path(pi, pj, spot.first, spot.second)
                                pWp = 0
                                pendingDoor = door
                                // 她要是在这条街上看着，就一起走到门口，别让她一个人留在原地
                                if (hypot(gi - pi, gj - pj) < 20f) {
                                    val herSpot = nav.nearestFree(door.standI - 1.2f, door.standJ + 0.6f)
                                    val herPath = nav.path(gi, gj, herSpot.first, herSpot.second)
                                    if (herPath.isNotEmpty()) {
                                        gPath = herPath
                                        gWp = 0
                                        brain.manual = 10f
                                    }
                                }
                                pSitting = false
                                seatTarget = null
                                bubble = null
                                return@detectTapGestures
                            }
                            pendingDoor = null
                            // 再看有没有点在长椅上：坐下是这里唯一的「家具交互」
                            val seat = seats.firstOrNull { (si, sj) ->
                                hypot(sx(si + 0.8f, sj + 0.25f) - wx, sy(si + 0.8f, sj + 0.25f) - vy) < 45f
                            }
                            if (seat != null) {
                                val (si, sj) = seat
                                android.util.Log.d("town", "seat hit ($si,$sj)")
                                val spot = nav.nearestFree(si + 0.8f, sj - 0.55f)
                                pPath = nav.path(pi, pj, spot.first, spot.second)
                                pWp = 0
                                seatTarget = seat
                                pSitting = false
                                bubble = "坐下来歇会儿。"
                                return@detectTapGestures
                            }
                            pSitting = false
                            seatTarget = null
                            val gy = sy(gi, gj, 0.9f)
                            if (hypot(wx - sx(gi, gj), vy - gy) < 22f) {
                                brain.manual = 6f
                                sayIdx = (sayIdx + 1) % lines.size
                                speak(lines[sayIdx])
                            } else {
                                val di = (wx / MH + (vy - OY) / MV) / 2f
                                val dj = ((vy - OY) / MV - wx / MH) / 2f
                                val goal = nav.nearestFree(
                                    di.coerceIn(0.5f, MAP_I - 0.5f),
                                    dj.coerceIn(6.3f, MAP_J - 0.5f)
                                )
                                pPath = nav.path(pi, pj, goal.first, goal.second)
                                pWp = 0
                                android.util.Log.d(
                                    "nav",
                                    "from=(${pi.format1()},${pj.format1()}) goal=(${goal.first.format1()},${goal.second.format1()}) " +
                                        "pts=${pPath.size} " + pPath.joinToString(" ") { "(${it.first.format1()},${it.second.format1()})" }
                                )
                                bubble = null
                            }
                        }
                    }
            ) {
                ComposeCanvas(Modifier.fillMaxSize()) {
                    val cam = camXOf(pi, pj)
                    canvas.save()
                    canvas.translate(CW / 2f - cam, 0f)
                    val pen = Pen(canvas)
                    drawTown(
                        pen, hour, showGrid,
                        actors = listOf(
                            Actor(gi + gj + 0.5f, sx(gi, gj), sy(gi, gj)) { c, dim ->
                                actor(c, paint, rect, girlIdle, girlWalk, gi, gj, tick, gMoving, gFacing, dim)
                            },
                            Actor(pi + pj + 0.5f, sx(pi, pj), sy(pi, pj)) { c, dim ->
                                actor(c, paint, rect, playerIdle, playerWalk, pi, pj, tick, moving, facing, dim, if (pSitting) playerSit else null)
                            }
                        ),
                        sky = sky,
                        homeLit = hour !in 6..22,
                    )
                    // 调试：开着网格就把座位热区也标出来，方便对着点
                    if (showGrid) {
                        for ((si, sj) in seats) {
                            pen.tile(si + 0.55f, sj + 0.05f, 0.9f, 0.4f, K.GLOW, 0.5f)
                        }
                    }
                    // 调试：开着网格就把寻路结果画出来，能看清他是怎么绕开房子的
                    if (showGrid && pPath.isNotEmpty()) {
                        var prevI = pi
                        var prevJ = pj
                        for (wp in pPath) {
                            pen.lineTo(K.GLOW, sx(prevI, prevJ), sy(prevI, prevJ, 0.05f), sx(wp.first, wp.second), sy(wp.first, wp.second, 0.05f))
                            pen.dot(K.GLOW, sx(wp.first, wp.second) - 1f, sy(wp.first, wp.second, 0.05f) - 1f)
                            prevI = wp.first
                            prevJ = wp.second
                        }
                        val last = pPath.last()
                        pen.tile(last.first - 0.4f, last.second - 0.4f, 0.8f, 0.8f, K.GLOW, 0.02f)
                    }
                    canvas.restore()

                    drawImage(
                        image = frame.asImageBitmap(),
                        srcOffset = IntOffset.Zero,
                        srcSize = IntSize(CW, CH),
                        dstOffset = IntOffset.Zero,
                        dstSize = IntSize(size.width.toInt(), size.height.toInt()),
                        filterQuality = FilterQuality.None
                    )
                }

                bubble?.let { b ->
                    val cam = camXOf(pi, pj)
                    val bxPx = (sx(gi, gj) - cam + CW / 2f) * dpPerPx * dens
                    val byPx = sy(gi, gj, 1.9f) * dpPerPx * dens
                    Text(
                        text = b,
                        fontSize = 12.sp,
                        color = Color(0xFF2B2129),
                        modifier = Modifier
                            .offset { IntOffset(bxPx.roundToInt() - 200, byPx.roundToInt() - 70) }
                            .background(Color(0xFFF7F0DF), RoundedCornerShape(4.dp))
                            .border(1.dp, Color(0xFF2B2129), RoundedCornerShape(4.dp))
                            .padding(horizontal = 8.dp, vertical = 5.dp)
                    )
                }

                Text(
                    text = "${periodName(hour)} · ${hour}:00",
                    color = Color(0xFFF7F0DF),
                    fontSize = 11.sp,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 10.dp, end = 10.dp)
                        .background(Color(0xCC2B2129), RoundedCornerShape(3.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }

            // 下半屏：和她在镇口的对话卡，和房间那屏是同一套语言
            Column(
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "$companionName · $gAct",
                        color = Color(0xFFF7F0DF),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .clickable { readingDay = true },
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        MiniChip("换时段") {
                            hour = (hour + 4) % 24
                            hourHoldUntil = System.currentTimeMillis() + 60_000
                        }
                        MiniChip(
                            when (sky) {
                                Sky.CLEAR -> "晴天"
                                Sky.CLOUDY -> "阴天"
                                Sky.RAIN -> "下雨"
                            }
                        ) {
                            sky = when (sky) {
                                Sky.CLEAR -> Sky.CLOUDY
                                Sky.CLOUDY -> Sky.RAIN
                                Sky.RAIN -> Sky.CLEAR
                            }
                            skyHoldUntil = System.currentTimeMillis() + 60_000
                        }
                        MiniChip("网格") { showGrid = !showGrid }
                    }
                }

                Column(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .background(Color(0xFF211E28), RoundedCornerShape(6.dp))
                        .border(1.dp, Color(0xFF3A3440), RoundedCornerShape(6.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .verticalScroll(logScroll),
                        verticalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        log.forEach { (text, mine) -> Bubble(text, mine = mine) }
                    }
                }

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "说点什么…",
                        color = Color(0xFF8C8496),
                        fontSize = 13.sp,
                        modifier = Modifier
                            .weight(1f)
                            .background(Color(0xFF211E28), RoundedCornerShape(6.dp))
                            .border(1.dp, Color(0xFF3A3440), RoundedCornerShape(6.dp))
                            .clickable { typing = true }
                            .padding(horizontal = 10.dp, vertical = 9.dp)
                    )
                    MiniChip("叫她过来") {
                        // 站在同一条景深线上并排，不然等距画面里会“重叠成一个人”
                        brain.manual = 6f
                        val cands = listOf(
                            1.0f to -1.0f, -1.0f to 1.0f, 1.4f to 0f,
                            0f to -1.4f, 1.6f to -0.6f, 0.6f to -1.6f
                        )
                        for ((dx, dz) in cands) {
                            val spot = nav.nearestFree(
                                (pi + dx).coerceIn(0.5f, MAP_I - 0.5f),
                                (pj + dz).coerceIn(6.3f, MAP_J - 0.5f)
                            )
                            val cand = nav.path(gi, gj, spot.first, spot.second)
                            if (cand.isNotEmpty()) { gPath = cand; gWp = 0; break }
                        }
                    }
                    MiniChip("说话") {
                        sayIdx = (sayIdx + 1) % lines.size
                        speak(lines[sayIdx])
                    }
                    MiniChip("退出", onClick = onExit)
                }
            }
        }

        if (readingDay) {
            AlertDialog(
                onDismissRequest = { readingDay = false },
                title = { Text("$companionName 今天", fontSize = 15.sp) },
                text = {
                    val rows = diary.lines()
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        if (rows.isEmpty()) {
                            Text("还没出门呢。", fontSize = 13.sp)
                        } else {
                            rows.forEach { line ->
                                Text(line, fontSize = 13.sp, modifier = Modifier.padding(vertical = 4.dp))
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { readingDay = false }) { Text("知道了") }
                },
            )
        }
        if (typing) {
            AlertDialog(
                onDismissRequest = { typing = false },
                title = { Text("跟$companionName 说一句", fontSize = 15.sp) },
                text = {
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        singleLine = true,
                        placeholder = { Text("她在听。") },
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            val line = draft.trim()
                            draft = ""
                            typing = false
                            if (line.isNotEmpty()) {
                                log.add(line to true)
                                val live = session
                                if (live != null) {
                                    val mark = live.items.value.lastOrNull()?.id ?: 0L
                                    when (val sent = live.submit(line)) {
                                        is dev.lily.app.session.AgentSession.Submit.Started -> {
                                            replyAfter = mark
                                        }
                                        dev.lily.app.session.AgentSession.Submit.NotConfigured -> {
                                            replyAfter = 0L
                                            log.add("（她的模型还没连上，这句话先留在这儿。）" to false)
                                        }
                                        dev.lily.app.session.AgentSession.Submit.Busy -> {
                                            replyAfter = 0L
                                            log.add("（她正说着别的，过一会儿再讲。）" to false)
                                        }
                                        else -> replyAfter = 0L
                                    }
                                } else {
                                    replyAfter = 0L
                                    log.add("（她这会儿不在，回头再说。）" to false)
                                }
                            }
                        }
                    ) { Text("说给她") }
                },
                dismissButton = {
                    TextButton(onClick = { typing = false }) { Text("算了") }
                },
            )
        }
    }
}

@Composable
private fun Bubble(text: String, mine: Boolean) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start
    ) {
        Text(
            text = text,
            color = if (mine) Color(0xFF211E28) else Color(0xFFE8E0D2),
            fontSize = 13.sp,
            modifier = Modifier
                .background(
                    if (mine) Color(0xFFE9C977) else Color(0xFF2E2A36),
                    RoundedCornerShape(6.dp)
                )
                .padding(horizontal = 10.dp, vertical = 7.dp)
        )
    }
}

@Composable
private fun MiniChip(label: String, onClick: () -> Unit) {
    Text(
        text = label,
        color = Color(0xFFF7F0DF),
        fontSize = 12.sp,
        modifier = Modifier
            .background(Color(0xFF2E2A36), RoundedCornerShape(5.dp))
            .border(1.dp, Color(0xFF4A4356), RoundedCornerShape(5.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 7.dp)
    )
}

private fun Float.format1(): String = String.format(java.util.Locale.US, "%.1f", this)

/** 屏幕坐标里的朝向：dx 是等距横向 (di-dj)，dy 是纵向 (di+dj) */
internal fun faceOf(dx: Float, dy: Float): Facing = when {
    kotlin.math.abs(dx) >= kotlin.math.abs(dy) -> if (dx >= 0f) Facing.RIGHT else Facing.LEFT
    dy >= 0f -> Facing.DOWN
    else -> Facing.UP
}

private fun camXOf(pi: Float, pj: Float): Float {
    val lo = sx(0f, MAP_J) + CW / 2f - 10f
    val hi = sx(MAP_I, 0f) - CW / 2f + 10f
    return sx(pi, pj).coerceIn(lo, hi)
}

/** LPC 帧按脚底锚点画进低分辨率画布，2:1 下采样，关过滤保持像素 */
internal fun actor(
    c: Canvas,
    paint: Paint,
    rect: Rect,
    idle: LpcSheet,
    walk: LpcSheet,
    i: Float,
    j: Float,
    tick: Int,
    moving: Boolean,
    facing: Facing,
    dim: Boolean = false,
    sit: LpcSheet? = null
) {
    val x = sx(i, j)
    val y = sy(i, j)
    val sheet = if (sit != null) sit else if (moving) walk else idle
    val col = when {
        sit != null -> 0                              // 坐姿只有一帧，别抖
        moving -> (tick / 5) % sheet.cols
        else -> (tick / 30) % sheet.cols
    }
    val row = when (facing) {
        Facing.UP -> 0
        Facing.LEFT -> 1
        Facing.DOWN -> 2
        Facing.RIGHT -> 3
    }
    rect.set(col * 64, row * 64, col * 64 + 64, row * 64 + 64)
    val top = (y - ACTOR * 0.97f).toInt()
    c.drawBitmap(
        sheet.image.asAndroidBitmap(),
        rect,
        Rect((x - ACTOR / 2f).toInt(), top, (x + ACTOR / 2f).toInt(), top + ACTOR.toInt()),
        if (dim) dimPaint else paint
    )
}
