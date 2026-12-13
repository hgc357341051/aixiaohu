package com.aixiaohuadb.overlay

import com.aixiaohuadb.domain.macro.Json
import com.aixiaohuadb.domain.macro.JsonValue

/**
 * PinStore 编解码（纯 Kotlin，可单测）。
 * 不依赖 Android org.json：JVM 单测里后者是 stub。
 */
object OverlayPinCodec {
    fun encodePins(list: List<OverlayPin>): String = Json.write(
        JsonValue.Arr(
            list.map { p ->
                JsonValue.Obj(
                    linkedMapOf(
                        "id" to JsonValue.Str(p.id),
                        "t" to JsonValue.Str(p.target.name),
                        "tid" to JsonValue.Num(p.targetId.toDouble()),
                        "pl" to JsonValue.Str(p.placement.name),
                        "v" to JsonValue.Bool(p.visible),
                        "fx" to JsonValue.Num(p.fx.toDouble()),
                        "fy" to JsonValue.Num(p.fy.toDouble()),
                        "sz" to JsonValue.Num(p.sizeDp.toDouble()),
                        "c" to JsonValue.Num(p.colorIdx.toDouble()),
                        "lb" to JsonValue.Str(p.label),
                        "o" to JsonValue.Num(p.order.toDouble()),
                    ),
                )
            },
        ),
    )

    fun decodePins(raw: String): List<OverlayPin> {
        if (raw.isBlank()) return emptyList()
        val arr = Json.parse(raw) as? JsonValue.Arr ?: error("pins 不是数组")
        return arr.items.mapIndexedNotNull { index, item ->
            val o = item as? JsonValue.Obj ?: return@mapIndexedNotNull null
            val target = runCatching { PinTarget.valueOf(o.str("t")) }.getOrNull()
                ?: return@mapIndexedNotNull null
            val placement = runCatching { PinPlacement.valueOf(o.strOr("pl", "Rail")) }
                .getOrDefault(PinPlacement.Rail)
            val tid = o.long("tid")
            if (tid < 0) return@mapIndexedNotNull null
            OverlayPin(
                id = OverlayPin.idFor(target, tid),
                target = target,
                targetId = tid,
                placement = placement,
                visible = o.boolOr("v", true),
                fx = o.floatOr("fx", 0.9f).coerceIn(0f, 1f),
                fy = o.floatOr("fy", 0.4f).coerceIn(0f, 1f),
                sizeDp = o.intOr("sz", OverlayPin.DEFAULT_SIZE_DP)
                    .coerceIn(OverlayPin.MIN_SIZE_DP, OverlayPin.MAX_SIZE_DP),
                colorIdx = o.intOr("c", 0).coerceIn(0, OverlayPin.COLOR_COUNT - 1),
                label = o.strOr("lb", ""),
                order = o.intOr("o", index),
            )
        }.distinctBy { it.id }
    }

    fun encodeCombos(list: List<MacroCombo>): String = Json.write(
        JsonValue.Arr(
            list.map { c ->
                JsonValue.Obj(
                    linkedMapOf(
                        "id" to JsonValue.Num(c.id.toDouble()),
                        "n" to JsonValue.Str(c.name),
                        "items" to JsonValue.Arr(
                            c.items.map { item ->
                                JsonValue.Obj(
                                    linkedMapOf(
                                        "m" to JsonValue.Num(item.macroId.toDouble()),
                                        "g" to JsonValue.Num(item.gapMs.toDouble()),
                                    ),
                                )
                            },
                        ),
                    ),
                )
            },
        ),
    )

    fun decodeCombos(raw: String): List<MacroCombo> {
        if (raw.isBlank()) return emptyList()
        val arr = Json.parse(raw) as? JsonValue.Arr ?: error("combos 不是数组")
        return arr.items.mapNotNull { item ->
            val o = item as? JsonValue.Obj ?: return@mapNotNull null
            val itemsArr = o["items"] as? JsonValue.Arr ?: JsonValue.Arr(emptyList())
            val items = itemsArr.items.mapNotNull { rawItem ->
                val it = rawItem as? JsonValue.Obj ?: return@mapNotNull null
                val macroId = it.longOr("m", -1L)
                if (macroId < 0) return@mapNotNull null
                ComboItem(
                    macroId = macroId,
                    gapMs = it.longOr("g", 300L).coerceIn(0L, MacroCombo.MAX_GAP_MS),
                )
            }
            val id = o.longOr("id", -1L)
            if (id < 0) return@mapNotNull null
            MacroCombo(id, o.strOr("n", "组合"), items)
        }
    }

    fun encodePrefs(p: OverlayPrefs): String = Json.write(
        JsonValue.Obj(
            linkedMapOf(
                "master" to JsonValue.Bool(p.masterEnabled),
                "orb" to JsonValue.Bool(p.orbVisible),
                "rec" to JsonValue.Bool(p.recordChipVisible),
                "voice" to JsonValue.Bool(p.voiceChipVisible),
                "ofx" to JsonValue.Num(p.orbFx.toDouble()),
                "ofy" to JsonValue.Num(p.orbFy.toDouble()),
                "mig" to JsonValue.Bool(p.migratedLegacy),
            ),
        ),
    )

    fun decodePrefs(raw: String): OverlayPrefs {
        if (raw.isBlank()) return OverlayPrefs()
        val o = Json.parse(raw) as? JsonValue.Obj ?: error("prefs 不是对象")
        return OverlayPrefs(
            masterEnabled = o.boolOr("master", true),
            orbVisible = o.boolOr("orb", true),
            recordChipVisible = o.boolOr("rec", true),
            voiceChipVisible = o.boolOr("voice", true),
            orbFx = o.floatOr("ofx", 0.96f).coerceIn(0f, 1f),
            orbFy = o.floatOr("ofy", 0.55f).coerceIn(0f, 1f),
            migratedLegacy = o.boolOr("mig", false),
        )
    }

    private fun JsonValue.Obj.str(key: String): String =
        (this[key] as? JsonValue.Str)?.value ?: error("缺少字符串字段 $key")

    private fun JsonValue.Obj.strOr(key: String, default: String): String =
        (this[key] as? JsonValue.Str)?.value ?: default

    private fun JsonValue.Obj.boolOr(key: String, default: Boolean): Boolean =
        (this[key] as? JsonValue.Bool)?.value ?: default

    private fun JsonValue.Obj.long(key: String): Long {
        val n = (this[key] as? JsonValue.Num)?.value ?: error("缺少数字字段 $key")
        return n.toLong()
    }

    private fun JsonValue.Obj.longOr(key: String, default: Long): Long =
        (this[key] as? JsonValue.Num)?.value?.toLong() ?: default

    private fun JsonValue.Obj.intOr(key: String, default: Int): Int =
        (this[key] as? JsonValue.Num)?.value?.toInt() ?: default

    private fun JsonValue.Obj.floatOr(key: String, default: Float): Float =
        (this[key] as? JsonValue.Num)?.value?.toFloat() ?: default
}
