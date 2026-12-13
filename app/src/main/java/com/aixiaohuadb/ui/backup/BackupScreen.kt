package com.aixiaohuadb.ui.backup

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.aixiaohuadb.ui.common.PrimaryButton
import com.aixiaohuadb.ui.common.QuietButton
import com.aixiaohuadb.ui.common.ScreenFrame
import com.aixiaohuadb.ui.common.SectionCard
import com.aixiaohuadb.ui.common.StatusBadge
import com.aixiaohuadb.ui.common.Tone
import com.aixiaohuadb.ui.theme.Muted
import com.aixiaohuadb.ui.theme.Spacing
import java.io.File

/** App 内置脚本备份页：导出、批量导入、WebDAV 备份/还原，不依赖外部脚本。 */
@Composable
fun BackupScreen(vm: BackupViewModel, onBack: () -> Unit, onTab: (String) -> Unit) {
    val state by vm.ui.collectAsState()
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) vm.import(uris)
    }
    // 「选位置导出」：系统保存到界面返回 content Uri，交给 VM 写出整包。
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) vm.exportToUri(uri)
    }

    ScreenFrame(
        title = "脚本备份",
        subtitle = "App 内置 · 当前格式 v3",
        showBack = true,
        onBack = onBack,
        activeTab = "settings",
        onTab = onTab,
    ) {
        SectionCard(icon = Icons.Filled.Storage, title = "本地备份") {
            Text(
                "导出会保存全部宏、悬浮 pin/组合/Orb 布局、控制模式与悬浮窗开关；导入为整包恢复。多选备份时按选择顺序校验，最后一个生效；任意一个文件不合法则全部取消，不改动当前数据。",
                style = MaterialTheme.typography.labelSmall,
                color = Muted,
            )
            Spacer(Modifier.height(Spacing.sm))
            PrimaryButton(
                text = if (state.busy) "处理中…" else "导出（选位置）",
                onClick = { saver.launch(suggestBackupName()) },
                enabled = !state.busy,
            )
            Spacer(Modifier.height(Spacing.xs))
            Row(modifier = Modifier.fillMaxWidth()) {
                QuietButton(text = "批量导入备份文件", onClick = { picker.launch(arrayOf("application/json", "*/*")) }, enabled = !state.busy)
                val shareUri = state.exportUri ?: state.exportPath
                if (shareUri != null) {
                    QuietButton(text = "分享上次导出", onClick = { shareFile(context, shareUri) })
                }
            }
        }

        SectionCard(icon = Icons.Filled.CloudDownload, title = "WebDAV") {
            Text(
                "配置保存在本机；密码不写入诊断日志。还原会覆盖当前脚本配置，建议先本地导出。",
                style = MaterialTheme.typography.labelSmall,
                color = Muted,
            )
            Spacer(Modifier.height(Spacing.sm))
            BackupField("WebDAV 目录 URL", state.config.url) { vm.updateConfig(state.config.copy(url = it)) }
            BackupField("用户名", state.config.username) { vm.updateConfig(state.config.copy(username = it)) }
            BackupField("密码", state.config.password, password = true) {
                vm.updateConfig(state.config.copy(password = it))
            }
            BackupField("远端文件名", state.config.remoteName) {
                vm.updateConfig(state.config.copy(remoteName = it))
            }
            Text(
                "文件名支持 {timestamp} 占位符，例如 backup-{timestamp}.json。",
                style = MaterialTheme.typography.labelSmall,
                color = Muted,
            )
            Spacer(Modifier.height(Spacing.xs))
            Row(modifier = Modifier.fillMaxWidth()) {
                QuietButton(text = "保存配置", onClick = vm::saveConfig, enabled = !state.busy)
                QuietButton(text = "备份到 WebDAV", onClick = vm::webdavBackup, enabled = !state.busy)
            }
            Row(modifier = Modifier.fillMaxWidth()) {
                QuietButton(text = "仅校验远端", onClick = { vm.webdavRestore(false) }, enabled = !state.busy)
                QuietButton(text = "从 WebDAV 还原", onClick = { vm.webdavRestore(true) }, enabled = !state.busy)
            }
        }

        state.message.takeIf { it.isNotBlank() }?.let { message ->
            Spacer(Modifier.height(Spacing.sm))
            StatusBadge(
                text = message,
                tone = if (state.ok == true) Tone.OK else Tone.DANGER,
            )
        }
        state.details.forEach { item ->
            val count = item.counts?.let { "宏 ${it.macros} · 按钮 ${it.widgets}" } ?: item.error.orEmpty()
            Text(
                "${item.name}：$count${if (item.applied) " · 已应用" else ""}",
                style = MaterialTheme.typography.labelSmall,
                color = if (item.error != null) Color(0xFFFFB4A2) else Muted,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun BackupField(
    label: String,
    value: String,
    password: Boolean = false,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        visualTransformation = if (password) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        colors = TextFieldDefaults.colors(),
    )
}

private fun suggestBackupName(): String {
    val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date())
    return "backup-$stamp.json"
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
        putExtra(Intent.EXTRA_SUBJECT, uri.lastPathSegment ?: "backup.json")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching {
        context.startActivity(
            Intent.createChooser(intent, "分享备份").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}
