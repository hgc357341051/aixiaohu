package com.aixiaohuadb.ui.record

import android.app.Activity
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aixiaohuadb.di.AppContainer
import com.aixiaohuadb.domain.macro.MacroStep
import com.aixiaohuadb.recordstudio.RecordPhase
import com.aixiaohuadb.service.OverlayStore
import com.aixiaohuadb.service.VoiceAccessibilityService
import com.aixiaohuadb.ui.MainActivity
import com.aixiaohuadb.ui.common.PrimaryButton
import com.aixiaohuadb.ui.common.QuietButton
import com.aixiaohuadb.ui.common.ScreenFrame
import com.aixiaohuadb.ui.common.SectionCard
import com.aixiaohuadb.ui.theme.Danger
import com.aixiaohuadb.ui.theme.Muted
import com.aixiaohuadb.ui.theme.Ok
import com.aixiaohuadb.ui.theme.Spacing
import com.aixiaohuadb.ui.theme.Warn
import com.aixiaohuadb.util.PermissionState

@Composable
fun RecordStudioScreen(
    container: AppContainer,
    onTab: (String) -> Unit,
    onBack: () -> Unit,
    onToast: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val draft by container.recordStudio.draft.collectAsState()
    val phase = draft.phase
    var name by remember(draft.name) { mutableStateOf(draft.name) }
    var phrase by remember(draft.phrase) { mutableStateOf(draft.phrase) }

    val a11yEnabled = PermissionState.accessibilityEnabled(context)
    val a11yBound = VoiceAccessibilityService.instance != null
    val adbStatus by container.adbClient.status.collectAsState()
    val adbReady = adbStatus.phase == com.aixiaohuadb.adb.AdbPhase.CONNECTED
    val canRecord = adbReady || (a11yEnabled && a11yBound)

    DisposableEffect(Unit) {
        container.recordStudio.bringToFrontHandler = { bringStudioToFront(context) }
        onDispose { container.recordStudio.bringToFrontHandler = null }
    }

    // 进入采集后切后台，让用户在游戏里操作；胶囊在录制层上。
    LaunchedEffect(phase) {
        if (phase == RecordPhase.Capture) {
            (context as? Activity)?.moveTaskToBack(true)
        }
    }

    // Orb「录」可带 auto-start；进入预备后自动开倒计时。
    LaunchedEffect(Unit) {
        val activity = context as? Activity ?: return@LaunchedEffect
        val auto = activity.intent?.getBooleanExtra(
            com.aixiaohuadb.di.AppContainer.EXTRA_AUTO_START_RECORD,
            false,
        ) == true
        if (auto) {
            activity.intent?.removeExtra(com.aixiaohuadb.di.AppContainer.EXTRA_AUTO_START_RECORD)
            if (canRecord && phase == RecordPhase.Arm) {
                val dm = context.resources.displayMetrics
                container.recordStudio.start(scope, dm.widthPixels, dm.heightPixels)
            }
        }
    }

    ScreenFrame(
        title = "录制",
        subtitle = "预备 → 倒计时 → 采集 → 回看 → 保存",
        showBack = true,
        onBack = {
            if (phase == RecordPhase.Capture || phase == RecordPhase.Countdown) {
                container.recordStudio.discard()
            }
            onBack()
        },
        activeTab = "macros",
        onTab = onTab,
    ) {
        draft.error?.let { err ->
            Text(err, color = Danger, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(Spacing.sm))
        }

        when (phase) {
            RecordPhase.Arm -> {
                SectionCard(title = "预备") {
                    ReadyRow("ADB 已连接（首选：旁路采集，完全不拦截触摸）", adbReady)
                    ReadyRow("无障碍已开启并连接（备用：实时转发）", a11yEnabled && a11yBound)
                    Spacer(Modifier.height(Spacing.sm))
                    Text(
                        if (adbReady) {
                            "将使用 ADB 旁路采集：触摸直接到达游戏，同时被记录成步骤。屏幕上会出现录制条（暂停 / 完成 / 取消）。"
                        } else {
                            "ADB 未连接，将使用无障碍实时转发采集（兼容模式）。建议先在「ADB 链路」连接 ADB，录制最稳。"
                        },
                        color = Muted,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Spacer(Modifier.height(Spacing.md))
                    PrimaryButton(
                        text = "开始录制",
                        enabled = true,
                        onClick = {
                            if (!canRecord) {
                                onToast("请先连接 ADB，或开启无障碍服务并确认已连接")
                                return@PrimaryButton
                            }
                            val dm = context.resources.displayMetrics
                            container.recordStudio.start(scope, dm.widthPixels, dm.heightPixels)
                        },
                    )
                }
            }

            RecordPhase.Countdown -> {
                SectionCard(title = "倒计时") {
                    Text(
                        text = draft.countdownSec.coerceAtLeast(0).toString(),
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.displayLarge.copy(fontSize = 72.sp),
                        color = Ok,
                    )
                    Text(
                        "回到游戏准备操作…",
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Center,
                        color = Muted,
                    )
                    Spacer(Modifier.height(Spacing.md))
                    QuietButton(text = "取消", onClick = container.recordStudio::discard)
                }
            }

            RecordPhase.Capture -> {
                SectionCard(title = "采集中") {
                    Text(
                        if (draft.paused) "已暂停 · 不记步" else "REC · 请在游戏内操作（）",
                        color = if (draft.paused) Warn else Danger,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        formatElapsed(draft.elapsedMs) + " · ${draft.steps.size} 步",
                        color = Muted,
                        style = MaterialTheme.typography.labelLarge,
                    )
                    Spacer(Modifier.height(Spacing.sm))
                    Text(
                        draft.notice ?: "屏幕上有录制条：暂停 / 完成 / 取消。也可在此结束。",
                        color = Muted,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Spacer(Modifier.height(Spacing.md))
                    QuietButton(
                        text = if (draft.paused) "继续" else "暂停",
                        onClick = { container.recordStudio.togglePause() },
                    )
                    Spacer(Modifier.height(Spacing.xs))
                    PrimaryButton(
                        text = "结束并回看",
                        onClick = {
                            container.recordStudio.stopCapture()
                            bringStudioToFront(context)
                        },
                    )
                    Spacer(Modifier.height(Spacing.xs))
                    QuietButton(text = "丢弃", onClick = container.recordStudio::discard)
                }
            }

            RecordPhase.Review, RecordPhase.Commit -> {
                SectionCard(title = "回看") {
                    Text(
                        "共 ${draft.steps.size} 步 · 先命名再保存；精修可进宏编辑器。",
                        color = Muted,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Spacer(Modifier.height(Spacing.sm))
                    if (draft.steps.isEmpty()) {
                        Text("没有录到操作", color = Warn)
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(180.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            itemsIndexed(draft.steps) { index, step ->
                                Text(
                                    "${index + 1}. ${stepLabel(step)}",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(Spacing.sm))
                    OutlinedTextField(
                        value = name,
                        onValueChange = {
                            name = it
                            container.recordStudio.updateReview(it, phrase)
                        },
                        label = { Text("宏名称") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                    Spacer(Modifier.height(Spacing.sm))
                    OutlinedTextField(
                        value = phrase,
                        onValueChange = {
                            phrase = it
                            container.recordStudio.updateReview(name, it)
                        },
                        label = { Text("语音说法（可选）") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                    Spacer(Modifier.height(Spacing.md))
                    PrimaryButton(
                        text = "保存宏",
                        onClick = {
                        val committed = container.recordStudio.commit(name, phrase)
                        if (committed.isEmpty()) {
                            onToast("没有可保存的步骤")
                            return@PrimaryButton
                        }
                        val macroSteps = container.recordStudio.lastCommittedSteps
                        val macroId = if (macroSteps.isNotEmpty()) {
                            container.macroRepository.saveNew(
                                name = name.ifBlank { "未命名宏" },
                                steps = macroSteps,
                            )
                        } else {
                            OverlayStore.saveMacro(
                                name = name.ifBlank { "未命名宏" },
                                steps = committed,
                            )
                        }
                        container.preloadNewMacro(macroId, name.ifBlank { "未命名宏" })
                            if (phrase.isNotBlank()) {
                                container.setVoicePhrase(macroId, phrase.trim()) { ok, msg ->
                                    if (!ok) onToast(msg)
                                }
                            }
                            onToast("已保存")
                            onBack()
                        },
                    )
                    Spacer(Modifier.height(Spacing.xs))
                    QuietButton(text = "丢弃", onClick = container.recordStudio::discard)
                }
            }
        }
    }
}

@Composable
private fun ReadyRow(label: String, ok: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (ok) "✓" else "!",
            color = if (ok) Ok else Warn,
            modifier = Modifier.padding(end = 8.dp),
        )
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

private fun formatElapsed(ms: Long): String {
    val totalSec = (ms / 1000).toInt().coerceAtLeast(0)
    val m = totalSec / 60
    val s = totalSec % 60
    return "%02d:%02d".format(m, s)
}

private fun stepLabel(step: MacroStep): String = when (step) {
    is MacroStep.Tap -> "点击 (${pct(step.x)}, ${pct(step.y)}) · ${step.durationMs}ms"
    is MacroStep.LongPress -> "长按 (${pct(step.x)}, ${pct(step.y)}) · ${step.durationMs}ms"
    is MacroStep.Swipe -> "滑动 ${step.points.size} 点 · ${step.durationMs}ms"
    is MacroStep.Wait -> "等待 ${step.waitMs}ms"
}

private fun pct(v: Float): String = "%.2f".format(v)

/** 采集结束后把工作室拉回前台（胶囊完成键走这条）。 */
fun bringStudioToFront(context: android.content.Context) {
    val intent = Intent(context, MainActivity::class.java).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        putExtra(
            com.aixiaohuadb.overlay.OverlayHost.EXTRA_START_ROUTE,
            ROUTE_RECORD_STUDIO,
        )
    }
    context.startActivity(intent)
}

const val ROUTE_RECORD_STUDIO = "record_studio"
