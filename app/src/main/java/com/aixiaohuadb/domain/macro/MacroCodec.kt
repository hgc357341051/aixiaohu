package com.aixiaohuadb.domain.macro

/** 编解码失败：调用方必须显式处理，不允许静默丢弃用户宏。 */
class MacroCodecException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * 宏文档 JSON 编解码。
 *
 * 约定：
 * - 只接受 schemaVersion 完全等于 [MacroDocument.VERSION] 的文档；项目未发布，不做旧版本兼容。
 * - 解码失败抛 [MacroCodecException]，绝不返回空文档或猜默认值。
 * - 字段名短，便于单文件存储与人工排查。
 */
object MacroCodec {

    fun encode(doc: MacroDocument): String = Json.write(JsonValue.Obj(linkedMapOf(
        "schemaVersion" to JsonValue.Num(doc.schemaVersion.toDouble()),
        "id" to JsonValue.Str(doc.id),
        "name" to JsonValue.Str(doc.name),
        "createdAt" to JsonValue.Num(doc.createdAt.toDouble()),
        "updatedAt" to JsonValue.Num(doc.updatedAt.toDouble()),
        "enabled" to JsonValue.Bool(doc.enabled),
        "screen" to JsonValue.Obj(linkedMapOf(
            "w" to JsonValue.Num(doc.screen.width.toDouble()),
            "h" to JsonValue.Num(doc.screen.height.toDouble()),
            "r" to JsonValue.Num(doc.screen.rotation.toDouble()),
        )),
        "steps" to JsonValue.Arr(doc.steps.map { encodeStep(it) }),
    )))

    fun decode(text: String): MacroDocument {
        val root = parseObject(text, "宏")
        root.rejectUnknown(
            setOf("schemaVersion", "id", "name", "createdAt", "updatedAt", "enabled", "screen", "steps"),
        )
        val version = root.requiredInt("schemaVersion")
        if (version != MacroDocument.VERSION) {
            throw MacroCodecException(
                "宏版本 $version 与当前支持的 ${MacroDocument.VERSION} 不一致；本项目不做旧版本兼容",
            )
        }

        val id = root.requiredString("id").takeIf { it.isNotBlank() }
            ?: throw MacroCodecException("宏缺少 id")
        val name = root.requiredString("name").takeIf { it.isNotBlank() }
            ?: throw MacroCodecException("宏缺少 name")
        val screenObj = root["screen"] as? JsonValue.Obj ?: throw MacroCodecException("宏缺少 screen")
        screenObj.rejectUnknown(setOf("w", "h", "r"))
        val screen = ScreenSpec(
            width = screenObj.requiredInt("w"),
            height = screenObj.requiredInt("h"),
            rotation = screenObj.requiredInt("r"),
        )
        if (screen.width <= 0 || screen.height <= 0) {
            throw MacroCodecException("宏的屏幕尺寸无效")
        }

        val stepArray = root["steps"] as? JsonValue.Arr ?: throw MacroCodecException("宏缺少 steps")
        val steps = ArrayList<MacroStep>(stepArray.size)
        for (index in 0 until stepArray.size) {
            val item = stepArray[index] as? JsonValue.Obj
                ?: throw MacroCodecException("第 ${index + 1} 步不是对象")
            steps += decodeStep(item, index)
        }

        return MacroDocument(
            schemaVersion = version,
            id = id,
            name = name,
            createdAt = root.requiredLong("createdAt"),
            updatedAt = root.requiredLong("updatedAt"),
            enabled = root.requiredBool("enabled"),
            screen = screen,
            steps = steps,
        )
    }

    fun encodeMany(docs: List<MacroDocument>): String = Json.write(
        JsonValue.Arr(docs.map { Json.parse(encode(it)) }),
    )

    fun decodeMany(text: String): List<MacroDocument> {
        val array = Json.parse(text) as? JsonValue.Arr
            ?: throw MacroCodecException("宏列表不是数组")
        val result = ArrayList<MacroDocument>(array.size)
        for (index in 0 until array.size) {
            val item = array[index] as? JsonValue.Obj
                ?: throw MacroCodecException("第 ${index + 1} 个宏不是对象")
            result += decode(Json.write(item))
        }
        return result
    }

    private fun encodeStep(step: MacroStep): JsonValue = when (step) {
        is MacroStep.Tap -> JsonValue.Obj(linkedMapOf(
            "t" to JsonValue.Str(TYPE_TAP),
            "id" to JsonValue.Str(step.id),
            "delay" to JsonValue.Num(step.delayBeforeMs.toDouble()),
            "x" to JsonValue.Num(step.x.toDouble()),
            "y" to JsonValue.Num(step.y.toDouble()),
            "dur" to JsonValue.Num(step.durationMs.toDouble()),
        ))

        is MacroStep.Swipe -> JsonValue.Obj(linkedMapOf(
            "t" to JsonValue.Str(TYPE_SWIPE),
            "id" to JsonValue.Str(step.id),
            "delay" to JsonValue.Num(step.delayBeforeMs.toDouble()),
            "pts" to JsonValue.Arr(step.points.map {
                JsonValue.Arr(listOf(JsonValue.Num(it.x.toDouble()), JsonValue.Num(it.y.toDouble())))
            }),
            "dur" to JsonValue.Num(step.durationMs.toDouble()),
        ))

        is MacroStep.LongPress -> JsonValue.Obj(linkedMapOf(
            "t" to JsonValue.Str(TYPE_LONG_PRESS),
            "id" to JsonValue.Str(step.id),
            "delay" to JsonValue.Num(step.delayBeforeMs.toDouble()),
            "x" to JsonValue.Num(step.x.toDouble()),
            "y" to JsonValue.Num(step.y.toDouble()),
            "dur" to JsonValue.Num(step.durationMs.toDouble()),
        ))

        is MacroStep.Wait -> JsonValue.Obj(linkedMapOf(
            "t" to JsonValue.Str(TYPE_WAIT),
            "id" to JsonValue.Str(step.id),
            "delay" to JsonValue.Num(step.delayBeforeMs.toDouble()),
            "ms" to JsonValue.Num(step.waitMs.toDouble()),
        ))
    }

