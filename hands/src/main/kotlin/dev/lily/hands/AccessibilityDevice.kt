package dev.lily.hands

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.view.accessibility.AccessibilityWindowInfo
import dev.lily.api.Action
import dev.lily.api.ActionResult
import dev.lily.api.AppInfo
import dev.lily.api.Device
import dev.lily.api.Point
import dev.lily.api.ScreenState
import dev.lily.api.ScrollDirection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executor
import kotlin.coroutines.resume

/** Thrown by [AccessibilityDevice.observe] while the accessibility service is not enabled. */
class ServiceNotConnectedException : IllegalStateException(AccessibilityDevice.NOT_CONNECTED)

/**
 * [Device] backed by [LilyAccessibilityService].
 *
 * @param serviceProvider returns the connected service or null; usually `{ LilyAccessibilityService.instance.value }`.
 * @param context any context (the application context is fine); used for package queries and as fallback for starting activities.
 * @param maxNodes cap of the compact node list.
 * @param settleDelayMs pause after every action so the UI can react before the next observation.
 * @param overlay when set, it is hidden during screenshots and dispatched touch gestures.
 */
class AccessibilityDevice(
    private val serviceProvider: () -> LilyAccessibilityService?,
    context: Context,
    private val maxNodes: Int = NodeCompactor.DEFAULT_MAX_NODES,
    private val settleDelayMs: Long = 600,
    var overlay: StatusOverlay? = null,
) : Device {

    private val appContext: Context = context.applicationContext ?: context
    private val compactor = NodeCompactor(maxNodes = maxNodes)
    private val mutex = Mutex()

    /**
     * 用户按下悬浮窗的「暂停」后，下一次观察和下一步动作都在这里停住；
     * 停止信号一到就放行并抛出取消，让任务立刻收尾，不再多截一张图、多问一次模型。
     */
    val pauseGate = PauseGate()

    /** id -> node of the latest observation, for actions that name a nodeId. Guarded by [mutex]. */
    private var latestNodes: List<CompactNode<AccessibilityNodeInfo>> = emptyList()
    private var lastScreenshotAt = 0L

    // ---------------------------------------------------------------- observe

    override suspend fun observe(): ScreenState {
        pauseGate.awaitPass()
        if (pauseGate.stopped()) throw CancellationException(STOPPED)
        return mutex.withLock {
            val service = serviceProvider() ?: throw ServiceNotConnectedException()
            // Keep screenshots and node enumeration on the same unobstructed screen. Restoring the
            // pill between them can put its Stop button into the model's node list.
            overlay?.hiddenWhile { observeUnobstructed(service) } ?: observeUnobstructed(service)
        }
    }

    private suspend fun observeUnobstructed(service: LilyAccessibilityService): ScreenState {
        val (w, h) = displaySize(service)
        val shot = captureScreenshot(service)
        val (pkg, nodes) = withContext(Dispatchers.Default) { readNodes(service, w, h) }
        val foreground = service.foreground.value
        return ScreenState(
            screenshotPng = shot.png,
            widthPx = w,
            heightPx = h,
            packageName = pkg ?: foreground?.packageName,
            activityName = foreground?.activityName?.takeIf { pkg == null || foreground.packageName == pkg },
            nodes = nodes,
            secure = shot.secure,
        )
    }

    private class Shot(val png: ByteArray?, val secure: Boolean)

    private suspend fun captureScreenshot(service: LilyAccessibilityService): Shot {
        repeat(SCREENSHOT_ATTEMPTS) {
            // Android allows one takeScreenshot per second per service.
            val wait = lastScreenshotAt + SCREENSHOT_INTERVAL_MS - SystemClock.uptimeMillis()
            if (wait > 0) delay(wait)
            val result = takeScreenshot(service)
            lastScreenshotAt = SystemClock.uptimeMillis()
            when (result) {
                is RawShot.Ok -> return withContext(Dispatchers.Default) { encode(result.bitmap) }
                is RawShot.Failed -> when (result.code) {
                    AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT -> Unit // retry after the interval
                    AccessibilityService.ERROR_TAKE_SCREENSHOT_SECURE_WINDOW -> return Shot(null, secure = true)
                    else -> {
                        Log.w(TAG, "takeScreenshot failed: ${result.code}")
                        return Shot(null, secure = false)
                    }
                }
            }
        }
        return Shot(null, secure = false)
    }

    private sealed class RawShot {
        class Ok(val bitmap: Bitmap) : RawShot()
        class Failed(val code: Int) : RawShot()
    }

    private suspend fun takeScreenshot(service: LilyAccessibilityService): RawShot =
        suspendCancellableCoroutine { cont ->
            val direct = Executor { it.run() }
            try {
                service.takeScreenshot(Display.DEFAULT_DISPLAY, direct, object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                        val buffer = result.hardwareBuffer
                        val bitmap = try {
                            Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)?.let { hw ->
                                hw.copy(Bitmap.Config.ARGB_8888, false).also { hw.recycle() }
                            }
                        } finally {
                            buffer.close()
                        }
                        if (cont.isActive) {
                            cont.resume(if (bitmap != null) RawShot.Ok(bitmap) else RawShot.Failed(AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR))
                        } else {
                            bitmap?.recycle()
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        if (cont.isActive) cont.resume(RawShot.Failed(errorCode))
                    }
                })
            } catch (e: RuntimeException) {
                Log.w(TAG, "takeScreenshot threw", e)
                if (cont.isActive) cont.resume(RawShot.Failed(AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR))
            }
        }

    private fun encode(full: Bitmap): Shot {
        try {
            val (tw, th) = ScreenshotScaling.targetSize(full.width, full.height)
            val scaled = if (tw == full.width && th == full.height) full else Bitmap.createScaledBitmap(full, tw, th, true)
            try {
                val pixels = IntArray(scaled.width * scaled.height)
                scaled.getPixels(pixels, 0, scaled.width, 0, 0, scaled.width, scaled.height)
                // Android 11-13 return secure windows as black frames instead of failing.
                if (ScreenshotScaling.looksAllBlack(pixels, scaled.width, scaled.height)) return Shot(null, secure = true)
                val out = ByteArrayOutputStream(256 * 1024)
                scaled.compress(Bitmap.CompressFormat.PNG, 100, out)
                return Shot(out.toByteArray(), secure = false)
            } finally {
                if (scaled !== full) scaled.recycle()
            }
        } finally {
            full.recycle()
        }
    }

    /** Reads the compact node list and the active package; replaces [latestNodes]. Caller holds [mutex]. */
    private fun readNodes(service: LilyAccessibilityService, w: Int, h: Int): Pair<String?, List<dev.lily.api.UiNode>> {
        val roots = collectRoots(service)
        val pkg = roots.firstOrNull()?.packageName?.toString()
        val kept = compactor.compact(roots, AccessibilityNodeTree, w, h)
        // Children not kept were released by the compactor; release roots not kept (identity, not equals()).
        roots.forEach { root -> if (kept.none { it.source === root }) AccessibilityNodeTree.recycleCompat(root) }
        val previous = latestNodes
        latestNodes = kept
        previous.forEach { AccessibilityNodeTree.recycleCompat(it.source) }
        return pkg to kept.map { it.ui }
    }

    /** Active window first, then other application windows (dialogs, popups) top-down. Skips the IME and overlays. */
    private fun collectRoots(service: LilyAccessibilityService): List<AccessibilityNodeInfo> {
        val roots = ArrayList<AccessibilityNodeInfo>()
        val windows = runCatching { service.windows }.getOrDefault(emptyList())
        val activeRoot = service.rootInActiveWindow
        val activeWindow = activeRoot?.let { root -> windows.firstOrNull { it.id == root.windowId } }
        val active = if (activeWindow != null &&
            activeWindow.type != AccessibilityWindowInfo.TYPE_APPLICATION &&
            activeWindow.type != AccessibilityWindowInfo.TYPE_SYSTEM
        ) {
            AccessibilityNodeTree.recycleCompat(activeRoot)
            null
        } else activeRoot
        if (active != null) roots += active
        for (window in windows.sortedByDescending { it.layer }) {
            if (window.type != AccessibilityWindowInfo.TYPE_APPLICATION && window.type != AccessibilityWindowInfo.TYPE_SYSTEM) continue
            if (active != null && window.id == active.windowId) continue
            // System windows: only permission/system dialogs, not the status or navigation bar.
            if (window.type == AccessibilityWindowInfo.TYPE_SYSTEM && !window.isFocused) continue
            window.root?.let { roots += it }
        }
        return roots
    }

    @Suppress("DEPRECATION")
    private fun displaySize(service: Context): Pair<Int, Int> {
        val display = service.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val metrics = DisplayMetrics()
        display.getRealMetrics(metrics)
        return metrics.widthPixels to metrics.heightPixels
    }

    // ---------------------------------------------------------------- perform

    override suspend fun perform(action: Action): ActionResult {
        if (action is Action.AskUser || action is Action.Finish) return ActionResult(false, "not a device action")
        val service = serviceProvider() ?: return ActionResult(false, NOT_CONNECTED)
        pauseGate.awaitPass()
        if (pauseGate.stopped()) throw CancellationException(STOPPED)
        val result = try {
            mutex.withLock { execute(service, action) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "action failed: $action", e)
            ActionResult(false, e.message ?: e.javaClass.simpleName)
        }
        if (action !is Action.Wait && settleDelayMs > 0) delay(settleDelayMs)
        return result
    }

    private suspend fun execute(service: LilyAccessibilityService, action: Action): ActionResult = when (action) {
        is Action.Tap -> press(service, action.nodeId, action.point, long = false, durationMs = TAP_MS)
        is Action.LongPress -> press(service, action.nodeId, action.point, long = true, durationMs = action.durationMs.coerceIn(400, 5000))
        is Action.Swipe -> {
            val (w, h) = displaySize(service)
            val (x1, y1) = Coordinates.denormalize(action.from, w, h)
            val (x2, y2) = Coordinates.denormalize(action.to, w, h)
            val path = Path().apply { moveTo(x1, y1); lineTo(x2, y2) }
            gestureResult(service, path, action.durationMs.coerceIn(50, 5000), "swipe")
        }
        is Action.TypeText -> typeText(service, action)
        is Action.Scroll -> scroll(service, action)
        is Action.ScrollTo -> scrollTo(service, action)
        is Action.Back -> global(service, AccessibilityService.GLOBAL_ACTION_BACK, "back")
        is Action.Home -> global(service, AccessibilityService.GLOBAL_ACTION_HOME, "home")
        is Action.LaunchApp -> launch(service, action.packageName)
        is Action.OpenDeeplink -> deeplink(service, action)
        is Action.Wait -> {
            delay(action.millis.coerceIn(0, MAX_WAIT_MS))
            ActionResult(true)
        }
        is Action.AskUser, is Action.Finish -> ActionResult(false, "not a device action")
    }

    private suspend fun press(service: LilyAccessibilityService, nodeId: Int?, point: Point?, long: Boolean, durationMs: Long): ActionResult {
        val entry = nodeId?.let { latestNodes.getOrNull(it) }
        if (nodeId != null && entry == null && point == null) return ActionResult(false, "unknown nodeId $nodeId")
        if (entry != null) {
            val node = entry.source
            val fresh = runCatching { node.refresh() }.getOrDefault(false)
            val canAct = if (long) node.isLongClickable else node.isClickable
            if (fresh && canAct) {
                val id = if (long) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
                if (node.performAction(id)) return ActionResult(true, "${if (long) "long_click" else "click"} node $nodeId")
            }
            // Not clickable itself (text inside a clickable parent), stale, or refused: press its center.
            val rect = if (fresh) AccessibilityNodeTree.facts(node).boundsPx else entry.boundsPx
            return pressAt(service, rect.centerX, rect.centerY, durationMs, "node $nodeId")
        }
        val p = point ?: return ActionResult(false, "tap needs nodeId or point")
        val (w, h) = displaySize(service)
        val (x, y) = Coordinates.denormalize(p, w, h)
        // 归一化坐标和实际像素都记进结果，测失败时能分清是模型落点偏了还是手势没派发出去。
        return pressAt(service, x, y, durationMs, "(${p.x},${p.y})->px(${x.toInt()},${y.toInt()})")
    }

    private suspend fun pressAt(service: LilyAccessibilityService, x: Float, y: Float, durationMs: Long, what: String): ActionResult {
        // 只有一个点的 Path 在部分定制 ROM 上不会被当成点击：给 1px 位移让路径有长度，落点几乎不变。
        val path = Path().apply {
            moveTo(x, y)
            lineTo(x + 1f, y)
        }
        return gestureResult(service, path, durationMs, "press $what")
    }

    // ---------------------------------------------------------------- scrolling

    private suspend fun scroll(service: LilyAccessibilityService, action: Action.Scroll): ActionResult {
        val pages = action.pages.coerceIn(1, MAX_SCROLL_PAGES)
        var moved = 0
        for (i in 0 until pages) {
            if (!scrollOnce(service, action.nodeId, action.direction)) break
            moved++
            delay(SCROLL_SETTLE_MS)
        }
        return if (moved > 0) {
            ActionResult(true, "scroll ${action.direction.name.lowercase()} x$moved")
        } else {
            ActionResult(false, "没有可以继续滚动的内容")
        }
    }

    /** 滑到某个节点：按文字一屏一屏找，找到并且已经露在屏幕上才算完成。 */
    private suspend fun scrollTo(service: LilyAccessibilityService, action: Action.ScrollTo): ActionResult {
        val label = action.text?.trim()?.takeIf { it.isNotEmpty() }
            ?: action.nodeId?.let { id -> latestNodes.getOrNull(id)?.let { it.ui.text ?: it.ui.description } }
            ?: action.target?.trim()?.takeIf { it.isNotEmpty() }
            ?: return ActionResult(false, "scroll_to 需要 text 或 nodeId")
        val max = action.maxScrolls.coerceIn(1, MAX_SCROLL_TO)
        var moved = 0
        repeat(max) {
            foundOnScreen(service, label)?.let { (found, onScreen) ->
                AccessibilityNodeTree.recycleCompat(found)
                if (onScreen) return ActionResult(true, "found \"$label\"")
            }
            if (!scrollOnce(service, null, action.direction)) return@repeat
            moved++
            delay(SCROLL_SETTLE_MS)
        }
        // 最后一屏滚完也要看一眼。
        foundOnScreen(service, label)?.let { (found, onScreen) ->
            AccessibilityNodeTree.recycleCompat(found)
            if (onScreen) return ActionResult(true, "found \"$label\"")
        }
        return ActionResult(false, if (moved > 0) "滑了几屏也没找到「$label」" else "没有滑到「$label」")
    }

    /** 一次翻页：先让可滚动节点自己滚（比坐标手势稳），不行再退回手势。 */
    private suspend fun scrollOnce(service: LilyAccessibilityService, nodeId: Int?, direction: ScrollDirection): Boolean {
        var viewport: PxRect? = null
        val entry = nodeId?.let { latestNodes.getOrNull(it) }
        if (nodeId == null || entry != null) {
            var scrollable: AccessibilityNodeInfo? = null
            var owns = false
            if (entry == null) {
                scrollable = largestScrollable(direction)
                // latestNodes 里的节点归设备管，这里不回收。
                owns = false
            } else {
                viewport = entry.boundsPx
                runCatching { entry.source.refresh() }
                if (runCatching { entry.source.isScrollable }.getOrDefault(false)) {
                    scrollable = entry.source
                } else {
                    scrollable = scrollableAncestor(entry.source)
                    owns = scrollable != null
                }
            }
            if (scrollable != null && !owns) {
                // latestNodes 里的节点不归这里回收，直接用。
                val target = scrollable
                runCatching { target.refresh() }
                val actionId = scrollAction(direction)
                if (actionId != null && runCatching { target.performAction(actionId) }.getOrDefault(false)) return true
                viewport = runCatching { AccessibilityNodeTree.facts(target).boundsPx }.getOrNull() ?: viewport
            } else if (scrollable != null) {
                val target = scrollable
                runCatching { target.refresh() }
                viewport = runCatching { AccessibilityNodeTree.facts(target).boundsPx }.getOrNull() ?: viewport
                val actionId = scrollAction(direction)
                val ok = actionId != null && runCatching { target.performAction(actionId) }.getOrDefault(false)
                AccessibilityNodeTree.recycleCompat(target)
                if (ok) return true
            }
        }
        return gestureScroll(service, viewport ?: displayRect(service), direction)
    }

    private fun scrollAction(direction: ScrollDirection): Int? = when (direction) {
        ScrollDirection.DOWN -> AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        ScrollDirection.UP -> AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        // 横滑用坐标手势，避开不同 SDK 上 ACTION_SCROLL_LEFT/RIGHT 的语义差异。
        ScrollDirection.LEFT, ScrollDirection.RIGHT -> null
    }

    /** 屏幕上最大的可滚动区域；上下滑时优先竖长的那块，左右滑时优先横长的那块。 */
    private fun largestScrollable(direction: ScrollDirection): AccessibilityNodeInfo? {
        val vertical = direction == ScrollDirection.UP || direction == ScrollDirection.DOWN
        val candidates = latestNodes.filter { it.ui.scrollable }
        val shaped = candidates.filter {
            val r = it.boundsPx
            if (vertical) r.height >= r.width else r.width > r.height
        }.ifEmpty { candidates }
        val best = shaped.maxByOrNull { it.boundsPx.width.toLong() * it.boundsPx.height } ?: return null
        return best.source.takeIf { runCatching { it.refresh() }.getOrDefault(false) }
    }

    /** 节点自己不能滚时，往上找最近的可滚动容器；返回的节点由调用方回收。 */
    private fun scrollableAncestor(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var current = runCatching { node.parent }.getOrNull()
        var depth = 0
        while (current != null) {
            val here = current
            if (depth++ >= MAX_SCROLL_DEPTH) {
                AccessibilityNodeTree.recycleCompat(here)
                return null
            }
            if (runCatching { here.isScrollable }.getOrDefault(false)) return here
            val parent = runCatching { here.parent }.getOrNull()
            AccessibilityNodeTree.recycleCompat(here)
            current = parent
        }
        return null
    }

    /** 用文字在无障碍树里找节点；返回节点和它是否已经整块露在屏幕上。 */
    private fun foundOnScreen(service: LilyAccessibilityService, label: String): Pair<AccessibilityNodeInfo, Boolean>? {
        val (w, h) = displaySize(service)
        val hits: List<AccessibilityNodeInfo> = findTextNodes(service, label)
        var best: AccessibilityNodeInfo? = null
        var bestArea = Long.MAX_VALUE
        var bestOnScreen = false
        for (node in hits) {
            if (!runCatching { node.isVisibleToUser }.getOrDefault(false)) {
                AccessibilityNodeTree.recycleCompat(node)
                continue
            }
            val rect = runCatching { AccessibilityNodeTree.facts(node).boundsPx }.getOrNull()
            val onScreen = rect != null && rect.centerX in 0f..w.toFloat() && rect.centerY in 0f..h.toFloat()
            val area = rect?.let { it.width.toLong() * it.height } ?: Long.MAX_VALUE
            if (best == null || (onScreen && !bestOnScreen) || (onScreen == bestOnScreen && area < bestArea)) {
                AccessibilityNodeTree.recycleCompat(best)
                best = node
                bestArea = area
                bestOnScreen = onScreen
            } else {
                AccessibilityNodeTree.recycleCompat(node)
            }
        }
        return best?.let { it to bestOnScreen }
    }

    /**
     * 按文字在各窗口的根节点里找。服务本身不公开按文字查找，只有节点上有；窗口根（含弹窗）
     * 用完即回收，返回的命中节点由调用方负责回收。
     */
    private fun findTextNodes(service: LilyAccessibilityService, label: String): List<AccessibilityNodeInfo> {
        val roots = collectRoots(service)
        val hits = ArrayList<AccessibilityNodeInfo>()
        try {
            for (root in roots) {
                runCatching { root.findAccessibilityNodeInfosByText(label) }
                    .getOrNull()
                    ?.let { hits.addAll(it) }
            }
        } finally {
            // 命中里可能就有根节点本身，那种交给调用方回收，避免重复回收。
            roots.forEach { root -> if (hits.none { it === root }) AccessibilityNodeTree.recycleCompat(root) }
        }
        return hits
    }

    private suspend fun gestureScroll(service: LilyAccessibilityService, rect: PxRect, direction: ScrollDirection): Boolean {
        val (w, h) = displaySize(service)
        val left = rect.left.coerceIn(0, (w - 1).coerceAtLeast(0))
        val right = rect.right.coerceIn(left + 1, w)
        val top = rect.top.coerceIn(0, (h - 1).coerceAtLeast(0))
        val bottom = rect.bottom.coerceIn(top + 1, h)
        val cx = (left + right) / 2f
        val cy = (top + bottom) / 2f
        val dx = ((right - left) * 0.35f).coerceAtLeast(1f)
        val dy = ((bottom - top) * 0.35f).coerceAtLeast(1f)
        val stroke = when (direction) {
            // 手指上滑 = 往下看后面的内容。
            ScrollDirection.DOWN -> Stroke(cx, bottom - dy, cx, top + dy)
            ScrollDirection.UP -> Stroke(cx, top + dy, cx, bottom - dy)
            // 手指右滑 = 往回看左边的列。
            ScrollDirection.LEFT -> Stroke(left + dx, cy, right - dx, cy)
            ScrollDirection.RIGHT -> Stroke(right - dx, cy, left + dx, cy)
        }
        val path = Path().apply { moveTo(stroke.x1, stroke.y1); lineTo(stroke.x2, stroke.y2) }
        return gestureResult(service, path, SCROLL_GESTURE_MS, "scroll").ok
    }

    private fun displayRect(service: Context): PxRect {
        val (w, h) = displaySize(service)
        return PxRect(0, 0, w, h)
    }

    private data class Stroke(val x1: Float, val y1: Float, val x2: Float, val y2: Float)

    private suspend fun gestureResult(service: LilyAccessibilityService, path: Path, durationMs: Long, what: String): ActionResult {
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs))
            .build()
        // Screenshots omit the status pill. Keep the same touch surface while dispatching:
        // otherwise a top-of-screen tap can hit our Stop button instead of the app underneath.
        val completed = overlay?.hiddenWhile { dispatch(service, gesture) } ?: dispatch(service, gesture)
        return if (completed) ActionResult(true, what) else ActionResult(false, "$what: gesture cancelled")
    }

    private suspend fun dispatch(service: AccessibilityService, gesture: GestureDescription): Boolean =
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { cont ->
                val callback = object : AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(false)
                    }
                }
                if (!service.dispatchGesture(gesture, callback, null) && cont.isActive) cont.resume(false)
            }
        }

    private suspend fun typeText(service: LilyAccessibilityService, action: Action.TypeText): ActionResult {
        var target: AccessibilityNodeInfo? = null
        val nodeId = action.nodeId
        if (nodeId != null) {
            val entry = latestNodes.getOrNull(nodeId) ?: return ActionResult(false, "unknown nodeId $nodeId")
            val node = entry.source
            if (runCatching { node.refresh() }.getOrDefault(false) && node.isEditable) {
                target = node
            } else {
                // Focus the field first (search bars often are a clickable placeholder that opens the real input).
                press(service, nodeId, null, long = false, durationMs = TAP_MS)
                delay(FOCUS_DELAY_MS)
            }
        }
        val focused = if (target == null) service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) else null
        val node = target ?: focused?.takeIf { it.isEditable }
            ?: return ActionResult(false, "no editable field focused").also { AccessibilityNodeTree.recycleCompat(focused) }
        try {
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, action.text)
            }
            if (!node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return ActionResult(false, "set text refused")
            if (action.submit) {
                delay(SUBMIT_DELAY_MS)
                if (!node.performAction(AccessibilityAction.ACTION_IME_ENTER.id)) return ActionResult(false, "text set, but IME enter refused")
            }
            return ActionResult(true, if (action.submit) "typed and submitted" else "typed")
        } finally {
            if (node === focused) AccessibilityNodeTree.recycleCompat(focused)
        }
    }

    private fun global(service: AccessibilityService, id: Int, what: String): ActionResult =
        if (service.performGlobalAction(id)) ActionResult(true, what) else ActionResult(false, "$what refused")

    private fun launch(service: LilyAccessibilityService, packageName: String): ActionResult {
        val intent = appContext.packageManager.getLaunchIntentForPackage(packageName)
            ?: return ActionResult(false, "未找到应用 $packageName")
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return start(service, intent, "launched $packageName")
    }

    private fun deeplink(service: LilyAccessibilityService, action: Action.OpenDeeplink): ActionResult {
        val uri = runCatching { Uri.parse(action.uri) }.getOrNull()
        if (uri?.scheme.isNullOrEmpty()) return ActionResult(false, "invalid uri ${action.uri}")
        val intent = try {
            AppLinks.intentFor(uri!!) ?: Intent(Intent.ACTION_VIEW, uri)
        } catch (e: IllegalArgumentException) {
            return ActionResult(false, e.message)
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        action.packageName?.let { intent.setPackage(it) }
        return start(service, intent, "opened ${action.uri}")
    }

    /** Starts from the service context: an app bound as an accessibility service may start activities from the background. */
    private fun start(service: Context, intent: Intent, ok: String): ActionResult = try {
        service.startActivity(intent)
        ActionResult(true, ok)
    } catch (e: ActivityNotFoundException) {
        ActionResult(false, "no app can open it: ${e.message}")
    } catch (e: SecurityException) {
        ActionResult(false, "not allowed: ${e.message}")
    }

    // ---------------------------------------------------------------- apps

    override suspend fun installedApps(): List<AppInfo> = withContext(Dispatchers.IO) {
        val pm = appContext.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        @Suppress("DEPRECATION")
        pm.queryIntentActivities(intent, 0)
            .mapNotNull { info ->
                val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                AppInfo(pkg, info.loadLabel(pm).toString().ifBlank { pkg })
            }
            .distinctBy { it.packageName }
            .sortedBy { it.label }
    }

    companion object {
        const val NOT_CONNECTED = "无障碍服务未开启"
        const val STOPPED = "已停止"
        private const val TAG = "Lily"
        private const val SCREENSHOT_INTERVAL_MS = 1050L
        private const val SCREENSHOT_ATTEMPTS = 3
        private const val TAP_MS = 60L
        private const val FOCUS_DELAY_MS = 400L
        private const val SUBMIT_DELAY_MS = 150L
        private const val MAX_WAIT_MS = 30_000L
        private const val SCROLL_SETTLE_MS = 350L
        private const val SCROLL_GESTURE_MS = 350L
        private const val MAX_SCROLL_PAGES = 3
        private const val MAX_SCROLL_TO = 10
        private const val MAX_SCROLL_DEPTH = 12
    }
}
