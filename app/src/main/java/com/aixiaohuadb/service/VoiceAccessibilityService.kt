package com.aixiaohuadb.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import com.aixiaohuadb.App
import com.aixiaohuadb.exec.CommandAction
import com.aixiaohuadb.exec.GesturePlanner
import com.aixiaohuadb.exec.GesturePoint
import com.aixiaohuadb.exec.GesturePointer
import com.aixiaohuadb.exec.GestureSink
import com.aixiaohuadb.exec.DisplaySize
import com.aixiaohuadb.exec.MacroKeyTrigger
import com.aixiaohuadb.exec.clampSwipeDurationMs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume

/**
 * 无障碍执行服务：仅在用户主动触发后派发点击手势，不扫描屏幕文字、不注入、不 Hook。
 *
 * 所有手势都等待系统回调完成后才返回：系统同一时刻只允许一个手势，
 * 旧实现的“立即返回 + continueStroke 拆段”会丢失多指轨迹并让连续步骤互相顶掉。
 */
class VoiceAccessibilityService : AccessibilityService(), GestureSink {
    /** 语音链与手动链可能同时派发，串行化后第二个手势才不会拿到 "gesture in progress"。 */
    private val dispatchMutex = Mutex()
    private val keyScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val keyExecuting = AtomicBoolean(false)
    private val lastMediaDownMs = AtomicLong(0L)

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        // XML 已声明 flagRequestFilterKeyEvents；这里兜底确保运行时 flag 与声明一致。
        serviceInfo?.let { info ->
            info.flags = info.flags or AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
            serviceInfo = info
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (instance === this) instance = null
        keyScope.cancel()
        super.onDestroy()
    }

