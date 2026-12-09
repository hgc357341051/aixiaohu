package com.aixiaohuadb.ui.link

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.aixiaohuadb.adb.AdbPhase
import com.aixiaohuadb.di.AppContainer
import com.aixiaohuadb.playback.PlaybackPolicy
import com.aixiaohuadb.ui.common.QuietButton
import com.aixiaohuadb.ui.common.ScreenFrame
import com.aixiaohuadb.ui.common.SectionCard
import com.aixiaohuadb.ui.common.Segment
import com.aixiaohuadb.ui.theme.Muted
import com.aixiaohuadb.ui.theme.Ok
import com.aixiaohuadb.ui.theme.Spacing
import com.aixiaohuadb.ui.theme.Warn

@Composable
fun PrivilegedLinkScreen(
    container: AppContainer,
    onTab: (String) -> Unit,
    onBack: () -> Unit,
    onOpenAdb: () -> Unit,
) {
    val adb by container.adbClient.status.collectAsState()
    val policy by container.playbackPolicy.collectAsState()

    val injectState = when (adb.phase) {
        AdbPhase.CONNECTED -> "已连接（探活通过，可注入）" to Ok
        AdbPhase.PAIRED -> "已配对未连接（配对端口 ≠ 连接端口）" to Warn
        AdbPhase.ERROR -> "连接失败：${adb.reason ?: "请重试向导"}" to Warn
        AdbPhase.UNSUPPORTED -> "系统不支持无线调试" to Warn
        AdbPhase.NOT_READY -> "无线调试未就绪" to Warn
        AdbPhase.DISCONNECTED -> "未配对 / 未连接" to Muted
    }

    ScreenFrame(
        title = "增强注入",
        subtitle = "无线 ADB · 回放策略驱动真实执行链",
        showBack = true,
        onBack = onBack,
        activeTab = "settings",
        onTab = onTab,
    ) {
        SectionCard(title = "状态") {
            Text(
                injectState.first,
                style = MaterialTheme.typography.bodyLarge,
                color = injectState.second,
            )
            Spacer(Modifier.height(Spacing.sm))
            Text(
                "无障碍回放始终可用。ADB 仅增强注入稳定性；「已配对」不等于「能注入」。",
                style = MaterialTheme.typography.bodySmall,
                color = Muted,
            )
            Spacer(Modifier.height(Spacing.sm))
            QuietButton(text = "打开 ADB 向导", onClick = onOpenAdb)
        }
        SectionCard(title = "回放策略") {
            Text(
                "自动：ADB 可用则 ADB，否则无障碍。策略直接改变执行链顺序。",
                style = MaterialTheme.typography.labelSmall,
                color = Muted,
            )
            Spacer(Modifier.height(Spacing.sm))
            Segment(
                options = listOf("自动", "仅无障碍", "仅 ADB"),
                selectedIndex = policy.ordinal,
                onSelect = { index ->
                    container.setPlaybackPolicy(PlaybackPolicy.entries[index])
                },
            )
        }
    }
}
