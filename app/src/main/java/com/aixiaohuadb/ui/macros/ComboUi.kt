package com.aixiaohuadb.ui.macros

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aixiaohuadb.overlay.ComboItem
import com.aixiaohuadb.overlay.MacroCombo
import com.aixiaohuadb.overlay.PinMode
import com.aixiaohuadb.service.MacroConfig
import com.aixiaohuadb.ui.common.Segment
import com.aixiaohuadb.ui.theme.Brand
import com.aixiaohuadb.ui.theme.CardShape
import com.aixiaohuadb.ui.theme.Danger
import com.aixiaohuadb.ui.theme.Line
import com.aixiaohuadb.ui.theme.Muted
import com.aixiaohuadb.ui.theme.Surface2

/** 组合编辑中的草稿；id 为 null 表示新建。 */
data class ComboDraft(val id: Long?, val name: String, val items: List<ComboItem>)

@Composable
fun PinModeSelector(mode: PinMode, onMode: (PinMode) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("悬浮窗", color = Muted, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(end = 8.dp))
        Box(Modifier.weight(1f)) {
            Segment(
                options = listOf("不显示", "轨上", "独立"),
                selectedIndex = mode.ordinal,
                onSelect = { onMode(PinMode.entries[it]) },
            )
        }
    }
}

@Composable
fun ComboRow(
    combo: MacroCombo,
    macros: List<MacroConfig>,
    mode: PinMode,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onMode: (PinMode) -> Unit,
) {
    Surface(
        shape = CardShape,
        color = Surface2,
        border = BorderStroke(1.dp, Line),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onEdit),
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        combo.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        combo.items.joinToString(" → ") { item ->
                            macros.firstOrNull { it.macroId == item.macroId }?.name ?: "（已删除）"
                        },
                        color = Muted,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                TextButton(onClick = onDelete) { Text("删除", color = Danger) }
            }
            Spacer(Modifier.height(8.dp))
            PinModeSelector(mode, onMode)
        }
    }
}

/** 组合编辑：名称 + 有序脚本列表（每项之后可设置间隔毫秒）。 */
@Composable
fun ComboEditorDialog(
    initial: ComboDraft,
    macros: List<MacroConfig>,
    onSave: (ComboDraft) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf(initial.name) }
    var items by remember { mutableStateOf(initial.items) }
    var menuOpen by remember { mutableStateOf(false) }
    val usable = macros.filter { it.enabled }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = com.aixiaohuadb.ui.theme.Panel,
        title = { Text(if (initial.id == null) "新建组合" else "编辑组合") },
        text = {
            Column(
                Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    label = { Text("组合名称（如：换装一套）") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "按顺序依次运行；每一项运行完后等待「间隔」再运行下一项。",
                    color = Muted,
                    style = MaterialTheme.typography.labelSmall,
                )
                items.forEachIndexed { index, item ->
                    val macroName = macros.firstOrNull { it.macroId == item.macroId }?.name ?: "（已删除）"
                    Spacer(Modifier.height(8.dp))
                    Column {
                        Text("${index + 1}. $macroName", fontWeight = FontWeight.SemiBold)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "间隔 ${"%.1f".format(item.gapMs / 1000.0)}s",
                                style = MaterialTheme.typography.labelSmall,
                                color = Muted,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = {
                                items = items.mapIndexed { i, it -> if (i == index) it.copy(gapMs = (it.gapMs - 100).coerceAtLeast(0)) else it }
                            }) { Text("-0.1") }
                            TextButton(onClick = {
                                items = items.mapIndexed { i, it ->
                                    if (i == index) it.copy(gapMs = (it.gapMs + 100).coerceAtMost(MacroCombo.MAX_GAP_MS)) else it
                                }
                            }) { Text("+0.1") }
                            TextButton(onClick = {
                                items = items.mapIndexed { i, it ->
                                    if (i == index) it.copy(gapMs = (it.gapMs + 1000).coerceAtMost(MacroCombo.MAX_GAP_MS)) else it
                                }
                            }) { Text("+1") }
                        }
                        Row {
                            TextButton(enabled = index > 0, onClick = {
                                val m = items.toMutableList()
                                m.add(index - 1, m.removeAt(index))
                                items = m
                            }) { Text("上移") }
                            TextButton(enabled = index < items.lastIndex, onClick = {
                                val m = items.toMutableList()
                                m.add(index + 1, m.removeAt(index))
                                items = m
                            }) { Text("下移") }
                            TextButton(onClick = {
                                items = items.filterIndexed { i, _ -> i != index }
                            }) { Text("移除", color = Danger) }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Box {
                    TextButton(
                        enabled = items.size < MacroCombo.MAX_ITEMS && usable.isNotEmpty(),
                        onClick = { menuOpen = true },
                    ) { Text(if (usable.isEmpty()) "没有可用脚本" else "＋ 添加脚本", color = Brand) }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        usable.forEach { m ->
                            DropdownMenuItem(
                                text = { Text(m.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                onClick = {
                                    items = items + ComboItem(m.macroId, 300L)
                                    menuOpen = false
                                },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && items.isNotEmpty(),
                onClick = { onSave(ComboDraft(initial.id, name.trim(), items)) },
            ) { Text("保存", color = Brand) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
