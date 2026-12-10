package com.aixiaohuadb.service

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.aixiaohuadb.App
import com.aixiaohuadb.ui.MainActivity
import com.aixiaohuadb.voice.VoiceLifecycleState
import com.aixiaohuadb.voice.session.VoiceSessionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * 手机控制中心（下拉快捷开关）里的「小胡语音」磁贴。
 * 语音启动 → 磁贴点亮并显示当前状态；退出语音 → 磁贴熄灭。点按：未启动则开听，已启动则退出。
 */
class VoiceTileService : TileService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null

    private val container get() = (application as App).container

    override fun onStartListening() {
        super.onStartListening()
        job?.cancel()
        job = scope.launch {
            combine(container.voiceLifecycle.state, container.voiceSessionMachine.state) { life, session ->
                life to session
            }.collect { (life, session) -> render(life, session) }
        }
    }

    override fun onStopListening() {
        job?.cancel()
        job = null
        super.onStopListening()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onClick() {
        super.onClick()
        val active = container.voiceLifecycle.state.value.let {
            it == VoiceLifecycleState.RUNNING || it == VoiceLifecycleState.PAUSED || it == VoiceLifecycleState.STARTING
        }
        if (active) {
            container.exitVoiceSession()
            return
        }
        // 麦克风前台服务必须在前台发起：先把 App 拉到前台再开听。
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= 34) {
                val pi = PendingIntent.getActivity(this, 11, intent, PendingIntent.FLAG_IMMUTABLE)
                startActivityAndCollapse(pi)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        }
        container.openListenSession()
    }

    private fun render(life: VoiceLifecycleState, session: VoiceSessionState) {
        val tile = qsTile ?: return
        val active = life == VoiceLifecycleState.RUNNING || life == VoiceLifecycleState.PAUSED ||
            life == VoiceLifecycleState.STARTING
        tile.label = "小胡语音"
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= 29) {
            tile.subtitle = when {
                !active -> "已关闭"
                life == VoiceLifecycleState.PAUSED || session == VoiceSessionState.Paused -> "已暂停"
                session == VoiceSessionState.Executing -> "执行中"
                session == VoiceSessionState.ListeningWindow || session == VoiceSessionState.Continuous -> "聆听中"
                else -> "待命"
            }
        }
        tile.updateTile()
    }
}
