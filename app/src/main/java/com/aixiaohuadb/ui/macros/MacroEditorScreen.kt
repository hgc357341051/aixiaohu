package com.aixiaohuadb.ui.macros

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Directions
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aixiaohuadb.domain.macro.MacroAdapter
import com.aixiaohuadb.domain.macro.MacroStep
import com.aixiaohuadb.exec.ExecStep
import com.aixiaohuadb.exec.MAX_DELAY_MS
import com.aixiaohuadb.service.MACRO_QUICK_DELAYS_MS
import com.aixiaohuadb.service.MacroConfig
import com.aixiaohuadb.service.formatDelayInput
import com.aixiaohuadb.service.formatDelayMs
import com.aixiaohuadb.service.parseDelaySeconds
import com.aixiaohuadb.service.withDelayMs
import com.aixiaohuadb.ui.common.ConfirmDialog
import com.aixiaohuadb.ui.common.IconCircle
import com.aixiaohuadb.ui.common.OpsSectionLabel
import com.aixiaohuadb.ui.common.PrimaryButton
import com.aixiaohuadb.ui.common.StatusBadge
import com.aixiaohuadb.ui.common.ToggleRow
import com.aixiaohuadb.ui.common.Tone
import com.aixiaohuadb.ui.theme.Brand
import com.aixiaohuadb.ui.theme.BrandSoft
import com.aixiaohuadb.ui.theme.BrandStrong
import com.aixiaohuadb.ui.theme.ButtonShape
import com.aixiaohuadb.ui.theme.CardShape
import com.aixiaohuadb.ui.theme.Danger
import com.aixiaohuadb.ui.theme.DangerBg
import com.aixiaohuadb.ui.theme.FieldShape
import com.aixiaohuadb.ui.theme.Ink
import com.aixiaohuadb.ui.theme.Line
import com.aixiaohuadb.ui.theme.LineStrong
import com.aixiaohuadb.ui.theme.Muted
import com.aixiaohuadb.ui.theme.OnBrand
import com.aixiaohuadb.ui.theme.Panel
import com.aixiaohuadb.ui.theme.SmShape
import com.aixiaohuadb.ui.theme.Spacing
import com.aixiaohuadb.ui.theme.Surface2
import com.aixiaohuadb.ui.theme.Violet
import com.aixiaohuadb.ui.theme.VioletBg
import com.aixiaohuadb.ui.theme.Warn
import com.aixiaohuadb.ui.theme.WarnBg
import kotlin.math.roundToInt

