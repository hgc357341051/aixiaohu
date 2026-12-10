package com.aixiaohuadb.ui.overlay

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.VideogameAsset
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.aixiaohuadb.overlay.OverlayHost
import com.aixiaohuadb.overlay.OverlayPin
import com.aixiaohuadb.overlay.OverlayPinStore
import com.aixiaohuadb.overlay.PinMode
import com.aixiaohuadb.overlay.PinPlacement
import com.aixiaohuadb.overlay.PinTarget
import com.aixiaohuadb.service.ControlMode
import com.aixiaohuadb.ui.common.OpsSectionLabel
import com.aixiaohuadb.ui.common.QuietButton
import com.aixiaohuadb.ui.common.ScreenFrame
import com.aixiaohuadb.ui.common.SectionCard
import com.aixiaohuadb.ui.common.Segment
import com.aixiaohuadb.ui.common.ToggleRow
import com.aixiaohuadb.ui.common.WarningCard
import com.aixiaohuadb.ui.theme.Brand
import com.aixiaohuadb.ui.theme.Danger
import com.aixiaohuadb.ui.theme.Muted
import com.aixiaohuadb.ui.theme.Spacing
import com.aixiaohuadb.util.PermissionState

/**
 * 悬浮窗管理：总开关 + 每个悬浮窗各自开关 + 每个脚本/组合按钮的放置、顺序、大小、颜色、名称。
 * 游戏内也可长按 Orb 进入布局编辑直接拖动。
 */
