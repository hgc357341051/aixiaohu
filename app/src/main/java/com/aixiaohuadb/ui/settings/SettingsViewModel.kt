package com.aixiaohuadb.ui.settings

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aixiaohuadb.config.AsrMode
import com.aixiaohuadb.config.RecognitionSource
import com.aixiaohuadb.config.Sensitivity
import com.aixiaohuadb.config.WakeMode
import com.aixiaohuadb.di.AppContainer
import com.aixiaohuadb.inference.api.Delegate
import com.aixiaohuadb.inference.vosk.DownloadProgress
import com.aixiaohuadb.inference.vosk.ModelDownloadManager
import com.aixiaohuadb.service.ControlMode
import com.aixiaohuadb.service.OverlayStore
import com.aixiaohuadb.voice.VoiceStartReason
import com.aixiaohuadb.voice.VoiceStopReason
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SettingsViewModel(private val container: AppContainer) : ViewModel() {
    val config = container.settingsStore.configFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = container.config,
    )
    val isDemo: Boolean get() = container.isDemoMode
    val modelVersion: String get() = container.modelVersion
    val activeDelegate = container.stateMachine.state // 供页面观察机态时使用
    val controlMode = OverlayStore.controlMode
    val voiceEnabled = container.voiceLifecycle.voiceEnabled
    val voiceLifecycleState = container.voiceLifecycle.state
    val modelStatus = container.voskModelStatus
    val downloadProgress = container.modelDownloadManager.progress

    private val _asrMessage = MutableStateFlow<String?>(null)
    val asrMessage: StateFlow<String?> = _asrMessage.asStateFlow()
    /** 语音总开关：唯一入口走生命周期控制器，物理启停麦克风/模型/通知 */
    fun setVoiceEnabled(enabled: Boolean) = viewModelScope.launch {
        if (enabled) {
            val result = container.voiceLifecycle.enable(VoiceStartReason.SETTINGS_TOGGLE)
            if (result.isSuccess && controlMode.value != ControlMode.VOICE) {
                OverlayStore.setControlMode(ControlMode.VOICE)
            }
        } else {
            container.voiceLifecycle.disable(VoiceStopReason.SETTINGS_TOGGLE)
            if (controlMode.value == ControlMode.VOICE) {
                OverlayStore.setControlMode(ControlMode.ACCESSIBILITY)
            }
        }
    }

    fun setControlMode(mode: ControlMode) = OverlayStore.setControlMode(mode)

    fun setWakeEnabled(value: Boolean) = viewModelScope.launch { container.settingsStore.setWakeEnabled(value) }
    fun setWakeMode(value: WakeMode) = viewModelScope.launch { container.settingsStore.setWakeMode(value) }
    fun setSensitivity(value: Sensitivity) = viewModelScope.launch { container.settingsStore.setSensitivity(value) }
    fun setDelegate(value: Delegate) = viewModelScope.launch { container.settingsStore.setDelegate(value) }
    fun setSpeakerEnabled(value: Boolean) = viewModelScope.launch { container.settingsStore.setSpeakerEnabled(value) }
    fun setExitConfirm(value: Boolean) = viewModelScope.launch { container.settingsStore.setExitConfirm(value) }
    fun setTempAllow(value: Boolean) = viewModelScope.launch { container.settingsStore.setTempAllow(value) }
    fun setRecognitionSource(value: RecognitionSource) = viewModelScope.launch {
        container.settingsStore.setRecognitionSource(value)
    }
    fun setAsrMode(value: AsrMode) = viewModelScope.launch {
        container.settingsStore.setAsrMode(value)
    }
    fun installVoskModel(uri: Uri) = viewModelScope.launch {
        _asrMessage.value = "正在导入离线模型…"
        val result = container.installVoskModel(uri)
        _asrMessage.value = result.fold(
            onSuccess = { "模型已安装：${it.dirName}" },
            onFailure = { "模型导入失败：${it.message ?: "未知错误"}" },
        )
    }
    fun dismissAsrMessage() { _asrMessage.value = null }

    // ---------------- 内置多线程下载 ----------------
    fun startModelDownload() {
        _asrMessage.value = "正在下载离线模型（多线程、支持断点续传）…"
        container.modelDownloadManager.start(
            ModelDownloadManager.DEFAULT_MODEL_URL,
            container.config.recognition.asr.modelDirName,
        )
    }

    fun pauseModelDownload() = container.modelDownloadManager.pause()
    fun resumeModelDownload() = container.modelDownloadManager.resume()
    fun retryModelDownload() = container.modelDownloadManager.retry()
    fun cancelModelDownload() {
        container.modelDownloadManager.cancel()
        _asrMessage.value = "已取消下载"
    }

    fun installDownloadedModel() = viewModelScope.launch {
        _asrMessage.value = "正在校验并安装已下载的模型…"
        val result = container.installDownloadedModel()
        _asrMessage.value = result.fold(
            onSuccess = { "模型已安装：${it.dirName}" },
            onFailure = { "安装失败：${it.message ?: "未知错误"}" },
        )
    }
    fun setFeedback(kind: FeedbackKind, value: Boolean) = viewModelScope.launch {
        when (kind) {
            FeedbackKind.TTS -> container.settingsStore.setFeedbackTts(value)
            FeedbackKind.VIBRATION -> container.settingsStore.setFeedbackVibration(value)
            FeedbackKind.OVERLAY -> container.settingsStore.setFeedbackOverlay(value)
        }
    }

    enum class FeedbackKind { TTS, VIBRATION, OVERLAY }
}