/**
 * 脚本编辑器（v4 设计稿）：
 * - 宏信息 + 悬浮显示开关一屏可见；
 * - 去掉坐标预览，一次只展开一个步骤；
 * - 时长/延迟都用数字输入 + 步进，不再混用 Slider；
 * - 删除单步、删除整条宏、保存宏都必须二次确认。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MacroEditorScreen(
    macro: MacroConfig?,
    widgetVisible: Boolean,
    bindingLabels: List<String> = emptyList(),
    onBack: () -> Unit,
    onTab: (String) -> Unit,
    onSave: (name: String, steps: List<ExecStep>, widgetVisible: Boolean) -> Unit,
    onDelete: (Long) -> Unit,
) {
    if (macro == null) {
        MissingMacro(onBack = onBack)
        return
    }
    val source = macro
    val savedSteps = remember(source.macroId) { MacroAdapter.fromExecSteps(source.steps) }

    var name by remember(source.macroId) { mutableStateOf(source.name) }
    val steps = remember(source.macroId) {
        mutableStateListOf<MacroStep>().apply { addAll(savedSteps) }
    }
    var widgetShown by remember(source.macroId) { mutableStateOf(widgetVisible) }
    var expandedId by remember(source.macroId) { mutableStateOf<String?>(null) }

    var confirmDeleteMacro by remember(source.macroId) { mutableStateOf(false) }
    var confirmSave by remember(source.macroId) { mutableStateOf(false) }
    var confirmExit by remember(source.macroId) { mutableStateOf(false) }
    var pendingDeleteStepId by remember(source.macroId) { mutableStateOf<String?>(null) }
    var delayOverrideInput by remember(source.macroId) { mutableStateOf("") }
    var pendingDelayOverride by remember(source.macroId) { mutableStateOf<Long?>(null) }
    var delayToast by remember(source.macroId) { mutableStateOf<String?>(null) }

    val dirty = name != source.name || steps.toList() != savedSteps || widgetShown != widgetVisible
    val totalMs = steps.sumOf(::macroStepDurationMs)
    val totalDelayMs = steps.sumOf { it.delayBeforeMs }

    Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        TopAppBar(
            title = {
                Column {
                    Text(
                        "GAME OPS",
                        color = Brand,
                        style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 2.sp),
                        fontWeight = FontWeight.Bold,
                    )
                    Text("${source.name} / EDIT", style = MaterialTheme.typography.titleMedium)
                }
            },
            navigationIcon = {
                IconButton(onClick = { if (dirty) confirmExit = true else onBack() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = Brand)
                }
            },
            actions = {
                StatusBadge(
                    text = if (dirty) "WIP" else "SYNCED",
                    tone = if (dirty) Tone.WARN else Tone.OK,
                )
                Spacer(Modifier.width(Spacing.sm))
            },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.surface,
                titleContentColor = MaterialTheme.colorScheme.onSurface,
            ),
        )

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = Spacing.screenPadding,
        ) {
            item(key = "info") {
                MacroInfoCard(
                    name = name,
                    onName = { name = it },
                    bindingLabels = bindingLabels,
                    stepCount = steps.size,
                    totalMs = totalMs,
                    totalDelayMs = totalDelayMs,
                    widgetVisible = widgetShown,
                    onWidgetVisible = { widgetShown = it },
                )
                Spacer(Modifier.height(Spacing.md))
            }

            item(key = "timeline_header") {
                OpsSectionLabel("步骤时间轴", "每步延迟独立保存")
                Spacer(Modifier.height(Spacing.xs))
                delayToast?.let { toast ->
                    Surface(
                        shape = SmShape,
                        color = BrandSoft,
                        border = BorderStroke(1.dp, Brand.copy(alpha = 0.4f)),
                        modifier = Modifier.fillMaxWidth().padding(bottom = Spacing.sm),
                    ) {
                        Text(
                            toast,
                            style = MaterialTheme.typography.labelSmall,
                            color = Brand,
                            modifier = Modifier.padding(horizontal = Spacing.sm, vertical = Spacing.xs),
                        )
                    }
                }
                Text(
                    "共 ${steps.size} 步 · 批量修改只影响本脚本",
                    style = MaterialTheme.typography.labelSmall,
                    color = Muted,
                )
                Spacer(Modifier.height(Spacing.xs))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = delayOverrideInput,
                        onValueChange = { delayOverrideInput = it },
                        label = { Text("批量延迟（秒）") },
                        singleLine = true,
                        shape = FieldShape,
                        textStyle = MaterialTheme.typography.bodySmall.copy(textAlign = TextAlign.Center),
                        isError = delayOverrideInput.isNotBlank() && parseDelaySeconds(delayOverrideInput) == null,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(Spacing.sm))
                    TextButton(
                        onClick = { parseDelaySeconds(delayOverrideInput)?.let { pendingDelayOverride = it } },
                        enabled = steps.isNotEmpty() && parseDelaySeconds(delayOverrideInput) != null,
                    ) {
                        Text("覆盖全部", style = MaterialTheme.typography.labelSmall, color = Brand)
                    }
                }
                Spacer(Modifier.height(Spacing.sm))
            }

            if (steps.isEmpty()) {
                item(key = "empty") {
                    Text(
                        "还没有步骤。回到悬浮面板重新录一段，或删掉这个宏。",
                        style = MaterialTheme.typography.bodySmall,
                        color = Muted,
                        modifier = Modifier.padding(vertical = Spacing.md),
                    )
                }
            }

            itemsIndexed(items = steps, key = { _, step -> step.id }) { index, step ->
                StepEditorRow(
                    index = index,
                    step = step,
                    expanded = expandedId == step.id,
                    onToggle = { expandedId = if (expandedId == step.id) null else step.id },
                    onUpdate = { updated ->
                        val position = steps.indexOfFirst { it.id == step.id }
                        if (position >= 0) steps[position] = updated
                    },
                    onDeleteRequest = { pendingDeleteStepId = step.id },
                )
            }

            item(key = "hint") {
                Text(
                    "整段播放请保存后回到宏面板点「运行」。",
                    style = MaterialTheme.typography.labelSmall,
                    color = Muted,
                    modifier = Modifier.padding(vertical = Spacing.md),
                )
            }
        }

        EditorBottomBar(
            onSave = { confirmSave = true },
            onDelete = { confirmDeleteMacro = true },
        )
    }

    if (confirmDeleteMacro) {
        ConfirmDialog(
            title = "删除「${source.name}」？",
            text = "删除后无法恢复，该宏会从悬浮按钮、按键绑定和语音绑定中一并移除。如果只是想隐藏按钮，可关掉「在悬浮窗显示」。",
            confirmLabel = "确认删除宏",
            onCancel = { confirmDeleteMacro = false },
            onConfirm = {
                confirmDeleteMacro = false
                onDelete(source.macroId)
            },
        )
    }

    pendingDeleteStepId?.let { id ->
        val stepIndex = steps.indexOfFirst { it.id == id }
        ConfirmDialog(
            title = "删除第 ${stepIndex + 1} 步？",
            text = "只删除这一个步骤，其它步骤不受影响；删除后仍需点「保存宏」才会落盘。",
            confirmLabel = "确认删除",
            onCancel = { pendingDeleteStepId = null },
            onConfirm = {
                val position = steps.indexOfFirst { it.id == id }
                if (position >= 0) steps.removeAt(position)
                pendingDeleteStepId = null
            },
        )
    }

    if (confirmSave) {
        ConfirmDialog(
            title = "保存这次修改？",
            text = "将写入名称、${steps.size} 个步骤、各步延迟，以及「在悬浮窗显示」开关状态。悬浮按钮位置不会改变。",
            confirmLabel = "确认保存",
            danger = false,
            onCancel = { confirmSave = false },
            onConfirm = {
                confirmSave = false
                val finalName = name.trim().ifBlank { source.name }
                name = finalName
                onSave(finalName, MacroAdapter.toExecSteps(steps.toList()), widgetShown)
            },
        )
    }

    if (confirmExit) {
        ConfirmDialog(
            title = "放弃改动？",
            text = "还有未保存的改动，返回后这些调整会丢失。",
            confirmLabel = "放弃返回",
            onCancel = { confirmExit = false },
            onConfirm = {
                confirmExit = false
                onBack()
            },
        )
    }

    pendingDelayOverride?.let { ms ->
        ConfirmDialog(
            title = "覆盖全部步骤延迟？",
            text = "将当前脚本的 ${steps.size} 个步骤统一设为 ${formatDelayMs(ms)}，覆盖后需要点「保存宏」才会持久化。其它脚本不受影响。",
            confirmLabel = "确认覆盖",
            danger = false,
            onCancel = { pendingDelayOverride = null },
            onConfirm = {
                val snapshot = steps.toList().map { it.withDelayMs(ms) }
                steps.clear()
                steps.addAll(snapshot)
                pendingDelayOverride = null
                delayToast = "已覆盖 ${steps.size} 步为 ${formatDelayMs(ms)} · 点「保存宏」后生效"
            },
        )
    }
}

/** 宏信息：名称、统计、只读绑定标签、悬浮显示开关。 */
@Composable
private fun MacroInfoCard(
    name: String,
    onName: (String) -> Unit,
    bindingLabels: List<String>,
    stepCount: Int,
    totalMs: Long,
    totalDelayMs: Long,
    widgetVisible: Boolean,
    onWidgetVisible: (Boolean) -> Unit,
) {
    Surface(shape = CardShape, color = Panel, border = BorderStroke(1.dp, Line), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(Spacing.md)) {
            Text("宏信息", style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.sp), color = Muted)
            Spacer(Modifier.height(Spacing.sm))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = name,
                    onValueChange = onName,
                    label = { Text("宏名称") },
                    singleLine = true,
                    shape = FieldShape,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(Spacing.sm))
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (bindingLabels.isEmpty()) {
                        StatusBadge("无绑定", Tone.NEUTRAL)
                    } else {
                        bindingLabels.forEach { label -> StatusBadge(label, Tone.BRAND) }
                    }
                }
            }
            Spacer(Modifier.height(Spacing.md))
            Row(modifier = Modifier.fillMaxWidth()) {
                StatCell("步骤", stepCount.toString(), Modifier.weight(1f))
                Spacer(Modifier.width(Spacing.sm))
                StatCell("总时长", formatMacroDuration(totalMs), Modifier.weight(1f))
                Spacer(Modifier.width(Spacing.sm))
                StatCell("总延迟", formatDelayMs(totalDelayMs), Modifier.weight(1f))
            }
            Spacer(Modifier.height(Spacing.sm))
            ToggleRow(
                title = "在悬浮窗显示",
                subtitle = "控制这个宏对应的悬浮按钮是否可见",
                checked = widgetVisible,
                onCheckedChange = onWidgetVisible,
            )
            Text(
                "这里只控制悬浮显示；宏总开关在「宏面板」，按键绑定在「宏面板 → 按键映射」。修改后需点「保存宏」。",
                style = MaterialTheme.typography.labelSmall,
                color = Muted,
                modifier = Modifier.padding(top = Spacing.xs),
            )
        }
    }
}