@Composable
fun OverlayManageScreen(
    vm: OverlayControlViewModel,
    onBack: () -> Unit,
    onTab: (String) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var permissionRevision by remember { mutableIntStateOf(0) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permissionRevision++
                OverlayHost.refresh(context.applicationContext)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    permissionRevision
    val granted = PermissionState.overlayGranted(context)
    val prefs by OverlayPinStore.prefs.collectAsState()
    val pins by OverlayPinStore.pins.collectAsState()
    val combos by OverlayPinStore.combos.collectAsState()
    val macros by vm.macros.collectAsState()
    val controlMode by vm.controlMode.collectAsState()
    val voiceEnabled by vm.voiceEnabled.collectAsState()
    var pendingVoice by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<OverlayPin?>(null) }

    ScreenFrame(
        title = "悬浮窗管理",
        subtitle = "OVERLAY · 每个悬浮窗独立开关",
        showBack = true,
        onBack = onBack,
        activeTab = "settings",
        onTab = onTab,
    ) {
        if (!granted) {
            WarningCard("尚未授予悬浮窗权限，所有游戏内悬浮窗都无法显示。")
            QuietButton(
                text = "去授权悬浮窗权限",
                onClick = {
                    runCatching {
                        context.startActivity(
                            Intent(
                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:${context.packageName}"),
                            ),
                        )
                    }
                },
            )
            Spacer(Modifier.height(Spacing.md))
        }

        OpsSectionLabel("SWITCHES", "总开关与各悬浮窗开关")
        SectionCard(icon = Icons.Filled.TouchApp, title = "悬浮窗开关") {
            ToggleRow(
                "总开关",
                if (prefs.masterEnabled) "已开启：下方各窗口按自己的开关显示" else "已关闭：所有游戏内悬浮窗都不显示",
                prefs.masterEnabled,
            ) { on -> OverlayPinStore.updatePrefs { it.copy(masterEnabled = on) } }
            ToggleRow("Orb 控制球", "可拖动；点开面板，长按进入布局编辑", prefs.orbVisible) { on ->
                OverlayPinStore.updatePrefs { it.copy(orbVisible = on) }
            }
            ToggleRow("录制控制条", "ADB 旁路录制时显示：暂停 / 完成 / 取消", prefs.recordChipVisible) { on ->
                OverlayPinStore.updatePrefs { it.copy(recordChipVisible = on) }
            }
            ToggleRow("语音状态条", "语音启动后在屏幕顶部显示状态，不拦截触摸", prefs.voiceChipVisible) { on ->
                OverlayPinStore.updatePrefs { it.copy(voiceChipVisible = on) }
            }
            Text(
                if (OverlayHost.isRunning()) "悬浮窗服务：运行中" else "悬浮窗服务：未运行",
                style = MaterialTheme.typography.labelSmall,
                color = Muted,
            )
        }

        Spacer(Modifier.height(Spacing.sm))
        SectionCard(icon = Icons.Filled.TouchApp, title = "游戏内布局") {
            Text(
                "进入编辑后切到游戏：拖动按钮改位置，轻点切换大小，长按移出。也可以直接长按 Orb 进入。",
                style = MaterialTheme.typography.labelSmall,
                color = Muted,
            )
            Spacer(Modifier.height(Spacing.sm))
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                QuietButton(
                    text = "进入布局编辑",
                    onClick = {
                        if (!OverlayHost.isRunning()) {
                            OverlayPinStore.updatePrefs { it.copy(masterEnabled = true, orbVisible = true) }
                            OverlayHost.start(context.applicationContext)
                        }
                        OverlayHost.setEditMode(true)
                        (context as? Activity)?.moveTaskToBack(true)
                    },
                )
                QuietButton(text = "重置位置", onClick = { OverlayPinStore.resetPositions() })
            }
        }

        OpsSectionLabel("BUTTONS", "每个脚本/组合各自一个悬浮按钮")
        SectionCard(icon = Icons.Filled.VideogameAsset, title = "脚本悬浮窗（${pins.size}）") {
            if (pins.isEmpty()) {
                Text(
                    "还没有悬浮按钮。到「宏」页给脚本选择「轨上」或「独立」即可出现在这里。",
                    style = MaterialTheme.typography.labelSmall,
                    color = Muted,
                )
            }
            val ordered = pins.sortedBy { it.order }
            ordered.forEachIndexed { index, pin ->
                val name = when (pin.target) {
                    PinTarget.Macro -> macros.firstOrNull { it.macroId == pin.targetId }?.name
                    PinTarget.Combo -> combos.firstOrNull { it.id == pin.targetId }?.name
                } ?: "（已删除）"
                val kind = if (pin.target == PinTarget.Combo) "组合" else "脚本"
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                pin.label.ifBlank { name },
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                "$kind · ${if (pin.placement == PinPlacement.Rail) "轨上" else "独立窗口"} · ${pin.sizeDp}dp",
                                style = MaterialTheme.typography.labelSmall,
                                color = Muted,
                            )
                        }
                        TextButton(onClick = { OverlayPinStore.setVisible(pin.id, !pin.visible) }) {
                            Text(
                                if (pin.visible) "显示中" else "已隐藏",
                                color = if (pin.visible) Brand else Muted,
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                        TextButton(onClick = {
                            val next = if (pin.placement == PinPlacement.Rail) PinMode.Standalone else PinMode.Rail
                            OverlayPinStore.setMode(pin.target, pin.targetId, next)
                        }) {
                            Text(
                                if (pin.placement == PinPlacement.Rail) "改独立" else "改轨上",
                                style = MaterialTheme.typography.labelSmall,
                                color = Brand,
                            )
                        }
                        TextButton(onClick = { OverlayPinStore.move(pin.id, -1) }, enabled = index > 0) {
                            Text("上移", style = MaterialTheme.typography.labelSmall, color = Brand)
                        }
                        TextButton(onClick = { OverlayPinStore.move(pin.id, 1) }, enabled = index < ordered.lastIndex) {
                            Text("下移", style = MaterialTheme.typography.labelSmall, color = Brand)
                        }
                        TextButton(onClick = { OverlayPinStore.cycleSize(pin.id) }) {
                            Text("大小", style = MaterialTheme.typography.labelSmall, color = Brand)
                        }
                        TextButton(onClick = { OverlayPinStore.cycleColor(pin.id) }) {
                            Text("颜色", style = MaterialTheme.typography.labelSmall, color = Brand)
                        }
                        TextButton(onClick = { renameTarget = pin }) {
                            Text("改名", style = MaterialTheme.typography.labelSmall, color = Brand)
                        }
                        TextButton(onClick = { OverlayPinStore.remove(pin.id) }) {
                            Text("移除", style = MaterialTheme.typography.labelSmall, color = Danger)
                        }
                    }
                    if (index != ordered.lastIndex) Spacer(Modifier.height(Spacing.sm))
                }
            }
        }

        OpsSectionLabel("INPUT MODE", "仅影响手动面板")
        SectionCard(icon = Icons.Filled.VideogameAsset, title = "控制模式") {
            Segment(
                options = listOf("语音识别", "无障碍", "ADB"),
                selectedIndex = ControlMode.entries.indexOf(controlMode),
                onSelect = { index ->
                    val target = ControlMode.entries[index]
                    if (target == ControlMode.VOICE && !voiceEnabled) pendingVoice = true
                    else vm.setControlMode(target)
                },
            )
            Spacer(Modifier.height(Spacing.sm))
            Text(
                when (controlMode) {
                    ControlMode.VOICE -> "语音模式：说出绑定说法触发用户宏。"
                    ControlMode.ACCESSIBILITY -> "无障碍模式：不拾音，点击悬浮按钮由无障碍手势执行。"
                    ControlMode.ADB -> "ADB 模式：不拾音，后台长连接随时下发命令。"
                },
                style = MaterialTheme.typography.labelSmall,
                color = Muted,
            )
        }
        Spacer(Modifier.height(Spacing.sm))
    }

    renameTarget?.let { pin ->
        var text by remember(pin.id) { mutableStateOf(pin.label) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            containerColor = com.aixiaohuadb.ui.theme.Panel,
            title = { Text("悬浮按钮名称") },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("留空则使用脚本名称") },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    OverlayPinStore.setLabel(pin.id, text.trim())
                    renameTarget = null
                }) { Text("保存", color = Brand) }
            },
            dismissButton = { TextButton(onClick = { renameTarget = null }) { Text("取消") } },
        )
    }

    if (pendingVoice) {
        AlertDialog(
            onDismissRequest = { pendingVoice = false },
            containerColor = com.aixiaohuadb.ui.theme.Panel,
            title = { Text("开启语音识别？") },
            text = { Text("将启动麦克风拾音、加载语音模型并显示常驻通知。退出语音后通知会立即消失。") },
            confirmButton = {
                TextButton(onClick = {
                    pendingVoice = false
                    vm.requestVoiceEnable { ok -> if (ok) vm.setControlMode(ControlMode.VOICE) }
                }) { Text("确认开启", color = Brand) }
            },
            dismissButton = { TextButton(onClick = { pendingVoice = false }) { Text("取消") } },
        )
    }
}
