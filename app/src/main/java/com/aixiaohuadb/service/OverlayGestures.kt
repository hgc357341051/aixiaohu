package com.aixiaohuadb.service

import android.view.View
import kotlin.math.roundToInt

/**
 * 悬浮控件手势的纯逻辑部分：可单测的自由拖动夹取 + 拖动视觉反馈。
 * 边界只做防越界 clamp，不做吸边/靠右；用户松手位置就是最终位置。
 */
internal object OverlayGestures {

    /** 位置夹取到屏幕内：只限制 0..max，中心区域保持原样。 */
    fun clampPosition(
        x: Int,
        y: Int,
        width: Int,
        height: Int,
        screenWidth: Int,
        screenHeight: Int,
    ): Pair<Int, Int> {
        val maxX = (screenWidth - width).coerceAtLeast(0)
        val maxY = (screenHeight - height).coerceAtLeast(0)
        return x.coerceIn(0, maxX) to y.coerceIn(0, maxY)
    }

    /** 拖起视觉反馈：放大 1.1 + 提亮 */
    fun lift(view: View) {
        view.scaleX = 1.1f
        view.scaleY = 1.1f
        view.alpha = (view.alpha + 0.1f).coerceAtMost(1f)
    }

    /** 松手：只还原拖起反馈，不做位置动画，避免视觉上"滑到边缘"。 */
    fun release(view: View) {
        view.scaleX = 1f
        view.scaleY = 1f
    }

    /**
     * 控制面板的边缘吸附：只有松手位置真正靠近左/右边缘（阈值内）才吸过去，
     * 中间区域原样返回，避免"拖到中间自动靠边"。指令按钮不调用此函数，保持完全自由。
     */
    fun snapPanelX(
        x: Int,
        width: Int,
        screenWidth: Int,
        marginPx: Int,
        thresholdPx: Int,
    ): Int {
        val maxX = (screenWidth - width).coerceAtLeast(0)
        val safe = x.coerceIn(0, maxX)
        return when {
            safe <= thresholdPx -> marginPx.coerceAtMost(maxX)
            safe >= maxX - thresholdPx -> (maxX - marginPx).coerceAtLeast(0)
            else -> safe
        }
    }

    /** 面板内容区高度上限：按屏幕高度取比例，横屏也能完整落在可视区内。 */
    fun panelContentMaxHeightPx(screenHeight: Int, ratio: Float, minPx: Int): Int =
        (screenHeight * ratio.coerceIn(0.1f, 0.9f)).toInt().coerceAtLeast(minPx)

    /** 位移是否超过判定阈值（dp → px） */
    fun exceededSlop(dx: Float, dy: Float, slopPx: Float): Boolean =
        dx * dx + dy * dy > slopPx * slopPx

    fun dp(context: android.content.Context, value: Float): Int =
        (value * context.resources.displayMetrics.density).roundToInt()
}
