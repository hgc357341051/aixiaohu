package com.aixiaohuadb.service

import com.aixiaohuadb.domain.macro.Json
import com.aixiaohuadb.domain.macro.JsonValue
import com.aixiaohuadb.exec.MacroKeyBindings
import java.security.MessageDigest

/** 导入包校验失败：调用方必须把错误回执给 UI，不允许半量导入。 */
class OverlayBackupException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** 一次完整导出/导入的当前格式快照。 */
data class OverlayBackupSnapshot(
    val widgets: List<OverlayWidget>,
    val ball: BallConfig,
    val macros: List<MacroConfig>,
    val keyBindings: MacroKeyBindings,
    val controlMode: ControlMode,
    val overlayEnabled: Boolean,
)

/**
 * App 内置备份使用的整包格式。
 * 项目未发布：只接受 [SCHEMA_VERSION]，不读取任何旧格式；校验失败必须整体拒绝。
 */
object OverlayBackupCodec {
    const val FORMAT = "voice-control-script-bundle"
    const val SCHEMA_VERSION = 3

    fun encode(
        snapshot: OverlayBackupSnapshot,
        createdAt: Long,
        device: String,
    ): String {
        val payload = payloadOf(snapshot)
        return Json.write(JsonValue.Obj(linkedMapOf(
            "format" to JsonValue.Str(FORMAT),
            "schemaVersion" to JsonValue.Num(SCHEMA_VERSION.toDouble()),
            "createdAt" to JsonValue.Num(createdAt.toDouble()),
            "device" to JsonValue.Str(device),
            "counts" to JsonValue.Obj(linkedMapOf(
                "widgets" to JsonValue.Num(snapshot.widgets.size.toDouble()),
                "macros" to JsonValue.Num(snapshot.macros.size.toDouble()),
            )),
            "checksum" to JsonValue.Str(checksum(snapshot)),
            "payload" to payload,
        )))
    }

    fun decode(text: String): OverlayBackupSnapshot {
        val root = runCatching { Json.parse(text) }
            .getOrElse { throw OverlayBackupException("备份 JSON 无法解析：${it.message}", it) }
            as? JsonValue.Obj ?: throw OverlayBackupException("备份 JSON 不是对象")

        val format = root.string("format")
        if (format != FORMAT) throw OverlayBackupException("备份格式不匹配：$format")
        root.rejectUnknown(
            setOf("format", "schemaVersion", "createdAt", "device", "counts", "checksum", "payload"),
        )
        val version = root.int("schemaVersion")
        if (version != SCHEMA_VERSION) {
            throw OverlayBackupException("备份版本 $version 与当前支持的 $SCHEMA_VERSION 不一致；不兼容旧格式")
        }
        val payload = root["payload"] as? JsonValue.Obj
            ?: throw OverlayBackupException("备份缺少 payload")
        payload.rejectUnknown(
            setOf("widgets", "ball", "macros", "keyBindings", "controlMode", "overlayEnabled"),
        )

        val widgetsRaw = payload.string("widgets")
        val ballRaw = payload.string("ball")
        val macrosRaw = payload.string("macros")
        val keyBindingsRaw = payload.string("keyBindings")
        val modeRaw = payload.string("controlMode")
        val enabled = payload.bool("overlayEnabled")
        val expectedChecksum = root.string("checksum").takeIf { it.isNotBlank() }
            ?: throw OverlayBackupException("备份缺少 checksum")

        val snapshot = OverlayBackupSnapshot(
            widgets = runCatching { OverlayCodec.decodeWidgets(widgetsRaw) }
                .getOrElse { throw OverlayBackupException("按钮数据非法：${it.message}", it) },
            ball = runCatching { OverlayCodec.decodeBall(ballRaw) }
                .getOrElse { throw OverlayBackupException("悬浮球配置非法：${it.message}", it) },
            macros = runCatching { OverlayCodec.decodeMacros(macrosRaw) }
                .getOrElse { throw OverlayBackupException("宏数据非法：${it.message}", it) },
            keyBindings = runCatching { MacroKeyBindings.decode(keyBindingsRaw) }
                .getOrElse { throw OverlayBackupException("按键绑定非法：${it.message}", it) },
            controlMode = runCatching { ControlMode.fromKey(modeRaw) }
                .getOrElse { throw OverlayBackupException("控制模式非法：$modeRaw", it) },
            overlayEnabled = enabled,
        )

        if (checksum(snapshot) != expectedChecksum) {
            throw OverlayBackupException("备份 checksum 不匹配，数据可能被修改或截断")
        }

        val counts = root["counts"] as? JsonValue.Obj ?: throw OverlayBackupException("备份缺少 counts")
        counts.rejectUnknown(setOf("widgets", "macros"))
        if (counts.int("widgets") != snapshot.widgets.size || counts.int("macros") != snapshot.macros.size) {
            throw OverlayBackupException("备份计数与实际内容不一致")
        }

        validate(snapshot)
        return snapshot
    }

