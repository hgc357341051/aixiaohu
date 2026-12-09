package com.aixiaohuadb.ui.debug

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.modifier.Modifier
import androidx.compose.ui.unit.dp
import com.aixiaohuadb.config.RecognitionSource
import com.aixiaohuadb.inference.api.ControlWord
import com.aixiaohuadb.inference.vosk.DownloadState
import com.aixiaohuadb.ui.AppViewModel
import com.aixiaohuadb.ui.common.CodeBlock
import com.aixiaohuadb.ui.common.InfoCard
import com.aixiaohuadb.ui.common.QuietButton
import com.aixiaohuadb.ui.common.ScreenFrame
import com.aixiaohuadb.ui.common.SectionCard
import com.aixiaohuadb.ui.common.SectionTitle
import com.aixiaohuadb.ui.common.StatusBadge
import com.aixiaohuadb.ui.common.Tone
import com.aixiaohuadb.ui.common.WarningCard
import com.aixiaohuadb.ui.theme.Brand
import com.aixiaohuadb.ui.theme.Muted
import com.aixiaohuadb.ui.theme.Spacing
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun DebugScreen(
    vm: DebugViewModel,
    appVm: AppViewModel,
    onTab: (String) -> Unit,
) {
    val logs by vm.logs.collectAsState()
    val diagnostics by vm.diagnostics.collectAsState()
    val aliases by vm.aliases.collectAsState()
    val bindings by vm.bindings.collectAsState()
    val modelStatus by vm.modelStatus.collectAsState()
    val download by vm.downloadProgress.collectAsState()
    val config by vm.config.collectAsState()
    val metrics by vm.metrics.collectAsState()
    val uiState by appVm.ui.collectAsState()
    // lastUpdateMs==0 表示尚无真实判决快照，此时一律显示「—」，不编造数值
    val hasSnapshot = metrics.lastUpdateMs > 0L
    var showDemoInjection by remember { mutableStateOf(false) }

    val scoreRows = if (metrics.recognitionSource == RecognitionSource.VOSK) {
        listOf(
            "ASR 得分" to metrics.asrScore,
            "声纹相似度" to metrics.speakerSim,
        )
    } else {
        listOf(
            "L1 粗检" to metrics.coarse,
            "L2 精检" to metrics.fine,
            "指令得分" to metrics.commandScore,
            "控制词得分" to metrics.controlScore,
            "声纹相似度" to metrics.speakerSim,
        )
    }

    ScreenFrame(title = "调试页", subtitle = "dev flavor · 真实状态观测", activeTab = "debug", onTab = onTab) {
        WarningCard(
            "本页主区域只展示真实运行时状态与真实日志：遥测、DataStore 持久化结果、模型状态、下载进度和诊断日志。" +
                "当前没有真实波形采集接口，因此不再展示模拟波形；开发注入默认收起，不能作为语音识别验证依据。",
        )

        SectionCard(icon = Icons.Filled.BugReport, title = "真实链路状态", tone = Tone.INFO) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                StatusBadge(text = "语音状态 ${uiState.voiceState.name}", tone = Tone.INFO)
                Spacer(Modifier.width(Spacing.sm))
                StatusBadge(
                    text = "生命周期 ${uiState.voiceLifecycle.name}",
                    tone = if (uiState.voiceLifecycle.name == "RUNNING") Tone.OK else Tone.NEUTRAL,
                )
            }
            Spacer(Modifier.height(Spacing.sm))
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                StatusBadge(
                    text = when (config.recognition.source) {
                        RecognitionSource.VOSK -> "配置识别源 VOSK"
                        RecognitionSource.CLASSIFIER -> "配置识别源 分类头"
                    },
                    tone = if (config.recognition.source == RecognitionSource.VOSK) Tone.INFO else Tone.NEUTRAL,
                )
                Spacer(Modifier.width(Spacing.sm))
                StatusBadge(text = "ASR 模式 ${config.recognition.asr.mode.name}", tone = Tone.NEUTRAL)
            }
            Spacer(Modifier.height(Spacing.sm))
            MetricLine("引擎实现", vm.engineInfo)
            MetricLine("引擎类型", if (uiState.isDemo) "Demo（仅说明引擎类型）" else "TFLite")
            MetricLine(
                "Vosk 模型",
                if (modelStatus.installed) "已安装 · ${formatBytes(modelStatus.totalBytes)}" else "未安装",
            )
            MetricLine("麦克风", if (metrics.audioCapturing) "真实采集中" else "未采集")
            MetricLine("ADB", if (metrics.adbConnected) "已连接" else "未连接")
        }

        SectionTitle("最近一次真实识别判决")
        InfoCard {
            StatusBadge(
                text = when (metrics.recognitionSource) {
                    RecognitionSource.VOSK -> "判决来源 VOSK ASR"
                    RecognitionSource.CLASSIFIER -> "判决来源 分类头"
                },
                tone = if (metrics.recognitionSource == RecognitionSource.VOSK) Tone.INFO else Tone.NEUTRAL,
            )
            Spacer(Modifier.height(Spacing.sm))
            if (!hasSnapshot) {
                Text("尚无真实判决快照，所有数值显示为「—」。", style = MaterialTheme.typography.labelSmall, color = Muted)
            } else {
                scoreRows.forEach { (label, value) ->
                    Row(modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.xs)) {
                        Text(label, style = MaterialTheme.typography.labelSmall, modifier = Modifier.width(104.dp))
                        Text(
                            String.format(Locale.CHINA, "%.2f", value.coerceIn(0f, 1f)),
                            style = MaterialTheme.typography.labelSmall,
                            color = Brand,
                        )
                    }
                }
            }
            Spacer(Modifier.height(Spacing.xs))
            MetricLine("最近槽位", if (metrics.commandId == null) "—" else "#${metrics.commandId}")
            MetricLine("控制词", if (hasSnapshot) metrics.control.name else "—")
            MetricLine("ASR 得分", formatScore(hasSnapshot, metrics.asrScore))
            MetricLine("更新时间", formatTime(metrics.lastUpdateMs))
        }

        SectionCard(icon = Icons.Filled.BugReport, title = "指令词预加载 / Grammar 输入") {
            val readyCount = aliases.count { it.isReady }
            MetricLine("READY 数量", "$readyCount / ${aliases.size}")
            if (aliases.isEmpty()) {
                Text("暂无别名记录。导入宏后可在此确认指令词。", style = MaterialTheme.typography.labelSmall, color = Muted)
            } else {
                aliases.takeLast(12).forEach { alias ->
                    Text(
                        "${alias.sourceName} → ${alias.phrase} · ${alias.state.name} · slot=${alias.slot} · ${alias.origin.name}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (alias.reason.isNotBlank()) {
                        Text("原因：${alias.reason}", style = MaterialTheme.typography.labelSmall, color = Muted)
                    }
                    Spacer(Modifier.height(Spacing.xs))
                }
            }
            Spacer(Modifier.height(Spacing.sm))
            Text("当前绑定（DataStore）", style = MaterialTheme.typography.labelSmall, color = Muted)
            if (bindings.isEmpty()) {
                Text("暂无绑定记录。", style = MaterialTheme.typography.labelSmall, color = Muted)
            } else {
                bindings.sortedBy { it.slot }.forEach { binding ->
                    MetricLine(
                        "slot ${binding.slot}",
                        "${binding.phrase} · macroId=${binding.macroId} · enabled=${binding.enabled}",
                    )
                }
            }
        }

        SectionCard(icon = Icons.Filled.BugReport, title = "Vosk 模型与内置下载") {
            MetricLine("模型目录", config.recognition.asr.modelDirName)
            MetricLine("模型状态", if (modelStatus.installed) "已安装" else "未安装")
            MetricLine(
                "下载状态",
                "${downloadStateLabel(download.state)} · ${formatBytes(download.downloadedBytes)} / ${formatBytes(download.totalBytes)}",
            )
            MetricLine("下载进度", String.format(Locale.CHINA, "%.1f%%", download.fraction * 100f))
            MetricLine("分片数量", if (download.chunkCount > 0) download.chunkCount.toString() else "—")
            if (download.message.isNotBlank()) MetricLine("说明", download.message)
        }

        SectionTitle(
            "开发注入（非真实语音）",
            action = if (showDemoInjection) "收起" else "展开",
            onAction = { showDemoInjection = !showDemoInjection },
        )
        if (showDemoInjection) {
            WarningCard("以下按钮只发送手工事件或注入 Demo 分数，不代表真实语音识别，也不能用于验收宏命中。验证语音请直接说话，并观察真实遥测 asr/macro_hit 或 control/*。")
            SectionCard(icon = Icons.Filled.BugReport, title = "状态机开发注入", tone = Tone.WARN) {
                Row(modifier = Modifier.fillMaxWidth()) {
                    QuietButton(
                        text = "注入唤醒 → 指令窗",
                        onClick = {
                            appVm.demoScores(0.85f, 0.95f, null, null, 0.9f)
                            appVm.demoWake()
                        },
                    )
                }
                Row(modifier = Modifier.fillMaxWidth()) {
                    QuietButton(text = "清除注入分数", onClick = { appVm.demoScores(null, null, null, null, null) })
                }
                Row(modifier = Modifier.fillMaxWidth()) {
                    QuietButton(text = "注入指令：槽位 1", onClick = { appVm.runCommand(0) })
                }
                Row(modifier = Modifier.fillMaxWidth()) {
                    QuietButton(text = "C1", onClick = { appVm.control(ControlWord.C1_EXIT_WAKE) })
                    QuietButton(text = "C2", onClick = { appVm.control(ControlWord.C2_EXIT_RECOG) })
                    QuietButton(text = "C3", onClick = { appVm.control(ControlWord.C3_PAUSE) })
                    QuietButton(text = "C4", onClick = { appVm.control(ControlWord.C4_RESUME) })
                }
            }
        }

        SectionTitle("坐标拾取")
        InfoCard {
            StatusBadge(text = "等待真实拾取 · 当前未接入", tone = Tone.WARN)
            Spacer(Modifier.height(Spacing.sm))
            Text(
                "真实坐标拾取尚未接入，当前不展示任何模拟坐标。基准换算：1080×2340 → 当前分辨率。",
                style = MaterialTheme.typography.labelSmall,
                color = Muted,
            )
        }

        SectionTitle("真实事件遥测（最近 8 条）")
        CodeBlock(
            title = "telemetry · 新在上",
            code = if (logs.isEmpty()) "暂无事件" else logs.takeLast(8).asReversed().joinToString("\n"),
        )

        SectionTitle("真实诊断日志（最近 12 条）")
        CodeBlock(
            title = "diagnostics · 新在上",
            code = if (diagnostics.isEmpty()) "暂无诊断日志" else diagnostics.take(12).joinToString("\n"),
        )
        Spacer(Modifier.height(Spacing.sm))
    }
}

@Composable
private fun MetricLine(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.xs)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = Muted, modifier = Modifier.width(104.dp))
        Text(value, style = MaterialTheme.typography.bodySmall)
    }
}

private fun formatScore(hasSnapshot: Boolean, value: Float): String =
    if (!hasSnapshot) "—" else String.format(Locale.CHINA, "%.2f", value.coerceIn(0f, 1f))

private fun formatTime(ms: Long): String =
    if (ms <= 0L) "—" else SimpleDateFormat("HH:mm:ss.SSS", Locale.CHINA).format(Date(ms))

private fun formatBytes(bytes: Long): String =
    if (bytes <= 0L) "—" else String.format(Locale.CHINA, "%.1f MB", bytes / 1048576.0)

private fun downloadStateLabel(state: DownloadState): String = when (state) {
    DownloadState.IDLE -> "空闲"
    DownloadState.PROBING -> "探测中"
    DownloadState.DOWNLOADING -> "下载中"
    DownloadState.MERGING -> "合并中"
    DownloadState.COMPLETED -> "已完成"
    DownloadState.PAUSED -> "已暂停"
    DownloadState.FAILED -> "失败"
    DownloadState.CANCELLED -> "已取消"
}
