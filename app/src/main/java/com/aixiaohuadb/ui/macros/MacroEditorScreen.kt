package com.aixiaohuadb.ui.macros

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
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
import androidx.compose.ui.modifier.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.aixiaohuadb.domain.macro.MacroAdapter
import com.aixiaohuadb.domain.macro.MacroStep
import com.aixiaohuadb.service.MacroConfig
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
 * 去掉悬浮球开关 / 按键标签 / 战术装腔。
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
            text = "将覆盖「${macro.name}」的名称与步骤。",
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
                when (step) {
                    is MacroStep.Tap -> {
                        NumberField("前等待 ms", step.delayBeforeMs) {
                            onChange(step.copy(delayBeforeMs = it))
                        }
                        NumberField("时长 ms", step.durationMs.toLong()) {
                            onChange(step.copy(durationMs = it.toInt().coerceIn(MacroStep.MIN_DURATION_MS, MacroStep.MAX_DURATION_MS)))
                        }
                        CoordField("X", step.x) { onChange(step.copy(x = it)) }
                        CoordField("Y", step.y) { onChange(step.copy(y = it)) }
                    }
                    is MacroStep.LongPress -> {
                        NumberField("前等待 ms", step.delayBeforeMs) {
                            onChange(step.copy(delayBeforeMs = it))
                        }
                        NumberField("时长 ms", step.durationMs.toLong()) {
                            onChange(step.copy(durationMs = it.toInt().coerceIn(MacroStep.MIN_DURATION_MS, MacroStep.MAX_DURATION_MS)))
                        }
                        CoordField("X", step.x) { onChange(step.copy(x = it)) }
                        CoordField("Y", step.y) { onChange(step.copy(y = it)) }
                    }
                    is MacroStep.Swipe -> {
                        NumberField("前等待 ms", step.delayBeforeMs) {
                            onChange(step.copy(delayBeforeMs = it))
                        }
                        NumberField("时长 ms", step.durationMs.toLong()) {
                            onChange(step.copy(durationMs = it.toInt().coerceIn(MacroStep.MIN_DURATION_MS, MacroStep.MAX_DURATION_MS)))
                        }
                        Text(
                            "轨迹 ${step.points.size} 点（归一化）",
                            color = Muted,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    is MacroStep.Wait -> {
                        NumberField("前等待 ms", step.delayBeforeMs) {
                            onChange(step.copy(delayBeforeMs = it))
                        }
                        NumberField("等待 ms", step.waitMs) {
                            onChange(step.copy(waitMs = it.coerceAtLeast(0)))
                        }
                    }
                }
            }
        }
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
            .padding(vertical = 4.dp),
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
            .padding(vertical = 4.dp),
    )
}

private fun stepKind(step: MacroStep): String = when (step) {
    is MacroStep.Tap -> "点击"
    is MacroStep.Swipe -> "滑动"
    is MacroStep.LongPress -> "长按"
    is MacroStep.Wait -> "等待"
}

private fun stepSummary(step: MacroStep): String = when (step) {
    is MacroStep.Tap -> "前等 ${step.delayBeforeMs}ms · (${pct(step.x)}, ${pct(step.y)})"
    is MacroStep.LongPress -> "前等 ${step.delayBeforeMs}ms · (${pct(step.x)}, ${pct(step.y)}) · ${step.durationMs}ms"
    is MacroStep.Swipe -> "前等 ${step.delayBeforeMs}ms · ${step.points.size} 点 · ${step.durationMs}ms"
    is MacroStep.Wait -> "前等 ${step.delayBeforeMs}ms · 再等 ${step.waitMs}ms"
}

private fun pct(v: Float): String = "${(v * 1000).roundToInt() / 10.0}%"
