package com.aixiaohuadb.overlay

import com.aixiaohuadb.exec.ExecStep
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicInteger

/** 归一化矩形，0..1，相对整屏。 */
data class NormRect(val left: Float, val top: Float, val right: Float, val bottom: Float)

/**
 * 回放闸门：脚本回放期间，只让「会被注入点击打到」的悬浮窗临时不可触摸，
 * 其余悬浮窗保持可点，这样回放中仍可点别的按钮排队，同时注入点击不会落在悬浮窗上。
 */
object PlaybackGate {
    private val tokens = AtomicInteger(0)
    private val active = LinkedHashMap<Int, List<NormRect>>()

    private val _regions = MutableStateFlow<List<NormRect>>(emptyList())

    /** 当前所有回放会触碰到的区域（已合并）。为空表示没有回放。 */
    val regions: StateFlow<List<NormRect>> = _regions.asStateFlow()

    private val _playing = MutableStateFlow(false)
    val playing: StateFlow<Boolean> = _playing.asStateFlow()

    fun begin(steps: List<ExecStep>): Int {
        val token = tokens.incrementAndGet()
        synchronized(active) {
            active[token] = regionsOf(steps)
            publish()
        }
        return token
    }

    fun end(token: Int) {
        synchronized(active) {
            active.remove(token)
            publish()
        }
    }

    private fun publish() {
        _playing.value = active.isNotEmpty()
        _regions.value = active.values.flatten()
    }

    /** 步骤坐标是 1080x2340 基准，与屏幕朝向无关，直接按比例归一化。 */
    internal fun regionsOf(steps: List<ExecStep>): List<NormRect> {
        val out = ArrayList<NormRect>()
        fun nx(x: Int) = (x / BASE_W).coerceIn(0f, 1f)
        fun ny(y: Int) = (y / BASE_H).coerceIn(0f, 1f)
        steps.forEach { step ->
            when (step) {
                is ExecStep.Tap -> out += NormRect(nx(step.x), ny(step.y), nx(step.x), ny(step.y))
                is ExecStep.Swipe -> out += NormRect(
                    minOf(nx(step.fromX), nx(step.toX)),
                    minOf(ny(step.fromY), ny(step.toY)),
                    maxOf(nx(step.fromX), nx(step.toX)),
                    maxOf(ny(step.fromY), ny(step.toY)),
                )
                is ExecStep.MultiGesture -> step.pointers.forEach { pointer ->
                    val xs = pointer.points.map { nx(it.x) }
                    val ys = pointer.points.map { ny(it.y) }
                    if (xs.isNotEmpty() && ys.isNotEmpty()) {
                        out += NormRect(xs.min(), ys.min(), xs.max(), ys.max())
                    }
                }
                is ExecStep.Wait, is ExecStep.Verify -> Unit
            }
        }
        return out
    }

    private const val BASE_W = 1080f
    private const val BASE_H = 2340f
}
