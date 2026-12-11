package dev.lily.app.world

import android.app.Activity
import android.graphics.Canvas
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
import android.view.View
import android.view.WindowManager
import dev.lily.app.world.model.Axis
import dev.lily.app.world.model.Building
import dev.lily.app.world.model.FloorArea
import dev.lily.app.world.model.FloorKind
import dev.lily.app.world.model.FurnitureInstance
import dev.lily.app.world.model.RoofKind
import dev.lily.app.world.model.Rotation
import dev.lily.app.world.model.TerrainCell
import dev.lily.app.world.model.TerrainKind
import dev.lily.app.world.model.WallKind
import dev.lily.app.world.model.WallSegment
import dev.lily.app.world.model.WorldBounds
import dev.lily.app.world.model.WorldState
import dev.lily.app.world.render.ActorDraw
import dev.lily.app.world.render.BakeCache
import dev.lily.app.world.render.Camera
import dev.lily.app.world.render.DayPhase
import dev.lily.app.world.render.Daylight
import dev.lily.app.world.render.FacingDraw
import dev.lily.app.world.render.FrameRenderer
import dev.lily.app.world.render.Pose
import java.io.File

/**
 * Task 2.5 的真机帧率探针（只进 debug 包）。
 *
 * 用一块「家具密集」的测试世界跑真实渲染：角色沿街绕圈走，镜头固定，
 * 每帧只做 `FrameRenderer.draw`。每 5 秒往 logcat 打一行 LilyFps 统计，
 * 2 分钟后打总账。退到后台会停掉，回来再接着数，用来验证后台不渲染。
 *
 * 用法：`adb shell am start -n dev.lily.app/.world.FpsProbeActivity`
 */
class FpsProbeActivity : Activity(), Choreographer.FrameCallback {

    private val renderer = FrameRenderer(BakeCache())
    private lateinit var world: WorldState
    private lateinit var stage: ProbeView

    private var running = false
    private var startedAt = 0L
    private var lastFrameAt = 0L
    private var windowStart = 0L
    private var windowFrames = 0
    private var windowDrawMs = 0.0
    private var windowSlow = 0