    private fun decodeStep(json: JsonValue.Obj, index: Int): MacroStep {
        val label = "第 ${index + 1} 步"
        val type = json.requiredString("t")
        val allowedFields = when (type) {
            TYPE_TAP, TYPE_LONG_PRESS -> setOf("t", "id", "delay", "x", "y", "dur")
            TYPE_WAIT -> setOf("t", "id", "delay", "ms")
            TYPE_SWIPE -> setOf("t", "id", "delay", "pts", "dur")
            else -> throw MacroCodecException("$label 类型未知：$type")
        }
        json.rejectUnknown(allowedFields)
        val id = json.requiredString("id").takeIf { it.isNotBlank() }
            ?: throw MacroCodecException("$label 缺少 id")
        val delay = json.requiredLong("delay").coerceIn(0L, 60_000L)
        fun unit(key: String): Float = json.requiredDouble(key)
            .toFloat().coerceIn(0f, 1f)

        fun duration(): Int = json.requiredInt("dur")
            .coerceIn(MacroStep.MIN_DURATION_MS, MacroStep.MAX_DURATION_MS)

        return when (type) {
            TYPE_TAP -> MacroStep.Tap(
                id = id,
                delayBeforeMs = delay,
                x = unit("x"),
                y = unit("y"),
                durationMs = duration(),
            )

            TYPE_LONG_PRESS -> MacroStep.LongPress(
                id = id,
                delayBeforeMs = delay,
                x = unit("x"),
                y = unit("y"),
                durationMs = duration(),
            )

            TYPE_WAIT -> MacroStep.Wait(
                id = id,
                delayBeforeMs = delay,
                waitMs = json.requiredLong("ms").coerceIn(0L, 60_000L),
            )

            TYPE_SWIPE -> {
                val pointsJson = json["pts"] as? JsonValue.Arr
                    ?: throw MacroCodecException("$label 缺少轨迹点")
                if (pointsJson.size < 2) {
                    throw MacroCodecException("$label 轨迹点少于 2 个")
                }
                val points = ArrayList<NormPoint>(pointsJson.size)
                for (i in 0 until pointsJson.size) {
                    val pair = pointsJson[i] as? JsonValue.Arr
                    if (pair == null || pair.size != 2 ||
                        pair[0] !is JsonValue.Num || pair[1] !is JsonValue.Num
                    ) {
                        throw MacroCodecException("$label 第 ${i + 1} 个轨迹点无效")
                    }
                    points += NormPoint.of(
                        (pair[0] as JsonValue.Num).value.toFloat(),
                        (pair[1] as JsonValue.Num).value.toFloat(),
                    )
                }
                MacroStep.Swipe(
                    id = id,
                    delayBeforeMs = delay,
                    points = points,
                    durationMs = json.requiredInt("dur")
                        .coerceIn(MacroStep.MIN_DURATION_MS, MacroStep.MAX_DURATION_MS),
                )
            }

            else -> throw MacroCodecException("$label 类型未知：$type")
        }
    }

    private fun parseObject(text: String, what: String): JsonValue.Obj {
        val value = runCatching { Json.parse(text) }
            .getOrElse { throw MacroCodecException("$what JSON 无法解析：${it.message}", it) }
        return value as? JsonValue.Obj ?: throw MacroCodecException("$what JSON 不是对象")
    }

    private fun JsonValue.Obj.requiredString(key: String): String =
        (this[key] as? JsonValue.Str)?.value ?: throw MacroCodecException("缺少字段 $key")

    private fun JsonValue.Obj.requiredBool(key: String): Boolean =
        (this[key] as? JsonValue.Bool)?.value ?: throw MacroCodecException("缺少字段 $key")

    private fun JsonValue.Obj.requiredInt(key: String): Int {
        val number = (this[key] as? JsonValue.Num)?.value
            ?: throw MacroCodecException("缺少字段 $key")
        if (!number.isFinite()) throw MacroCodecException("字段 $key 不是有限数字")
        return number.toInt()
    }

    private fun JsonValue.Obj.requiredLong(key: String): Long {
        val number = (this[key] as? JsonValue.Num)?.value
            ?: throw MacroCodecException("缺少字段 $key")
        if (!number.isFinite()) throw MacroCodecException("字段 $key 不是有限数字")
        return number.toLong()
    }

    private fun JsonValue.Obj.requiredDouble(key: String): Double {
        val number = (this[key] as? JsonValue.Num)?.value
            ?: throw MacroCodecException("缺少字段 $key")
        if (!number.isFinite()) throw MacroCodecException("字段 $key 不是有限数字")
        return number
    }

    private fun JsonValue.Obj.rejectUnknown(allowed: Set<String>) {
        val unknown = fields.keys - allowed
        if (unknown.isNotEmpty()) {
            throw MacroCodecException("包含未知字段：${unknown.sorted().joinToString(",")}")
        }
    }

    private const val TYPE_TAP = "tap"
    private const val TYPE_SWIPE = "swipe"
    private const val TYPE_LONG_PRESS = "long"
    private const val TYPE_WAIT = "wait"
}
