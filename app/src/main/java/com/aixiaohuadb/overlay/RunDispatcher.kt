package com.aixiaohuadb.overlay

import com.aixiaohuadb.exec.ExecResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext

/** 一个待跑请求：脚本或组合。 */
data class RunRequest(val target: PinTarget, val targetId: Long, val name: String) {
    val key: String get() = OverlayPin.idFor(target, targetId)
}

enum class SubmitOutcome { Started, Queued, Stopped, AlreadyQueued, QueueFull, Blocked }

/**
 * 串行执行队列：悬浮按钮、Orb 脚本列表、语音都经这里，保证同一时刻只有一个脚本在回放。
 * - 再点正在跑的按钮 = 停止（并清空排队）
 * - 跑的过程中点别的按钮 = 排队，最多 [MAX_QUEUE] 个
 * - 任一脚本失败 = 清空队列，避免换装等顺序脚本在失败后继续乱点
 */
class RunDispatcher(
    private val scope: CoroutineScope,
    private val runMacro: suspend (macroId: Long) -> ExecResult,
    /** 返回非空文案表示当前不允许执行（例如正在录制）。 */
    private val blockedReason: () -> String?,
    private val comboOf: (Long) -> MacroCombo?,
) {
    private val queue = ArrayDeque<RunRequest>()
    private var worker: Job? = null

    private val _running = MutableStateFlow<RunRequest?>(null)
    val running: StateFlow<RunRequest?> = _running.asStateFlow()

    private val _queued = MutableStateFlow<List<RunRequest>>(emptyList())
    val queued: StateFlow<List<RunRequest>> = _queued.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    @Synchronized
    fun submit(request: RunRequest): SubmitOutcome {
        blockedReason()?.let {
            _messages.tryEmit(it)
            return SubmitOutcome.Blocked
        }
        val current = _running.value
        if (current != null) {
            if (current.key == request.key) {
                stopAllLocked()
                _messages.tryEmit("已停止「${request.name}」")
                return SubmitOutcome.Stopped
            }
            if (queue.any { it.key == request.key }) return SubmitOutcome.AlreadyQueued
            if (queue.size >= MAX_QUEUE) {
                _messages.tryEmit("队列已满（最多 $MAX_QUEUE 个）")
                return SubmitOutcome.QueueFull
            }
            queue.addLast(request)
            publishQueue()
            return SubmitOutcome.Queued
        }
        queue.addLast(request)
        publishQueue()
        startWorkerLocked()
        return SubmitOutcome.Started
    }

    @Synchronized
    fun stopAll() = stopAllLocked()

    private fun stopAllLocked() {
        queue.clear()
        publishQueue()
        worker?.cancel()
        worker = null
        _running.value = null
    }

    private fun publishQueue() {
        _queued.value = queue.toList()
    }

    private fun startWorkerLocked() {
        worker?.cancel()
        worker = scope.launch {
            try {
                while (true) {
                    val next = synchronized(this@RunDispatcher) {
                        val head = queue.removeFirstOrNull()
                        _running.value = head
                        publishQueue()
                        head
                    } ?: break
                    val ok = runRequest(next)
                    if (!ok) {
                        synchronized(this@RunDispatcher) {
                            queue.clear()
                            publishQueue()
                        }
                        break
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } finally {
                synchronized(this@RunDispatcher) {
                    if (worker?.isActive != true || queue.isEmpty()) {
                        _running.value = null
                    }
                }
            }
        }
    }

    private suspend fun runRequest(request: RunRequest): Boolean = when (request.target) {
        PinTarget.Macro -> runOne(request.targetId, request.name)
        PinTarget.Combo -> {
            val combo = comboOf(request.targetId)
            if (combo == null || combo.items.isEmpty()) {
                _messages.tryEmit("组合「${request.name}」是空的")
                false
            } else {
                var ok = true
                for ((index, item) in combo.items.withIndex()) {
                    if (!runOne(item.macroId, "${combo.name} ${index + 1}/${combo.items.size}")) {
                        ok = false
                        break
                    }
                    if (index < combo.items.lastIndex && item.gapMs > 0) delay(item.gapMs)
                }
                ok
            }
        }
    }

    private suspend fun runOne(macroId: Long, label: String): Boolean {
        val result = runMacro(macroId)
        if (!result.success) {
            _messages.tryEmit("「$label」失败：${result.message.ifBlank { "未知原因" }}")
        }
        return result.success
    }

    companion object {
        const val MAX_QUEUE = 3
    }
}
