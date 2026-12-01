package com.aixiaohuadb.service.recorder

import android.content.Context
import android.graphics.Color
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
import com.aixiaohuadb.domain.macro.ScreenSpec
import com.aixiaohuadb.exec.DisplaySize
import com.aixiaohuadb.exec.GesturePoint
import com.aixiaohuadb.exec.GesturePointer
import com.aixiaohuadb.service.VoiceAccessibilityService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.hypot

/**
 * 免 ADB 录制器：全屏无障碍覆盖层接管触摸，抬手时用同一套 dispatchGesture 转发给游戏。
 *
 * 设计来源（Ultrebo）：
 * - 录制层可触摸，记录 rawX/rawY 与 eventTime；
 * - 转发前把录制层临时设为 NOT_TOUCHABLE，派发手势后立即恢复，让注入落到游戏；
 * - 抬手间隔直接成为下一步的 delayBeforeMs。
 *
 * 与截图标注的区别：记录的是用户真实操作，不是"在截图上点一个坐标"。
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

    /** 必须用无障碍服务的 WindowManager：TYPE_ACCESSIBILITY_OVERLAY 只有它能添加成功。 */
    private lateinit var windowManager: WindowManager
    private var accessibility: android.accessibilityservice.AccessibilityService? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    /** 转发必须串行：两次手势交错会让 NOT_TOUCHABLE 窗口互相打断。 */
    private val forwardMutex = Mutex()
    /**
     * dispatchGesture 注入的手势会被录制层再次命中。窗口 flag 更新是异步的，
     * 仅靠 FLAG_NOT_TOUCHABLE 会漏掉回灌手势，导致一次点击被重复记录甚至递归转发。
     */
    private val forwarding = ForwardingGuard()

    private var overlay: RecorderView? = null
    private var chip: View? = null
    private var chipParams: WindowManager.LayoutParams? = null
    private var overlayParams: WindowManager.LayoutParams? = null
    /** 胶囊是否已折叠成小圆点 */
    private var chipFolded = false
    /** 胶囊贴边：记录逻辑 y，避免拖拽后 updateChip 丢失位置 */
    private var chipX = 0
    private var chipY = 0

    private val steps = mutableListOf<MacroStep>()
    private var startedAtMs = 0L
    /** 启动后的短暂窗口：忽略触发录制的这次触摸，避免把"点新建宏"本身录成一步。 */
    private var acceptInputFromMs = 0L
    /** 暂停 = 录制层透传给游戏，不再记录也不转发 */
    private var paused = false
    private var lastUpAtMs = 0L
    private var ticker: Job? = null
    private var running = false


    fun start(): Boolean {
        if (running) return true
        val service = VoiceAccessibilityService.instance
        if (service == null) {
            listener.onError("无障碍服务未连接，无法录制")
            return false
        }
        accessibility = service
        windowManager = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val view = RecorderView(
            context,
            shouldSuppressEcho = { x, y, eventTimeMs ->
                forwarding.shouldSuppressEcho(x, y, eventTimeMs)
            },
            onGesture = { gesture -> handleGesture(gesture) },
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

        val addedResult = runCatching { windowManager.addView(view, params) }
        Log.d("AccessibilityRecorder", "addView ok=${addedResult.isSuccess} err=${addedResult.exceptionOrNull()?.message}")
        val added = addedResult.isSuccess
        if (!added) {
            listener.onError("无法添加录制层，请检查无障碍服务是否被系统回收")
            return false
        }

        overlay = view
        overlayParams = params
        steps.clear()
        forwarding.clear()
        // 统一时间基准：MotionEvent.eventTime 基于 uptimeMillis（不含深度睡眠）。
        // 过去用 elapsedRealtime 计算窗口，手机睡过觉后 acceptInputFromMs 远大于 eventTime，
        // 导致每一次手势都被早退、既不记录也不转发 —— "录制时点游戏没反应"的根因。
        startedAtMs = SystemClock.uptimeMillis()
        acceptInputFromMs = startedAtMs + 350L
        paused = false
        lastUpAtMs = startedAtMs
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
        running = false
        forwarding.clear()
        removeOverlay()
        removeChip()
        ticker?.cancel()
        ticker = null
        return steps.toList()
    }

    fun cancel() {
        running = false
        forwarding.clear()
        removeOverlay()
        removeChip()
        ticker?.cancel()
        ticker = null
        steps.clear()
    }

    fun destroy() {
        cancel()
        scope.cancel()
    }

    private fun handleGesture(gesture: RecordedGesture) {
        if (!running || paused) return
        // 注入回灌是 dispatchGesture 的回声，对应的真实手势早已记录并转发过。
        // 必须整条丢弃：不记步骤、不更新 lastUpAtMs、更不再转发。
        // 再转发会形成「注入→回灌→再注入」无限循环，占满 forwardMutex、
        // 反复切换 NOT_TOUCHABLE，使用户真实点击全部排队 → 游戏完全无响应；
        // 回灌一旦越过窄时间窗还会被当成新步骤记录 → 步数自行增长。
        // DOWN 时已打 isEcho 标记；这里再按抬手数据兜底判定一次，防止漏标回灌仍被计步。
        val firstSample = gesture.primarySamples.firstOrNull()
        val isEcho = gesture.isEcho ||
            (firstSample != null && forwarding.shouldSuppressEcho(
                firstSample.x, firstSample.y, gesture.downAtMs,
            ))
        if (isEcho) return

        // 启动后 350ms 的窗口只用于"不把点新建宏本身录成一步"，
        // 但手势必须照常转发给游戏 —— 否则这段时间的点击被吞、游戏没反应。
        val withinWarmup = gesture.downAtMs < acceptInputFromMs
        if (!withinWarmup) {
            // 每次手势都重新取当前显示尺寸：录制中切横屏/竖屏时，
            // 用启动时的旧尺寸归一化会把坐标算到屏幕外。
            val (width, height) = DisplaySize.current(context)
            val safeWidth = width.coerceAtLeast(1)
            val safeHeight = height.coerceAtLeast(1)
            // 多指只保留主指写进文档（P0 限制），但转发时按原样派发，游戏看到的是真实手势。
            val step = buildStep(gesture, safeWidth, safeHeight)
            if (step != null) {
                steps += step
                listener.onStep(step)
                listener.onTick(SystemClock.uptimeMillis() - startedAtMs, steps.size)
            }
        }
        lastUpAtMs = gesture.upAtMs
        forward(gesture)
    }

    private fun buildStep(gesture: RecordedGesture, screenWidth: Int, screenHeight: Int): MacroStep? {
        val samples = gesture.primarySamples.filter { it.timeMs >= gesture.downAtMs }
        if (samples.isEmpty()) return null
        val start = samples.first()
        val end = samples.last()
        val duration = (gesture.upAtMs - gesture.downAtMs).coerceAtLeast(0L).toInt()
        val distance = hypot(
            (end.x - start.x).toDouble(),
            (end.y - start.y).toDouble(),
        )
        val delay = (gesture.downAtMs - lastUpAtMs).coerceIn(0L, 90_000L)

        val normalized = samples.map { sample ->
            NormPoint.of(
                (sample.x / screenWidth).coerceIn(0f, 1f),
                (sample.y / screenHeight).coerceIn(0f, 1f),
            )
        }

        return when {
            // 长按：位移极小但按住超过 450ms
            distance < dp(12f).toDouble() && duration >= LONG_PRESS_MS -> MacroStep.LongPress(
                delayBeforeMs = delay,
                x = normalized.first().x,
                y = normalized.first().y,
                durationMs = duration.coerceIn(MacroStep.MIN_DURATION_MS, MacroStep.MAX_DURATION_MS),
            )

            // 点击：位移小于阈值
            distance < dp(12f).toDouble() -> MacroStep.Tap(
                delayBeforeMs = delay,
                x = normalized.first().x,
                y = normalized.first().y,
                durationMs = duration.coerceIn(MacroStep.MIN_DURATION_MS, 2_000),
            )

            // 滑动：保留采样轨迹，回放时按当前屏幕还原
            else -> MacroStep.Swipe(
                delayBeforeMs = delay,
                points = if (normalized.size >= 2) normalized else listOf(normalized.first(), normalized.first()),
                durationMs = duration.coerceIn(MacroStep.MIN_DURATION_MS, MacroStep.MAX_DURATION_MS),
            )
        }
    }

    /**
     * 转发：录制层临时不可触摸，等手势真正完成后恢复。
     *
     * 必须等完成，不能"派发后立即恢复"：注入的 MotionEvent 也要经过窗口命中测试，
     * 录制层可触摸时会把手势吃回自己身上，游戏完全收不到。
     * 代价是转发期间（一次点击约 60ms、一次滑动约 300ms）用户的新触摸会穿透到游戏，
     * 由 [forwardMutex] 串行化避免两次转发交错。
     */
    private fun forward(gesture: RecordedGesture) {
        val service = VoiceAccessibilityService.instance ?: return
        if (gesture.pointers.isEmpty()) return
        val (width, height) = DisplaySize.current(context)
        val maxX = width.coerceAtLeast(1) - 1
        val maxY = height.coerceAtLeast(1) - 1
        val base = gesture.downAtMs
        val pointers = gesture.pointers.map { pointer ->
            GesturePointer(
                pointer.samples.map { sample ->
                    GesturePoint(
                        x = sample.x.toInt().coerceIn(0, maxX),
                        y = sample.y.toInt().coerceIn(0, maxY),
                        timeMs = (sample.timeMs - base).coerceAtLeast(0L),
                    )
                },
            )
        }.filter { it.points.isNotEmpty() }
        if (pointers.isEmpty()) return
        val duration = (gesture.upAtMs - gesture.downAtMs).coerceIn(1L, 10_000L).toInt()
        // 回灌判定只认"刚派发过的坐标 + 很短的时间窗"。不能用 active 标记直接吞掉
        // DOWN，否则转发窗口内用户的真实点击会完全无响应。
        val fingerprints = gesture.pointers.mapNotNull { pointer ->
            pointer.samples.firstOrNull()?.let { sample ->
                GestureFingerprint(sample.x, sample.y, 0L)
            }
        }

        // 指纹先登记，begin/end 必须成对放在同一协程的锁内：
        // 若 begin 在 launch 外而协程未执行，depth 会泄漏，后续手势全被误判为回灌。
        // 回灌 DOWN 判定依赖指纹先于注入到达，故指纹登记保持同步。
        forwarding.noteFingerprints(fingerprints, SystemClock.uptimeMillis())
        scope.launch {
            forwardMutex.withLock {
                forwarding.begin()
                try {
                    setTouchable(false)
                    // updateViewLayout 是异步的，必须等窗口 flag 生效再注入，
                    // 否则注入手势会被仍可触摸的录制层吃回，游戏收不到这次点击。
                    awaitLayout()
                    withTimeoutOrNull(duration.toLong() + TOUCH_RESTORE_SLACK_MS) {
                        service.multiGesture(pointers, duration)
                    }
                } finally {
                    // 无条件恢复触摸：被拒绝/超时/取消都不能让录制层永久停在
                    // NOT_TOUCHABLE，否则表现为"录制中但完全点不动"。
                    setTouchable(!paused)
                    forwarding.end()
                }
            }
        }
    }

    /** 等待 updateViewLayout 的 flag 生效，避免注入被自己的录制层吃回。 */
    private suspend fun awaitLayout() = withContext(Dispatchers.Main.immediate) {
        val view = overlay ?: return@withContext
        withTimeoutOrNull(120L) {
            suspendCancellableCoroutine<Unit> { cont ->
                view.post { if (cont.isActive) cont.resume(Unit) }
            }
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
     * 录制胶囊：贴右边缘 + 可拖拽吸附 + 可折叠 + 半透明。
     * 默认贴边而非顶部中央，避免压住游戏小地图/状态区；按钮间距 >=8dp 防误触。
     */
    private fun showChip() {
        if (chip != null) return
        val expanded = buildExpandedChipView()

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                // 关键：区域外触摸透传给游戏，胶囊不该吞掉边界外的技能点击
                or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        // 默认贴右边缘、避开顶部状态栏与底部技能区
        val (screenW, _) = DisplaySize.current(context)
        expanded.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        chipX = (screenW - expanded.measuredWidth - dp(8f)).coerceAtLeast(0)
        chipY = dp(96f)
        params.x = chipX
        params.y = chipY
        params.width = WindowManager.LayoutParams.WRAP_CONTENT
        params.height = WindowManager.LayoutParams.WRAP_CONTENT
        bindChipDrag(expanded, params)
        val result = runCatching { windowManager.addView(expanded, params) }
        if (result.isSuccess) {
            chip = expanded
            chipParams = params
            applyChipAlpha()
        } else {
            Log.w("AccessibilityRecorder", "chip addView failed: ${result.exceptionOrNull()?.message}")
        }
    }

    /** 半透明：游戏中弱化遮挡，手指按住时提亮 */
    private fun applyChipAlpha(dim: Boolean = true) {
        chip?.alpha = if (dim) 0.78f else 1f
    }

    /** 折叠 / 展开胶囊，折叠态只留一个小球。remove + add 才能真正替换 View。 */
    private fun toggleChipFold() {
        val old = chip ?: return
        val params = chipParams ?: return
        // updateViewLayout 无法替换 View，必须先 remove 再 add
        runCatching { windowManager.removeView(old) }
        chipFolded = !chipFolded
        val next = if (chipFolded) buildFoldedChip() else buildExpandedChipView()
        // 折叠态宽度变小，重新贴边吸附，避免展开后超出屏幕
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
            applyChipAlpha()
        } else {
            // 新 View 挂载失败：把旧的加回去，避免胶囊凭空消失
            chipFolded = !chipFolded
            chip = old
            runCatching { windowManager.addView(old, params) }
            Log.w("AccessibilityRecorder", "fold restore failed: ${add.exceptionOrNull()?.message}")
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

    /** 展开态胶囊：计时 + 暂停 + 完成 + 收起 + 取消。showChip 与折叠切换共用。 */
    private fun buildExpandedChipView(): View {
        fun chipButton(label: String, primary: Boolean, onClick: () -> Unit) = TextView(context).apply {
            text = label
            textSize = 11f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            minWidth = dp(52f)
            minHeight = dp(40f)
            setPadding(dp(10f), 0, dp(10f), 0)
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

            addView(TextView(context).apply {
                text = "● 00:00 · 0 步"
                setTextColor(Color.WHITE)
                textSize = 11f
                maxLines = 1
                tag = "record_label"
                setPadding(0, 0, dp(8f), 0)
            })
            addView(chipButton("暂停", primary = false) { togglePause() }.apply {
                tag = "record_pause"
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(40f),
                ).apply { rightMargin = dp(8f) }
            })
            addView(chipButton("完成", primary = true) { listener.onFinishRequested() }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(40f),
                ).apply { rightMargin = dp(8f) }
            })
            addView(chipButton("收起", primary = false) { toggleChipFold() }.apply {
                tag = "record_fold"
            })
            addView(TextView(context).apply {
                text = "×"
                setTextColor(0xFFEF4444.toInt())
                textSize = 16f
                gravity = Gravity.CENTER
                minWidth = dp(40f)
                minHeight = dp(40f)
                setOnClickListener { listener.onCancelRequested() }
            })
        }
    }

    /** 胶囊拖拽 + 松手贴边吸附 */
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
                    downX = event.rawX; downY = event.rawY
                    startX = params.x; startY = params.y
                    dragging = false
                    applyChipAlpha(false)
                    false // 让子按钮仍可点击
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (!dragging && (kotlin.math.abs(dx) > slop || kotlin.math.abs(dy) > slop)) {
                        dragging = true
                    }
                    if (dragging) {
                        val (screenW, screenH) = DisplaySize.current(context)
                        params.x = (startX + dx).toInt().coerceIn(0, (screenW - params.width).coerceAtLeast(0))
                        params.y = (startY + dy).toInt().coerceIn(dp(48f), (screenH - params.height - dp(48f)).coerceAtLeast(dp(48f)))
                        chipX = params.x; chipY = params.y
                        runCatching { windowManager.updateViewLayout(v, params) }
                        true
                    } else false
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    applyChipAlpha(true)
                    if (dragging) {
                        val (screenW, _) = DisplaySize.current(context)
                        // 贴左右边缘：中心过半屏则吸右，否则吸左
                        params.x = if (params.x + params.width / 2 >= screenW / 2) {
                            (screenW - params.width - dp(8f)).coerceAtLeast(0)
                        } else dp(8f)
                        chipX = params.x; chipY = params.y
                        runCatching { windowManager.updateViewLayout(v, params) }
                        true // 拖动结束不触发点击
                    } else false
                }
                else -> false
            }
        }
    }

    /**
     * 暂停 / 继续录制。
     *
     * 暂停时录制层切到 NOT_TOUCHABLE：触摸直接落到游戏，用户可以正常操作，
     * 但不会被录进宏。这是"透传开关"的实现，不需要用户退出录制。
     */
    fun togglePause(): Boolean {
        if (!running) return false
        paused = !paused
        // 触摸开关与转发串行：注入飞行中若直接改 NOT_TOUCHABLE 会打断手势
        scope.launch { forwardMutex.withLock { setTouchable(!paused) } }
        // 恢复瞬间的那次抬手会落在刚变可触摸的录制层上，忽略掉，避免多点出一步
        if (!paused) acceptInputFromMs = SystemClock.uptimeMillis() + 250L
        chip?.findViewWithTag<TextView>("record_pause")?.text = if (paused) "继续" else "暂停"
        chip?.findViewWithTag<TextView>("record_label")?.text =
            if (paused) "⏸ 已暂停 · ${steps.size} 步" else "● 录制中 · ${steps.size} 步"
        return paused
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

    fun updateChip(elapsedMs: Long, stepCount: Int) {
        val label = chip?.findViewWithTag<TextView>("record_label") ?: return
        if (paused) {
            label.text = "⏸ 已暂停 · $stepCount 步"
            return
        }
        val totalSeconds = (elapsedMs / 1000L).toInt()
        label.text = "● %02d:%02d · %d 步".format(totalSeconds / 60, totalSeconds % 60, stepCount)
    }

    private fun dp(value: Float): Int =
        (value * context.resources.displayMetrics.density).toInt()

    private companion object {
        const val LONG_PRESS_MS = 450
        const val TOUCH_RESTORE_SLACK_MS = 1_500L
    }

    // ---------------- 触摸采集 ----------------

    private class RecorderView(
        context: Context,
        /** DOWN 到达时询问外层：这是否是刚转发手势的注入回灌。 */
        private val shouldSuppressEcho: (x: Float, y: Float, eventTimeMs: Long) -> Boolean,
        private val onGesture: (RecordedGesture) -> Unit,
    ) : View(context) {
        private val pointers = LinkedHashMap<Int, PointerTrace>()
        private var downAtMs = 0L
        /** ACTION_UP 与 ACTION_CANCEL 可能连续到达；一次手势只能入账一次。 */
        private val emitOnce = GestureOnce()
        /**
         * 当前 DOWN 是否为注入回灌。仅作为标记随手势交给外层：回灌照样要转发给游戏，
         * 只是不记成步骤。绝不能在 DOWN 阶段吞掉，否则窗口 flag 异步更新期间
         * 游戏收不到这次点击，表现为“录制中点游戏完全无响应”。
         */
        private var isEchoGesture = false

        init {
            isClickable = true
            isFocusable = false
            setBackgroundColor(Color.TRANSPARENT)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            val now = event.eventTime
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    // 只打标记，不吞事件：回灌必须继续流转到 onGesture，由外层转发给游戏。
                    isEchoGesture = shouldSuppressEcho(event.rawX, event.rawY, now)
                    pointers.clear()
                    emitOnce.reset()
                    downAtMs = now
                    startPointer(event, 0, now)
                }

                MotionEvent.ACTION_POINTER_DOWN -> {
                    val index = event.actionIndex
                    startPointer(event, index, now)
                }

                MotionEvent.ACTION_MOVE -> {
                    for (index in 0 until event.pointerCount) {
                        val id = event.getPointerId(index)
                        val trace = pointers[id] ?: continue
                        val x = event.getRawX(index)
                        val y = event.getRawY(index)
                        val last = trace.samples.lastOrNull()
                        // 1dp 级抖动不采样，避免滑动轨迹膨胀成几百个点
                        if (last == null || hypot((x - last.x).toDouble(), (y - last.y).toDouble()) >= 3.0) {
                            trace.samples += Sample(x, y, now)
                        }
                    }
                }

                MotionEvent.ACTION_POINTER_UP -> {
                    finishPointer(event, event.actionIndex, now)
                }

                MotionEvent.ACTION_UP -> {
                    finishPointer(event, 0, now)
                    // 其余手指若没有独立的 POINTER_UP，一律按本次抬手时间收尾
                    pointers.values.forEach { trace -> trace.upAtMs = now }
                    if (emitOnce.consume() && pointers.isNotEmpty()) {
                        val primaryId = pointers.keys.first()
                        val gesture = RecordedGesture(
                            pointers = pointers.values.toList(),
                            primarySamples = pointers[primaryId]?.samples.orEmpty(),
                            downAtMs = downAtMs,
                            upAtMs = now,
                            isEcho = isEchoGesture,
                        )
                        onGesture(gesture)
                    }
                    pointers.clear()
                    isEchoGesture = false
                }

                MotionEvent.ACTION_CANCEL -> {
                    // 系统取消（如多指中某指抬起触发）不要直接丢弃已采样手势，
                    // 冲刷成一次记录+转发，否则这段操作游戏收不到也不进宏。
                    // UP/CANCEL 连续到达时只取先到的那一次，避免一次点击录成两步。
                    if (emitOnce.consume() && pointers.isNotEmpty()) {
                        pointers.values.forEach { trace -> trace.upAtMs = now }
                        val primaryId = pointers.keys.first()
                        onGesture(
                            RecordedGesture(
                                pointers = pointers.values.toList(),
                                primarySamples = pointers[primaryId]?.samples.orEmpty(),
                                downAtMs = downAtMs,
                                upAtMs = now,
                                isEcho = isEchoGesture,
                            ),
                        )
                    }
                    pointers.clear()
                    isEchoGesture = false
                }
            }
            return true
        }

        private fun startPointer(event: MotionEvent, index: Int, now: Long) {
            val id = event.getPointerId(index)
            pointers[id] = PointerTrace(
                id = id,
                downAtMs = now,
                upAtMs = now,
                samples = mutableListOf(Sample(event.getRawX(index), event.getRawY(index), now)),
            )
        }

        private fun finishPointer(event: MotionEvent, index: Int, now: Long) {
            val id = event.getPointerId(index)
            pointers[id]?.let { trace ->
                trace.upAtMs = now
                if (trace.samples.isEmpty()) {
                    trace.samples += Sample(event.getRawX(index), event.getRawY(index), now)
                }
            }
        }
    }
}

