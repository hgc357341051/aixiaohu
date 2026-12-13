package com.aixiaohuadb.ui.macros

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.clickable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.aixiaohuadb.domain.macro.MacroAdapter
import com.aixiaohuadb.domain.macro.MacroStep
import com.aixiaohuadb.exec.MAX_DELAY_MS
import com.aixiaohuadb.service.MACRO_QUICK_DELAYS_MS
import com.aixiaohuadb.service.MacroConfig
import com.aixiaohuadb.service.formatDelayMs
import com.aixiaohuadb.service.parseDelaySeconds
import com.aixiaohuadb.service.withDelayMs
import com.aixiaohuadb.service.withDelayMsAll
import com.aixiaohuadb.ui.common.ConfirmDialog
import com.aixiaohuadb.ui.common.PrimaryButton
import com.aixiaohuadb.ui.common.QuietButton
import com.aixiaohuadb.ui.theme.Brand
import com.aixiaohuadb.ui.theme.CardShape
import com.aixiaohuadb.ui.theme.Danger
import com.aixiaohuadb.ui.theme.Line
import com.aixiaohuadb.ui.theme.Muted
import com.aixiaohuadb.ui.theme.Spacing
import com.aixiaohuadb.ui.theme.Surface2
import com.aixiaohuadb.ui.theme.Warn
import kotlin.math.roundToInt

