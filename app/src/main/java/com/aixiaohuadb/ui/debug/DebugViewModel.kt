package com.aixiaohuadb.ui.debug

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aixiaohuadb.config.AppConfig
import com.aixiaohuadb.di.AppContainer
import com.aixiaohuadb.monitor.Diagnostics
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 调试页数据：仅 dev flavor 可见。
 *
 * 主面板只暴露真实运行时状态或真实日志：遥测、DataStore 持久化结果、模型状态、
 * 下载进度、诊断日志。Demo 引擎强制分数只在“开发注入”折叠区使用，不参与主面板展示。
 */
class DebugViewModel(private val container: AppContainer) : ViewModel() {
    /**
     * 调试页独占高频指标流：主 UiState 不再承载 coarse/fine/lastUpdateMs，
     * 只有本页重组，作战台等主页面不会因为识别判决而抖动。
     */
    val metrics = container.metrics
    val logs: StateFlow<List<String>> = container.telemetry.recent
    val aliases = container.scriptAliasStore.aliases
    val bindings = container.macroBindingStore.bindings
    val modelStatus = container.voskModelStatus
    val downloadProgress = container.modelDownloadManager.progress

    val config: StateFlow<AppConfig> = container.settingsStore.configFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = AppConfig.DEFAULT,
    )

    private val _diagnostics = MutableStateFlow(Diagnostics.recent())
    val diagnostics: StateFlow<List<String>> = _diagnostics.asStateFlow()

    init {
        viewModelScope.launch {
            while (true) {
                _diagnostics.value = Diagnostics.recent()
                delay(1000L)
            }
        }
    }

    val engineInfo: String
        get() = "${container.currentFactory.javaClass.simpleName} / ${container.modelVersion} / " +
            container.currentFactory.wakeDetector().info.activeDelegate.name
}