    /** 校验串只覆盖当前语义字段；元数据变化不应影响内容一致性判断。 */
    fun checksum(snapshot: OverlayBackupSnapshot): String {
        val raw = listOf(
            FORMAT,
            SCHEMA_VERSION.toString(),
            OverlayCodec.encodeWidgets(snapshot.widgets),
            OverlayCodec.encodeBall(snapshot.ball),
            OverlayCodec.encodeMacros(snapshot.macros),
            snapshot.keyBindings.encode(),
            snapshot.controlMode.name,
            snapshot.overlayEnabled.toString(),
        ).joinToString("\n")
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun payloadOf(snapshot: OverlayBackupSnapshot): JsonValue.Obj = JsonValue.Obj(linkedMapOf(
        "widgets" to JsonValue.Str(OverlayCodec.encodeWidgets(snapshot.widgets)),
        "ball" to JsonValue.Str(OverlayCodec.encodeBall(snapshot.ball)),
        "macros" to JsonValue.Str(OverlayCodec.encodeMacros(snapshot.macros)),
        "keyBindings" to JsonValue.Str(snapshot.keyBindings.encode()),
        "controlMode" to JsonValue.Str(snapshot.controlMode.name),
        "overlayEnabled" to JsonValue.Bool(snapshot.overlayEnabled),
    ))

    private fun validate(snapshot: OverlayBackupSnapshot) {
        val macroIds = mutableSetOf<Long>()
        snapshot.macros.forEach { macro ->
            if (macro.macroId < MacroConfig.MACRO_ID_BASE) {
                throw OverlayBackupException("宏 id 非法：${macro.macroId}")
            }
            if (!macroIds.add(macro.macroId)) {
                throw OverlayBackupException("宏 id 重复：${macro.macroId}")
            }
            if (macro.steps.size > MacroConfig.MAX_STEPS) {
                throw OverlayBackupException("宏 ${macro.macroId} 步数超过上限")
            }
        }
        snapshot.keyBindings.targets.forEach { (trigger, macroId) ->
            if (macroId !in macroIds) {
                throw OverlayBackupException("按键 ${trigger.storageKey} 引用了不存在的宏：$macroId")
            }
        }
        val widgetIds = mutableSetOf<String>()
        snapshot.widgets.forEach { widget ->
            if (widget.kind != WidgetKind.MACRO || widget.macroId !in macroIds) {
                throw OverlayBackupException("按钮 ${widget.id} 引用了不存在的宏")
            }
            if (widget.id != "macro:${widget.macroId}") {
                throw OverlayBackupException("按钮 id 与 macroId 不一致：${widget.id}")
            }
            if (!widgetIds.add(widget.id)) {
                throw OverlayBackupException("按钮 id 重复：${widget.id}")
            }
        }
    }

    private fun JsonValue.Obj.string(key: String): String =
        (this[key] as? JsonValue.Str)?.value ?: throw OverlayBackupException("备份缺少字段 $key")

    private fun JsonValue.Obj.bool(key: String): Boolean =
        (this[key] as? JsonValue.Bool)?.value ?: throw OverlayBackupException("备份字段 $key 不是布尔值")

    private fun JsonValue.Obj.int(key: String): Int {
        val number = (this[key] as? JsonValue.Num)?.value
            ?: throw OverlayBackupException("备份缺少字段 $key")
        if (!number.isFinite() || number != number.toLong().toDouble()) {
            throw OverlayBackupException("备份字段 $key 必须是整数")
        }
        val value = number.toLong()
        if (value !in Int.MIN_VALUE..Int.MAX_VALUE) {
            throw OverlayBackupException("备份字段 $key 超出整数范围")
        }
        return value.toInt()
    }

    private fun JsonValue.Obj.rejectUnknown(allowed: Set<String>) {
        val unknown = fields.keys - allowed
        if (unknown.isNotEmpty()) {
            throw OverlayBackupException("备份包含未知字段：${unknown.sorted().joinToString(",")}")
        }
    }
}
