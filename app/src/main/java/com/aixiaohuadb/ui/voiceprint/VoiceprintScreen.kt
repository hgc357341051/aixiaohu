package com.aixiaohuadb.ui.voiceprint

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.aixiaohuadb.ui.common.ConfirmDialog
import com.aixiaohuadb.ui.common.DangerButton
import com.aixiaohuadb.ui.common.IconCircle
import com.aixiaohuadb.ui.common.ScreenFrame
import com.aixiaohuadb.ui.common.SecondaryButton
import com.aixiaohuadb.ui.common.SectionCard
import com.aixiaohuadb.ui.common.StatusBadge
import com.aixiaohuadb.ui.common.Tone
import com.aixiaohuadb.ui.common.ToggleRow
import com.aixiaohuadb.ui.common.WarningCard
import com.aixiaohuadb.ui.theme.Brand
import com.aixiaohuadb.ui.theme.BrandSoft
import com.aixiaohuadb.ui.theme.Muted
import com.aixiaohuadb.ui.theme.Spacing

@Composable
fun VoiceprintScreen(
    vm: VoiceprintViewModel,
    onBack: () -> Unit,
    onTab: (String) -> Unit,
) {
    val hasTemplate by vm.hasTemplate.collectAsState()
    val message by vm.message.collectAsState()
    var showDeleteDialog by remember { mutableStateOf(false) }

    ScreenFrame(title = "声纹模板（高级）", showBack = true, onBack = onBack, onTab = onTab) {
        WarningCard("实验能力 · 默认关闭。未注册模板时不会挡语音主路径；本页只展示真实模板状态，不承诺接受率/冒认率。")

        SectionCard(icon = Icons.Filled.Fingerprint, title = "机主声纹模板") {
            Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                IconCircle(
                    icon = Icons.Filled.Fingerprint,
                    tint = if (hasTemplate) Brand else Muted,
                    container = if (hasTemplate) BrandSoft else MaterialTheme.colorScheme.surfaceVariant,
                    size = 56.dp,
                )
                Spacer(Modifier.height(Spacing.sm))
                Text(
                    "模板仅存本机；可一键删除退回非声纹路径。",
                    style = MaterialTheme.typography.labelSmall,
                    color = Muted,
                )
                Spacer(Modifier.height(Spacing.md))
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("模板状态", style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.weight(1f))
                    StatusBadge(
                        text = if (hasTemplate) "已注册" else "未注册",
                        tone = if (hasTemplate) Tone.OK else Tone.WARN,
                    )
                }
                LinearProgressIndicator(
                    progress = { if (hasTemplate) 1f else 0f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = Spacing.sm),
                    color = Brand,
                )
            }
        }

        Spacer(Modifier.height(Spacing.sm))
        Row(modifier = Modifier.fillMaxWidth()) {
            SecondaryButton(
                text = if (hasTemplate) "重新注册" else "从训练集注册",
                onClick = { vm.enroll() },
            )
        }
        Spacer(Modifier.height(Spacing.sm))
        DangerButton(text = "删除模板", onClick = { showDeleteDialog = true })

        Spacer(Modifier.height(Spacing.md))
        InfoCardSimple("连续拒绝时的临时放行会放宽门控，他人语音也可能触发执行。")
        ToggleRow("临时放行", "仅本机配置；默认关闭", false) { vm.setTempAllow(it) }

        if (!hasTemplate) {
            WarningCard("当前无模板：即使在设置里打开声纹门控，也会自动降级为非声纹路径。")
        }
        message?.let { WarningCard(it) }

        if (showDeleteDialog) {
            ConfirmDialog(
                title = "删除机主声纹模板？",
                text = "删除后将退回非声纹路径。可随时重新注册。",
                confirmLabel = "确认删除",
                onCancel = { showDeleteDialog = false },
                onConfirm = {
                    showDeleteDialog = false
                    vm.deleteTemplate()
                },
            )
        }
    }
}

@Composable
private fun InfoCardSimple(text: String) {
    androidx.compose.material3.Surface(
        shape = com.aixiaohuadb.ui.theme.CardShape,
        color = MaterialTheme.colorScheme.surface,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text,
            modifier = Modifier.padding(Spacing.md),
            style = MaterialTheme.typography.labelSmall,
            color = Muted,
        )
    }
}