/**
 * 宏步骤精修：只认 MacroStep（归一化坐标），保存时再转 ExecStep。
 * 步后间隔可逐步改，也可用顶部快捷芯片 / 批量秒数覆盖当前脚本（需保存落盘）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MacroEditorScreen(
    macro: MacroConfig?,
    onBack: () -> Unit,
    onSave: (name: String, steps: List<com.aixiaohuadb.exec.ExecStep>) -> Unit,
    onDelete: (Long) -> Unit,
) {
    if (macro == null) {
        Text(
            "宏不存在或已删除",
            color = Muted,
            modifier = Modifier.padding(24.dp),
        )
        QuietButton(text = "返回", onClick = onBack)
        return
    }

    var name by remember(macro.macroId) { mutableStateOf(macro.name) }
    val steps = remember(macro.macroId) {
        mutableStateListOf<MacroStep>().apply { addAll(MacroAdapter.fromExecSteps(macro.steps)) }
    }
    var expandedId by remember { mutableStateOf<String?>(null) }
    var confirmSave by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmDeleteStep by remember { mutableStateOf<Int?>(null) }
    var pendingBatchDelayMs by remember { mutableStateOf<Long?>(null) }
    var showCustomBatchDialog by remember { mutableStateOf(false) }
    var customBatchDraft by remember { mutableStateOf("0.5") }
    var customBatchError by remember { mutableStateOf<String?>(null) }

    fun applyBatchDelay(ms: Long) {
        val rewritten = steps.toList().withDelayMsAll(ms)
        steps.clear()
        steps.addAll(rewritten)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = {
                Column {
                    Text("小胡", color = Brand, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    Text("编辑宏", style = MaterialTheme.typography.titleMedium)
                }
            },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = Brand)
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.surface,
            ),
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(Spacing.screenPadding),
        ) {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("宏名称") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(Spacing.sm))
            Text(
                "${steps.size} 步" + if (steps.size >= MacroConfig.SOFT_STEP_WARN) {
                    " · 已超过 ${MacroConfig.SOFT_STEP_WARN} 步软提示，仍可保存"
                } else {
                    ""
                },
                color = if (steps.size >= MacroConfig.SOFT_STEP_WARN) Warn else Muted,
                style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.height(Spacing.md))

            BatchDelayBar(
                enabled = steps.isNotEmpty(),
                onQuickPick = { pendingBatchDelayMs = it },
                onCustom = {
                    customBatchDraft = "0.5"
                    customBatchError = null
                    showCustomBatchDialog = true
                },
            )
            Spacer(Modifier.height(Spacing.sm))

            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(steps, key = { _, s -> s.id }) { index, step ->
                    StepCard(
                        index = index,
                        step = step,
                        expanded = expandedId == step.id,
                        onExpand = { expandedId = if (expandedId == step.id) null else step.id },
                        onChange = { steps[index] = it },
                        onDelete = { confirmDeleteStep = index },
                    )
                }
            }

            Spacer(Modifier.height(Spacing.md))
            PrimaryButton(text = "保存", onClick = { confirmSave = true })
            QuietButton(text = "删除整条宏", onClick = { confirmDelete = true })
        }
    }

    if (confirmSave) {
        ConfirmDialog(
            title = "保存宏",
            text = "将覆盖「${macro.name}」的名称与步骤（含各步步后间隔）。",
            confirmLabel = "保存",
            danger = false,
            onConfirm = {
                confirmSave = false
                onSave(name.trim().ifBlank { macro.name }, MacroAdapter.toExecSteps(steps.toList()))
            },
            onCancel = { confirmSave = false },
        )
    }
    if (confirmDelete) {
        ConfirmDialog(
            title = "删除宏",
            text = "确定删除「${macro.name}」？",
            confirmLabel = "删除",
            onConfirm = {
                confirmDelete = false
                onDelete(macro.macroId)
            },
            onCancel = { confirmDelete = false },
        )
    }
    confirmDeleteStep?.let { index ->
        ConfirmDialog(
            title = "删除步骤",
            text = "删除第 ${index + 1} 步？",
            confirmLabel = "删除",
            onConfirm = {
                if (index in steps.indices) steps.removeAt(index)
                confirmDeleteStep = null
            },
            onCancel = { confirmDeleteStep = null },
        )
    }
    pendingBatchDelayMs?.let { ms ->
        ConfirmDialog(
            title = "统一全部步骤的步后间隔？",
            text = "将当前脚本的 ${steps.size} 个步骤统一设为 ${formatDelayMs(ms)}。" +
                "覆盖后需点「保存」才会持久化；其它脚本不受影响。",
            confirmLabel = "确认覆盖",
            danger = false,
            onConfirm = {
                applyBatchDelay(ms)
                pendingBatchDelayMs = null
            },
            onCancel = { pendingBatchDelayMs = null },
        )
    }
    if (showCustomBatchDialog) {
        AlertDialog(
            onDismissRequest = { showCustomBatchDialog = false },
            title = { Text("统一步后间隔（秒）") },
            text = {
                Column {
                    Text(
                        "只改当前脚本内存步骤，需再点「保存」落盘。其它脚本不受影响。单步上限 ${MAX_DELAY_MS / 1000} 秒。",
                        style = MaterialTheme.typography.bodySmall,
                        color = Muted,
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = customBatchDraft,
                        onValueChange = {
                            customBatchDraft = it
                            customBatchError = null
                        },
                        label = { Text("秒") },
                        singleLine = true,
                        isError = customBatchError != null,
                        supportingText = customBatchError?.let { { Text(it) } },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val parsed = parseDelaySeconds(customBatchDraft)
                        if (parsed == null) {
                            customBatchError = "请输入 ≥0 的秒数"
                        } else {
                            showCustomBatchDialog = false
                            pendingBatchDelayMs = parsed
                        }
                    },
                ) { Text("下一步") }
            },
            dismissButton = {
                TextButton(onClick = { showCustomBatchDialog = false }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun BatchDelayBar(
    enabled: Boolean,
    onQuickPick: (Long) -> Unit,
    onCustom: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            "统一步后间隔（仅本脚本 · 需保存）",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            "间隔发生在每步手势成功之后；开场等待请加「等待」步。",
            style = MaterialTheme.typography.labelSmall,
            color = Muted,
        )
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MACRO_QUICK_DELAYS_MS.forEach { ms ->
                DelayChip(
                    label = formatDelayMs(ms),
                    selected = false,
                    enabled = enabled,
                    onClick = { onQuickPick(ms) },
                )
            }
            DelayChip(
                label = "自定义…",
                selected = false,
                enabled = enabled,
                onClick = onCustom,
            )
        }
    }
}

@Composable
private fun DelayChip(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        shape = CardShape,
        color = if (selected) Brand.copy(alpha = 0.15f) else Surface2,
        border = BorderStroke(1.dp, if (selected) Brand else Line),
        modifier = Modifier.clickable(enabled = enabled, onClick = onClick),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = if (enabled) {
                if (selected) Brand else MaterialTheme.colorScheme.onSurface
            } else {
                Muted
            },
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun StepCard(
    index: Int,
    step: MacroStep,
    expanded: Boolean,
    onExpand: () -> Unit,
    onChange: (MacroStep) -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        shape = CardShape,
        color = Surface2,
        border = BorderStroke(1.dp, Line),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onExpand),
    ) {
        Column {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(12.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("第 ${index + 1} 步 · ${stepKind(step)}", fontWeight = FontWeight.SemiBold)
                    Text(stepSummary(step), color = Muted, style = MaterialTheme.typography.bodySmall)
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Filled.Delete, contentDescription = "删除步骤", tint = Danger)
                }
            }
            if (expanded) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "快捷步后间隔",
                    style = MaterialTheme.typography.labelSmall,
                    color = Muted,
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    MACRO_QUICK_DELAYS_MS.forEach { ms ->
                        DelayChip(
                            label = formatDelayMs(ms),
                            selected = step.delayBeforeMs == ms,
                            enabled = true,
                            onClick = { onChange(step.withDelayMs(ms)) },
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                when (step) {
                    is MacroStep.Tap -> {
                        DelayNumberField(step.delayBeforeMs) {
                            onChange(step.withDelayMs(it))
                        }
                        NumberField("时长 ms", step.durationMs.toLong()) {
                            onChange(step.copy(durationMs = it.toInt().coerceIn(MacroStep.MIN_DURATION_MS, MacroStep.MAX_DURATION_MS)))
                        }
                        CoordField("X", step.x) { onChange(step.copy(x = it)) }
                        CoordField("Y", step.y) { onChange(step.copy(y = it)) }
                    }
                    is MacroStep.LongPress -> {
                        DelayNumberField(step.delayBeforeMs) {
                            onChange(step.withDelayMs(it))
                        }
                        NumberField("时长 ms", step.durationMs.toLong()) {
                            onChange(step.copy(durationMs = it.toInt().coerceIn(MacroStep.MIN_DURATION_MS, MacroStep.MAX_DURATION_MS)))
                        }
                        CoordField("X", step.x) { onChange(step.copy(x = it)) }
                        CoordField("Y", step.y) { onChange(step.copy(y = it)) }
                    }
                    is MacroStep.Swipe -> {
                        DelayNumberField(step.delayBeforeMs) {
                            onChange(step.withDelayMs(it))
                        }
                        NumberField("时长 ms", step.durationMs.toLong()) {
                            onChange(step.copy(durationMs = it.toInt().coerceIn(MacroStep.MIN_DURATION_MS, MacroStep.MAX_DURATION_MS)))
                        }
                        Text(
                            "轨迹 ${step.points.size} 点（归一化）",
                            color = Muted,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(horizontal = 12.dp),
                        )
                    }
                    is MacroStep.Wait -> {
                        NumberField("等待 ms", step.waitMs.coerceIn(0L, MAX_DELAY_MS)) {
                            onChange(step.copy(waitMs = it.coerceIn(0L, MAX_DELAY_MS)))
                        }
                        DelayNumberField(
                            value = step.delayBeforeMs,
                            label = "额外步后间隔 ms",
                        ) {
                            onChange(step.withDelayMs(it))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DelayNumberField(
    value: Long,
    label: String = "步后间隔 ms",
    onChange: (Long) -> Unit,
) {
    NumberField(label, value.coerceIn(0L, MAX_DELAY_MS)) { raw ->
        onChange(raw.coerceIn(0L, MAX_DELAY_MS))
    }
}

@Composable
private fun NumberField(label: String, value: Long, onChange: (Long) -> Unit) {
    var draft by remember(value) { mutableStateOf(value.toString()) }
    OutlinedTextField(
        value = draft,
        onValueChange = {
            draft = it
            it.toLongOrNull()?.let(onChange)
        },
        label = { Text(label) },
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
    )
}

@Composable
private fun CoordField(label: String, value: Float, onChange: (Float) -> Unit) {
    var draft by remember(value) { mutableStateOf(String.format("%.3f", value)) }
    OutlinedTextField(
        value = draft,
        onValueChange = {
            draft = it
            it.toFloatOrNull()?.let { v -> onChange(v.coerceIn(0f, 1f)) }
        },
        label = { Text("$label (0~1)") },
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
    )
}

private fun stepKind(step: MacroStep): String = when (step) {
    is MacroStep.Tap -> "点击"
    is MacroStep.Swipe -> "滑动"
    is MacroStep.LongPress -> "长按"
    is MacroStep.Wait -> "等待"
}

private fun stepSummary(step: MacroStep): String = when (step) {
    is MacroStep.Tap -> "步后 ${formatDelayMs(step.delayBeforeMs)} · (${pct(step.x)}, ${pct(step.y)})"
    is MacroStep.LongPress -> "步后 ${formatDelayMs(step.delayBeforeMs)} · (${pct(step.x)}, ${pct(step.y)}) · ${step.durationMs}ms"
    is MacroStep.Swipe -> "步后 ${formatDelayMs(step.delayBeforeMs)} · ${step.points.size} 点 · ${step.durationMs}ms"
    is MacroStep.Wait -> "等待 ${formatDelayMs(step.waitMs)} · 再间隔 ${formatDelayMs(step.delayBeforeMs)}"
}

private fun pct(v: Float): String = "${(v * 1000).roundToInt() / 10.0}%"
