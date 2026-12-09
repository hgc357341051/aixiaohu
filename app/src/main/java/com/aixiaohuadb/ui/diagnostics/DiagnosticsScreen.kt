package com.aixiaohuadb.ui.diagnostics

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.aixiaohuadb.monitor.Diagnostics
import com.aixiaohuadb.ui.common.InfoCard
import com.aixiaohuadb.ui.common.QuietButton
import com.aixiaohuadb.ui.common.ScreenFrame
import com.aixiaohuadb.ui.common.SectionCard
import com.aixiaohuadb.ui.common.SectionTitle
import com.aixiaohuadb.ui.common.StatusBadge
import com.aixiaohuadb.ui.common.Tone
import com.aixiaohuadb.ui.common.WarningCard
import com.aixiaohuadb.ui.theme.Muted
import com.aixiaohuadb.ui.theme.Spacing

/**
 * 异常自助修复：把权限回收、服务被杀、ADB 断开三类问题收进一个入口�?
 * 每条异常都给根因说明和一个明确动作，不再让用户去多个页面猜哪里坏了�?
 */
@Composable
fun DiagnosticsScreen(
    vm: DiagnosticsViewModel,
    onBack: () -> Unit,
    onTab: (String) -> Unit,
    onOpenAdb: () -> Unit,
    onOpenVoice: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val state by vm.ui.collectAsState()

    // 从系统设置返回前台时权限可能已变化，自动复查，避免用户手动点"重新检�?�?
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) vm.onResume()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val issues = state.snapshot.issues()
    ScreenFrame(
        title = "异常自助修复",
        subtitle = "一键定位与恢复 · 只读真源",
        showBack = true,
        onBack = onBack,
        activeTab = "settings",
        onTab = onTab,
    ) {
        InfoCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusBadge(
                    text = if (issues.isEmpty()) "链路健康" else "${issues.size} 项待修复",
                    tone = if (issues.isEmpty()) Tone.OK else Tone.WARN,
                )
                Spacer(Modifier.weight(1f))
                QuietButton(text = "重新检�?, onClick = vm::refresh)
            }
            Spacer(Modifier.height(Spacing.sm))
            Text(
                "只检查权限被回收、服务被回收、ADB 断开三类异常；不会改动你的宏与语音绑定�?,
                style = MaterialTheme.typography.labelSmall,
                color = Muted,
            )
        }

        state.message?.let { WarningCard(it) }

        if (issues.isEmpty()) {
            InfoCard {
                Text("未发现需要处理的问题。若悬浮件或执行仍异常，可导出下方日志反馈�?, style = MaterialTheme.typography.bodySmall)
            }
        } else {
            SectionTitle("需要处�?)
            issues.forEach { issue ->
                SectionCard(
                    title = issue.title,
                    tone = if (issue.severity == DiagnosticSeverity.BLOCKER) Tone.DANGER else Tone.WARN,
                ) {
                    Text(issue.detail, style = MaterialTheme.typography.labelSmall, color = Muted)
                    Spacer(Modifier.height(Spacing.sm))
                    QuietButton(
                        text = issue.actionLabel,
                        onClick = {
                            when (issue.action) {
                                DiagnosticAction.OPEN_ADB -> onOpenAdb()
                                DiagnosticAction.OPEN_VOICE_SETTINGS -> onOpenVoice()
                                else -> vm.apply(issue.action)
                            }
                        },
                    )
                }
            }
        }

        SectionTitle("状态总览")
        InfoCard {
            val s = state.snapshot
            StatusLine("悬浮窗权�?, if (s.overlayGranted) "已授�? else "被收�?, s.overlayGranted)
            StatusLine("无障碍服�?, if (s.accessibilityGranted) "已开�? else "被关�?, s.accessibilityGranted)
            StatusLine("悬浮总开�?, if (s.overlayEnabled) "已开�? else "已关�?, s.overlayEnabled)
            StatusLine(
                "悬浮服务",
                if (s.overlayServiceRunning) "运行�? else "未运�?,
                s.overlayServiceRunning || !s.overlayEnabled,
            )
            StatusLine("麦克�?, if (s.micGranted) "已授�? else "被收�?, s.micGranted)
            StatusLine("后台运行", if (s.batteryIgnored) "不受�? else "受限�?, s.batteryIgnored)
            StatusLine("语音", voiceLabel(s.voiceState), s.voiceState == "RUNNING" || s.voiceState == "PAUSED" || s.voiceState == "DISABLED")
            StatusLine("ADB", adbLabel(s.adbPhase), s.adbConnected || !s.adbDesired)
            if (s.adbEndpoint != null) StatusLine("上次端点", s.adbEndpoint, s.adbConnected)
        }

        SectionTitle("最近诊断日�?)
        InfoCard {
            val lines = state.logs.takeLast(8).asReversed()
            if (lines.isEmpty()) {
                Text("暂无记录", style = MaterialTheme.typography.labelSmall, color = Muted)
            } else {
                Column {
                    lines.forEach { line ->
                        Text(line, style = MaterialTheme.typography.labelSmall, color = Muted)
                    }
                }
            }
            Spacer(Modifier.height(Spacing.sm))
            QuietButton(text = "导出诊断日志", onClick = { exportLogs(context) })
        }
    }
}

@Composable
private fun StatusLine(label: String, value: String, ok: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = Muted, modifier = Modifier.weight(1f))
        StatusBadge(text = value, tone = if (ok) Tone.OK else Tone.WARN)
    }
}

private fun voiceLabel(state: String): String = when (state) {
    "RUNNING" -> "运行�?
    "PAUSED" -> "已暂�?
    "STARTING" -> "启动�?
    "STOPPED" -> "已停�?
    "DISABLED" -> "未开�?
    else -> "不可�?
}

private fun adbLabel(phase: String): String = when (phase) {
    "CONNECTED" -> "已连�?
    "PAIRED" -> "已配对未连接"
    "NOT_READY" -> "未就�?
    "UNSUPPORTED" -> "系统不支�?
    "ERROR" -> "异常"
    else -> "未连�?
}

private fun exportLogs(context: Context) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, Diagnostics.exportText())
        putExtra(Intent.EXTRA_SUBJECT, "voice-control 诊断日志")
    }
    runCatching {
        context.startActivity(
            Intent.createChooser(intent, "导出诊断日志").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}
