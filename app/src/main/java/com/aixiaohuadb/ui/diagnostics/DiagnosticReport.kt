package com.aixiaohuadb.ui.diagnostics

/**
 * 异常分级：BLOCKER 会让悬浮/执行完全不可用，WARNING 只削弱部分能力。
 * 与页面展示的 StatusBadge tone 一一对应，但不依赖 Compose，便于 JVM 单测。
 */
enum class DiagnosticSeverity { BLOCKER, WARNING }

/** 修复动作只描述意图，具体 Intent/导航由屏幕层执行，模型保持纯 Kotlin。 */
enum class DiagnosticAction {
    OPEN_OVERLAY_SETTINGS,
    OPEN_ACCESSIBILITY_SETTINGS,
    OPEN_BATTERY_SETTINGS,
    RESTART_OVERLAY_SERVICE,
    OPEN_ADB,
    OPEN_VOICE_SETTINGS,
}

data class DiagnosticIssue(
    val id: String,
    val title: String,
    val detail: String,
    val severity: DiagnosticSeverity,
    val action: DiagnosticAction,
    val actionLabel: String,
)

/**
 * 一次检测的真实快照。所有字段都来自现有真源：
 * PermissionState / OverlayStore / OverlayControlService.isRunning / AdbClient / AdbBridgeController / AdbEndpointStore。
 * 不缓存"看起来正常"的状态，返回前台与手动检测都会重新读取。
 */
data class DiagnosticSnapshot(
    val overlayGranted: Boolean,
    val accessibilityGranted: Boolean,
    val overlayEnabled: Boolean,
    val overlayServiceRunning: Boolean,
    val micGranted: Boolean,
    val batteryIgnored: Boolean,
    val voiceState: String,
    val adbPhase: String,
    val adbConnected: Boolean,
    val adbDesired: Boolean,
    val adbEndpoint: String?,
    val adbBridgeMessage: String?,
) {
    val healthy: Boolean get() = issues().isEmpty()
}

/**
 * 只覆盖三类异常：权限被回收、服务被杀、ADB 断开/端点变化。
 * 其它设置问题不在此页判定，避免把诊断页变成第二个设置页。
 */
fun DiagnosticSnapshot.issues(): List<DiagnosticIssue> = buildList {
    if (!overlayGranted) {
        add(
            DiagnosticIssue(
                id = "overlay_permission",
                title = "悬浮窗权限被收回",
                detail = "系统已撤销悬浮窗权限，悬浮球与宏按钮不会显示。开启后返回本页可立即复查。",
                severity = DiagnosticSeverity.BLOCKER,
                action = DiagnosticAction.OPEN_OVERLAY_SETTINGS,
                actionLabel = "去授权",
            ),
        )
    }
    if (!accessibilityGranted) {
        add(
            DiagnosticIssue(
                id = "accessibility",
                title = "无障碍服务被关闭",
                detail = "无障碍服务是宏回放的备用执行链路；被系统关闭后点击类宏可能无响应。",
                severity = DiagnosticSeverity.BLOCKER,
                action = DiagnosticAction.OPEN_ACCESSIBILITY_SETTINGS,
                actionLabel = "去开启",
            ),
        )
    }
    // 权限缺失时服务必然起不来，不再重复报"服务未运行"，避免同一根因两条结论。
    if (overlayEnabled && overlayGranted && !overlayServiceRunning) {
        add(
            DiagnosticIssue(
                id = "overlay_service",
                title = "悬浮服务未运行",
                detail = "总开关已开启、权限也在，但服务被系统回收。点重启可立即恢复悬浮件。",
                severity = DiagnosticSeverity.BLOCKER,
                action = DiagnosticAction.RESTART_OVERLAY_SERVICE,
                actionLabel = "重启服务",
            ),
        )
    }
    if (!batteryIgnored) {
        add(
            DiagnosticIssue(
                id = "battery",
                title = "后台运行受限",
                detail = "未加入电池优化白名单，系统休眠时可能切断常驻链路并回收服务。",
                severity = DiagnosticSeverity.WARNING,
                action = DiagnosticAction.OPEN_BATTERY_SETTINGS,
                actionLabel = "去设置",
            ),
        )
    }
    // 语音从未开启时不提示麦克风；开启后权限被撤才提示。
    if (voiceState != "DISABLED" && !micGranted) {
        add(
            DiagnosticIssue(
                id = "microphone",
                title = "麦克风权限被收回",
                detail = "语音识别无法拾音；手动点击宏不受影响。",
                severity = DiagnosticSeverity.WARNING,
                action = DiagnosticAction.OPEN_VOICE_SETTINGS,
                actionLabel = "查看语音设置",
            ),
        )
    }
    // ADB 端口会随 Wi-Fi / 锁屏 / 无线调试开关变化；有恢复意图但连不上时给出明确提示。
    if (adbDesired && !adbConnected) {
        val ep = adbEndpoint?.let { "（上次端点 $it）" }.orEmpty()
        val reason = adbBridgeMessage?.takeIf { it.isNotBlank() }?.let { " 桥接提示：$it" }.orEmpty()
        add(
            DiagnosticIssue(
                id = "adb_disconnected",
                title = "ADB 连接已断开",
                detail = "原连接已失效$ep。无线调试端口可能已变化$reason",
                severity = DiagnosticSeverity.WARNING,
                action = DiagnosticAction.OPEN_ADB,
                actionLabel = "去重新连接",
            ),
        )
    } else if (!adbBridgeMessage.isNullOrBlank()) {
        add(
            DiagnosticIssue(
                id = "adb_bridge",
                title = "ADB 桥接异常",
                detail = adbBridgeMessage,
                severity = DiagnosticSeverity.WARNING,
                action = DiagnosticAction.OPEN_ADB,
                actionLabel = "查看详情",
            ),
        )
    }
}