/** 一次按下手势只允许消费一次；UP 与 CANCEL 重复到达时第二个被丢弃。 */
internal class GestureOnce {
    private var consumed = false

    fun reset() {
        consumed = false
    }

    fun consume(): Boolean {
        if (consumed) return false
        consumed = true
        return true
    }
}

/**
 * 判定注入回灌的时间窗与坐标容差：回灌与刚转发的手势时间紧邻、坐标几乎一致。
 * 只把派发之后极短窗口内的DOWN判定为回灌；更早的DOWN是用户在派发前的真实操作，必须放行。
 */
private const val ECHO_WINDOW_MS = 80L
private const val ECHO_COORD_TOLERANCE_PX = 20f

/** 一次刚转发过的手势起点；[atMs] 是真正开始派发的 uptime。 */
internal data class GestureFingerprint(val x: Float, val y: Float, val atMs: Long)

/**
 * 转发窗口标记：识别 dispatchGesture 注入手势的回灌，只跳过记录、不吞掉转发。
 * 窗口 flag 更新是异步的，单靠 FLAG_NOT_TOUCHABLE 会漏掉回灌手势，导致重复记录；
 * 但若把回灌在 DOWN 阶段整条吞掉，窗口切换期间游戏就完全收不到点击。
 *
 * 用引用计数而非单布尔：stop()/cancel() 会 clear()，在飞协程的 end() 不应把计数减成负数。
 * 同时保存本次转发的坐标指纹：不能用 isActive() 一刀切判定回灌，
 * 否则转发窗口内用户的真实点击也会被当成回灌跳过记录。
 */
