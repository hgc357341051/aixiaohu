package com.aixiaohuadb.ui.macros

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.aixiaohuadb.domain.macro.MacroAdapter
import com.aixiaohuadb.domain.macro.MacroStep
import com.aixiaohuadb.exec.ExecStep
import com.aixiaohuadb.exec.MacroKeyTrigger
import com.aixiaohuadb.service.MacroConfig
import com.aixiaohuadb.ui.common.ConfirmDialog
import com.aixiaohuadb.ui.common.IconCircle
import com.aixiaohuadb.ui.common.InfoCard
import com.aixiaohuadb.ui.common.OpsSectionLabel
import com.aixiaohuadb.ui.common.PillChip
import com.aixiaohuadb.ui.common.ScreenFrame
import com.aixiaohuadb.ui.common.StatusBadge
import com.aixiaohuadb.ui.common.Tone
import com.aixiaohuadb.ui.theme.BadgeShape
import com.aixiaohuadb.ui.theme.Brand
import com.aixiaohuadb.ui.theme.BrandSoft
import com.aixiaohuadb.ui.theme.BrandTint
import com.aixiaohuadb.ui.theme.ButtonShape
import com.aixiaohuadb.ui.theme.CardShape
import com.aixiaohuadb.ui.theme.Danger
import com.aixiaohuadb.ui.theme.DangerBg
import com.aixiaohuadb.ui.theme.Info
import com.aixiaohuadb.ui.theme.Ink
import com.aixiaohuadb.ui.theme.Line
import com.aixiaohuadb.ui.theme.LineStrong
import com.aixiaohuadb.ui.theme.Muted
import com.aixiaohuadb.ui.theme.OnBrand
import com.aixiaohuadb.ui.theme.Spacing
import com.aixiaohuadb.ui.theme.Surface
import com.aixiaohuadb.ui.theme.Surface2
import com.aixiaohuadb.ui.theme.Violet
import com.aixiaohuadb.ui.theme.Warn
import com.aixiaohuadb.ui.theme.WarnBg
import java.io.File
import kotlin.math.roundToInt

private enum class MacroPanelTab(val label: String) {
    LIST("宏列表"),
    BIND("按键映射"),
    BACKUP("备份"),
}

/**
 * 独立宏面板：信息分层为「宏列表 / 按键映射 / 备份」。
 * 持久化仍统一经 [MacroLibraryViewModel] → OverlayStore，页面只负责呈现与操作入口。
 */
