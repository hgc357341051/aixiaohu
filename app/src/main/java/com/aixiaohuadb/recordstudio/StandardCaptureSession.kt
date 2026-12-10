package com.aixiaohuadb.recordstudio

import android.content.Context
import android.graphics.Rect
import com.aixiaohuadb.adb.AdbClient
import com.aixiaohuadb.adb.AdbPhase
import com.aixiaohuadb.adb.AdbTouchRecorder
import com.aixiaohuadb.domain.macro.MacroAdapter
import com.aixiaohuadb.domain.macro.MacroStep
import com.aixiaohuadb.exec.DisplaySize
import com.aixiaohuadb.exec.ExecStep
import com.aixiaohuadb.service.recorder.AccessibilityRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 本次录制实际使用的采集方式。 */
enum class CaptureKind { None, Adb, Accessibility, Fake }

/**
 * 采集会话。触摸永远直达游戏：ADB 路径旁路读取内核事件，
 * 无障碍路径按下即实时转发，暂停 = 只是不记步。
 */
interface StandardCaptureSession {
    val kind: CaptureKind
    suspend fun start(): Boolean
    fun pauseOrResume(): Boolean
    fun stop(): List<MacroStep>
    fun cancel()
    fun destroy()
}

interface CaptureListener {
    fun onStep(step: MacroStep)
    fun onTick(elapsedMs: Long, stepCount: Int)
    fun onFinishRequested()
    fun onCancelRequested()
    fun onError(message: String)

    /** 非致命提示（例如采集方式降级）。 */
    fun onNotice(message: String) = Unit
}

/** 悬浮窗控制条占用的屏幕区域（像素）；ADB 采集到落在其中的触摸时丢弃，避免把「完成」键录成一步。 */
object RecordExclusion {
    @Volatile
    var rect: Rect? = null
}

/**
 * ADB 旁路采集：通过 `getevent` 读取触摸屏原始事件，不放任何覆盖层，不转发、不注入。
 * 游戏收到的就是真实触摸，因此「点商店→商店打开」不会有延迟或丢失。
 */
class AdbGeteventCaptureSession(
    private val context: Context,
    private val client: AdbClient,
    private val scope: CoroutineScope,
    private val listener: CaptureListener,
) : StandardCaptureSession {
    override val kind: CaptureKind = CaptureKind.Adb

    private val lock = Any()
    private var recorder: AdbTouchRecorder? = null
    private var ticker: Job? = null
    private var startedAtMs = 0L

    @Volatile
    private var started = false

    @Volatile
    private var paused = false

    /** accumulator 里被丢弃的步骤下标（暂停期间/落在控制条上）。 */
    private val ignored = HashSet<Int>()
    private var seen = 0
    private var kept = 0

    @Volatile
    private var startError: String? = null

    val lastStartError: String? get() = startError

    override suspend fun start(): Boolean = withContext(Dispatchers.IO) {
        if (client.status.value.phase != AdbPhase.CONNECTED) {
            startError = "ADB 未连接"
            return@withContext false
        }
        destroy()
        synchronized(lock) {
            ignored.clear()
            seen = 0
            kept = 0
        }
        paused = false
        started = false
        startError = null
        val next = AdbTouchRecorder(client, scope)
        val ok = runCatching {
            next.start(
                onUpdate = { steps -> onUpdate(steps) },
                onError = { message ->
                    if (started) {
                        listener.onError(message)
                    } else {
                        startError = message
                    }
                },
            )
        }.getOrElse {
            startError = it.message ?: "ADB 采集启动失败"
            false
        }
        if (!ok) {
            runCatching { next.stop() }
            return@withContext false
        }
        synchronized(lock) { recorder = next }
        startedAtMs = System.currentTimeMillis()
        started = true
        ticker = scope.launch {
            while (isActive) {
                delay(500L)
                listener.onTick(System.currentTimeMillis() - startedAtMs, synchronized(lock) { kept })
            }
        }
        true
    }

    private fun onUpdate(steps: List<ExecStep>) {
        val fresh = ArrayList<MacroStep>()
        synchronized(lock) {
            while (seen < steps.size) {
                val index = seen++
                val step = steps[index]
                if (paused || insideExcluded(step)) {
                    ignored += index
                } else {
                    kept++
                    MacroAdapter.fromExecSteps(listOf(step)).firstOrNull()?.let { fresh += it }
                }
            }
        }
        fresh.forEach { listener.onStep(it) }
    }

    private fun insideExcluded(step: ExecStep): Boolean {
        val rect = RecordExclusion.rect ?: return false
        val (w, h) = DisplaySize.current(context)
        val (bx, by) = when (step) {
            is ExecStep.Tap -> step.x to step.y
            is ExecStep.Swipe -> step.fromX to step.fromY
            else -> return false
        }
        val px = bx * w / MacroAdapter.BASE_WIDTH
        val py = by * h / MacroAdapter.BASE_HEIGHT
        val margin = (context.resources.displayMetrics.density * 6).toInt()
        return px >= rect.left - margin && px <= rect.right + margin &&
            py >= rect.top - margin && py <= rect.bottom + margin
    }

    override fun pauseOrResume(): Boolean {
        paused = !paused
        return paused
    }

    override fun stop(): List<MacroStep> {
        ticker?.cancel()
        ticker = null
        val active = synchronized(lock) { recorder.also { recorder = null } }
        val all = active?.stop().orEmpty()
        val keptSteps = synchronized(lock) {
            val drop = HashSet(ignored)
            val seenNow = seen
            // stop() 时 accumulator 可能还吐出了一步未到过 onUpdate 的收尾手势（多半是点「完成」那一下），
            // 这类未分类的步骤再按控制条区域补判一次。
            all.filterIndexed { index, step ->
                index !in drop && (index < seenNow || !insideExcluded(step))
            }
        }.toMutableList()
        // 最后一步之后的等待没有意义（是用户去点「完成」的时间）
        val last = keptSteps.lastOrNull()
        if (last != null) keptSteps[keptSteps.lastIndex] = when (last) {
            is ExecStep.Tap -> last.copy(delayAfterMs = 0L)
            is ExecStep.Swipe -> last.copy(delayAfterMs = 0L)
            is ExecStep.MultiGesture -> last.copy(delayAfterMs = 0L)
            is ExecStep.Wait -> last.copy(delayAfterMs = 0L)
            is ExecStep.Verify -> last
        }
        started = false
        return MacroAdapter.fromExecSteps(keptSteps)
    }

    override fun cancel() {
        ticker?.cancel()
        ticker = null
        val active = synchronized(lock) { recorder.also { recorder = null } }
        runCatching { active?.stop() }
        started = false
    }

    override fun destroy() {
        cancel()
    }
}