@Composable
private fun StatCell(label: String, value: String, modifier: Modifier) {
    Surface(shape = SmShape, color = Surface2, border = BorderStroke(1.dp, Line), modifier = modifier) {
        Column(modifier = Modifier.padding(horizontal = Spacing.sm, vertical = Spacing.sm)) {
            Text(value, style = MaterialTheme.typography.titleSmall, color = Ink, fontWeight = FontWeight.Bold)
            Text(label, style = MaterialTheme.typography.labelSmall, color = Muted)
        }
    }
}

@Composable
private fun StepEditorRow(
    index: Int,
    step: MacroStep,
    expanded: Boolean,
    onToggle: () -> Unit,
    onUpdate: (MacroStep) -> Unit,
    onDeleteRequest: () -> Unit,
) {
    val visual = stepVisual(step)
    Surface(
        shape = CardShape,
        color = Surface2,
        border = BorderStroke(1.dp, if (expanded) Brand.copy(alpha = 0.5f) else Line),
        modifier = Modifier.fillMaxWidth().padding(bottom = Spacing.sm),
    ) {
        Column(modifier = Modifier.padding(Spacing.sm)) {
            Row(
                modifier = Modifier.fillMaxWidth().clickable(onClick = onToggle),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SeqBadge(index + 1)
                Spacer(Modifier.width(Spacing.sm))
                Surface(
                    shape = SmShape,
                    color = visual.container,
                    border = BorderStroke(1.dp, visual.content.copy(alpha = 0.3f)),
                    modifier = Modifier.size(28.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(visual.icon, contentDescription = null, tint = visual.content, modifier = Modifier.size(15.dp))
                    }
                }
                Spacer(Modifier.width(Spacing.sm))
                Column(Modifier.weight(1f)) {
                    Text(visual.label, style = MaterialTheme.typography.bodySmall, color = Ink, fontWeight = FontWeight.SemiBold)
                    Text(
                        stepSubtitle(step),
                        style = MaterialTheme.typography.labelSmall,
                        color = Muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    if (expanded) "▴" else "▾",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (expanded) Brand else Muted,
                )
            }

            if (expanded) {
                Column(modifier = Modifier.padding(top = Spacing.sm)) {
                    val isWait = step is MacroStep.Wait
                    val minMs = if (isWait) 0L else MacroStep.MIN_DURATION_MS.toLong()
                    val maxMs = if (isWait) MacroStep.MAX_DURATION_MS.toLong() else STEP_DURATION_CEILING_MS.toLong()
                    DurationRow(
                        label = if (isWait) "等待时长" else "手势持续",
                        valueMs = currentDurationMs(step).toLong(),
                        minMs = minMs,
                        maxMs = maxMs,
                        onValueChange = { ms ->
                            val ceiling = if (isWait) MacroStep.MAX_DURATION_MS else STEP_DURATION_CEILING_MS
                            val floor = if (isWait) 0 else MacroStep.MIN_DURATION_MS
                            onUpdate(step.withDuration(ms.toInt().coerceIn(floor, ceiling)))
                        },
                    )
                    Spacer(Modifier.height(Spacing.sm))
                    DelayRow(valueMs = step.delayBeforeMs, onValueChange = { onUpdate(step.withDelayMs(it)) })
                    Spacer(Modifier.height(Spacing.xs))
                    Text("快捷延迟", style = MaterialTheme.typography.labelSmall, color = Muted)
                    Spacer(Modifier.height(2.dp))
                    Row(modifier = Modifier.fillMaxWidth()) {
                        MACRO_QUICK_DELAYS_MS.forEachIndexed { i, ms ->
                            TextButton(
                                onClick = { onUpdate(step.withDelayMs(ms)) },
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(
                                    formatDelayMs(ms).replace(" 秒", "s"),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (step.delayBeforeMs == ms) Brand else Muted,
                                )
                            }
                            if (i != MACRO_QUICK_DELAYS_MS.lastIndex) Spacer(Modifier.width(2.dp))
                        }
                    }
                    Spacer(Modifier.height(Spacing.sm))
                    Button(
                        onClick = onDeleteRequest,
                        shape = ButtonShape,
                        colors = ButtonDefaults.buttonColors(containerColor = DangerBg, contentColor = Danger),
                        border = BorderStroke(1.dp, Danger.copy(alpha = 0.4f)),
                        elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp),
                        modifier = Modifier.height(34.dp).fillMaxWidth(),
                    ) {
                        Icon(Icons.Filled.Delete, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(Spacing.xs))
                        Text("删除这一步", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

/** 时长数字输入 + 20ms 步进，替代旧 Slider。 */
@Composable
private fun DurationRow(
    label: String,
    valueMs: Long,
    minMs: Long,
    maxMs: Long,
    onValueChange: (Long) -> Unit,
) {
    var input by remember(valueMs) { mutableStateOf(valueMs.toString()) }
    val parsed = input.trim().toLongOrNull()?.coerceIn(minMs, maxMs)
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = Muted, modifier = Modifier.width(62.dp))
        OutlinedTextField(
            value = input,
            onValueChange = { next ->
                input = next
                next.trim().toLongOrNull()?.coerceIn(minMs, maxMs)?.let(onValueChange)
            },
            label = { Text("ms") },
            singleLine = true,
            isError = parsed == null,
            shape = FieldShape,
            textStyle = MaterialTheme.typography.bodySmall.copy(textAlign = TextAlign.Center),
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(4.dp))
        StepperButton("−") { onValueChange(((parsed ?: minMs) - 20L).coerceIn(minMs, maxMs)) }
        Spacer(Modifier.width(4.dp))
        StepperButton("＋") { onValueChange(((parsed ?: minMs) + 20L).coerceIn(minMs, maxMs)) }
    }
}

/** 延迟秒数输入 + 0.1s 步进；与宏面板快捷延迟共用同一套解析。 */
@Composable
private fun DelayRow(valueMs: Long, onValueChange: (Long) -> Unit) {
    var input by remember(valueMs) { mutableStateOf(formatDelayInput(valueMs)) }
    val parsed = parseDelaySeconds(input)
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text("本步延迟", style = MaterialTheme.typography.labelSmall, color = Muted, modifier = Modifier.width(62.dp))
        OutlinedTextField(
            value = input,
            onValueChange = { next ->
                input = next
                parseDelaySeconds(next)?.let(onValueChange)
            },
            label = { Text("秒") },
            singleLine = true,
            isError = parsed == null,
            shape = FieldShape,
            textStyle = MaterialTheme.typography.bodySmall.copy(textAlign = TextAlign.Center),
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(4.dp))
        StepperButton("−") { onValueChange(((parsed ?: 0L) - 100L).coerceIn(0L, MAX_DELAY_MS)) }
        Spacer(Modifier.width(4.dp))
        StepperButton("＋") { onValueChange(((parsed ?: 0L) + 100L).coerceIn(0L, MAX_DELAY_MS)) }
    }
    Text(
        "当前 ${formatDelayMs(valueMs)} · 范围 0–60 秒",
        style = MaterialTheme.typography.labelSmall,
        color = if (parsed == null) Danger else Muted,
        modifier = Modifier.padding(top = Spacing.xs),
    )
}

@Composable
private fun StepperButton(symbol: String, onClick: () -> Unit) {
    Surface(
        shape = SmShape,
        color = Surface2,
        border = BorderStroke(1.dp, LineStrong),
        modifier = Modifier.size(34.dp).clickable(onClick = onClick),
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(symbol, style = MaterialTheme.typography.bodyMedium, color = Ink)
        }
    }
}

@Composable
private fun SeqBadge(number: Int) {
    Surface(shape = SmShape, color = BrandSoft, modifier = Modifier.size(22.dp), border = BorderStroke(1.dp, Brand.copy(alpha = 0.3f))) {
        Box(contentAlignment = Alignment.Center) {
            Text(number.toString(), style = MaterialTheme.typography.labelSmall, color = BrandStrong)
        }
    }
}

@Composable
private fun EditorBottomBar(onSave: () -> Unit, onDelete: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, Line),
    ) {
        Row(modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.md), verticalAlignment = Alignment.CenterVertically) {
            Button(
                onClick = onDelete,
                modifier = Modifier.width(96.dp).height(44.dp),
                shape = ButtonShape,
                colors = ButtonDefaults.buttonColors(containerColor = DangerBg, contentColor = Danger),
                border = BorderStroke(1.dp, Danger.copy(alpha = 0.4f)),
                elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp),
            ) {
                Text("删除", style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.width(Spacing.sm))
            Button(
                onClick = onSave,
                modifier = Modifier.weight(1f).height(44.dp),
                shape = ButtonShape,
                colors = ButtonDefaults.buttonColors(containerColor = Brand, contentColor = OnBrand),
                elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp),
            ) {
                Text("保存宏", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MissingMacro(onBack: () -> Unit) {
    Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        TopAppBar(
            title = { Text("宏工作台", style = MaterialTheme.typography.titleMedium) },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = Brand)
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.surface,
                titleContentColor = MaterialTheme.colorScheme.onSurface,
            ),
        )
        Column(
            modifier = Modifier.fillMaxSize().padding(Spacing.xl),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(Spacing.xxl))
            IconCircle(icon = Icons.Filled.SearchOff, tint = Danger, container = DangerBg, size = 56.dp)
            Spacer(Modifier.height(Spacing.md))
            Text("宏不存在", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(Spacing.xs))
            Text(
                "可能已被删除，返回列表重新选择一个宏。",
                style = MaterialTheme.typography.labelSmall,
                color = Muted,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(Spacing.lg))
            PrimaryButton(text = "返回列表", onClick = onBack)
        }
    }
}

