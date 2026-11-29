package com.aixiaohuadb.monitor

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 轻量结构化诊断日志：只记录状态转换与失败原因，不记录音频、坐标、设备标识或用户数据。
 *
 * - 内存保留最近 [MEMORY_LIMIT] 条供 UI 实时查看；
 * - 追加到应用私有目录 diagnostics.log（最多 [FILE_LIMIT] 行，滚动截断），供用户主动导出；
 * - 所有写入失败都静默降级（诊断不能影响主流程），但 Logcat 始终可见。
 */
object Diagnostics {
    private const val TAG = "Diagnostics"
    private const val MEMORY_LIMIT = 120
    private const val FILE_LIMIT = 500
    private const val FILE_NAME = "diagnostics.log"

    private val memory = mutableListOf<String>()
    private val lock = Any()
    private var appContext: Context? = null

    /** App.onCreate 注入 applicationContext；幂等 */
    fun init(context: Context) {
        if (appContext == null) appContext = context.applicationContext
    }

    /** 记录一条结构化事件。scope/module 用于分类，detail 必须是脱敏后的短文本。 */
    fun record(scope: String, event: String, detail: String = "") {
        val ts = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
        val line = "$ts [$scope] $event${if (detail.isBlank()) "" else " · $detail"}"
        synchronized(lock) {
            memory.add(line)
            while (memory.size > MEMORY_LIMIT) memory.removeAt(0)
            val ctx = appContext
            if (ctx != null) runCatching {
                val file = File(ctx.filesDir, FILE_NAME)
                val lines = if (file.exists()) file.readLines().toMutableList() else mutableListOf()
                lines.add(line)
                while (lines.size > FILE_LIMIT) lines.removeAt(0)
                file.writeText(lines.joinToString("\n"))
            }
        }
        // JVM 单测环境 android.util.Log 是抛异常的 stub；诊断写入绝不能影响主流程
        runCatching { Log.d(TAG, line) }
    }

    /** 供 UI 展示的最近事件（倒序，最新在前） */
    fun recent(): List<String> = synchronized(lock) { memory.asReversed().toList() }

    /** 供用户主动导出的完整文本；带头部说明，不含任何个人隐私字段 */
    fun exportText(): String {
        val ctx = appContext
        val fileLines = if (ctx != null) runCatching {
            val file = File(ctx.filesDir, FILE_NAME)
            if (file.exists()) file.readLines() else emptyList()
        }.getOrDefault(emptyList()) else emptyList()
        val header = buildString {
            append("voice-control 诊断日志\n")
            append("导出时间：${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}\n")
            append("说明：仅含状态转换与失败原因，不含音频/坐标/设备标识。\n")
            append("────────────────────\n")
        }
        return header + (fileLines.ifEmpty { memory.toList() }).joinToString("\n")
    }
}