@Composable
fun MacrosScreen(
    vm: MacroLibraryViewModel,
    onBack: () -> Unit,
    onTab: (String) -> Unit,
    onRun: (Long) -> Unit,
    onEdit: (Long) -> Unit,
    onDelete: (Long) -> Unit,
    onNew: () -> Unit,
    onOpenBackupSettings: () -> Unit,
) {
    val context = LocalContext.current
    val macros by vm.macros.collectAsState()
    val bindings by vm.keyBindings.collectAsState()
    val overlayEnabled by vm.overlayEnabled.collectAsState()
    val state by vm.ui.collectAsState()

    var tab by remember { mutableStateOf(MacroPanelTab.LIST) }
    var query by remember { mutableStateOf("") }
    var multiSelect by remember { mutableStateOf(false) }
    var topMenuExpanded by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<MacroConfig?>(null) }
    var expandedTrigger by remember { mutableStateOf<MacroKeyTrigger?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) vm.import(uris) else vm.beginImport(null)
    }
    // 「选位置导出」：先由 VM 记住导出意图，系统保存到界面返回 Uri 后写出。
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) vm.exportToUri(uri)
    }

    fun exportSelectedToLocation() {
        if (vm.prepareExportSelected()) saver.launch(vm.suggestExportName())
    }

    fun exportCurrentToLocation() {
        if (vm.prepareExportCurrent()) saver.launch(vm.suggestExportName())
    }

    fun exportOneToLocation(macroId: Long) {
        if (vm.prepareExportOne(macroId)) saver.launch(vm.suggestExportName())
    }

    fun bundleToLocation() {
        vm.prepareBundleExport()
        saver.launch(vm.suggestExportName())
    }

    val visibleMacros = remember(macros, query) {
        val q = query.trim()
        if (q.isEmpty()) macros else macros.filter { it.name.contains(q, ignoreCase = true) }
    }
    val totalSteps = remember(macros) { macros.sumOf { it.steps.size } }
    val enabledCount = remember(macros) { macros.count { it.enabled } }

    fun importNew() {
        vm.beginImport(null)
        picker.launch(arrayOf("application/json", "*/*"))
    }

    ScreenFrame(
        title = "宏面板",
        subtitle = "独立宏列表 · 整条宏回放与绑定",
        showBack = true,
        onBack = onBack,
        actions = {
            IconButton(onClick = { topMenuExpanded = true }) {
                Icon(Icons.Filled.MoreVert, contentDescription = "更多", tint = Brand)
            }
            DropdownMenu(
                expanded = topMenuExpanded,
                onDismissRequest = { topMenuExpanded = false },
            ) {
                DropdownMenuItem(
                    text = { Text(if (overlayEnabled) "关闭悬浮窗" else "重新开启悬浮窗") },
                    onClick = {
                        vm.setOverlayEnabled(!overlayEnabled)
                        topMenuExpanded = false
                    },
                )
                DropdownMenuItem(
                    text = { Text("整包备份") },
                    onClick = {
                        bundleToLocation()
                        topMenuExpanded = false
                    },
                )
                val shareLocation = state.exportUri ?: state.exportPath
                if (shareLocation != null) {
                    DropdownMenuItem(
                        text = { Text("分享上次导出") },
                        onClick = {
                            shareFile(context, shareLocation)
                            topMenuExpanded = false
                        },
                    )
                }
            }
        },
        activeTab = "panel",
        onTab = onTab,
        bottomBar = {
            if (multiSelect && state.selected.isNotEmpty()) {
                Surface(
                    color = BrandSoft,
                    border = BorderStroke(1.dp, Brand),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = Spacing.md, vertical = Spacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "已选 ${state.selected.size} 个宏",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Bold,
                            color = Ink,
                            modifier = Modifier.weight(1f),
                        )
                        TextButtonSmall(text = "全选") { vm.selectAll(macros.map { it.macroId }) }
                        Spacer(Modifier.width(Spacing.xs))
                        TextButtonSmall(text = "取消") { vm.clearSelection() }
                        Spacer(Modifier.width(Spacing.xs))
                        PrimarySmall(text = "导出所选", enabled = !state.busy, onClick = ::exportSelectedToLocation)
                    }
                }
            }
        },
    ) {
        MacroHeroCard(
            macroCount = macros.size,
            stepCount = totalSteps,
            enabledCount = enabledCount,
            onNew = onNew,
            onImport = ::importNew,
        )

        Spacer(Modifier.height(Spacing.md))
        MacroTabs(tab = tab, onTab = { tab = it })
        Spacer(Modifier.height(Spacing.sm))

        when (tab) {
            MacroPanelTab.LIST -> {
                MacroListPane(
                    macros = visibleMacros,
                    bindings = bindings,
                    selected = state.selected,
                    currentMacroId = state.currentMacroId,
                    busy = state.busy,
                    query = query,
                    onQuery = { query = it },
                    multiSelect = multiSelect,
                    onMultiSelect = { checked ->
                        multiSelect = checked
                        if (!checked) vm.clearSelection()
                    },
                    onSelect = { vm.toggleSelected(it) },
                    onCurrent = { vm.setCurrent(it) },
                    onEnabled = { id, enabled -> vm.setMacroEnabled(id, enabled) },
                    onRun = onRun,
                    onEdit = onEdit,
                    onDelete = { pendingDelete = it },
                    onExport = { exportOneToLocation(it.macroId) },
                    onImportInto = { macro ->
                        vm.beginImport(macro.macroId)
                        picker.launch(arrayOf("application/json", "*/*"))
                    },
                    onBackup = ::bundleToLocation,
                    onWebDav = { macro ->
                        if (!vm.isWebDavConfigured()) onOpenBackupSettings() else vm.webdavBackup()
                    },
                    onExportCurrent = ::exportCurrentToLocation,
                )
            }

            MacroPanelTab.BIND -> {
                KeyBindingPane(
                    triggers = MacroKeyTrigger.entries,
                    bindings = bindings,
                    macros = macros,
                    expandedTrigger = expandedTrigger,
                    onExpand = { expandedTrigger = it },
                    onBind = { trigger, macroId ->
                        vm.setKeyBinding(trigger, macroId)
                        expandedTrigger = null
                    },
                )
            }

            MacroPanelTab.BACKUP -> {
                BackupPane(
                    webDavConfigured = vm.isWebDavConfigured(),
                    selectedCount = state.selected.size,
                    busy = state.busy,
                    exportPath = state.exportUri ?: state.exportPath,
                    onExportSelected = ::exportSelectedToLocation,
                    onExportCurrent = ::exportCurrentToLocation,
                    onImportNew = ::importNew,
                    onBackup = ::bundleToLocation,
                    onWebDav = {
                        if (!vm.isWebDavConfigured()) onOpenBackupSettings() else vm.webdavBackup()
                    },
                    onShare = { shareFile(context, it) },
                )
            }
        }

        if (state.aliasCandidates.isNotEmpty()) {
            Spacer(Modifier.height(Spacing.sm))
            AliasCandidatePane(
                candidates = state.aliasCandidates,
                busy = state.busy,
                onConfirm = { id, phrase -> vm.confirmAlias(id, phrase) },
                onCancel = { id -> vm.cancelAlias(id) },
            )
        }

        state.message.takeIf { it.isNotBlank() }?.let { message ->
            Spacer(Modifier.height(Spacing.sm))
            StatusBadge(
                text = message,
                tone = if (state.ok == true) Tone.OK else Tone.DANGER,
            )
        }
        Spacer(Modifier.height(Spacing.sm))
    }

    pendingDelete?.let { target ->
        ConfirmDialog(
            title = "删除「${target.name}」？",
            text = "删除后无法恢复；指向它的悬浮按钮、语音绑定与按键绑定会一并移除。",
            confirmLabel = "删除",
            onCancel = { pendingDelete = null },
            onConfirm = {
                pendingDelete = null
                onDelete(target.macroId)
            },
        )
    }
}