// ---------------------------------------------------------------------------
// 步骤展示 / 变更辅助
// ---------------------------------------------------------------------------

private const val STEP_DURATION_CEILING_MS = 3_000

private data class StepVisual(
    val label: String,
    val icon: ImageVector,
    val container: Color,
    val content: Color,
)

private fun stepVisual(step: MacroStep): StepVisual = when (step) {
    is MacroStep.Tap -> StepVisual("点击", Icons.Filled.TouchApp, BrandSoft, BrandStrong)
    is MacroStep.Swipe -> StepVisual("滑动", Icons.Filled.Directions, VioletBg, Violet)
    is MacroStep.LongPress -> StepVisual("长按", Icons.Filled.TouchApp, WarnBg, Warn)
    is MacroStep.Wait -> StepVisual("等待", Icons.Filled.Schedule, Surface2, Muted)
}

private fun stepSubtitle(step: MacroStep): String {
    val base = when (step) {
        is MacroStep.Tap -> percentPoint(step.x, step.y)
        is MacroStep.Swipe -> "${step.points.size} 个轨迹点"
        is MacroStep.LongPress -> percentPoint(step.x, step.y)
        is MacroStep.Wait -> "${step.waitMs} 毫秒"
    }
    val delay = if (step.delayBeforeMs == 0L) "" else " · ${formatDelayMs(step.delayBeforeMs)}"
    return base + delay
}

private fun percentPoint(x: Float, y: Float): String =
    "(${(x * 100).roundToInt()}%, ${(y * 100).roundToInt()}%)"

private fun currentDurationMs(step: MacroStep): Int = when (step) {
    is MacroStep.Tap -> step.durationMs
    is MacroStep.Swipe -> step.durationMs
    is MacroStep.LongPress -> step.durationMs
    is MacroStep.Wait -> step.waitMs.toInt()
}

/** 改写时长：copy 保留 step.id，列表 key 与展开态才不会丢 */
private fun MacroStep.withDuration(ms: Int): MacroStep = when (this) {
    is MacroStep.Tap -> copy(durationMs = ms)
    is MacroStep.Swipe -> copy(durationMs = ms)
    is MacroStep.LongPress -> copy(durationMs = ms)
    is MacroStep.Wait -> copy(waitMs = ms.toLong().coerceAtLeast(0L))
}
