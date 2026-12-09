package com.aixiaohuadb.ui.permissions

import android.Manifest
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material.icons.filled.BatterySaver
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.aixiaohuadb.ui.common.PrimaryButton
import com.aixiaohuadb.ui.common.ScreenFrame
import com.aixiaohuadb.ui.common.SecondaryButton
import com.aixiaohuadb.ui.common.StatusBadge
import com.aixiaohuadb.ui.common.Tone
import com.aixiaohuadb.ui.common.WarningCard
import com.aixiaohuadb.ui.theme.Ink
import com.aixiaohuadb.ui.theme.Muted
import com.aixiaohuadb.ui.theme.Ok
import com.aixiaohuadb.ui.theme.OkBg
import com.aixiaohuadb.ui.theme.Spacing
import com.aixiaohuadb.ui.theme.Warn
import com.aixiaohuadb.ui.theme.WarnBg
import com.aixiaohuadb.util.PermissionState

/**
 * 权限准备页：只列真正需要的项；首次引导隐藏底栏。
 * 核心：悬浮窗 + 无障碍；语音：麦克风；可选：通知 / 电池白名单。
 */
@Composable
fun PermissionsScreen(
    onBack: () -> Unit,
    onGranted: () -> Unit,
    onManualOnly: () -> Unit,
    /** 从设置进入时可显示底栏；首次引导流关闭。 */
    showTabBar: Boolean = false,
    onTab: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var revision by remember { mutableIntStateOf(0) }

    val runtimeLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { revision++ }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) revision++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    revision
    val overlay = PermissionState.overlayGranted(context)
    val a11y = PermissionState.accessibilityEnabled(context)
    val battery = PermissionState.batteryOptimizationIgnored(context)
    val mic = PermissionState.micGranted(context)
    val notif = PermissionState.notificationGranted(context)

    val mustOk = overlay && a11y
    val voiceOk = mic

    ScreenFrame(
        title = "\u6388\u6743\u51C6\u5907",
        subtitle = "\u9010\u9879\u5F00\u542F\u540E\u8FD4\u56DE\u672C\u9875\u4F1A\u81EA\u52A8\u5237\u65B0",
        showBack = true,
        onBack = onBack,
        showTabBar = showTabBar,
        activeTab = if (showTabBar) "settings" else "",
        onTab = onTab,
    ) {
        Text(
            "\u6E38\u620F\u5185 Orb\u3001\u5F55\u5236\u4E0E\u56DE\u653E\u4F9D\u8D56\u60AC\u6D6E\u7A97\u4E0E\u65E0\u969C\u788D\u3002" +
                "\u8BED\u97F3\u9700\u8981\u9EA6\u514B\u98CE\u3002\u5176\u4F59\u4E3A\u53EF\u9009\u3002",
            style = MaterialTheme.typography.bodySmall,
            color = Muted,
        )
        Spacer(Modifier.height(Spacing.md))

        Text(
            "\u5FC5\u9700  ${if (mustOk) "2/2" else "${listOf(overlay, a11y).count { it }}/2"}",
            style = MaterialTheme.typography.labelMedium,
            color = if (mustOk) Ok else Warn,
        )
        PermissionLine(
            icon = Icons.Filled.Layers,
            title = "\u60AC\u6D6E\u7A97",
            desc = "\u6E38\u620F\u5185 Orb\uFF1B\u4E0D\u6388\u4E88\u5219\u65E0\u6CD5\u5728\u5BF9\u5C40\u4E2D\u64CD\u4F5C",
            granted = overlay,
            onClick = { openSafely(context, PermissionState.overlaySettingsIntent(context)) },
        )
        PermissionLine(
            icon = Icons.Filled.AccessibilityNew,
            title = "\u65E0\u969C\u788D\u670D\u52A1",
            desc = "\u5F55\u5236\u8BB0\u6B65\u3001\u624B\u52BF\u8F6C\u53D1\u4E0E\u65E0\u969C\u788D\u56DE\u653E",
            granted = a11y,
            onClick = { openSafely(context, PermissionState.accessibilitySettingsIntent()) },
        )

        Spacer(Modifier.height(Spacing.md))
        Text(
            "\u8BED\u97F3  ${if (voiceOk) "1/1" else "0/1"}",
            style = MaterialTheme.typography.labelMedium,
            color = if (voiceOk) Ok else Warn,
        )
        PermissionLine(
            icon = Icons.Filled.Mic,
            title = "\u9EA6\u514B\u98CE",
            desc = "\u5F00\u542C\u4E0E\u8BF4\u6CD5\u8BC6\u522B\uFF1B\u97F3\u9891\u7559\u5728\u672C\u673A",
            granted = mic,
            onClick = {
                runtimeLauncher.launch(
                    if (Build.VERSION.SDK_INT >= 33) {
                        arrayOf(
                            Manifest.permission.RECORD_AUDIO,
                            Manifest.permission.POST_NOTIFICATIONS,
                        )
                    } else {
                        arrayOf(Manifest.permission.RECORD_AUDIO)
                    },
                )
            },
        )

        Spacer(Modifier.height(Spacing.md))
        Text("\u53EF\u9009", style = MaterialTheme.typography.labelMedium, color = Muted)
        PermissionLine(
            icon = Icons.Filled.Notifications,
            title = "\u901A\u77E5",
            desc = "\u524D\u53F0\u670D\u52A1\u5E38\u9A7B\u63D0\u793A\uFF08\u5EFA\u8BAE\u5F00\u542F\uFF09",
            granted = notif,
            onClick = {
                if (Build.VERSION.SDK_INT >= 33) {
                    runtimeLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
                } else {
                    openSafely(context, PermissionState.appDetailsIntent(context))
                }
            },
        )
        PermissionLine(
            icon = Icons.Filled.BatterySaver,
            title = "\u7535\u6C60\u4F18\u5316\u767D\u540D\u5355",
            desc = "\u51CF\u5C11\u7CFB\u7EDF\u51BB\u7ED3\u540E\u53F0\u8FDE\u63A5\uFF08\u53EF\u540E\u8BBE\uFF09",
            granted = battery,
            onClick = { openSafely(context, PermissionState.batteryOptimizationIntent(context)) },
        )

        Spacer(Modifier.height(Spacing.md))
        if (!mustOk) {
            WarningCard(
                "\u60AC\u6D6E\u7A97\u6216\u65E0\u969C\u788D\u672A\u5F00\u542F\u65F6\uFF0C\u6E38\u620F\u5185 Orb\u4E0E\u5F55\u5236\u4E0D\u53EF\u7528\uFF1B" +
                    "\u4ECD\u53EF\u5148\u8FDB\u5165 App \u67E5\u770B\u5B8F\u5E93\u3002",
            )
            Spacer(Modifier.height(Spacing.sm))
        }

        PrimaryButton(
            text = if (mustOk) "\u8FDB\u5165\u9996\u9875" else "\u5148\u8FDB\u5165\uFF0C\u7A0D\u540E\u8865\u6388\u6743",
            onClick = onGranted,
        )
        Spacer(Modifier.height(Spacing.sm))
        SecondaryButton(
            text = "\u4EC5\u6D4F\u89C8\uFF08\u4E0D\u5F00\u8BED\u97F3\uFF09",
            onClick = onManualOnly,
        )
    }
}

@Composable
private fun PermissionLine(
    icon: ImageVector,
    title: String,
    desc: String,
    granted: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(vertical = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .background(if (granted) OkBg else WarnBg, RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon,
                contentDescription = title,
                tint = if (granted) Ok else Warn,
                modifier = Modifier.size(20.dp),
            )
        }
        Spacer(Modifier.width(Spacing.md))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodySmall, color = Ink)
            Text(desc, style = MaterialTheme.typography.labelSmall, color = Muted)
        }
        Spacer(Modifier.width(Spacing.sm))
        StatusBadge(
            text = if (granted) "\u5DF2\u5F00\u542F" else "\u53BB\u5F00\u542F",
            tone = if (granted) Tone.OK else Tone.WARN,
            icon = if (granted) Icons.Filled.CheckCircle else null,
        )
    }
}

private fun openSafely(context: android.content.Context, intent: Intent) {
    runCatching { context.startActivity(intent) }
}
