package com.aixiaohuadb.service

import com.aixiaohuadb.adb.CommandValidator
import com.aixiaohuadb.exec.ExecStep
import com.aixiaohuadb.exec.GesturePoint
import com.aixiaohuadb.exec.GesturePointer
import com.aixiaohuadb.exec.MacroKeyTrigger
import com.aixiaohuadb.exec.clampDelayMs
import com.aixiaohuadb.exec.clampMultiTouchDurationMs
import java.util.Base64

/**
 * 悬浮配置编解码（纯 Kotlin，可单测）。
 * 记录分隔 ';'，字段分隔 '|'，label/steps 分隔 ':'；label 写入前 sanitize。
 * 宏步骤只接受当前格式：t{x},{y},{delay},{key} / s{fx},{fy},{tx},{ty},{dur},{delay},{key} /
 * w{ms},{key} / g{base64url(payload)}。Verify 不持久化。
 * 项目未发布，旧格式、旧 DataStore key、旧固定指令按钮均不兼容。
 */
/** 当前格式解析失败：整包拒绝，不跳过坏记录、不向旧格式降级。 */
class OverlayCodecException(message: String, cause: Throwable? = null) : IllegalArgumentException(message, cause)

object OverlayCodec {
    private const val SEP_ITEM = ";"
    private const val SEP_FIELD = "|"
    private const val SEP_LABEL = ":"
    private const val SEP_STEP = "~"
    private const val POS_SCALE = 10000

    // ---------------- label ----------------

    fun sanitizeLabel(raw: String): String = raw
        .replace(SEP_ITEM, "·")
        .replace(SEP_FIELD, "·")
        .replace(SEP_LABEL, "：")
        .replace(SEP_STEP, "·")
        .replace("\n", " ")
        .trim()
        .ifEmpty { "按钮" }

    // ---------------- widgets ----------------

    fun encodeWidgets(list: List<OverlayWidget>): String = list.joinToString(SEP_ITEM) { w ->
        listOf(
            "M${w.macroId}",
            clampSizeDp(w.sizeDp).toString(),
            clampAlpha(w.alphaPercent).toString(),
            (clampPos(w.fx) * POS_SCALE).toInt().toString(),
            (clampPos(w.fy) * POS_SCALE).toInt().toString(),
            if (w.enabled) "1" else "0",
            if (w.locked) "1" else "0",
        ).joinToString(SEP_FIELD) + SEP_LABEL + sanitizeLabel(w.label)
    }

    fun decodeWidgets(raw: String): List<OverlayWidget> {
        if (raw.isEmpty()) return emptyList()
        val ids = mutableSetOf<String>()
        return raw.split(SEP_ITEM).mapIndexed { index, rec ->
            val idx = rec.indexOf(SEP_LABEL)
            if (idx <= 0) {
                throw OverlayCodecException("第 ${index + 1} 个按钮记录缺少 label 分隔符")
            }
            val head = rec.substring(0, idx).split(SEP_FIELD)
            if (head.size != 7) {
                throw OverlayCodecException("第 ${index + 1} 个按钮记录字段数非法")
            }
            runCatching {
                val kindToken = head[0]
                require(kindToken.startsWith("M")) { "不支持的控件类型" }
                val macroId = kindToken.removePrefix("M").toLong()
                require(macroId >= MacroConfig.MACRO_ID_BASE) { "按钮宏 id 非法" }
                require(head[5] == "0" || head[5] == "1") { "enabled 必须为 0 或 1" }
                require(head[6] == "0" || head[6] == "1") { "locked 必须为 0 或 1" }
                val id = "macro:$macroId"
                require(ids.add(id)) { "按钮 id 重复：$id" }
                OverlayWidget(
                    id = id,
                    kind = WidgetKind.MACRO,
                    macroId = macroId,
                    label = rec.substring(idx + 1).ifEmpty { "按钮" },
                    sizeDp = clampSizeDp(head[1].toInt()),
                    alphaPercent = clampAlpha(head[2].toInt()),
                    fx = clampPos(head[3].toInt() / POS_SCALE.toFloat()),
                    fy = clampPos(head[4].toInt() / POS_SCALE.toFloat()),
                    enabled = head[5] == "1",
                    locked = head[6] == "1",
                )
            }.getOrElse { throw OverlayCodecException("第 ${index + 1} 个按钮记录非法：${rec.take(40)}", it) }
        }
    }

