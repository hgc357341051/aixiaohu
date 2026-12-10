package com.aixiaohuadb.service.recorder

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.aixiaohuadb.domain.macro.MacroStep
import com.aixiaohuadb.domain.macro.NormPoint
import com.aixiaohuadb.exec.DisplaySize
import com.aixiaohuadb.service.VoiceAccessibilityService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.hypot

/**
 * 无障碍兜底录制器（无 ADB 时使用）。
 *
 * 与旧实现的根本区别：不再「吞掉触摸、抬手后补点」，而是**按下即实时转发**：
 * 1. 真实手指按下 → 录制层立刻变为 NOT_TOUCHABLE，随后用 `willContinue` 笔画把按下、移动、抬起
 *    逐段注入到手指下方的游戏；游戏几乎与手指同步收到触摸；
 * 2. 录制层仍然拿到这一次真实手势（触摸目标在按下时已锁定），据此记录步骤；
 * 3. 暂停 = 录制层不可触摸，触摸直通游戏，不记步。
 *
 * 只记录并转发第一根手指（P0 限制）。
 */
class AccessibilityRecorder(
    private val context: Context,
    private val listener: Listener,
) {
    interface Listener {
        fun onStep(step: MacroStep)
        fun onTick(elapsedMs: Long, stepCount: Int)

        /** 胶囊上的"完成"，由调用方收尾并命名。 */
        fun onFinishRequested()
        fun onCancelRequested()

        /** 录制层不可用时的原因，调用方负责提示。 */
        fun onError(message: String)
    }

    private lateinit var windowManager: WindowManager
    private var service: AccessibilityService? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var overlay: CaptureView? = null
    private var overlayParams: WindowManager.LayoutParams? = null
    private var chip: View? = null
    private var chipParams: WindowManager.LayoutParams? = null
    private var chipFolded = false
    private var chipX = 0
    private var chipY = 0

    private val steps = mutableListOf<MacroStep>()
    private var startedAtMs = 0L

    @Volatile
    private var paused = false
    private var lastEndMs = 0L
    private var ticker: Job? = null
    private var running = false
    private var forwarder: LiveForwarder? = null

    // 当前手势
    private var gestureActive = false
    private var gestureDownAt = 0L
    private val gestureSamples = ArrayList<FloatArray>()

    fun start(): Boolean {
        if (running) return true
        val svc = VoiceAccessibilityService.instance
        if (svc == null) {
            listener.onError("无障碍服务未连接，无法录制")
            return false
        }
        service = svc
        windowManager = svc.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val view = CaptureView(
            context,
            onDown = ::handleDown,
            onMove = ::handleMove,
            onUp = ::handleUp,
        )
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        val added = runCatching { windowManager.addView(view, params) }
        Log.d(TAG, "addView ok=${added.isSuccess} err=${added.exceptionOrNull()?.message}")
        if (added.isFailure) {
            listener.onError("无法添加录制层，请检查无障碍服务是否被系统回收")
            return false
        }
        overlay = view
        overlayParams = params
        steps.clear()
        startedAtMs = SystemClock.uptimeMillis()
        lastEndMs = startedAtMs
        paused = false
        gestureActive = false
        forwarder = LiveForwarder()
        running = true
        showChip()
        ticker = scope.launch {
            while (running) {
                val elapsed = SystemClock.uptimeMillis() - startedAtMs
                updateChip(elapsed, steps.size)
                listener.onTick(elapsed, steps.size)
                delay(500L)
            }
        }
        return true
    }

    /** 结束录制：停止接收触摸并返回已记录步骤。 */
    fun stop(): List<MacroStep> {
        if (!running) return steps.toList()
        teardown()
        return steps.toList()
    }

    fun cancel() {
        teardown()
        steps.clear()
    }

    fun destroy() {
        cancel()
        scope.cancel()
    }

    private fun teardown() {
        running = false
        forwarder?.abort()
        forwarder = null
        removeOverlay()
        removeChip()
        ticker?.cancel()
        ticker = null
    }

    // ---------------- 手势采集 + 实时转发 ----------------

    private fun handleDown(x: Float, y: Float, timeMs: Long) {
        if (!running || paused) return
        gestureActive = true
        gestureDownAt = timeMs
        gestureSamples.clear()
        gestureSamples += floatArrayOf(x, y)
    }

    private fun handleMove(x: Float, y: Float) {
        if (!running || !gestureActive) return
        val last = gestureSamples.lastOrNull()
        if (last == null || hypot((x - last[0]).toDouble(), (y - last[1]).toDouble()) >= 3.0) {
            gestureSamples += floatArrayOf(x, y)
        }
    }

    private fun handleUp(x: Float, y: Float, timeMs: Long) {
        if (!running || !gestureActive) return
        gestureActive = false
        gestureSamples += floatArrayOf(x, y)
        val step = buildStep(timeMs) ?: return
        val gap = (gestureDownAt - lastEndMs).coerceIn(0L, 90_000L)
        // 本库语义：步骤的 delayBeforeMs 在回放时落在「该步之后」，所以这次与上一步的间隔挂在上一步上。
        if (steps.isNotEmpty() && gap > 0) {
            steps[steps.lastIndex] = withDelay(steps.last(), gap)
        }
        lastEndMs = timeMs
        forwarder?.replay(gestureSamples, (timeMs - gestureDownAt).coerceAtLeast(0L))
        steps += step
        listener.onStep(step)
        listener.onTick(SystemClock.uptimeMillis() - startedAtMs, steps.size)
    }

    private fun buildStep(upAtMs: Long): MacroStep? {
        if (gestureSamples.isEmpty()) return null
        val (w, h) = DisplaySize.current(context)
        val sw = w.coerceAtLeast(1).toFloat()
        val sh = h.coerceAtLeast(1).toFloat()
        val start = gestureSamples.first()
        val end = gestureSamples.last()
        val duration = (upAtMs - gestureDownAt).coerceAtLeast(0L).toInt()
        val distance = hypot((end[0] - start[0]).toDouble(), (end[1] - start[1]).toDouble())
        val norm = gestureSamples.map { NormPoint.of(it[0] / sw, it[1] / sh) }
        val tapSlop = dp(12f).toDouble()
        return when {
            distance < tapSlop && duration >= LONG_PRESS_MS -> MacroStep.LongPress(
                x = norm.first().x,
                y = norm.first().y,
                durationMs = duration.coerceIn(MacroStep.MIN_DURATION_MS, MacroStep.MAX_DURATION_MS),
            )

            distance < tapSlop -> MacroStep.Tap(
                x = norm.first().x,
                y = norm.first().y,
                durationMs = duration.coerceIn(MacroStep.MIN_DURATION_MS, 2_000),
            )

            else -> MacroStep.Swipe(
                points = if (norm.size >= 2) norm else listOf(norm.first(), norm.first()),
                durationMs = duration.coerceIn(MacroStep.MIN_DURATION_MS, MacroStep.MAX_DURATION_MS),
            )
        }
    }

    private fun withDelay(step: MacroStep, delayMs: Long): MacroStep = when (step) {
        is MacroStep.Tap -> step.copy(delayBeforeMs = delayMs)
        is MacroStep.Swipe -> step.copy(delayBeforeMs = delayMs)
        is MacroStep.LongPress -> step.copy(delayBeforeMs = delayMs)
        is MacroStep.Wait -> step.copy(delayBeforeMs = delayMs)
    }

    /**
     * 抬手后回放：真实手势结束的瞬间，录制层改为 NOT_TOUCHABLE，再把整段手势（含原始时长与轨迹）
     * 用无障碍注入给游戏。注入期间录制层不可触摸，注入不会命中录制层，也就没有回灌。
     *
     * 为什么不「按下即转发」：手势进行中改 flag 会让系统给录制层发 ACTION_CANCEL，
     * 滑动/长按会被截成一次点击。ADB 旁路采集才是零延迟路径；本通道只作兜底。
     */
    private inner class LiveForwarder {
        private var job: Job? = null

        /** 每次 replay/abort 递增；只有最新一次的收尾才恢复触摸，避免提前把触摸放回录制层。 */
        private var generation = 0

        fun replay(samples: List<FloatArray>, durationMs: Long) {
            if (samples.isEmpty()) return
            val previous = job
            generation++
            val mine = generation
            setTouchable(false)
            val copy = samples.map { it.copyOf() }
            job = scope.launch {
                previous?.join()
                play(copy, durationMs, mine)
            }
        }

        fun abort() {
            job?.cancel()
            job = null
            generation++
        }

        private suspend fun play(samples: List<FloatArray>, durationMs: Long, mine: Int) {
            try {
                val svc = service ?: return
                // 等窗口 flag 生效，否则注入会被录制层吃回
                delay(SETTLE_MS)
                val path = pathOf(samples)
                val duration = durationMs.coerceIn(MIN_REPLAY_MS, GestureDescription.getMaxGestureDuration())
                dispatch(svc, GestureDescription.StrokeDescription(path, 0L, duration))
            } finally {
                withContext(NonCancellable + Dispatchers.Main.immediate) {
                    if (mine == generation) setTouchable(!paused)
                }
            }
        }

        private suspend fun dispatch(
            svc: AccessibilityService,
            stroke: GestureDescription.StrokeDescription,
        ): Boolean = suspendCancellableCoroutine { cont ->
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            val accepted = runCatching {
                svc.dispatchGesture(
                    gesture,
                    object : AccessibilityService.GestureResultCallback() {
                        override fun onCompleted(gestureDescription: GestureDescription?) {
                            if (cont.isActive) cont.resume(true)
                        }

                        override fun onCancelled(gestureDescription: GestureDescription?) {
                            if (cont.isActive) cont.resume(false)
                        }
                    },
                    null,
                )
            }.getOrDefault(false)
            if (!accepted && cont.isActive) cont.resume(false)
        }

        /** 零长度路径部分 ROM 会拒绝，统一补 1px。 */
        private fun pathOf(samples: List<FloatArray>): Path {
            val (w, h) = DisplaySize.current(context)
            val maxX = (w - 1).coerceAtLeast(0).toFloat()
            val maxY = (h - 1).coerceAtLeast(0).toFloat()
            val first = samples.first()
            val sx = first[0].coerceIn(0f, maxX)
            val sy = first[1].coerceIn(0f, maxY)
            val path = Path().apply { moveTo(sx, sy) }
            var drew = false
            samples.drop(1).forEach { p ->
                val x = p[0].coerceIn(0f, maxX)
                val y = p[1].coerceIn(0f, maxY)
                path.lineTo(x, y)
                if (abs(x - sx) >= 1f || abs(y - sy) >= 1f) drew = true
            }
            if (!drew) {
                path.lineTo(if (sx + 1f <= maxX) sx + 1f else sx - 1f, sy)
            }
            return path
        }
    }
    private fun setTouchable(touchable: Boolean) {
        val params = overlayParams ?: return
        val view = overlay ?: return
        params.flags = if (touchable) {
            params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        } else {
            params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    /**
     * 暂停 / 继续录制：暂停时录制层 NOT_TOUCHABLE，触摸直接落到游戏，不记步。
     */
    fun togglePause(): Boolean {
        if (!running) return false
        paused = !paused
        if (paused) forwarder?.abort()
        setTouchable(!paused)
        chip?.findViewWithTag<TextView>("record_pause")?.text = if (paused) "继续" else "暂停"
        chip?.findViewWithTag<TextView>("record_label")?.text =
            if (paused) "⏸ 已暂停 · ${steps.size} 步" else "● 录制中 · ${steps.size} 步"
        return paused
    }

    // ---------------- 录制胶囊 ----------------

    private fun showChip() {
        if (chip != null) return
        val expanded = buildExpandedChipView()
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        val (screenW, _) = DisplaySize.current(context)
        expanded.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        chipX = (screenW - expanded.measuredWidth - dp(8f)).coerceAtLeast(0)
        chipY = dp(96f)
        params.x = chipX
        params.y = chipY
        bindChipDrag(expanded, params)
        val result = runCatching { windowManager.addView(expanded, params) }
        if (result.isSuccess) {
            chip = expanded
            chipParams = params
            chip?.alpha = 0.85f
        } else {
            Log.w(TAG, "chip addView failed: ${result.exceptionOrNull()?.message}")
        }
    }

    private fun toggleChipFold() {
        val old = chip ?: return
        val params = chipParams ?: return
        runCatching { windowManager.removeView(old) }
        chipFolded = !chipFolded
        val next = if (chipFolded) buildFoldedChip() else buildExpandedChipView()
        next.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val (screenW, _) = DisplaySize.current(context)
        chipX = chipX.coerceIn(0, (screenW - next.measuredWidth - dp(8f)).coerceAtLeast(0))
        params.x = chipX
        params.y = chipY
        bindChipDrag(next, params)
        val add = runCatching { windowManager.addView(next, params) }
        if (add.isSuccess) {
            chip = next
            chipParams = params
            chip?.alpha = 0.85f
        } else {
            chipFolded = !chipFolded
            chip = old
            runCatching { windowManager.addView(old, params) }
            Log.w(TAG, "fold restore failed: ${add.exceptionOrNull()?.message}")
        }
    }

    private fun buildFoldedChip(): View = TextView(context).apply {
        text = "●"
        setTextColor(0xFFEF4444.toInt())
        textSize = 18f
        gravity = Gravity.CENTER
        minWidth = dp(44f)
        minHeight = dp(44f)
        isClickable = true
        tag = "record_folded"
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(0xFF0B1220.toInt())
            setStroke(dp(1f), 0xFFEF4444.toInt())
        }
        setOnClickListener { toggleChipFold() }
    }

    private fun buildExpandedChipView(): View {
        fun chipButton(label: String, primary: Boolean, onClick: () -> Unit) = TextView(context).apply {
            text = label
            textSize = 11f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            minWidth = dp(40f)
            minHeight = dp(40f)
            setPadding(dp(6f), 0, dp(6f), 0)
            background = GradientDrawable().apply {
                cornerRadius = dp(12f).toFloat()
                setColor(if (primary) 0xFF17C9A3.toInt() else 0xFF16202E.toInt())
                setStroke(dp(1f), if (primary) 0xFF3DF5C8.toInt() else 0xFF334155.toInt())
            }
            setOnClickListener { onClick() }
        }

        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            background = GradientDrawable().apply {
                cornerRadius = dp(20f).toFloat()
                setColor(0xFF0B1220.toInt())
                setStroke(dp(1f), 0xFFEF4444.toInt())
            }
            setPadding(dp(10f), dp(5f), dp(10f), dp(5f))

            addView(
                TextView(context).apply {
                    text = "● 00:00 · 0 步"
                    setTextColor(Color.WHITE)
                    textSize = 11f
                    maxLines = 1
                    tag = "record_label"
                    setPadding(0, 0, dp(6f), 0)
                },
            )
            addView(
                chipButton("暂停", primary = false) { togglePause() }.apply {
                    tag = "record_pause"
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, dp(40f),
                    ).apply { rightMargin = dp(4f) }
                },
            )
            addView(
                chipButton("完成", primary = true) { listener.onFinishRequested() }.apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, dp(40f),
                    ).apply { rightMargin = dp(4f) }
                },
            )
            addView(
                chipButton("收起", primary = false) { toggleChipFold() }.apply { tag = "record_fold" },
            )
            addView(
                TextView(context).apply {
                    text = "×"
                    setTextColor(0xFFEF4444.toInt())
                    textSize = 16f
                    gravity = Gravity.CENTER
                    minWidth = dp(32f)
                    minHeight = dp(40f)
                    setOnClickListener { listener.onCancelRequested() }
                },
            )
        }
    }

    private fun bindChipDrag(view: View, params: WindowManager.LayoutParams) {
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var dragging = false
        val slop = dp(6f)
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    startX = params.x
                    startY = params.y
                    dragging = false
                    v.alpha = 1f
                    false
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (!dragging && (abs(dx) > slop || abs(dy) > slop)) dragging = true
                    if (dragging) {
                        val (screenW, screenH) = DisplaySize.current(context)
                        params.x = (startX + dx).toInt().coerceIn(0, (screenW - v.width).coerceAtLeast(0))
                        params.y = (startY + dy).toInt()
                            .coerceIn(dp(48f), (screenH - v.height - dp(48f)).coerceAtLeast(dp(48f)))
                        chipX = params.x
                        chipY = params.y
                        runCatching { windowManager.updateViewLayout(v, params) }
                        true
                    } else {
                        false
                    }
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.alpha = 0.85f
                    if (dragging) {
                        val (screenW, _) = DisplaySize.current(context)
                        params.x = if (params.x + v.width / 2 >= screenW / 2) {
                            (screenW - v.width - dp(8f)).coerceAtLeast(0)
                        } else {
                            dp(8f)
                        }
                        chipX = params.x
                        chipY = params.y
                        runCatching { windowManager.updateViewLayout(v, params) }
                        true
                    } else {
                        false
                    }
                }

                else -> false
            }
        }
    }

    private fun updateChip(elapsedMs: Long, stepCount: Int) {
        val label = chip?.findViewWithTag<TextView>("record_label") ?: return
        if (paused) {
            label.text = "⏸ 已暂停 · $stepCount 步"
            return
        }
        val totalSeconds = (elapsedMs / 1000L).toInt()
        label.text = "● %02d:%02d · %d 步".format(totalSeconds / 60, totalSeconds % 60, stepCount)
    }

    private fun removeOverlay() {
        overlay?.let { runCatching { windowManager.removeView(it) } }
        overlay = null
        overlayParams = null
    }

    private fun removeChip() {
        chip?.let { runCatching { windowManager.removeView(it) } }
        chip = null
    }

    private fun dp(value: Float): Int = (value * context.resources.displayMetrics.density).toInt()

    /** 全屏采集层：只负责把第一根手指的 DOWN/MOVE/UP 交给录制器。 */
    private class CaptureView(
        context: Context,
        private val onDown: (x: Float, y: Float, timeMs: Long) -> Unit,
        private val onMove: (x: Float, y: Float) -> Unit,
        private val onUp: (x: Float, y: Float, timeMs: Long) -> Unit,
    ) : View(context) {
        private var activeId = -1
        private var lastX = 0f
        private var lastY = 0f

        init {
            isClickable = true
            isFocusable = false
            setBackgroundColor(Color.TRANSPARENT)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    activeId = event.getPointerId(0)
                    lastX = event.rawX
                    lastY = event.rawY
                    onDown(lastX, lastY, event.eventTime)
                }

                MotionEvent.ACTION_MOVE -> {
                    val index = event.findPointerIndex(activeId)
                    if (index >= 0) {
                        lastX = event.getRawX(index)
                        lastY = event.getRawY(index)
                        onMove(lastX, lastY)
                    }
                }

                MotionEvent.ACTION_POINTER_UP -> {
                    if (event.getPointerId(event.actionIndex) == activeId) {
                        val index = event.actionIndex
                        onUp(event.getRawX(index), event.getRawY(index), event.eventTime)
                        activeId = -1
                    }
                }

                MotionEvent.ACTION_UP -> {
                    if (activeId >= 0) {
                        val index = event.findPointerIndex(activeId).takeIf { it >= 0 } ?: 0
                        onUp(event.getRawX(index), event.getRawY(index), event.eventTime)
                        activeId = -1
                    }
                }

                MotionEvent.ACTION_CANCEL -> {
                    if (activeId >= 0) {
                        onUp(lastX, lastY, event.eventTime)
                        activeId = -1
                    }
                }
            }
            return true
        }
    }

    private companion object {
        const val TAG = "AccessibilityRecorder"
        const val LONG_PRESS_MS = 450
        const val SETTLE_MS = 45L
        const val MIN_REPLAY_MS = 20L
    }
}