@Composable
private fun MacroHeroCard(
    macroCount: Int,
    stepCount: Int,
    enabledCount: Int,
    onNew: () -> Unit,
    onImport: () -> Unit,
) {
    Surface(
        shape = CardShape,
        color = BrandTint,
        border = BorderStroke(1.dp, LineStrong),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(Spacing.md)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("宏工作台", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = Ink)
                Spacer(Modifier.weight(1f))
                PillChip(text = "READY")
            }
            Spacer(Modifier.height(Spacing.sm))
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                HeroStat("脚本总数", macroCount.toString(), Modifier.weight(1f))
                HeroStat("总步骤", stepCount.toString(), Modifier.weight(1f))
                HeroStat("已启用", enabledCount.toString(), Modifier.weight(1f))
            }
            Spacer(Modifier.height(Spacing.sm))
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                Button(
                    onClick = onNew,
                    modifier = Modifier.weight(1f).height(36.dp),
                    shape = ButtonShape,
                    colors = ButtonDefaults.buttonColors(containerColor = Brand, contentColor = OnBrand),
                ) { Text("＋ 录制新宏", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold) }
                OutlinedButton(
                    onClick = onImport,
                    modifier = Modifier.weight(1f).height(36.dp),
                    shape = ButtonShape,
                    border = BorderStroke(1.dp, LineStrong),
                ) { Text("导入宏文件", style = MaterialTheme.typography.labelSmall) }
            }
        }
    }
}

/**
 * 导入红脚本后自动生成的语音指令词确认卡。
 * 每条可编辑短语、确认生效或取消；状态来自预加载规划结果。
 */
