package com.aixiaohuadb.ui.record

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.modifier.Modifier
import com.aixiaohuadb.di.AppContainer
import com.aixiaohuadb.recordstudio.RecordPhase
import com.aixiaohuadb.service.OverlayStore
import com.aixiaohuadb.ui.common.PrimaryButton
import com.aixiaohuadb.ui.common.QuietButton
import com.aixiaohuadb.ui.common.ScreenFrame
import com.aixiaohuadb.ui.common.SectionCard
import com.aixiaohuadb.ui.theme.Muted
import com.aixiaohuadb.ui.theme.Spacing

@Composable
fun RecordStudioScreen(
    container: AppContainer,
    onTab: (String) -> Unit,
    onBack: () -> Unit,
    onToast: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val phase by container.recordStudio.phase.collectAsState()
    val draft by container.recordStudio.draft.collectAsState()
    var name by remember(draft.name) { mutableStateOf(draft.name) }
    var phrase by remember(draft.phrase) { mutableStateOf(draft.phrase) }

    ScreenFrame(
        title = "录制工作室",
        subtitle = "M4 脚手架 · 标准捕获占位",
        showBack = true,
        onBack = onBack,
        activeTab = "panel",
        onTab = onTab,
    ) {
        SectionCard(title = "阶段") {
            Text("当前：${phase.name}", style = MaterialTheme.typography.bodyLarge)
            Text("已录 ${draft.steps.size} 步", color = Muted, style = MaterialTheme.typography.labelMedium)
            Spacer(Modifier.height(Spacing.sm))
            when (phase) {
                RecordPhase.Arm -> {
                    QuietButton(text = "武装", onClick = { container.recordStudio.arm() })
                    Spacer(Modifier.height(Spacing.xs))
                    PrimaryButton(
                        text = "开始 3 秒倒计时",
                        onClick = { container.recordStudio.startCountdown(scope) },
                    )
                }
                RecordPhase.Countdown -> Text("倒计时中…", color = Muted)
                RecordPhase.Capture -> {
                    QuietButton(text = "暂停", onClick = container.recordStudio::pauseCapture)
                    Spacer(Modifier.height(Spacing.xs))
                    QuietButton(text = "结束捕获", onClick = container.recordStudio::stopCapture)
                }
                RecordPhase.Review, RecordPhase.Commit -> Unit
                else -> Unit
            }
        }

        if (phase == RecordPhase.Review || phase == RecordPhase.Commit) {
            SectionCard(title = "审阅") {
                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it
                        container.recordStudio.updateReview(it, phrase)
                    },
                    label = { Text("宏名称") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(Spacing.sm))
                OutlinedTextField(
                    value = phrase,
                    onValueChange = {
                        phrase = it
                        container.recordStudio.updateReview(name, it)
                    },
                    label = { Text("语音短语（可选）") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(Spacing.sm))
                PrimaryButton(
                    text = "保存宏",
                    onClick = {
                        val steps = container.recordStudio.commit(name, phrase)
                        if (steps.isEmpty()) {
                            onToast("没有可保存的步骤")
                            return@PrimaryButton
                        }
                        val macroId = OverlayStore.saveMacro(
                            name = name.ifBlank { "未命名宏" },
                            steps = steps,
                        )
                        container.preloadNewMacro(macroId, name)
                        onToast("已保存：$macroId")
                    },
                )
                Spacer(Modifier.height(Spacing.xs))
                QuietButton(text = "丢弃", onClick = container.recordStudio::discard)
            }
        }
    }
}