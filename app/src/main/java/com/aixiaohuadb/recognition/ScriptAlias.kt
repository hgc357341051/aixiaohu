package com.aixiaohuadb.recognition

/**
 * 红脚本（导入的宏脚本）语音别名。
 *
 * 别名是「脚本名称 → 语音指令词」的确认结果。只有 READY 状态的别名会进入
 * Grammar 与意图匹配；被停用脚本、冲突脚本、取消的别名不会预加载。
 */
enum class AliasOrigin {
    /** 由脚本名称自动派生，用户直接确认未编辑。 */
    GENERATED,
    /** 用户手写或编辑过的指令词。 */
    USER,
}

enum class AliasState {
    QUEUED,
    NORMALIZING,
    VALIDATING,
    READY,
    SKIPPED_DISABLED,
    SKIPPED_CONFLICT,
    SKIPPED_INVALID,
    FAILED,
    CANCELLED,
}

data class ScriptAlias(
    val macroId: Long,
    /** 红脚本来源名称（文件名或文档名），仅用于展示，不参与匹配。 */
    val sourceName: String,
    /** 归一化后的语音指令词。 */
    val phrase: String,
    val origin: AliasOrigin,
    val state: AliasState,
    /** SKIPPED / FAILED 的可读原因。 */
    val reason: String = "",
    /** READY 后占用的可绑定槽位（0..13）；非 READY 为 -1。 */
    val slot: Int = -1,
) {
    val isReady: Boolean get() = state == AliasState.READY && slot >= 0
}

/**
 * 纯 Kotlin 编解码，便于单测。记录间用 US（\u001F）分隔，字段间用 RS（\u001E）分隔，
 * 并对文本字段中的控制字符做清洗，避免注入分隔导致「串记录」。
 */
object ScriptAliasCodec {
    private const val FS = '\u001E'
    private const val RS = '\u001F'

    fun sanitize(raw: String): String = raw
        .replace(FS, ' ')
        .replace(RS, ' ')
        .replace('\n', ' ')
        .replace('\r', ' ')
        .replace('\t', ' ')
        .trim()

    fun encode(list: List<ScriptAlias>): String = list.joinToString(RS.toString()) { a ->
        listOf(
            a.macroId.toString(),
            sanitize(a.sourceName),
            sanitize(a.phrase),
            a.origin.name,
            a.state.name,
            sanitize(a.reason),
            a.slot.toString(),
        ).joinToString(FS.toString())
    }

    fun decode(raw: String): List<ScriptAlias> = raw
        .split(RS)
        .filter { it.isNotBlank() }
        .mapNotNull { rec ->
            val p = rec.split(FS)
            if (p.size != 7) return@mapNotNull null
            runCatching {
                ScriptAlias(
                    macroId = p[0].toLong(),
                    sourceName = p[1],
                    phrase = p[2],
                    origin = AliasOrigin.valueOf(p[3]),
                    state = AliasState.valueOf(p[4]),
                    reason = p[5],
                    slot = p[6].toInt(),
                ).takeIf { it.macroId > 0L }
            }.getOrNull()
        }
}
