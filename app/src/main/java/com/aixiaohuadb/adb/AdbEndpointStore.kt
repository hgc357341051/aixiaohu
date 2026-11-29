package com.aixiaohuadb.adb

import android.content.Context
import android.content.SharedPreferences

/**
 * ADB 保活端点持久化：只记录最近一次“连接成功”的 host/port 与用户意图 desired。
 *
 * 关键点：
 * - 保存的是连接端口，绝不保存无线调试的配对码/配对端口；
 * - SharedPreferences 用 commit() 同步落盘，保证进程被回收后仍能读回；
 * - 未调用 [init] 的环境（如 JVM 单测）退化为内存实现，默认 desired=false、无端点，
 *   保证“用户未显式开启就不恢复”在所有环境语义一致。
 */
object AdbEndpointStore {
    private const val PREFS_NAME = "adb_keepalive"
    private const val KEY_HOST = "connected_host"
    private const val KEY_PORT = "connected_port"
    private const val KEY_DESIRED = "desired"

    @Volatile
    private var prefs: SharedPreferences? = null

    private val memoryLock = Any()
    private var memoryHost: String? = null
    private var memoryPort: Int = -1
    private var memoryDesired: Boolean = false

    /** 由 App.onCreate 注入 applicationContext；幂等 */
    fun init(context: Context) {
        if (prefs != null) return
        prefs = runCatching {
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        }.getOrNull()
    }

    /** 连接成功后调用：覆盖 pair() 记录的配对端点，并打开恢复意图 */
    fun saveConnected(host: String, port: Int) {
        val safeHost = host.trim()
        if (safeHost.isBlank() || port !in 1..65535) return
        val store = prefs
        if (store == null) {
            synchronized(memoryLock) {
                memoryHost = safeHost
                memoryPort = port
                memoryDesired = true
            }
            return
        }
        store.edit()
            .putString(KEY_HOST, safeHost)
            .putInt(KEY_PORT, port)
            .putBoolean(KEY_DESIRED, true)
            .commit()
    }

    /** 读取连接端点；端口非法视为无端点 */
    fun load(): AdbEndpoint? {
        val store = prefs
        if (store == null) {
            return synchronized(memoryLock) {
                val host = memoryHost
                val port = memoryPort
                if (!host.isNullOrBlank() && port in 1..65535) AdbEndpoint(host, port) else null
            }
        }
        val host = store.getString(KEY_HOST, null)
        val port = store.getInt(KEY_PORT, -1)
        return if (!host.isNullOrBlank() && port in 1..65535) AdbEndpoint(host.trim(), port) else null
    }

    /** 用户意图：是否希望 ADB 保活/进程重建后恢复；默认 false */
    fun setDesired(active: Boolean) {
        val store = prefs
        if (store == null) {
            synchronized(memoryLock) { memoryDesired = active }
            return
        }
        store.edit().putBoolean(KEY_DESIRED, active).commit()
    }

    fun desired(): Boolean {
        val store = prefs ?: return synchronized(memoryLock) { memoryDesired }
        return store.getBoolean(KEY_DESIRED, false)
    }

    /** 清除端点与 desired；不触碰当前 socket */
    fun clear() {
        val store = prefs
        if (store == null) {
            synchronized(memoryLock) {
                memoryHost = null
                memoryPort = -1
                memoryDesired = false
            }
            return
        }
        store.edit().clear().commit()
    }
}
