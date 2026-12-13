package com.aixiaohuadb.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VideogameAsset
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.aixiaohuadb.BuildConfig
import com.aixiaohuadb.config.AsrMode
import com.aixiaohuadb.config.RecognitionSource
import com.aixiaohuadb.config.Sensitivity
import com.aixiaohuadb.config.WakeMode
import com.aixiaohuadb.inference.api.Delegate
import com.aixiaohuadb.inference.vosk.DownloadState
import com.aixiaohuadb.service.ControlMode
import com.aixiaohuadb.ui.common.PillChip
import com.aixiaohuadb.ui.common.QuietButton
import com.aixiaohuadb.ui.common.ScreenFrame
import com.aixiaohuadb.ui.common.SectionCard
import com.aixiaohuadb.ui.common.Segment
import com.aixiaohuadb.ui.common.ToggleRow
import com.aixiaohuadb.ui.theme.Muted
import com.aixiaohuadb.ui.theme.Spacing
import com.aixiaohuadb.ui.theme.Warn

@Composable
fun SettingsScreen(
    vm: SettingsViewModel,
    onTab: (String) -> Unit,
    onVoiceprint: () -> Unit,
    onMapping: () -> Unit,
    onAdb: () -> Unit,
    onOverlay: () -> Unit,
    onPermissions: () -> Unit,
    onDiagnostics: () -> Unit,
    onBackup: () -> Unit,
    onPrivilegedLink: () -> Unit = {},
    onRecordStudio: () -> Unit = {},
    onDebug: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    var permissionRevision by remember { mutableIntStateOf(0) }
    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                permissionRevision++
                // 从系统设置授权返回后立即让服务重建悬浮件，避免"授权了但球不回来"
                com.aixiaohuadb.overlay.OverlayHost.refresh(context.applicationContext)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    // 读取 revision 触发重组，实时反映权限状态
    permissionRevision
    val config by vm.config.collectAsState()
    val controlMode by vm.controlMode.collectAsState()
    val voiceEnabled by vm.voiceEnabled.collectAsState()
    val lifecycleState by vm.voiceLifecycleState.collectAsState()
    val voiceRunning = lifecycleState == com.aixiaohuadb.voice.VoiceLifecycleState.RUNNING ||
        lifecycleState == com.aixiaohuadb.voice.VoiceLifecycleState.PAUSED
    val voiceStateHint = when {
        voiceRunning -> "运行中 · 麦克风与模型已加载"
        lifecycleState == com.aixiaohuadb.voice.VoiceLifecycleState.STOPPED ->
            "已记住开启 · 本次未自动拾音，点开关启动"
        else -> "默认关闭；开启才会启动麦克风、模型与常驻通知"
    }
    val asrMessage by vm.asrMessage.collectAsState()
    val modelStatus by vm.modelStatus.collectAsState()
    val download by vm.downloadProgress.collectAsState()
    val importVoskModel = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.installVoskModel(uri)
    }
    var pendingVoice by remember { mutableStateOf(false) }
    ScreenFrame(
        title = "设置",
        subtitle = "本地持久化 · ${BuildConfig.FLAVOR_NAME}",
        activeTab = "settings",
        onTab = onTab,
    ) {
        val corePerms = listOf(
            "悬浮窗" to com.aixiaohuadb.util.PermissionState.overlayGranted(context),
            "无障碍" to com.aixiaohuadb.util.PermissionState.accessibilityEnabled(context),
            "后台运行" to com.aixiaohuadb.util.PermissionState.batteryOptimizationIgnored(context),
        )
        val coreGranted = corePerms.count { it.second }
        SectionCard(icon = Icons.Filled.Security, title = "权限中心") {
            Text(
                "核心权限 $coreGranted/${corePerms.size} 项就绪。悬浮窗/无障碍被系统回收后，悬浮按钮会失效。",
                style = MaterialTheme.typography.labelSmall,
                color = Muted,
            )
            Spacer(Modifier.height(Spacing.xs))
            corePerms.forEach { (name, ok) ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                ) {
                    Text(
                        "${if (ok) "●" else "○"} $name",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (ok) androidx.compose.ui.graphics.Color(0xFF3DF5C8) else Warn,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        if (ok) "已授予" else "待授权",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (ok) Muted else Warn,
                    )
                }
            }
            Spacer(Modifier.height(Spacing.xs))
            QuietButton(text = if (coreGranted < corePerms.size) "前往授权 / 重新申请" else "查看全部权限", onClick = onPermissions)
            QuietButton(text = "异常自助修复", onClick = onDiagnostics)
        }

        SectionCard(icon = Icons.Filled.VideogameAsset, title = "控制模式") {
            Text(
                "默认无障碍模式，不拾音；语音需显式确认；ADB 保持后台长连接。",
                style = MaterialTheme.typography.labelSmall,
                color = Muted,
            )
            Segment(
                options = ControlMode.entries.map { it.label },
                selectedIndex = ControlMode.entries.indexOf(controlMode),
                onSelect = { index ->
                    val target = ControlMode.entries[index]
                    if (target == ControlMode.VOICE && !voiceRunning) pendingVoice = true
                    else vm.setControlMode(target)
                },
            )
        }

        SectionCard(icon = Icons.Filled.Mic, title = "语音识别") {
            ToggleRow(
                "语音识别总开关",
                voiceStateHint,
                voiceRunning,
            ) { enabled ->
                // 开关反映真实运行状态：STOPPED 时显示 OFF，点开即启动。
                // 仅在从未授权（持久值也是 false）时才弹确认，避免已记住开启的用户被重复询问。
                if (enabled && !voiceEnabled) pendingVoice = true else vm.setVoiceEnabled(enabled)
            }
            ToggleRow("语音唤醒开关", "总开关开启后才可能生效", config.voiceWakeup.enabled) { vm.setWakeEnabled(it) }
            SubLabel("运行模式", "voice / manual / manual_silent")
            Segment(
                options = listOf("voice", "manual", "silent"),
                selectedIndex = config.voiceWakeup.mode.ordinal,
                onSelect = { vm.setWakeMode(WakeMode.entries[it]) },
            )
            Spacer(Modifier.height(Spacing.md))
            SubLabel("灵敏度档位", "保守 / 标准 / 灵敏，控制 FAU 与召回")
            Segment(
                options = listOf("保守", "标准", "灵敏"),
                selectedIndex = config.sensitivity.ordinal,
                onSelect = { vm.setSensitivity(Sensitivity.entries[it]) },
            )
        }

        SectionCard(icon = Icons.Filled.Mic, title = "零训练指令识别（Vosk）") {
            SubLabel(
                "识别引擎",
                "产品默认 Vosk（本地 Grammar 匹配绑定短语）。分类头仅调试；未装模型时开听硬阻断，不回退 Demo。",
            )
            Segment(
                options = listOf("分类头(调试)", "Vosk"),
                selectedIndex = config.recognition.source.ordinal,
                onSelect = { vm.setRecognitionSource(RecognitionSource.entries[it]) },
            )
            ToggleRow(
                "仅指令窗启用 Vosk",
                "唤醒后开窗才加载识别会话，离开窗口立即取消",
                config.recognition.asr.mode == AsrMode.COMMAND_ONLY,
            ) {
                vm.setAsrMode(if (it) AsrMode.COMMAND_ONLY else AsrMode.OFF)
            }
            Spacer(Modifier.height(Spacing.sm))
            Text(
                if (modelStatus.installed) {
                    "模型已安装：${modelStatus.dirName}（${modelStatus.totalBytes / 1024 / 1024} MB）"
                } else {
                    "模型未安装。请下载 vosk-model-small-cn-0.22.zip 后导入；全程离线，不上传音频。"
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (modelStatus.installed) Muted else Warn,
            )
            QuietButton(text = "导入 Vosk 模型 ZIP", onClick = {
                importVoskModel.launch(arrayOf("application/zip", "application/octet-stream"))
            })
            Spacer(Modifier.height(Spacing.sm))
            SubLabel(
                "内置自动下载",
                "多线程分片下载、断点续传；完成后自动校验并安装，无需手动选文件。",
            )
            when (download.state) {
                DownloadState.COMPLETED -> {
                    Text("下载完成，等待安装。", style = MaterialTheme.typography.labelSmall, color = Muted)
                    QuietButton(text = "安装已下载模型", onClick = vm::installDownloadedModel)
                    QuietButton(text = "重新下载", onClick = vm::startModelDownload)
                }
                DownloadState.PAUSED -> {
                    DownloadProgressView(download)
                    Row {
                        QuietButton(text = "继续下载", onClick = vm::resumeModelDownload)
                        QuietButton(text = "取消下载", onClick = vm::cancelModelDownload)
                    }
                }
                DownloadState.FAILED -> {
                    Text(
                        "下载失败：${download.message}",
                        style = MaterialTheme.typography.labelSmall,
                        color = Warn,
                    )
                    DownloadProgressView(download)
                    Row {
                        QuietButton(text = "重试", onClick = vm::retryModelDownload)
                        QuietButton(text = "取消", onClick = vm::cancelModelDownload)
                    }
                }
                DownloadState.IDLE, DownloadState.CANCELLED -> {
                    QuietButton(text = "开始自动下载模型", onClick = vm::startModelDownload)
                }
                else -> {
                    DownloadProgressView(download)
                    QuietButton(text = "暂停下载", onClick = vm::pauseModelDownload)
                    QuietButton(text = "取消下载", onClick = vm::cancelModelDownload)
                }
            }
        }

        SectionCard(icon = Icons.Filled.NotificationsActive, title = "反馈与交互") {
            ToggleRow("TTS 反馈", "执行结果语音提示", config.feedbackTts) {
                vm.setFeedback(SettingsViewModel.FeedbackKind.TTS, it)
            }
            ToggleRow("震动反馈", "执行成功 / 失败震动", config.feedbackVibration) {
                vm.setFeedback(SettingsViewModel.FeedbackKind.VIBRATION, it)
            }
            ToggleRow("悬浮窗反馈", "不遮挡游戏 HUD", config.feedbackOverlay) {
                vm.setFeedback(SettingsViewModel.FeedbackKind.OVERLAY, it)
            }
            ToggleRow("首次退出二次确认", "防止误说导致不可用", config.controlWords.c1ConfirmOnFirst) {
                vm.setExitConfirm(it)
            }
            Row(modifier = Modifier.fillMaxWidth()) {
                QuietButton(text = "悬浮控制", onClick = onOverlay)
            }
            Text(
                "控制词：退出唤醒 / 退出识别 / 暂停 / 恢复",
                style = MaterialTheme.typography.labelSmall,
                color = Muted,
                modifier = Modifier.padding(top = Spacing.xs),
            )
        }

        SectionCard(icon = Icons.Filled.Security, title = "身份与安全") {
            ToggleRow("单人声纹门控", "唤醒与执行双重 1:1 校验", config.speaker.enabled) {
                vm.setSpeakerEnabled(it)
            }
            Row(modifier = Modifier.fillMaxWidth()) {
                QuietButton(text = "声纹注册 / 管理", onClick = onVoiceprint)
                Spacer(Modifier.width(Spacing.sm))
                QuietButton(text = "指令映射 / 坐标库", onClick = onMapping)
            }
            Row(modifier = Modifier.fillMaxWidth()) {
                QuietButton(text = "无线 ADB 连接", onClick = onAdb)
            }
            Spacer(Modifier.height(Spacing.xs))
            QuietButton(text = "增强回放", onClick = onPrivilegedLink)
        }

        SectionCard(icon = Icons.Filled.Tune, title = "高级") {
            SubLabel(
                "推理 delegate",
                "当前实现：${if (vm.isDemo) "Demo" else "TFLite"} · 模型 ${vm.modelVersion}",
            )
            Segment(
                options = listOf("AUTO", "GPU", "NNAPI", "CPU"),
                selectedIndex = config.preferredDelegate.ordinal,
                onSelect = { vm.setDelegate(Delegate.entries[it]) },
            )
            Text(
                "TFLite 按 GPU → NNAPI → CPU 自动降级；设置页显示实际生效档位。",
                style = MaterialTheme.typography.labelSmall,
                color = Muted,
                modifier = Modifier.padding(top = Spacing.sm),
            )
            Spacer(Modifier.height(Spacing.sm))
            QuietButton(text = "录制（唯一会话）", onClick = onRecordStudio)
            Spacer(Modifier.height(Spacing.sm))
            QuietButton(text = "脚本备份 / 还原（导出、批量导入、WebDAV）", onClick = onBackup)
            if (BuildConfig.DEBUG_PAGE_VISIBLE) {
                Spacer(Modifier.height(Spacing.sm))
                QuietButton(text = "调试页（dev）", onClick = onDebug)
            }
            Spacer(Modifier.height(Spacing.sm))
            SubLabel("诊断日志", "仅含状态转换与失败原因，不含音频/坐标/设备信息；导出后可自行查看或分享。")
            QuietButton(
                text = "导出诊断日志",
                onClick = {
                    val text = com.aixiaohuadb.monitor.Diagnostics.exportText()
                    val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(android.content.Intent.EXTRA_TEXT, text)
                        putExtra(android.content.Intent.EXTRA_SUBJECT, "voice-control 诊断日志")
                    }
                    runCatching {
                        context.startActivity(
                            android.content.Intent.createChooser(intent, "导出诊断日志")
                                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                },
            )
            Spacer(Modifier.height(Spacing.sm))
            PillChip("voice-control v0.1.0 · ${vm.modelVersion}")
        }
        if (asrMessage != null) {
            AlertDialog(
                onDismissRequest = vm::dismissAsrMessage,
                title = { Text("离线模型") },
                text = { Text(asrMessage.orEmpty()) },
                confirmButton = {
                    TextButton(onClick = vm::dismissAsrMessage) { Text("知道了") }
                },
            )
        }
        if (pendingVoice) {
            AlertDialog(
                onDismissRequest = { pendingVoice = false },
                title = { Text("开启语音识别？") },
                text = { Text("将启动麦克风拾音、加载语音模型并显示常驻通知。关闭后物理释放，不会后台监听。") },
                confirmButton = {
                    TextButton(onClick = {
                        pendingVoice = false
                        vm.setVoiceEnabled(true)
                    }) { Text("确认开启") }
                },
                dismissButton = {
                    TextButton(onClick = { pendingVoice = false }) { Text("取消") }
                },
            )
        }
        Spacer(Modifier.height(Spacing.sm))
    }
}

@Composable
private fun DownloadProgressView(progress: com.aixiaohuadb.inference.vosk.DownloadProgress) {
    val mb = 1024f * 1024f
    Text(
        "${progress.state.name} · ${(progress.downloadedBytes / mb).toInt()} / ${(progress.totalBytes / mb).toInt()} MB" +
            if (progress.message.isNotBlank()) " · ${progress.message}" else "",
        style = MaterialTheme.typography.labelSmall,
        color = Muted,
    )
    Spacer(Modifier.height(4.dp))
    LinearProgressIndicator(
        progress = { progress.fraction },
        modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(Spacing.xs))
}

@Composable
private fun SubLabel(title: String, desc: String) {
    Column(modifier = Modifier.padding(top = Spacing.sm, bottom = Spacing.xs)) {
        Text(title, style = MaterialTheme.typography.bodySmall)
        Text(desc, style = MaterialTheme.typography.labelSmall, color = Muted)
    }
}
