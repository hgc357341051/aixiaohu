package com.aixiaohuadb.service

import com.aixiaohuadb.domain.macro.Json
import com.aixiaohuadb.domain.macro.JsonValue
import com.aixiaohuadb.domain.macro.MacroCodec
import com.aixiaohuadb.domain.macro.MacroDocument
import com.aixiaohuadb.exec.MacroKeyBindings
import java.security.MessageDigest

/** 宏级传输包校验失败：调用方必须把错误回执给 UI，不允许半量导入。 */
class MacroTransferException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** 宏级导出/导入内容；与整包备份分开，导入不会覆盖无关宏。 */
data class MacroTransferBundle(
    val macros: List<MacroDocument>,
    val keyBindings: MacroKeyBindings,
)

/**
 * 宏传输格式：只携带选中的宏及指向它们的按键绑定。
 * 项目未发布，只接受当前版本；未知字段、数量/校验和不一致都整体拒绝。
 */
object MacroTransferCodec {
    const val FORMAT = "voice-control-macro-bundle"
    const val SCHEMA_VERSION = 1

    fun encode(
        macros: List<MacroDocument>,
        keyBindings: MacroKeyBindings,
        createdAt: Long,
        device: String,
    ): String {
        val macroArray = Json.parse(MacroCodec.encodeMany(macros))
        return Json.write(JsonValue.Obj(linkedMapOf(
            "format" to JsonValue.Str(FORMAT),
            "schemaVersion" to JsonValue.Num(SCHEMA_VERSION.toDouble()),
            "createdAt" to JsonValue.Num(createdAt.toDouble()),
            "device" to JsonValue.Str(device),
            "counts" to JsonValue.Obj(linkedMapOf(
                "macros" to JsonValue.Num(macros.size.toDouble()),
            )),
            "checksum" to JsonValue.Str(checksum(macros, keyBindings)),
            "payload" to JsonValue.Obj(linkedMapOf(
                "macros" to macroArray,
                "keyBindings" to JsonValue.Str(keyBindings.encode()),
            )),
        )))
    }

    fun decode(text: String): MacroTransferBundle {
        val root = runCatching { Json.parse(text) }
            .getOrElse { throw MacroTransferException("宏传输包 JSON 无法解析：${it.message}", it) }
            as? JsonValue.Obj ?: throw MacroTransferException("宏传输包 JSON 不是对象")

        val format = root.string("format")
        if (format != FORMAT) throw MacroTransferException("宏传输包格式不匹配：$format")
        root.rejectUnknown(
            setOf("format", "schemaVersion", "createdAt", "device", "counts", "checksum", "payload"),
        )
        val version = root.int("schemaVersion")
        if (version != SCHEMA_VERSION) {
            throw MacroTransferException("宏传输包版本 $version 与当前支持的 $SCHEMA_VERSION 不一致；不兼容旧格式")
        }

        val payload = root["payload"] as? JsonValue.Obj
            ?: throw MacroTransferException("宏传输包缺少 payload")
        payload.rejectUnknown(setOf("macros", "keyBindings"))
        val macroArray = payload["macros"] as? JsonValue.Arr
            ?: throw MacroTransferException("宏传输包缺少 macros")
        val macros = ArrayList<MacroDocument>(macroArray.size)
        for (index in 0 until macroArray.size) {
            val item = macroArray[index] as? JsonValue.Obj
                ?: throw MacroTransferException("第 ${index + 1} 个宏不是对象")
            macros += runCatching { MacroCodec.decode(Json.write(item)) }
                .getOrElse { throw MacroTransferException("第 ${index + 1} 个宏非法：${it.message}", it) }
        }
        val keyBindings = runCatching { MacroKeyBindings.decode(payload.string("keyBindings")) }
            .getOrElse { throw MacroTransferException("按键绑定非法：${it.message}", it) }

        val expectedChecksum = root.string("checksum").takeIf { it.isNotBlank() }
            ?: throw MacroTransferException("宏传输包缺少 checksum")
        if (checksum(macros, keyBindings) != expectedChecksum) {
            throw MacroTransferException("宏传输包 checksum 不匹配，数据可能被修改或截断")
        }

        val counts = root["counts"] as? JsonValue.Obj
            ?: throw MacroTransferException("宏传输包缺少 counts")
        counts.rejectUnknown(setOf("macros"))
        if (counts.int("macros") != macros.size) {
            throw MacroTransferException("宏数量统计与实际内容不一致")
        }

        val ids = mutableSetOf<Long>()
        macros.forEach { doc ->
            val macroId = doc.id.toLongOrNull()
                ?: throw MacroTransferException("宏 id 不是数字：${doc.id}")
            if (macroId < MacroConfig.MACRO_ID_BASE) throw MacroTransferException("宏 id 非法：$macroId")
            if (!ids.add(macroId)) throw MacroTransferException("宏 id 重复：$macroId")
            if (doc.steps.size > MacroConfig.MAX_STEPS) {
                throw MacroTransferException("宏 $macroId 步数超过上限")
            }
        }
        keyBindings.targets.forEach { (trigger, macroId) ->
            if (macroId !in ids) {
                throw MacroTransferException("按键 ${trigger.storageKey} 引用了包外宏：$macroId")
            }
        }
        return MacroTransferBundle(macros, keyBindings)
    }

    private fun checksum(macros: List<MacroDocument>, keyBindings: MacroKeyBindings): String {
        val raw = listOf(
            FORMAT,
            SCHEMA_VERSION.toString(),
            MacroCodec.encodeMany(macros),
            keyBindings.encode(),
        ).joinToString("\n")
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun JsonValue.Obj.string(key: String): String =
        (this[key] as? JsonValue.Str)?.value ?: throw MacroTransferException("缺少字段 $key")

    private fun JsonValue.Obj.int(key: String): Int {
        val number = (this[key] as? JsonValue.Num)?.value
            ?: throw MacroTransferException("缺少字段 $key")
        if (!number.isFinite() || number != number.toLong().toDouble()) {
            throw MacroTransferException("字段 $key 必须是整数")
        }
        return number.toInt()
    }

    private fun JsonValue.Obj.rejectUnknown(allowed: Set<String>) {
        val unknown = fields.keys - allowed
        if (unknown.isNotEmpty()) {
            throw MacroTransferException("宏传输包包含未知字段：${unknown.sorted().joinToString(",")}")
        }
    }
}