@Composable
private fun AliasCandidatePane(
    candidates: List<com.aixiaohuadb.recognition.ScriptAlias>,
    busy: Boolean,
    onConfirm: (Long, String) -> Unit,
    onCancel: (Long) -> Unit,
) {
    InfoCard {
        OpsSectionLabel("语音指令词", "根据脚本名称自动生成，说出即可调用")
        Spacer(Modifier.height(Spacing.xs))
        candidates.forEach { alias ->
            var text by remember(alias.macroId) {
                mutableStateOf(alias.phrase)
            }
            val tone = when (alias.state) {
                com.aixiaohuadb.recognition.AliasState.READY -> Tone.OK
                com.aixiaohuadb.recognition.AliasState.SKIPPED_DISABLED -> Tone.WARN
                else -> Tone.DANGER
            }
            Surface(shape = CardShape, color = Surface, border = BorderStroke(1.dp, Line), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(Spacing.sm)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(alias.sourceName, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = Ink, modifier = Modifier.weight(1f))
                        StatusBadge(
                            text = when (alias.state) {
                                com.aixiaohuadb.recognition.AliasState.READY -> "已预加载"
                                com.aixiaohuadb.recognition.AliasState.SKIPPED_DISABLED -> "已停用跳过"
                                com.aixiaohuadb.recognition.AliasState.SKIPPED_CONFLICT -> "冲突跳过"
                                com.aixiaohuadb.recognition.AliasState.SKIPPED_INVALID -> "名称无效"
                                com.aixiaohuadb.recognition.AliasState.FAILED -> "${alias.reason}"
                                else -> alias.state.name
                            },
                            tone = tone,
                        )
                    }
                    if (alias.reason.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(alias.reason, style = MaterialTheme.typography.labelSmall, color = Muted)
                    }
                    Spacer(Modifier.height(Spacing.xs))
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        singleLine = true,
                        label = { Text("指令词", style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                        textStyle = MaterialTheme.typography.bodySmall,
                        enabled = !busy,
                    )
                    Spacer(Modifier.height(Spacing.xs))
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                        SmallAction("确认指令词", { onConfirm(alias.macroId, text) }, enabled = !busy && text.isNotBlank())
                        SmallAction("取消", { onCancel(alias.macroId) }, enabled = !busy)
                    }
                }
            }
            Spacer(Modifier.height(Spacing.xs))
        }
    }
}

@Composable
private fun HeroStat(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(shape = ButtonShape, color = Surface.copy(alpha = 0.72f), border = BorderStroke(1.dp, Line), modifier = modifier) {
        Column(Modifier.padding(horizontal = Spacing.sm, vertical = Spacing.xs)) {
            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Ink)
            Text(label, style = MaterialTheme.typography.labelSmall, color = Muted)
        }
    }
}

@Composable
private fun MacroTabs(tab: MacroPanelTab, onTab: (MacroPanelTab) -> Unit) {
    Surface(shape = ButtonShape, color = Surface2, border = BorderStroke(1.dp, Line), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            MacroPanelTab.entries.forEach { item ->
                val active = item == tab
                Surface(
                    shape = ButtonShape,
                    color = if (active) Brand else Color.Transparent,
                    modifier = Modifier
                        .weight(1f)
                        .height(32.dp)
                        .clickable { onTab(item) },
                ) { Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(item.label, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = if (active) OnBrand else Muted)
                } }
            }
        }
    }
}

@Composable
private fun MacroListPane(
    macros: List<MacroConfig>,
    bindings: com.aixiaohuadb.exec.MacroKeyBindings,
    selected: Set<Long>,
    currentMacroId: Long?,
    busy: Boolean,
    query: String,
    onQuery: (String) -> Unit,
    multiSelect: Boolean,
    onMultiSelect: (Boolean) -> Unit,
    onSelect: (Long) -> Unit,
    onCurrent: (Long) -> Unit,
    onEnabled: (Long, Boolean) -> Unit,
    onRun: (Long) -> Unit,
    onEdit: (Long) -> Unit,
    onDelete: (MacroConfig) -> Unit,
    onExport: (MacroConfig) -> Unit,
    onImportInto: (MacroConfig) -> Unit,
    onBackup: () -> Unit,
    onWebDav: (MacroConfig) -> Unit,
    onExportCurrent: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        OutlinedTextField(
            value = query,
            onValueChange = onQuery,
            singleLine = true,
            placeholder = { Text("搜索宏名称…", style = MaterialTheme.typography.labelSmall) },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, tint = Muted) },
            modifier = Modifier.weight(1f).height(52.dp),
            textStyle = MaterialTheme.typography.bodySmall,
        )
        FilterChip(
            selected = multiSelect,
            onClick = { onMultiSelect(!multiSelect) },
            label = { Text("多选", style = MaterialTheme.typography.labelSmall) },
        )
    }
    Spacer(Modifier.height(Spacing.sm))
    Row(verticalAlignment = Alignment.CenterVertically) {
        OpsSectionLabel("ACTIVE MACROS", "共 ${macros.size} 个宏")
        Spacer(Modifier.weight(1f))
        TextButtonSmall(text = "导出当前") { onExportCurrent() }
    }

    if (macros.isEmpty()) {
        InfoCard {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                IconCircle(icon = Icons.Filled.Link, tint = Brand, container = BrandSoft, size = 56.dp)
                Spacer(Modifier.height(Spacing.md))
                Text(
                    if (query.isBlank()) "还没有宏，先录一个" else "没有匹配的宏",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(Spacing.xs))
                Text("录制一段手势，之后用悬浮按钮、宏列表或手机按键回放", style = MaterialTheme.typography.labelSmall, color = Muted)
            }
        }
        return
    }

    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        macros.forEachIndexed { index, macro ->
            val triggerLabels = MacroKeyTrigger.entries
                .filter { bindings.target(it) == macro.macroId }
                .map { it.label }
            MacroCard(
                macro = macro,
                accent = cardAccent(index),
                selected = macro.macroId in selected,
                current = macro.macroId == currentMacroId,
                multiSelect = multiSelect,
                triggerLabels = triggerLabels,
                busy = busy,
                onSelect = { onSelect(macro.macroId) },
                onCurrent = { onCurrent(macro.macroId) },
                onEnabled = { onEnabled(macro.macroId, it) },
                onRun = { onRun(macro.macroId) },
                onEdit = { onEdit(macro.macroId) },
                onDelete = { onDelete(macro) },
                onExport = { onExport(macro) },
                onImportInto = { onImportInto(macro) },
                onBackup = onBackup,
                onWebDav = { onWebDav(macro) },
            )
        }
    }
}

