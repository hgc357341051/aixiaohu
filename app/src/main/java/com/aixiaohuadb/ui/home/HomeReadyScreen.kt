package com.aixiaohuadb.ui.home

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.aixiaohuadb.di.AppContainer
import com.aixiaohuadb.inference.vosk.VoskModelStatus
import com.aixiaohuadb.ui.common.PrimaryButton
import com.aixiaohuadb.ui.common.QuietButton
import com.aixiaohuadb.ui.common.ScreenFrame
import com.aixiaohuadb.ui.common.SectionCard
import com.aixiaohuadb.ui.theme.Muted
import com.aixiaohuadb.ui.theme.Ok
import com.aixiaohuadb.ui.theme.Spacing
import com.aixiaohuadb.ui.theme.Warn
import com.aixiaohuadb.util.PermissionState

@Composable
fun HomeReadyScreen(
    container: AppContainer,
    onTab: (String) -> Unit,
    onOpenListen: () -> Unit,
    onEnableContinuous: () -> Unit,
    onPause: () -> Unit,
    onExitVoice: () -> Unit,
) {
    val context = LocalContext.current
    val modelStatus by container.voskModelStatus.collectAsState()
    val voiceSession by container.voiceSessionMachine.state.collectAsState()
    val privileged by container.privilegedInput.isAvailable.collectAsState()
    val listenBlock by container.listenBlockReason.collectAsState()
    val appConfig by container.settingsStore.configFlow.collectAsState(initial = container.config)

    val checks = readinessChecks(context, modelStatus, privileged)
    val asrReady = modelStatus.installed &&
        appConfig.recognition.source == com.aixiaohuadb.config.RecognitionSource.VOSK

    ScreenFrame(
        title = "首页",
        subtitle = "准备度自检 · 语音会话",
        activeTab = "home",
        onTab = onTab,
    ) {
        SectionCard(title = "就绪检查") {
            checks.forEach { (label, ok, optional) ->
                CheckRow(label = label, ok = ok, optional = optional)
            }
        }
        Spacer(Modifier.height(Spacing.md))
        SectionCard(title = "语音会话") {
            Text(
                "状态：${voiceSession.name}",
                style = MaterialTheme.typography.labelMedium,
                color = Muted,
            )
            if (!asrReady) {
                Spacer(Modifier.height(Spacing.sm))
                Text(
                    listenBlock
                        ?: if (!modelStatus.installed) {
                            "未安装 Vosk 模型，无法开听。请先下载模型。"
                        } else {
                            "产品听窗需要 Vosk 识别源。"
                        },
                    style = MaterialTheme.typography.labelSmall,
                    color = Warn,
                )
                Spacer(Modifier.height(Spacing.xs))
                PrimaryButton(text = "去设置下载 ASR 模型", onClick = { onTab("settings") })
            }
            Spacer(Modifier.height(Spacing.sm))
            PrimaryButton(
                text = "开听",
                onClick = onOpenListen,
                enabled = asrReady,
            )
            Spacer(Modifier.height(Spacing.xs))
            QuietButton(
                text = "一直听",
                onClick = onEnableContinuous,
                enabled = asrReady,
            )
            Spacer(Modifier.height(Spacing.xs))
            QuietButton(text = "暂停", onClick = onPause)
            Spacer(Modifier.height(Spacing.xs))
            QuietButton(text = "退出语音", onClick = onExitVoice)
            Spacer(Modifier.height(Spacing.sm))
            QuietButton(
                text = "显示游戏内悬浮窗",
                onClick = {
                    com.aixiaohuadb.overlay.OverlayPinStore.updatePrefs {
                        it.copy(masterEnabled = true, orbVisible = true)
                    }
                    com.aixiaohuadb.overlay.OverlayHost.start(context.applicationContext)
                },
            )
        }
    }
}

@Composable
private fun CheckRow(label: String, ok: Boolean, optional: Boolean) {
    val color = when {
        ok -> Ok
        optional -> Muted
        else -> Warn
    }
    val suffix = when {
        ok -> "已就绪"
        optional -> "可选"
        else -> "待处理"
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(suffix, color = color, style = MaterialTheme.typography.labelMedium)
    }
}

private fun readinessChecks(
    context: android.content.Context,
    modelStatus: VoskModelStatus,
    privileged: Boolean,
): List<Triple<String, Boolean, Boolean>> = listOf(
        Triple("悬浮窗", PermissionState.overlayGranted(context), false),
        Triple("无障碍", PermissionState.accessibilityEnabled(context), false),
        Triple("麦克风", PermissionState.micGranted(context), false),
        Triple("ASR 模型", modelStatus.installed, false),
        Triple("特权回放", privileged, true),
    )