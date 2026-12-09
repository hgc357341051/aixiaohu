package com.aixiaohuadb.ui.link

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier.Modifier
import com.aixiaohuadb.di.AppContainer
import com.aixiaohuadb.playback.PlaybackPolicy
import com.aixiaohuadb.ui.common.QuietButton
import com.aixiaohuadb.ui.common.ScreenFrame
import com.aixiaohuadb.ui.common.SectionCard
import com.aixiaohuadb.ui.common.Segment
import com.aixiaohuadb.ui.theme.Muted
import com.aixiaohuadb.ui.theme.Spacing

@Composable
fun PrivilegedLinkScreen(
    container: AppContainer,
    onTab: (String) -> Unit,
    onBack: () -> Unit,
    onOpenAdb: () -> Unit,
) {
    val privileged by container.privilegedInput.isAvailable.collectAsState()
    val policy by container.playbackPolicy.collectAsState()

    ScreenFrame(
        title = "增强回放",
        subtitle = "Shizuku 优先 · ADB 兜底",
        showBack = true,
        onBack = onBack,
        activeTab = "settings",
        onTab = onTab,
    ) {
        SectionCard(title = "链路") {
            Text(
                "推荐：安装 Shizuku 并授予本应用权限（M2 接入中）。\n" +
                    "当前 ADB 特权：${if (privileged) "已连接" else "未连接"}。",
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(Spacing.sm))
            QuietButton(text = "无线 ADB 连接", onClick = onOpenAdb)
        }
        SectionCard(title = "回放策略") {
            Text(
                "Auto：特权可用时优先特权，否则无障碍。",
                style = MaterialTheme.typography.labelSmall,
                color = Muted,
            )
            Spacer(Modifier.height(Spacing.sm))
            Segment(
                options = listOf("Auto", "仅无障碍", "仅特权"),
                selectedIndex = policy.ordinal,
                onSelect = { index ->
                    container.setPlaybackPolicy(PlaybackPolicy.entries[index])
                },
            )
        }
    }
}