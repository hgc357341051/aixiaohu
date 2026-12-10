package com.aixiaohuadb.ui.macros

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aixiaohuadb.domain.macro.MacroAdapter
import com.aixiaohuadb.domain.macro.MacroDocument
import com.aixiaohuadb.domain.macro.ScreenSpec
import com.aixiaohuadb.overlay.PinMode
import com.aixiaohuadb.overlay.PinTarget
import com.aixiaohuadb.ui.common.Segment
import com.aixiaohuadb.service.MacroConfig
import com.aixiaohuadb.ui.common.ConfirmDialog
import com.aixiaohuadb.ui.common.PrimaryButton
import com.aixiaohuadb.ui.common.QuietButton
import com.aixiaohuadb.ui.common.ScreenFrame
import com.aixiaohuadb.ui.common.SectionCard
import com.aixiaohuadb.ui.theme.Brand
import com.aixiaohuadb.ui.theme.CardShape
import com.aixiaohuadb.ui.theme.Danger
import com.aixiaohuadb.ui.theme.Line
import com.aixiaohuadb.ui.theme.Muted
import com.aixiaohuadb.ui.theme.Spacing
import com.aixiaohuadb.ui.theme.Surface2
import com.aixiaohuadb.ui.theme.Warn

/**
 * 宏库：搜索 + 列表 + 操作底栏。
 * 不含按键映射 / 备份 Tab；新建走录制工作室。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MacrosScreen(
    vm: MacroLibraryViewModel,
    onBack: () -> Unit,
    onTab: (String) -> Unit,
    onRun: (Long) -> Unit,
    onEdit: (Long) -> Unit,
    onDelete: (Long) -> Unit,
    onRecordNew: () -> Unit,
) {
    val macros by vm.macros.collectAsState()
    val pins by vm.pins.collectAsState()
    val combos by vm.combos.collectAsState()
    var tab by remember { mutableIntStateOf(0) }
    var comboDraft by remember { mutableStateOf<ComboDraft?>(null) }
    var deleteCombo by remember { mutableStateOf<com.aixiaohuadb.overlay.MacroCombo?>(null) }
    fun modeOf(target: PinTarget, id: Long): PinMode =
        pins.firstOrNull { it.target == target && it.targetId == id && it.visible }?.placement?.let {
            if (it == com.aixiaohuadb.overlay.PinPlacement.Rail) PinMode.Rail else PinMode.Standalone
        } ?: PinMode.None
    val aliases by vm.aliases.collectAsState()
    val state by vm.ui.collectAsState()
    val context = LocalContext.current

    var sheetMacro by remember { mutableStateOf<MacroConfig?>(null) }
    var phraseMacro by remember { mutableStateOf<MacroConfig?>(null) }
    var phraseDraft by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<MacroConfig?>(null) }
    var exportTarget by remember { mutableStateOf<Long?>(null) }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            vm.importFromUri(uri)
        }
    }
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri: Uri? ->
        val id = exportTarget
        if (uri != null && id != null) vm.exportOne(id, uri)
        exportTarget = null
    }

    val filtered = remember(macros, state.query) {
        val q = state.query.trim()
        if (q.isEmpty()) macros
        else macros.filter { it.name.contains(q, ignoreCase = true) }
    }

    ScreenFrame(
        title = "宏",
        subtitle = "录制 · 改步骤 · 语音说法 · 悬浮窗按钮",
        activeTab = "macros",
        onTab = onTab,
        showBack = false,
        onBack = onBack,
    ) {
        OutlinedTextField(
            value = state.query,
            onValueChange = vm::setQuery,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("搜索宏名") },
        )
        Spacer(Modifier.height(Spacing.sm))
        PrimaryButton(text = "录制新宏", onClick = onRecordNew)
        QuietButton(
            text = "导入 JSON",
            onClick = { importLauncher.launch(arrayOf("application/json", "*/*")) },
        )
        if (state.message.isNotBlank()) {
            Spacer(Modifier.height(Spacing.sm))
            Text(
                state.message,
                color = if (state.ok == false) Warn else Muted,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Spacer(Modifier.height(Spacing.sm))
        Segment(
            options = listOf("脚本 ", "组合 "),
            selectedIndex = tab,
            onSelect = { tab = it },
        )
        Spacer(Modifier.height(Spacing.md))

        if (tab == 1) {
            PrimaryButton(
                text = "新建组合（连续运行多个脚本）",
                onClick = { comboDraft = ComboDraft(null, "", emptyList()) },
            )
            Spacer(Modifier.height(Spacing.sm))
            if (combos.isEmpty()) {
                SectionCard(title = "还没有组合") {
                    Text(
                        "组合把多个脚本按顺序连起来，例如王者荣耀「换装」：打开衣橱 → 选皮肤 → 确认。可设为轨上或独立悬浮按钮，一键连续执行。",
                        color = Muted,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            combos.forEach { combo ->
                ComboRow(
                    combo = combo,
                    macros = macros,
                    mode = modeOf(PinTarget.Combo, combo.id),
                    onEdit = {
                        comboDraft = ComboDraft(combo.id, combo.name, combo.items)
                    },
                    onDelete = { deleteCombo = combo },
                    onMode = { vm.setComboPinMode(combo.id, it) },
                )
                Spacer(Modifier.height(Spacing.sm))
            }
        } else if (filtered.isEmpty()) {
            SectionCard(title = "还没有宏") {
                Text(
                    "点「录制新宏」走预备→倒计时→采集→回看→保存。无特权也能用无障碍回放。",
                    color = Muted,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        } else {
            filtered.forEach { macro ->
                val phrase = aliases.firstOrNull { it.macroId == macro.macroId }?.phrase
                MacroRow(
                    macro = macro,
                    phrase = phrase,
                    mode = modeOf(PinTarget.Macro, macro.macroId),
                    onOpen = { sheetMacro = macro },
                    onToggleEnabled = { vm.setEnabled(macro.macroId, it) },
                    onMode = { vm.setMacroPinMode(macro.macroId, it) },
                )
                Spacer(Modifier.height(Spacing.sm))
            }
        }
    }

    sheetMacro?.let { macro ->
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        val estimate = MacroDocument(
            id = macro.macroId.toString(),
            name = macro.name,
            createdAt = macro.createdAt,
            updatedAt = macro.createdAt,
            enabled = macro.enabled,
            screen = ScreenSpec(1080, 2340, 0),
            steps = MacroAdapter.fromExecSteps(macro.steps),
        ).estimatedDurationMs
        ModalBottomSheet(
            onDismissRequest = { sheetMacro = null },
            sheetState = sheetState,
        ) {
            // ModalBottomSheet 内容本身已是 ColumnScope，勿再套 Column(modifier=…)
            Text(
                macro.name,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 20.dp),
            )
            Text(
                "${macro.steps.size} 步 · 约 ${formatDuration(estimate)}",
                color = Muted,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 20.dp),
            )
            Spacer(Modifier.height(12.dp))
            SheetAction("运行") {
                onRun(macro.macroId)
                sheetMacro = null
            }
            SheetAction("编辑步骤") {
                onEdit(macro.macroId)
                sheetMacro = null
            }
            SheetAction("语音说法") {
                phraseDraft = aliases.firstOrNull { it.macroId == macro.macroId }?.phrase
                    ?: macro.name
                phraseMacro = macro
                sheetMacro = null
            }
            SheetAction("导出") {
                exportTarget = macro.macroId
                exportLauncher.launch("macro-${macro.name}.json")
                sheetMacro = null
            }
            SheetAction("删除", danger = true) {
                deleteTarget = macro
                sheetMacro = null
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    phraseMacro?.let { macro ->
        AlertDialog(
            onDismissRequest = { phraseMacro = null },
            title = { Text("语音说法") },
            text = {
                Column {
                    Text("说出下面的短词就会跑「${macro.name}」。", color = Muted)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = phraseDraft,
                        onValueChange = { phraseDraft = it },
                        singleLine = true,
                        label = { Text("说法") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.savePhrase(macro.macroId, phraseDraft)
                    phraseMacro = null
                }) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { phraseMacro = null }) { Text("取消") }
            },
        )
    }

    state.pendingPhraseConfirm?.let { (_, suggested) ->
        AlertDialog(
            onDismissRequest = { vm.dismissPhraseConfirm(skip = true) },
            title = { Text("确认语音说法") },
            text = {
                Text("导入成功。要用「$suggested」作为语音指令吗？也可稍后在宏详情里改。")
            },
            confirmButton = {
                TextButton(onClick = { vm.dismissPhraseConfirm(skip = false) }) { Text("确认") }
            },
            dismissButton = {
                TextButton(onClick = { vm.dismissPhraseConfirm(skip = true) }) { Text("稍后") }
            },
        )
    }

    comboDraft?.let { draft ->
        ComboEditorDialog(
            initial = draft,
            macros = macros,
            onSave = {
                vm.saveCombo(it.id, it.name, it.items)
                comboDraft = null
            },
            onDismiss = { comboDraft = null },
        )
    }

    deleteCombo?.let { combo ->
        ConfirmDialog(
            title = "删除组合",
            text = "确定删除组合「${combo.name}」？其中的脚本不会被删除。",
            confirmLabel = "删除",
            onConfirm = {
                vm.deleteCombo(combo.id)
                deleteCombo = null
            },
            onCancel = { deleteCombo = null },
        )
    }

    deleteTarget?.let { macro ->
        ConfirmDialog(
            title = "删除宏",
            text = "确定删除「${macro.name}」？说法与悬浮按钮会一并清理。",
            confirmLabel = "删除",
            onConfirm = {
                onDelete(macro.macroId)
                deleteTarget = null
            },
            onCancel = { deleteTarget = null },
        )
    }
}

@Composable
private fun MacroRow(
    macro: MacroConfig,
    phrase: String?,
    mode: PinMode,
    onOpen: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onMode: (PinMode) -> Unit,
) {
    Surface(
        shape = CardShape,
        color = Surface2,
        border = BorderStroke(1.dp, Line),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen),
    ) {
        Column(Modifier.padding(12.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    macro.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    buildString {
                        append("${macro.steps.size} 步")
                        if (!phrase.isNullOrBlank()) append(" · 说法「$phrase」")
                        if (!macro.enabled) append(" · 已停用")
                    },
                    color = Muted,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Switch(checked = macro.enabled, onCheckedChange = onToggleEnabled)
            Icon(Icons.Filled.MoreVert, contentDescription = "更多", tint = Muted)
            Spacer(Modifier.width(4.dp))
        }
        Spacer(Modifier.height(8.dp))
        PinModeSelector(mode, onMode)
        }
    }
}

@Composable
private fun SheetAction(label: String, danger: Boolean = false, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Text(
            label,
            color = if (danger) Danger else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

private fun formatDuration(ms: Long): String {
    val s = ms / 1000.0
    return if (s < 10) String.format("%.1fs", s) else "${s.toInt()}s"
}