internal class ForwardingGuard(
    private val echoWindowMs: Long = ECHO_WINDOW_MS,
    private val coordTolerancePx: Float = ECHO_COORD_TOLERANCE_PX,
) {
    private val depth = AtomicInteger(0)
    private val fingerprints = mutableListOf<GestureFingerprint>()

    fun begin() {
        depth.incrementAndGet()
    }

    /** 在真正拿到派发锁、窗口已切 NOT_TOUCHABLE 后登记回灌指纹。 */
    fun noteFingerprints(source: List<GestureFingerprint>, atMs: Long) {
        if (source.isEmpty()) return
        synchronized(this) {
            fingerprints += source.map { it.copy(atMs = atMs) }
            while (fingerprints.size > MAX_FINGERPRINTS) {
                fingerprints.removeAt(0)
            }
        }
    }

    /** DOWN 到达时判断是否为刚派发手势的回灌；顺带清理过期指纹。 */
    fun shouldSuppressEcho(x: Float, y: Float, eventTimeMs: Long): Boolean {
        if (!isActive()) return false
        return synchronized(this) {
            val iterator = fingerprints.iterator()
            var matched = false
            while (iterator.hasNext()) {
                val fingerprint = iterator.next()
                val elapsed = eventTimeMs - fingerprint.atMs
                // 只清理真正过期的指纹。eventTime 早于派发时刻（elapsed<0）说明这是
                // 派发前的真实点击，放行即可，绝不能顺手删掉指纹，否则真回灌会漏判。
                if (elapsed > echoWindowMs) {
                    iterator.remove()
                    continue
                }
                if (elapsed < 0L) continue
                if (abs(x - fingerprint.x) <= coordTolerancePx &&
                    abs(y - fingerprint.y) <= coordTolerancePx
                ) {
                    matched = true
                    break
                }
            }
            matched
        }
    }

    fun end() {
        depth.updateAndGet { if (it > 0) it - 1 else 0 }
    }

    /** 录制结束时强制归零，避免在飞协程与后续录制交错。 */
    fun clear() {
        depth.set(0)
        synchronized(this) { fingerprints.clear() }
    }

    fun isActive(): Boolean = depth.get() > 0

    private companion object {
        const val MAX_FINGERPRINTS = 32
    }
}

/**
 * 录制中的一次手势；多指时 [pointers] 有多个元素。
 * [isEcho] 为注入手势的回灌：只转发给游戏，不记成宏步骤。
 */
data class RecordedGesture(
    val pointers: List<PointerTrace>,
    val primarySamples: List<Sample>,
    val downAtMs: Long,
    val upAtMs: Long,
    val isEcho: Boolean = false,
) {
}

data class PointerTrace(
    val id: Int,
    val downAtMs: Long,
    var upAtMs: Long,
    val samples: MutableList<Sample>,
)

data class Sample(val x: Float, val y: Float, val timeMs: Long)
