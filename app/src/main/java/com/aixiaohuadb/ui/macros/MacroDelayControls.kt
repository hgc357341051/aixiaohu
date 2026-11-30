package com.aixiaohuadb.ui.macros

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.aixiaohuadb.service.MACRO_QUICK_DELAYS_MS
import com.aixiaohuadb.service.MacroDelayMode
import com.aixiaohuadb.service.MacroDelayProfile
import com.aixiaohuadb.service.formatDelayInput
import com.aixiaohuadb.service.formatDelayMs
import com.aixiaohuadb.service.parseDelaySeconds
import com.aixiaohuadb.ui.common.SectionCard
import com.aixiaohuadb.ui.common.Segment
import com.aixiaohuadb.ui.theme.Brand
import com.aixiaohuadb.ui.theme.Muted
import com.aixiaohuadb.ui.theme.Spacing

/**
 * 延迟策略共享控件：宏工作台、宏面板共用；游戏内悬浮面板用同样的档位与文案。
 * 所有写入都进 OverlayStore.delayProfile，因此两端双向同步、下一次回放即时生效。
 */
@Composable
fun MacroDelayControls(
    profile: MacroDelayProfile,
    onModeChange: (MacroDelayMode) -> Unit,
    onUnifiedMsChange: (Long) -> Unit,
    onQuickMsChange: (Long) -> Unit,
) {
    SectionCard(icon = Icons.Filled.Schedule, title = "延迟策略") {
        Text(
            "统一控制所有宏的步骤间隔；一次修改，宏工作台、宏面板与游戏内悬浮面板同步生效。",
            style = MaterialTheme.typography.labelSmall,
            color = Muted,
        )
        Spacer(Modifier.height(Spacing.sm))
        Segment(
            options = listOf("保留录制", "统一秒数", "快捷档位"),
            selectedIndex = MacroDelayMode.entries.indexOf(profile.mode),
            onSelect = { onModeChange(MacroDelayMode.entries[it]) },
        )
        Spacer(Modifier.height(Spacing.sm))

        when (profile.mode) {
            MacroDelayMode.KEEP -> Text(
                "沿用每条步骤录制的间隔。需要快速统一时，直接点「快捷档位」即可覆盖。",
                style = MaterialTheme.typography.labelSmall,
                color = Muted,
            )

            MacroDelayMode.UNIFIED -> {
                var input by remember(profile.unifiedMs) { mutableStateOf(formatDelayInput(profile.unifiedMs)) }
                LaunchedEffect(profile.unifiedMs) { input = formatDelayInput(profile.unifiedMs) }
                val parsed = parseDelaySeconds(input)
                OutlinedTextField(
                    value = input,
                    onValueChange = { next ->
                        input = next
                        parseDelaySeconds(next)?.let(onUnifiedMsChange)
                    },
                    label = { Text("统一延迟（秒，支持小数）") },
                    singleLine = true,
                    isError = parsed == null,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(Spacing.xs))
                Text(
                    "示例：0.15 = 150 毫秒；范围 0–60 秒。",
                    style = MaterialTheme.typography.labelSmall,
                    color = Muted,
                )
            }

            MacroDelayMode.QUICK -> {
                Text("快捷档位", style = MaterialTheme.typography.labelSmall, color = Muted)
                Spacer(Modifier.height(Spacing.xs))
                Row(modifier = Modifier.fillMaxWidth()) {
                    MACRO_QUICK_DELAYS_MS.forEachIndexed { index, ms ->
                        val active = profile.quickMs == ms
                        TextButton(
                            onClick = { onQuickMsChange(ms) },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                formatDelayMs(ms).replace(" 秒", "s"),
                                color = if (active) Brand else Muted,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                            )
                        }
                        if (index != MACRO_QUICK_DELAYS_MS.lastIndex) Spacer(Modifier.width(2.dp))
                    }
                }
            }
        }

        Spacer(Modifier.height(Spacing.xs))
        Text(
            "当前生效：${formatDelayMs(profile.effectiveDelayMs(0L))}（首步准备间隔除外）",
            style = MaterialTheme.typography.labelSmall,
            color = Brand,
            fontWeight = FontWeight.SemiBold,
        )
    }
}