    /**
     * 按键映射入口：只有配置了映射的按键才返回 true 拦下系统原行为。
     * 音量加/减不再调节系统音量；媒体键单击/双击也不再触发播放器默认动作。
     */
    override fun onKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (event.action != KeyEvent.ACTION_DOWN) {
            // DOWN 已消费时 UP 也必须吞掉，部分 ROM 会在 UP 上才处理音量/媒体键。
            return hasTriggerForCode(code)
        }
        if (event.repeatCount > 0) return hasTriggerForCode(code)
        val trigger = when (code) {
            KeyEvent.KEYCODE_VOLUME_UP -> MacroKeyTrigger.VOLUME_UP
            KeyEvent.KEYCODE_VOLUME_DOWN -> MacroKeyTrigger.VOLUME_DOWN
            KeyEvent.KEYCODE_HEADSETHOOK -> mediaClickTrigger()
            else -> null
        } ?: return false
        if (!OverlayStore.hasKeyTrigger(trigger)) return false
        fireKeyTrigger(trigger)
        return true
    }

    /** 仅消费用户显式配置过的按键；未映射按键继续交给系统处理。 */
    private fun hasTriggerForCode(code: Int): Boolean = when (code) {
        KeyEvent.KEYCODE_VOLUME_UP -> OverlayStore.hasKeyTrigger(MacroKeyTrigger.VOLUME_UP)
        KeyEvent.KEYCODE_VOLUME_DOWN -> OverlayStore.hasKeyTrigger(MacroKeyTrigger.VOLUME_DOWN)
        KeyEvent.KEYCODE_HEADSETHOOK ->
            OverlayStore.hasKeyTrigger(MacroKeyTrigger.SINGLE_CLICK) ||
                OverlayStore.hasKeyTrigger(MacroKeyTrigger.DOUBLE_CLICK)
        else -> false
    }

    /**
     * 媒体键单击/双击：双击优先，350ms 内第二次按下才触发双击；
     * 只配置了单击时每次按下都触发单击，避免给单击引入等待延迟。
     */
    private fun mediaClickTrigger(): MacroKeyTrigger? {
        val hasDouble = OverlayStore.hasKeyTrigger(MacroKeyTrigger.DOUBLE_CLICK)
        if (!hasDouble) {
            return MacroKeyTrigger.SINGLE_CLICK.takeIf { OverlayStore.hasKeyTrigger(it) }
        }
        val now = SystemClock.uptimeMillis()
        val isDouble = now - lastMediaDownMs.getAndSet(now) <= DOUBLE_CLICK_WINDOW_MS
        if (isDouble) {
            lastMediaDownMs.set(0L)
            return MacroKeyTrigger.DOUBLE_CLICK
        }
        return null
    }

    /** 同一触发器只执行第一条匹配指令；重复按下期间拒绝重入，避免连点打乱连招。 */
    private fun fireKeyTrigger(trigger: MacroKeyTrigger) {
        if (!keyExecuting.compareAndSet(false, true)) return
        keyScope.launch {
            try {
                val (macro, step) = OverlayStore.findKeyTriggerStep(trigger) ?: return@launch
                val action = CommandAction(
                    commandId = 2000 + macro.macroId.toInt() + trigger.ordinal,
                    name = "${macro.name} · ${trigger.label}",
                    steps = listOf(step),
                )
                (application as App).container.executeManual(action)
            } finally {
                keyExecuting.set(false)
            }
        }
    }



    /**
     * 派发一次点击；坐标为屏幕物理像素，由 CoordinateMapper 换算后传入。
     * 起点终点故意相差 1px，避免部分 ROM 把零距离手势判为无效点击。
     */
    override suspend fun tap(x: Int, y: Int): Boolean =
        dispatchAwait(tapPath(x, y), GesturePlanner.TAP_DURATION_MS)

    /** 派发一次滑动；参数均为 [CoordinateMapper] 换算后的物理像素 */
    override suspend fun swipe(fromX: Int, fromY: Int, toX: Int, toY: Int, durationMs: Int): Boolean {
        val duration = durationMs.clampSwipeDurationMs().toLong()
        val path = Path().apply {
            moveTo(fromX.toFloat(), fromY.toFloat())
            lineTo(toX.toFloat(), toY.toFloat())
        }
        return dispatchAwait(path, duration)
    }

    /**
     * 多指并发手势：每根手指一条完整 Path、一个独立起始时间，一次性放进同一个
     * GestureDescription。错峰按下的手指不会再被强行拉到 0ms。
     */
    override suspend fun multiGesture(pointers: List<GesturePointer>, durationMs: Int): Boolean {
        val strokes = GesturePlanner.plan(pointers, durationMs) ?: return false
        if (strokes.isEmpty() || strokes.size > GestureDescription.getMaxStrokeCount()) return false

        val gesture = runCatching {
            val builder = GestureDescription.Builder()
            strokes.forEach { stroke ->
                builder.addStroke(
                    GestureDescription.StrokeDescription(
                        pathFor(stroke.points),
                        stroke.startMs,
                        stroke.durationMs,
                        false,
                    ),
                )
            }
            builder.build()
        }.getOrNull() ?: return false
        return dispatchAwait(gesture)
    }

    private fun pathFor(points: List<GesturePoint>): Path {
        if (points.isEmpty()) return Path()
        if (points.size == 1) return tapPath(points.first().x, points.first().y)

        val (width, height) = displaySize()
        // 先收敛到屏幕内再判重：越界点被夹到同一边界时，Path 会退化成零长度。
        val clamped = points.map { point ->
            point.x.coerceIn(0, width - 1) to point.y.coerceIn(0, height - 1)
        }
        val first = clamped.first()
        if (clamped.all { it == first }) return tapPath(first.first, first.second)

        return Path().apply {
            moveTo(first.first.toFloat(), first.second.toFloat())
            clamped.drop(1).forEach { (x, y) -> lineTo(x.toFloat(), y.toFloat()) }
        }
    }

    /** 1px 的有效路径；贴边时向内收，避免 Path 越界导致 dispatchGesture 直接拒绝。 */
    private fun tapPath(x: Int, y: Int): Path {
        val (width, height) = displaySize()
        val sx = x.coerceIn(0, width - 1)
        val sy = y.coerceIn(0, height - 1)
        var ex = if (sx < width - 1) sx + 1 else (sx - 1).coerceAtLeast(0)
        var ey = sy
        if (ex == sx) {
            ey = if (sy < height - 1) sy + 1 else (sy - 1).coerceAtLeast(0)
        }
        return Path().apply {
            moveTo(sx.toFloat(), sy.toFloat())
            lineTo(ex.toFloat(), ey.toFloat())
        }
    }

    private fun displaySize(): Pair<Int, Int> = DisplaySize.current(this)

    /**
     * 等待系统真正回调完成。
     *
     * 一旦 dispatchGesture 返回 true，就不能再用超时把结果判成“未派发”：
     * 手势可能已经落地，降级到 ADB 会造成重复点击。此处的等待由上层
     * [com.aixiaohuadb.exec.executionBudgetMs] 的 withTimeout 兜底；
     * 协程被取消时会释放 Mutex，不会永久占住派发通道。
     */
    private suspend fun dispatchAwait(path: Path, durationMs: Long): Boolean {
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, durationMs.coerceAtLeast(1L)))
            .build()
        return dispatchAwait(gesture)
    }

    private suspend fun dispatchAwait(gesture: GestureDescription): Boolean =
        withContext(Dispatchers.Main.immediate) {
            dispatchMutex.withLock {
                suspendCancellableCoroutine { continuation ->
                    val callback = object : GestureResultCallback() {
                        override fun onCompleted(gestureDescription: GestureDescription?) {
                            if (continuation.isActive) continuation.resume(true)
                        }

                        override fun onCancelled(gestureDescription: GestureDescription?) {
                            if (continuation.isActive) continuation.resume(false)
                        }
                    }
                    val accepted = runCatching { dispatchGesture(gesture, callback, null) }
                        .getOrDefault(false)
                    if (!accepted && continuation.isActive) continuation.resume(false)
                }
            }
        }

    companion object {
        private const val DOUBLE_CLICK_WINDOW_MS = 350L

        @Volatile
        var instance: VoiceAccessibilityService? = null
            private set
    }
}