/** 无障碍兜底：全屏层按下即实时转发给游戏。 */
class AccessibilityCaptureSession(
    context: Context,
    private val listener: CaptureListener,
) : StandardCaptureSession {
    override val kind: CaptureKind = CaptureKind.Accessibility

    private val appContext = context.applicationContext
    private var recorder: AccessibilityRecorder? = null

    override suspend fun start(): Boolean = withContext(Dispatchers.Main.immediate) {
        destroy()
        val next = AccessibilityRecorder(
            appContext,
            object : AccessibilityRecorder.Listener {
                override fun onStep(step: MacroStep) = listener.onStep(step)
                override fun onTick(elapsedMs: Long, stepCount: Int) =
                    listener.onTick(elapsedMs, stepCount)
                override fun onFinishRequested() = listener.onFinishRequested()
                override fun onCancelRequested() = listener.onCancelRequested()
                override fun onError(message: String) = listener.onError(message)
            },
        )
        if (!next.start()) {
            next.destroy()
            return@withContext false
        }
        recorder = next
        true
    }

    override fun pauseOrResume(): Boolean = recorder?.togglePause() ?: false

    override fun stop(): List<MacroStep> {
        val steps = recorder?.stop().orEmpty()
        recorder?.destroy()
        recorder = null
        return steps
    }

    override fun cancel() {
        recorder?.cancel()
        recorder?.destroy()
        recorder = null
    }

    override fun destroy() {
        recorder?.destroy()
        recorder = null
    }
}

/**
 * 优先 ADB 旁路采集；ADB 不可用或 getevent 无权限时自动降级为无障碍实时转发，并给出提示。
 */
class PreferredCaptureSession(
    private val adb: StandardCaptureSession?,
    private val accessibility: StandardCaptureSession,
    private val listener: CaptureListener,
) : StandardCaptureSession {
    private var active: StandardCaptureSession? = null

    override val kind: CaptureKind get() = active?.kind ?: CaptureKind.None

    override suspend fun start(): Boolean {
        if (adb != null) {
            if (adb.start()) {
                active = adb
                return true
            }
            val reason = (adb as? AdbGeteventCaptureSession)?.lastStartError
            listener.onNotice(
                "ADB 采集不可用${reason?.let { "（$it）" }.orEmpty()}，已切换到兼容模式（可能有轻微延迟）",
            )
        }
        if (accessibility.start()) {
            active = accessibility
            return true
        }
        return false
    }

    override fun pauseOrResume(): Boolean = active?.pauseOrResume() ?: false
    override fun stop(): List<MacroStep> = active?.stop().orEmpty().also { active = null }
    override fun cancel() {
        active?.cancel()
        active = null
    }

    override fun destroy() {
        adb?.destroy()
        accessibility.destroy()
        active = null
    }
}

/** 单测用：内存记步，不碰系统窗口。 */
class FakeCaptureSession(
    private val listener: CaptureListener,
) : StandardCaptureSession {
    override val kind: CaptureKind = CaptureKind.Fake

    private val steps = mutableListOf<MacroStep>()
    private var running = false
    private var paused = false

    override suspend fun start(): Boolean {
        steps.clear()
        running = true
        paused = false
        return true
    }

    override fun pauseOrResume(): Boolean {
        if (!running) return false
        paused = !paused
        return paused
    }

    override fun stop(): List<MacroStep> {
        running = false
        return steps.toList()
    }

    override fun cancel() {
        running = false
        steps.clear()
    }

    override fun destroy() {
        running = false
        steps.clear()
    }

    fun recordStepForTest(step: MacroStep) {
        if (!running || paused) return
        steps += step
        listener.onStep(step)
        listener.onTick(0L, steps.size)
    }
}