    private var totalFrames = 0
    private val intervals = ArrayList<Long>(8_000)
    private val drawTimes = ArrayList<Long>(8_000)
    private var framesWhenPaused = -1
    private var pausedAt = 0L
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var outFile: File

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        outFile = File(getExternalFilesDir(null) ?: filesDir, "fps-probe.txt")
        outFile.writeText("")
        world = denseWorld()
        handler.postDelayed({ runCatching { report() } }, RUN_MS)
        stage = ProbeView()
        setContentView(stage)
    }

    override fun onResume() {
        super.onResume()
        if (framesWhenPaused >= 0) {
            val away = (SystemClock.elapsedRealtime() - pausedAt) / 1000
            write("RESUME 后台 $away 秒，暂停时 $framesWhenPaused 帧，回来时 $totalFrames 帧，后台新增 ${totalFrames - framesWhenPaused} 帧")
        }
        running = true
        if (startedAt == 0L) {
            startedAt = SystemClock.elapsedRealtime()
            windowStart = startedAt
            write("START 世界 ${world.bounds.widthM}×${world.bounds.depthM} 米，家具 ${world.furniture.size} 件，墙 ${world.walls.size} 段")
        }
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun onPause() {
        running = false
        Choreographer.getInstance().removeFrameCallback(this)
        framesWhenPaused = totalFrames
        pausedAt = SystemClock.elapsedRealtime()
        write("PAUSE 已画 $totalFrames 帧")
        super.onPause()
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (!running) return
        stage.invalidate()
        Choreographer.getInstance().postFrameCallback(this)
    }

    /** 每帧统计：帧间隔 + 这一帧 draw 花了多久 */
    private fun onFrameDrawn(drawNanos: Long) {
        val now = SystemClock.elapsedRealtime()
        if (lastFrameAt != 0L) intervals.add(now - lastFrameAt)
        lastFrameAt = now
        drawTimes.add(drawNanos / 1_000_000)
        totalFrames++
        windowFrames++
        windowDrawMs += drawNanos / 1_000_000.0
        if (now - windowStart >= 5_000) {
            val avgDraw = if (windowFrames > 0) windowDrawMs / windowFrames else 0.0
            write(
                "WINDOW ${(now - startedAt) / 1000}s 帧 $windowFrames 平均帧间隔 " +
                    "%.1fms 平均 draw %.2fms".format(
                        if (windowFrames > 0) 5_000.0 / windowFrames else 0.0,
                        avgDraw,
                    ),
            )
            windowStart = now
            windowFrames = 0
            windowDrawMs = 0.0
            windowSlow = 0
        }
        if (now - startedAt >= RUN_MS) report()
    }

    private fun report() {
        running = false
        Choreographer.getInstance().removeFrameCallback(this)
        val sorted = intervals.sorted()
        fun pct(p: Double): Long = if (sorted.isEmpty()) 0 else sorted[(sorted.size * p).toInt().coerceIn(0, sorted.size - 1)]
        val avg = if (sorted.isEmpty()) 0.0 else sorted.average()
        val worst = sorted.lastOrNull() ?: 0
        val over24 = sorted.count { it > 24 }
        val draws = drawTimes.sorted()
        val drawAvg = if (draws.isEmpty()) 0.0 else draws.average()
        val drawP95 = if (draws.isEmpty()) 0 else draws[(draws.size * 0.95).toInt().coerceIn(0, draws.size - 1)]
        write(
            "SUMMARY 总帧 $totalFrames 时长 ${(SystemClock.elapsedRealtime() - startedAt) / 1000}s " +
                "平均帧间隔 %.2fms（≈%.1f fps） P50=%dms P95=%dms 最差=%dms 超过24ms帧数=$over24 " +
                "draw 平均 %.2fms P95=%dms".format(
                    avg, if (avg > 0) 1000.0 / avg else 0.0, pct(0.5), pct(0.95), worst, drawAvg, drawP95,
                ),
        )
    }

    inner class ProbeView : View(this@FpsProbeActivity) {
        private var t0 = 0L
        override fun onDraw(canvas: Canvas) {
            t0 = System.nanoTime()
            try {
                drawFrame(canvas, SystemClock.elapsedRealtime())
            } catch (t: Throwable) {
                write("ERROR ${t.javaClass.simpleName}: ${t.message}")
                running = false
            }
        }

        private fun drawFrame(canvas: Canvas, now: Long) {
            val t = (now - startedAt) / 1000.0
            // 角色沿一条环线走，位置一直在变，深度排序和遮挡每帧都要重算
            val i = 10f + 2.2f * kotlin.math.cos(t * 0.35).toFloat()
            val j = 10f + 2.2f * kotlin.math.sin(t * 0.35).toFloat()
            val actor = ActorDraw(
                id = "lily",
                i = i,
                j = j,
                facing = if (kotlin.math.sin(t * 0.35) > 0) FacingDraw.SOUTH else FacingDraw.NORTH,
                pose = Pose.WALK,
                frame = (t * 8).toInt() % 4,
            )
            val phase = Daylight.phaseAt(12f)
            renderer.draw(
                canvas,
                width.toFloat(),
                height.toFloat(),
                world,
                Camera(10f, 10f, zoom = width / 1080f),
                phase,
                listOf(actor),
            )
            onFrameDrawn(System.nanoTime() - t0)
        }
    }

    /**
     * 一块刻意做密的世界：4 栋房子 + 一堆家具 + 路灯和树。
     * 数字只用来做「最坏情况」参考，不代表空场景的帧率。
     */
    private fun denseWorld(): WorldState {
        val terrain = ArrayList<TerrainCell>()
        for (x in 0 until 24) for (y in 0 until 24) {
            when {
                y in 10..11 || x in 10..11 -> terrain.add(TerrainCell(x, y, TerrainKind.ROAD))
                y == 12 -> terrain.add(TerrainCell(x, y, TerrainKind.PAVING))
            }
        }
        val walls = ArrayList<WallSegment>()
        val floors = ArrayList<FloorArea>()
        val buildings = ArrayList<Building>()
        class Room(val id: String, val x: Float, val y: Float, val s: Float)
        val rooms = listOf(
            Room("b1", 4f, 5f, 6f),
            Room("b2", 14f, 5f, 5f),
            Room("b3", 4f, 14f, 5f),
            Room("b4", 14f, 14f, 6f),
        )
        rooms.forEachIndexed { idx, room ->
            val id = room.id
            val x = room.x
            val y = room.y
            val s = room.s
            buildings.add(
                Building(id, x, y, s, s, 2.6f, if (idx % 2 == 0) RoofKind.PITCHED else RoofKind.FLAT),
            )
            floors.add(FloorArea("f-$id", x, y, s, s, FloorKind.WOOD))
            walls.add(WallSegment("$id-n", x, y, s, Axis.X, WallKind.SOLID))
            walls.add(WallSegment("$id-s", x, y + s, s * 0.45f, Axis.X, WallKind.DOORWAY))
            walls.add(WallSegment("$id-s2", x + s * 0.45f, y + s, s * 0.55f, Axis.X, WallKind.SOLID))
            walls.add(WallSegment("$id-w", x, y, s, Axis.Y, WallKind.WINDOW))
            walls.add(WallSegment("$id-e", x + s, y, s, Axis.Y, WallKind.SOLID))
        }

        val furniture = ArrayList<FurnitureInstance>()
        var n = 0
        val ids = listOf(
            "bed-single", "table-dining", "chair-wood", "sofa-two", "cabinet-tall",
            "desk", "bookshelf", "rug", "plant", "lamp-floor",
        )
        rooms.forEach { room ->
            val id = room.id
            val x = room.x
            val y = room.y
            val s = room.s
            var k = 0
            for (dx in 0 until 2) for (dy in 0 until 3) {
                val cid = ids[(idx0(id) + k) % ids.size]
                furniture.add(
                    FurnitureInstance(
                        id = "f-$id-$k",
                        catalogId = cid,
                        x = x + 0.6f + dx * (s / 2f - 0.4f),
                        y = y + 0.6f + dy * (s / 3f),
                        rotation = if (k % 2 == 0) Rotation.R0 else Rotation.R180,
                    ),
                )
                k++
                n++
            }
        }
        // 街上的路灯、长椅、树：室外件也一起烘
        for (x in listOf(2f, 8f, 18f, 22f)) {
            furniture.add(FurnitureInstance("lamp-$x", "street-lamp", x, 10.2f))
            furniture.add(FurnitureInstance("bench-$x", "bench", x + 1.5f, 11.6f))
            furniture.add(FurnitureInstance("tree-$x", "tree", x, 13.4f))
        }

        return WorldState(
            bounds = WorldBounds(24f, 24f),
            revision = 1,
            terrain = terrain,
            walls = walls,
            floors = floors,
            buildings = buildings,
            furniture = furniture,
        )
    }

    /** 这台手机的 logcat 读不出来，统计一律落到外部私有目录，adb pull 出来看 */
    private fun write(line: String) {
        runCatching { outFile.appendText(line + "\n") }
    }

    private fun idx0(id: String): Int = when (id) {
        "b1" -> 0
        "b2" -> 3
        "b3" -> 5
        else -> 7
    }

    companion object {
        private const val TAG = "LilyFps"
        private const val RUN_MS = 120_000L
    }
}