@Composable
private fun MacroCard(
    macro: MacroConfig,
    accent: Color,
    selected: Boolean,
    current: Boolean,
    multiSelect: Boolean,
    triggerLabels: List<String>,
    busy: Boolean,
    onSelect: () -> Unit,
    onCurrent: () -> Unit,
    onEnabled: (Boolean) -> Unit,
    onRun: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onExport: () -> Unit,
    onImportInto: () -> Unit,
    onBackup: () -> Unit,
    onWebDav: () -> Unit,
) {
    val durationMs = remember(macro.steps) {
        MacroAdapter.fromExecSteps(macro.steps).sumOf { macroStepDurationMs(it) }
    }
    var moreExpanded by remember { mutableStateOf(false) }

    Surface(
        shape = CardShape,
        color = Surface2,
        border = BorderStroke(1.dp, if (current || selected) Brand.copy(alpha = 0.65f) else Line),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row {
            Box(Modifier.width(3.dp).fillMaxHeight().background(accent))
            Column(Modifier.weight(1f).padding(Spacing.sm)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (multiSelect) {
                        Checkbox(checked = selected, onCheckedChange = { onSelect() })
                        Spacer(Modifier.width(Spacing.xs))
                    }
                    Column(Modifier.weight(1f).clickable { onCurrent() }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                macro.name,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold,
                                color = Ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (current) {
                                Spacer(Modifier.width(Spacing.xs))
                                PillChip(text = "当前")
                            }
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            listOf(
                                "${macro.steps.size} 步",
                                formatMacroDuration(durationMs),
                                if (macro.enabled) "已启用" else "已停用",
                            ).joinToString(" · "),
                            style = MaterialTheme.typography.labelSmall,
                            color = Muted,
                        )
                    }
                    Switch(
                        checked = macro.enabled,
                        onCheckedChange = onEnabled,
                        modifier = Modifier.height(24.dp),
                    )
                    Spacer(Modifier.width(Spacing.xs))
                    IconButton(onClick = onRun, enabled = macro.enabled, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = "运行", tint = if (macro.enabled) Brand else Muted)
                    }
                }

                if (triggerLabels.isNotEmpty()) {
                    Spacer(Modifier.height(Spacing.xs))
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        triggerLabels.take(2).forEach { label -> PillChip(text = label, container = Violet.copy(alpha = 0.12f), content = Violet) }
                    }
                }

                Spacer(Modifier.height(Spacing.sm))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallAction("编辑", onEdit)
                    SmallAction("导出", onExport, enabled = !busy)
                    SmallAction("备份", onBackup, enabled = !busy)
                    Box {
                        SmallAction("更多", { moreExpanded = true })
                        DropdownMenu(expanded = moreExpanded, onDismissRequest = { moreExpanded = false }) {
                            DropdownMenuItem(text = { Text("导入到此") }, onClick = { onImportInto(); moreExpanded = false })
                            DropdownMenuItem(text = { Text("WebDAV 备份") }, onClick = { onWebDav(); moreExpanded = false })
                            DropdownMenuItem(text = { Text("删除") }, onClick = { onDelete(); moreExpanded = false })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun KeyBindingPane(
    triggers: List<MacroKeyTrigger>,
    bindings: com.aixiaohuadb.exec.MacroKeyBindings,
    macros: List<MacroConfig>,
    expandedTrigger: MacroKeyTrigger?,
    onExpand: (MacroKeyTrigger?) -> Unit,
    onBind: (MacroKeyTrigger, Long?) -> Unit,
) {
    OpsSectionLabel("KEY BINDING", "每个按键触发一整条宏")
    InfoCard {
        triggers.forEach { trigger ->
            val targetId = bindings.target(trigger)
            val target = macros.firstOrNull { it.macroId == targetId }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Surface(shape = ButtonShape, color = Surface2, border = BorderStroke(1.dp, LineStrong), modifier = Modifier.size(44.dp)) {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text(triggerShortLabel(trigger), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = Brand)
                    }
                }
                Spacer(Modifier.width(Spacing.sm))
                Column(Modifier.weight(1f)) {
                    Text(trigger.label, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = Ink)
                    Text(
                        when (trigger) {
                            MacroKeyTrigger.VOLUME_UP, MacroKeyTrigger.VOLUME_DOWN -> "触发时拦截系统音量"
                            else -> "耳机 / 媒体键触发"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = Muted,
                    )
                }
                Box {
                    Button(
                        onClick = { onExpand(trigger) },
                        shape = ButtonShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (target != null) BrandSoft else Surface2,
                            contentColor = if (target != null) Brand else Muted,
                        ),
                        border = BorderStroke(1.dp, if (target != null) Brand.copy(alpha = 0.45f) else Line),
                        elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp),
                        modifier = Modifier.height(32.dp),
                    ) {
                        Text(
                            target?.name?.let { if (it.length > 8) "${it.take(8)}…" else it } ?: "不绑定",
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                    DropdownMenu(expanded = expandedTrigger == trigger, onDismissRequest = { onExpand(null) }) {
                        DropdownMenuItem(text = { Text("不绑定（交还系统）") }, onClick = { onBind(trigger, null) })
                        macros.forEach { macro ->
                            DropdownMenuItem(
                                text = { Text("${macro.name}${if (macro.enabled) "" else "（已停用）"} · ${macro.steps.size} 步") },
                                onClick = { onBind(trigger, macro.macroId) },
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(Spacing.xs))
        Text(
            "目标宏被删除或停用时视为未绑定，系统音量/媒体行为会恢复。改完绑定若未生效，重新开启无障碍服务即可。",
            style = MaterialTheme.typography.labelSmall,
            color = Warn,
            modifier = Modifier.background(WarnBg).padding(Spacing.sm),
        )
    }
}

@Composable
private fun BackupPane(
    webDavConfigured: Boolean,
    selectedCount: Int,
    busy: Boolean,
    exportPath: String?,
    onExportSelected: () -> Unit,
    onExportCurrent: () -> Unit,
    onImportNew: () -> Unit,
    onBackup: () -> Unit,
    onWebDav: () -> Unit,
    onShare: (String) -> Unit,
) {
    OpsSectionLabel("BACKUP & TRANSFER", "当前格式 v3")
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        BackupTile(
            title = "宏级导出",
            desc = "只导出选中的宏，弹窗自选保存位置。",
            button = "导出所选",
            enabled = selectedCount > 0 && !busy,
            icon = Icons.Filled.FileDownload,
            modifier = Modifier.weight(1f),
            onClick = onExportSelected,
        )
        BackupTile(
            title = "当前脚本",
            desc = "快速导出最近选中的单条宏。",
            button = "导出当前",
            enabled = !busy,
            icon = Icons.Filled.Download,
            modifier = Modifier.weight(1f),
            onClick = onExportCurrent,
        )
    }
    Spacer(Modifier.height(Spacing.sm))
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        BackupTile(
            title = "批量导入",
            desc = "先校验全部文件，任一失败整批取消。",
            button = "选择文件",
            enabled = !busy,
            icon = Icons.Filled.FileUpload,
            modifier = Modifier.weight(1f),
            onClick = onImportNew,
        )
        BackupTile(
            title = "整包备份",
            desc = "全部宏、悬浮按钮与按键绑定一次性保存。",
            button = "生成备份",
            enabled = !busy,
            icon = Icons.Filled.CloudUpload,
            modifier = Modifier.weight(1f),
            onClick = onBackup,
        )
    }
    Spacer(Modifier.height(Spacing.sm))
    BackupTile(
        title = "WebDAV",
        desc = if (webDavConfigured) "已配置，可备份到远端。" else "未配置，需先填写目录 URL 与账号。",
        button = if (webDavConfigured) "备份到 WebDAV" else "去配置",
        enabled = !busy,
        icon = Icons.Filled.CloudUpload,
        modifier = Modifier.fillMaxWidth(),
        onClick = onWebDav,
    )
    exportPath?.let {
        Spacer(Modifier.height(Spacing.sm))
        TextButtonSmall(text = "分享上次导出") { onShare(it) }
    }
    Spacer(Modifier.height(Spacing.sm))
    Text(
        "校验包含 checksum、数量、未知字段、宏 id 与按键引用；旧 v2 导出会被拒绝，不静默迁移。",
        style = MaterialTheme.typography.labelSmall,
        color = Muted,
        modifier = Modifier.padding(Spacing.sm),
    )
}

@Composable
private fun BackupTile(
    title: String,
    desc: String,
    button: String,
    enabled: Boolean,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(shape = CardShape, color = Surface2, border = BorderStroke(1.dp, Line), modifier = modifier) {
        Column(Modifier.padding(Spacing.sm)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, tint = Brand, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(Spacing.xs))
                Text(title, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = Ink)
            }
            Spacer(Modifier.height(Spacing.xs))
            Text(desc, style = MaterialTheme.typography.labelSmall, color = Muted, minLines = 2)
            Spacer(Modifier.height(Spacing.sm))
            PrimarySmall(text = button, enabled = enabled, onClick = onClick)
        }
    }
}

@Composable
private fun SmallAction(text: String, onClick: () -> Unit, enabled: Boolean = true) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = ButtonShape,
        colors = ButtonDefaults.buttonColors(containerColor = BrandSoft, contentColor = Brand),
        elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp),
        modifier = Modifier.height(30.dp),
    ) { Text(text, style = MaterialTheme.typography.labelSmall) }
}

