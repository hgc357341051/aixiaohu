package com.aixiaohuadb.ui.diagnostics

import android.content.Context
import android.content.Intent
import androidx.lifecycle.ViewModel
import com.aixiaohuadb.adb.AdbEndpointStore
import com.aixiaohuadb.adb.AdbPhase
import com.aixiaohuadb.di.AppContainer
import com.aixiaohuadb.monitor.Diagnostics
import com.aixiaohuadb.overlay.OverlayHost
import com.aixiaohuadb.overlay.OverlayPinStore
import com.aixiaohuadb.service.OverlayStore
import com.aixiaohuadb.util.PermissionState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class DiagnosticsUiState(
    val snapshot: DiagnosticSnapshot,
    val logs: List<String> = emptyList(),
    val message: String? = null,
)

/**
 * 异常自助修复页状态：读取全部真源后交给纯模型分类，修复动作复用已有 Intent / 服务入口。
 * 不新增后台轮询；返回前台与点「重新检测」时刷新，避免诊断本身变成常驻耗电源。
 */
class DiagnosticsViewModel(
    private val context: Context,
    private val container: AppContainer,
) : ViewModel() {

    private val _ui = MutableStateFlow(DiagnosticsUiState(snapshot = readSnapshot(), logs = Diagnostics.recent()))
    val ui: StateFlow<DiagnosticsUiState> = _ui.asStateFlow()

    fun onResume() = refresh()

    fun refresh() {
        _ui.update { it.copy(snapshot = readSnapshot(), logs = Diagnostics.recent()) }
    }

    fun dismissMessage() = _ui.update { it.copy(message = null) }

    /** 需要导航的动作由屏幕层处理；这里只执行系统跳转与服务重启。 */
    fun apply(action: DiagnosticAction) {
        Diagnostics.record("diagnostics", "fix_requested", action.name)
        when (action) {
            DiagnosticAction.OPEN_OVERLAY_SETTINGS -> open(PermissionState.overlaySettingsIntent(context))
            DiagnosticAction.OPEN_ACCESSIBILITY_SETTINGS -> open(PermissionState.accessibilitySettingsIntent())
            DiagnosticAction.OPEN_BATTERY_SETTINGS -> open(PermissionState.batteryOptimizationIntent(context))
            DiagnosticAction.RESTART_OVERLAY_SERVICE -> restartOverlay()
            DiagnosticAction.OPEN_ADB, DiagnosticAction.OPEN_VOICE_SETTINGS -> Unit
        }
        refresh()
    }

    private fun restartOverlay() {
        if (!OverlayPinStore.prefs.value.masterEnabled) {
            _ui.update { it.copy(message = "悬浮总开关处于关闭状态，请先在「悬浮窗管理」里开启后再重启服务。") }
            return
        }
        OverlayHost.refresh(context)
        _ui.update { it.copy(message = "已请求重启悬浮服务；服务启动是异步的，若下方仍显示未运行请稍后点「重新检测」。") }
    }

    private fun open(intent: Intent) {
        runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { Diagnostics.record("diagnostics", "open_setting_failed", it.message ?: "unknown") }
    }

    private fun readSnapshot(): DiagnosticSnapshot {
        val adb = container.adbClient.status.value
        val bridge = container.adbBridgeController.state.value
        return DiagnosticSnapshot(
            overlayGranted = PermissionState.overlayGranted(context),
            accessibilityGranted = PermissionState.accessibilityEnabled(context),
            overlayEnabled = OverlayPinStore.prefs.value.masterEnabled,
            overlayServiceRunning = OverlayHost.isRunning(),
            micGranted = PermissionState.micGranted(context),
            batteryIgnored = PermissionState.batteryOptimizationIgnored(context),
            voiceState = container.voiceLifecycle.state.value.name,
            adbPhase = adb.phase.name,
            adbConnected = adb.phase == AdbPhase.CONNECTED,
            adbDesired = AdbEndpointStore.desired(),
            adbEndpoint = AdbEndpointStore.load()?.let { "${it.host}:${it.port}" },
            adbBridgeMessage = bridge.message,
        )
    }
}
