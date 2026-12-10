package com.aixiaohuadb.service

import android.content.Context
import android.provider.Settings
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * 合规自研保活锚点：以 OverlayHostService（specialUse FGS）作为常驻宿主。
 *
 * 设计边界：
 * - 不读包名、不读前台状态，只依赖“用户总开关 + 悬浮窗权限”；
 * - 已运行时不重复 start，避免悬浮窗抖动；
 * - 用户显式关闭总开关后 [sync] 直接返回，不会复活。
 */
object KeepAliveManager {
    private const val TAG = "KeepAlive"
    private const val INIT_DELAY_MS = 300L
    private const val SYNC_INTERVAL_MS = 30_000L
    private const val TASK_REMOVED_DELAY_MS = 500L

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var scope: CoroutineScope? = null

    /** 由 App.onCreate 在 OverlayStore.init 之后调用 */
    fun init(context: Context) {
        if (scope != null) return
        appContext = context.applicationContext
        val newScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scope = newScope
        Log.d(TAG, "init")
        newScope.launch {
            // 等冷启动恢复完成，避免读到默认 overlayEnabled=true 误启动
            OverlayStore.initialized.first { it }
            delay(INIT_DELAY_MS)
            sync()
            while (true) {
                delay(SYNC_INTERVAL_MS)
                sync()
            }
        }
    }

    /** 幂等对齐：只在需要时拉起，绝不刷新已运行的服务 */
    fun sync() {
        val context = appContext ?: return
        val prefs = com.aixiaohuadb.overlay.OverlayPinStore.prefs.value
        if (!prefs.masterEnabled) return
        if (!Settings.canDrawOverlays(context)) return
        if (com.aixiaohuadb.overlay.OverlayHost.isRunning()) return
        Log.d(TAG, "overlay service not running, start")
        // 启动失败必须可观测：Android 12+ 后台 startForegroundService 会被系统拒绝，
        // 静默吞掉会让"保活看似开启实则没起"无法定位。这里用 Log.e 明确标注。
        runCatching { com.aixiaohuadb.overlay.OverlayHost.start(context) }
            .onFailure { Log.e(TAG, "start overlay service failed (可能违反后台 FGS 启动限制)", it) }
    }

    /** 任务被划掉时延迟复核：只在这一进程仍存活时执行 */
    fun onOverlayTaskRemoved() {
        val current = scope ?: return
        Log.d(TAG, "overlay task removed, schedule sync")
        current.launch {
            delay(TASK_REMOVED_DELAY_MS)
            if (scope === current) sync()
        }
    }

    fun close() {
        scope?.cancel()
        scope = null
        appContext = null
    }
}
