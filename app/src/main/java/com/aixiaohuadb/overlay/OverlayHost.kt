package com.aixiaohuadb.overlay

import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.util.Log

/**
 * 悬浮窗宿主门面：App 其它位置只通过它启停/刷新悬浮窗，不直接碰 Service。
 * 是否应该运行由 [OverlayPinStore.prefs] 与录制状态决定，见 AppContainer 的同步协程。
 */
object OverlayHost {
    const val EXTRA_START_ROUTE = "extra_start_route"
    const val ROUTE_OVERLAY = "overlay"

    fun isRunning(): Boolean = OverlayHostService.running

    fun start(context: Context) {
        if (!Settings.canDrawOverlays(context)) return
        val intent = Intent(context, OverlayHostService::class.java)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }.onFailure { Log.e("OverlayHost", "start failed (后台启动 FGS 受限?)", it) }
    }

    fun stop(context: Context) {
        if (!isRunning()) return
        runCatching { context.stopService(Intent(context, OverlayHostService::class.java)) }
    }

    /** 授权返回、诊断重启等场景：按当前开关对齐。 */
    fun refresh(context: Context) {
        if (OverlayPinStore.prefs.value.masterEnabled && Settings.canDrawOverlays(context)) {
            if (isRunning()) OverlayHostService.instance?.scheduleRender() else start(context)
        }
    }

    /** 进入/退出游戏内布局编辑；服务未运行时无效。 */
    fun setEditMode(on: Boolean) {
        OverlayHostService.instance?.setEditMode(on)
    }
}