@Composable
private fun PrimarySmall(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = ButtonShape,
        colors = ButtonDefaults.buttonColors(containerColor = Brand, contentColor = OnBrand),
        modifier = Modifier.height(30.dp),
    ) { Text(text, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold) }
}

@Composable
private fun TextButtonSmall(text: String, onClick: () -> Unit) {
    androidx.compose.material3.TextButton(onClick = onClick, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp)) {
        Text(text, style = MaterialTheme.typography.labelSmall, color = Brand)
    }
}

private fun cardAccent(index: Int): Color = listOf(Brand, Violet, Info, Warn)[index % 4]

private fun triggerShortLabel(trigger: MacroKeyTrigger): String = when (trigger) {
    MacroKeyTrigger.VOLUME_UP -> "VOL+"
    MacroKeyTrigger.VOLUME_DOWN -> "VOL-"
    MacroKeyTrigger.SINGLE_CLICK -> "1×"
    MacroKeyTrigger.DOUBLE_CLICK -> "2×"
}

/** 单步占用时长：前置等待 + 手势/等待时长，与 MacroDocument.estimatedDurationMs 同口径 */
internal fun macroStepDurationMs(step: MacroStep): Long = step.delayBeforeMs + when (step) {
    is MacroStep.Tap -> step.durationMs.toLong()
    is MacroStep.Swipe -> step.durationMs.toLong()
    is MacroStep.LongPress -> step.durationMs.toLong()
    is MacroStep.Wait -> step.waitMs
}

/** 时长文案：毫秒 / 秒两档，避免列表里出现 5 位数字 */
internal fun formatMacroDuration(ms: Long): String = when {
    ms <= 0L -> "0 秒"
    ms < 1000L -> "$ms 毫秒"
    ms % 1000L == 0L -> "${ms / 1000L} 秒"
    ms < 10_000L -> "${ms / 1000L}.${(ms % 1000L) / 100L} 秒"
    else -> "${(ms / 1000.0).roundToInt()} 秒"
}

/** [location] 为 content Uri（选位置导出）或绝对路径（旧内部导出），统一转成可分享 Uri。 */
private fun shareFile(context: android.content.Context, location: String) {
    val uri = if (location.startsWith("content://")) {
        Uri.parse(location)
    } else {
        val file = File(location)
        if (!file.exists()) return
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "application/json"
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, uri.lastPathSegment ?: "macro.json")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching {
        context.startActivity(
            Intent.createChooser(intent, "分享宏").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}