    // ---------------- ball ----------------

    fun encodeBall(c: BallConfig): String = listOf(
        clampSizeDp(c.sizeDp).toString(),
        clampAlpha(c.alphaPercent).toString(),
        (clampPos(c.fx) * POS_SCALE).toInt().toString(),
        (clampPos(c.fy) * POS_SCALE).toInt().toString(),
        if (c.visible) "1" else "0",
        if (c.locked) "1" else "0",
    ).joinToString(SEP_FIELD)

    fun decodeBall(raw: String): BallConfig {
        val head = raw.split(SEP_FIELD)
        if (head.size != 6) throw OverlayCodecException("悬浮球配置字段数非法")
        return runCatching {
            require(head[4] == "0" || head[4] == "1") { "visible 必须为 0 或 1" }
            require(head[5] == "0" || head[5] == "1") { "locked 必须为 0 或 1" }
            BallConfig(
                sizeDp = clampSizeDp(head[0].toInt()),
                alphaPercent = clampAlpha(head[1].toInt()),
                fx = clampPos(head[2].toInt() / POS_SCALE.toFloat()),
                fy = clampPos(head[3].toInt() / POS_SCALE.toFloat()),
                visible = head[4] == "1",
                locked = head[5] == "1",
            )
        }.getOrElse { throw OverlayCodecException("悬浮球配置非法：$raw", it) }
    }

    // ---------------- macros ----------------

    fun encodeMacros(list: List<MacroConfig>): String = list.joinToString(SEP_ITEM) { m ->
        val steps = m.steps.joinToString(SEP_STEP) { s ->
            when (s) {
                is ExecStep.Tap -> "t${s.x},${s.y},${clampDelay(s.delayAfterMs)},${s.keyTrigger.storageKey}"
                is ExecStep.Swipe -> "s${s.fromX},${s.fromY},${s.toX},${s.toY}," +
                    "${clampDuration(s.durationMs)},${clampDelay(s.delayAfterMs)},${s.keyTrigger.storageKey}"
                is ExecStep.MultiGesture -> "g${encodeMultiGesture(s)}"
                is ExecStep.Wait -> "w${clampDelay(s.ms)},${s.keyTrigger.storageKey}"
                is ExecStep.Verify -> ""
            }
        }.trim(SEP_STEP.single())
        "${m.macroId}$SEP_FIELD${sanitizeLabel(m.name)}$SEP_LABEL$steps"
    }

    fun decodeMacros(raw: String): List<MacroConfig> {
        if (raw.isEmpty()) return emptyList()
        val ids = mutableSetOf<Long>()
        return raw.split(SEP_ITEM).mapIndexed { index, rec ->
            val idx = rec.indexOf(SEP_LABEL)
            if (idx <= 0) {
                throw OverlayCodecException("第 ${index + 1} 个宏记录缺少 steps 分隔符")
            }
            val head = rec.substring(0, idx).split(SEP_FIELD)
            if (head.size != 2) {
                throw OverlayCodecException("第 ${index + 1} 个宏记录字段数非法")
            }
            runCatching {
                val macroId = head[0].toLong()
                require(macroId >= MacroConfig.MACRO_ID_BASE) { "宏 id 非法" }
                require(ids.add(macroId)) { "宏 id 重复：$macroId" }
                MacroConfig(
                    macroId = macroId,
                    name = head[1].ifEmpty { "宏" },
                    steps = parseSteps(rec.substring(idx + 1)),
                )
            }.getOrElse { throw OverlayCodecException("第 ${index + 1} 个宏记录非法：${rec.take(40)}", it) }
        }
    }

    private fun clampDelay(v: Long): Long = v.clampDelayMs()
    private fun clampDuration(v: Int): Int = CommandValidator.clampSwipeDurationMs(v)

    private fun b64Encode(raw: String): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(raw.toByteArray(Charsets.UTF_8))

    private fun b64Decode(raw: String): String =
        String(Base64.getUrlDecoder().decode(raw), Charsets.UTF_8)

