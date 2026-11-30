package com.aixiaohuadb.service

import com.xayah.libsardine.Sardine
import com.xayah.libsardine.impl.OkHttpSardine
import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** WebDAV 请求失败；消息只含用户可操作的提示，不回显密码或备份内容。 */
class WebDavException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * 基于 GitHub 开源库 sardine-next 的 WebDAV 封装。
 * 只暴露 App 备份需要的目录探测、PUT、GET，避免业务层接触 OkHttp/Sardine 细节。
 */
class WebDavClient(config: WebDavConfig) {
    private val baseUrl = config.url.trim().trimEnd('/') + "/"
    private val sardine: Sardine = OkHttpSardine().apply {
        if (config.username.isNotBlank()) {
            // 抢占式 Basic Auth：部分 WebDAV 服务对首次 401 后的重试不友好。
            setCredentials(config.username, config.password, true)
        }
    }

    init {
        val uri = runCatching { URI.create(baseUrl) }
            .getOrElse { throw WebDavException("WebDAV 地址格式错误", it) }
        val scheme = uri.scheme?.lowercase(Locale.US)
        if (scheme != "http" && scheme != "https") {
            throw WebDavException("WebDAV 地址必须使用 http 或 https")
        }
        if (uri.host.isNullOrBlank()) throw WebDavException("WebDAV 地址缺少主机")
    }

    fun remoteUrl(name: String): String = baseUrl + encoded(resolvedName(name))

    fun resolvedName(name: String): String {
        val safe = name.trim().ifBlank { "latest.json" }
        return safe.replace("{timestamp}", timestamp())
    }

    /** MKCOL 在目录已存在时常返回 405；忽略创建失败，由后续 PUT 给出最终错误。 */
    fun ensureCollection() {
        runCatching { sardine.createDirectory(baseUrl) }
    }

    fun put(name: String, data: ByteArray) {
        try {
            sardine.put(remoteUrl(name), data, "application/json; charset=utf-8")
        } catch (t: IOException) {
            throw WebDavException("上传备份失败：${friendly(t)}", t)
        }
    }

    fun get(name: String): ByteArray {
        try {
            return sardine.get(remoteUrl(name)).use { it.readBytes() }
        } catch (t: IOException) {
            throw WebDavException("下载备份失败：${friendly(t)}", t)
        }
    }

    private fun encoded(name: String): String =
        URLEncoder.encode(name, "UTF-8").replace("+", "%20")

    private fun friendly(t: Throwable): String =
        t.message?.replace(Regex("\\s+"), " ")?.take(160) ?: "未知网络错误"

    private fun timestamp(): String {
        val format = SimpleDateFormat("yyyyMMdd'T'HHmmss'Z'", Locale.US)
        format.timeZone = TimeZone.getTimeZone("UTC")
        return format.format(Date())
    }
}
