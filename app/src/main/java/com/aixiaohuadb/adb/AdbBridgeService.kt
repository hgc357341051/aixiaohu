package com.aixiaohuadb.adb

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import com.aixiaohuadb.App
import com.aixiaohuadb.R
import com.aixiaohuadb.service.OverlayStore
import com.aixiaohuadb.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** ADB 长连接前台宿主：只负责进程存活与 5s 心跳，命令全部走 AdbClient 队列 */
class AdbBridgeService : Service() {
    companion object {
        const val CHANNEL_ID = "adb_bridge_channel"
        const val NOTIFICATION_ID = 2002

        /** 必须由可见 Activity 调用；失败原因返回给调用方，禁止静默吞掉 */
        fun start(context: Context, sessionId: Int): Result<Unit> = runCatching {
            val intent = Intent(context, AdbBridgeService::class.java)
                .putExtra(AdbStartActivity.EXTRA_SESSION_ID, sessionId)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }

    private var sessionId: Int = -1
    private var scope: CoroutineScope? = null
    private var foregroundStarted = false
    private val controller get() = (application as App).container.adbBridgeController

    /** onCreate/onStartCommand 的恢复判定协程；onDestroy 统一取消，避免 STICKY 重建竞态 */
    private var restoreScope: CoroutineScope? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        // 不再在 onCreate 同步判定：OverlayStore 模式为异步 DataStore 恢复，
        // 此刻读取会得到默认 ACCESSIBILITY，误拒合法的 ADB 恢复。判定统一移到 onStartCommand 的协程。
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val explicitSid = intent?.getIntExtra(AdbStartActivity.EXTRA_SESSION_ID, -1) ?: -1
        restoreScope?.cancel()
        val restoreJob = SupervisorJob()
        val current = CoroutineScope(Dispatchers.Main + restoreJob)
        restoreScope = current
        current.launch {
            // 冷启动/STICKY 重建：等待 OverlayStore 恢复真实模式后再判定，避免默认 ACCESSIBILITY 误拒。
            // 该 flow 在读取成功/失败后都会置 true（见 OverlayStore.init finally），不会永久挂起。
            withContext(Dispatchers.IO) { OverlayStore.initialized.first { it } }
            val sid: Int
            if (explicitSid >= 0) {
                // 可见 trampoline 带来的显式启动：仍按 session 严格校验，拒绝 stop 后的过期回调
                if (!controller.isActive(explicitSid)) {
                    stopSelfSafely()
                    return@launch
                }
                sid = explicitSid
            } else {
                // STICKY 重建的 intent 为 null：只在 ADB 模式 + 用户仍希望保活 + 有端点时恢复
                if (!controller.restoreAfterProcessDeath()) {
                    stopSelfSafely()
                    return@launch
                }
                sid = controller.activeSessionId()
            }
            if (sid < 0 || !controller.isActive(sid)) {
                stopSelfSafely()
                return@launch
            }
            if (sessionId != sid || !foregroundStarted) startSession(sid)
        }
        // 显式 stop() 由 controller 断开连接并停服务；系统回收后允许 STICKY 重建。
        return START_STICKY
    }

    /**
     * 从恢复判定协程回调 stopSelf：判定失败（过期 session / 非 ADB 模式 / 无端点）时停止服务。
     * 过期协程在 await 期间若已被 stop→onDestroy 取消，cancellable 的 first{it} 会直接中止，
     * 不会走到这里；因此这里无条件 stop 是安全的，不构成对新 session 的误杀。
     */
    private fun stopSelfSafely() {
        stopSelf()
    }

    /** FGS 在 onStartCommand 阶段启动，满足 5s 约束；只有真正 startForeground 成功才回调确认 */
    private fun startSession(sid: Int) {
        scope?.cancel()
        scope = null
        sessionId = sid
        if (!foregroundStarted) {
            val foreground = runCatching { startForeground(NOTIFICATION_ID, buildNotification()) }
            if (foreground.isFailure) {
                val reason = foreground.exceptionOrNull()?.message ?: "未知错误"
                controller.reportForegroundStartFailed("ADB 前台服务启动失败：$reason", sid)
                stopSelf()
                return
            }
            foregroundStarted = true
        }
        controller.reportForegroundStarted(sid)
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scope?.launch {
            while (isActive) {
                controller.heartbeatTick(sid)
                // 通知文案跟随真实 phase，重连/异常时用户看得到，杜绝"已断开却显示保持中"
                refreshNotification()
                delay(controller.heartbeatIntervalMs())
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        restoreScope?.cancel()
        restoreScope = null
        scope?.cancel()
        scope = null
        foregroundStarted = false
        getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
        controller.onServiceDestroyed(sessionId)
        super.onDestroy()
    }

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "ADB 长连接", NotificationManager.IMPORTANCE_LOW),
        )
    }

    /** 通知文案严格反映 controller 真实状态，不再用静态"长连接保持中"误导用户 */
    private fun refreshNotification() {
        if (!foregroundStarted) return
        runCatching {
            getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, buildNotification())
        }
    }

    private fun buildNotification(): Notification {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), flags)
        val state = controller.state.value
        val (title, text) = when (state.phase) {
            AdbBridgePhase.CONNECTED -> "ADB 已连接" to "长连接正常 · 可随时下发命令"
            AdbBridgePhase.CONNECTING -> "ADB 连接中" to "正在建立连接，请稍候"
            AdbBridgePhase.RECONNECTING -> "ADB 重连中" to
                "链路中断，正在第 ${state.retryCount} 次重连"
            AdbBridgePhase.ERROR -> "ADB 连接异常" to
                (state.message ?: "请打开 ADB 页检查连接")
            AdbBridgePhase.OFF -> "ADB 命令模式" to "未连接 · 点击打开 ADB 页"
        }
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_overlay_controller_silhouette)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }
}