    private fun encodeMultiGesture(step: ExecStep.MultiGesture): String {
        val duration = step.durationMs.clampMultiTouchDurationMs()
        val pointerPart = step.pointers.joinToString(";") { pointer ->
            pointer.points.joinToString("#") { point ->
                val t = point.timeMs.coerceIn(0L, duration.toLong())
                "${point.x},${point.y},$t"
            }
        }
        val header = listOf(
            duration.toString(),
            clampDelay(step.delayAfterMs).toString(),
            step.rotation.toString(),
            step.panelMaxX.coerceAtLeast(0).toString(),
            step.panelMaxY.coerceAtLeast(0).toString(),
            b64Encode(step.devicePath),
            step.keyTrigger.storageKey,
        ).joinToString(",")
        return b64Encode("$header|$pointerPart")
    }

    private fun decodeMultiGesture(payload: String): ExecStep.MultiGesture = runCatching {
        val decoded = b64Decode(payload)
        val parts = decoded.split('|', limit = 2)
        val header = parts.first().split(',')
        require(header.size == 7) { "bad header" }
        val duration = header[0].toInt().clampMultiTouchDurationMs()
        val delay = header[1].toLong().let(::clampDelay)
        val rotation = header[2].toInt()
        val maxX = header[3].toInt().coerceAtLeast(0)
        val maxY = header[4].toInt().coerceAtLeast(0)
        val devicePath = b64Decode(header[5])
        val keyTrigger = MacroKeyTrigger.fromStorage(header[6])
        val pointers = parts.getOrNull(1).orEmpty()
            .split(';')
            .mapNotNull { pointerToken ->
                val points = pointerToken.split('#').mapNotNull { pointToken ->
                    val values = pointToken.split(',')
                    if (values.size != 3) return@mapNotNull null
                    GesturePoint(
                        x = values[0].toInt().coerceIn(0, CommandValidator.BASE_WIDTH),
                        y = values[1].toInt().coerceIn(0, CommandValidator.BASE_HEIGHT),
                        timeMs = values[2].toLong().coerceIn(0L, duration.toLong()),
                    )
                }
                if (points.isEmpty()) null else GesturePointer(points)
            }
        require(pointers.size in 2..CommandValidator.MAX_POINTERS) { "bad pointer count" }
        ExecStep.MultiGesture(
            pointers = pointers,
            durationMs = duration,
            delayAfterMs = delay,
            devicePath = devicePath,
            panelMaxX = maxX,
            panelMaxY = maxY,
            rotation = rotation,
            keyTrigger = keyTrigger,
        )
    }.getOrElse { throw OverlayCodecException("多指步骤非法", it) }

    private fun parseSteps(segment: String): List<ExecStep> {
        if (segment.isEmpty()) return emptyList()
        return segment.split(SEP_STEP).map(::parseStep)
    }

    private fun parseStep(token: String): ExecStep = runCatching {
        when {
            token.startsWith("g") -> decodeMultiGesture(token.substring(1))
            token.startsWith("w") -> {
                val p = token.substring(1).split(",")
                require(p.size == 2) { "bad wait" }
                ExecStep.Wait(
                    p[0].toLong().let(::clampDelay),
                    MacroKeyTrigger.fromStorage(p[1]),
                )
            }
            token.startsWith("t") -> {
                val p = token.substring(1).split(",")
                require(p.size == 4) { "bad tap" }
                ExecStep.Tap(
                    x = p[0].toInt().coerceIn(0, CommandValidator.BASE_WIDTH),
                    y = p[1].toInt().coerceIn(0, CommandValidator.BASE_HEIGHT),
                    delayAfterMs = p[2].toLong().let(::clampDelay),
                    keyTrigger = MacroKeyTrigger.fromStorage(p[3]),
                )
            }
            token.startsWith("s") -> {
                val p = token.substring(1).split(",")
                require(p.size == 7) { "bad swipe" }
                ExecStep.Swipe(
                    fromX = p[0].toInt().coerceIn(0, CommandValidator.BASE_WIDTH),
                    fromY = p[1].toInt().coerceIn(0, CommandValidator.BASE_HEIGHT),
                    toX = p[2].toInt().coerceIn(0, CommandValidator.BASE_WIDTH),
                    toY = p[3].toInt().coerceIn(0, CommandValidator.BASE_HEIGHT),
                    durationMs = p[4].toInt().let(::clampDuration),
                    delayAfterMs = p[5].toLong().let(::clampDelay),
                    keyTrigger = MacroKeyTrigger.fromStorage(p[6]),
                )
            }
            else -> throw IllegalArgumentException("unknown step token")
        }
    }.getOrElse { throw OverlayCodecException("步骤 token 非法：$token", it) }
}
