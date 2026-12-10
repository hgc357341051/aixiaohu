package com.aixiaohuadb.overlay

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * 悬浮窗唯一真源：按钮(pin) + 组合(combo) + 内置窗口开关。
 * 内存 StateFlow 即时生效，SharedPreferences 异步落盘（apply）。
 */
object OverlayPinStore {
    private const val PREFS = "overlay_pins_v1"
    private const val KEY_PINS = "pins"
    private const val KEY_COMBOS = "combos"
    private const val KEY_PREFS = "prefs"

    private val _pins = MutableStateFlow<List<OverlayPin>>(emptyList())
    val pins: StateFlow<List<OverlayPin>> = _pins.asStateFlow()

    private val _combos = MutableStateFlow<List<MacroCombo>>(emptyList())
    val combos: StateFlow<List<MacroCombo>> = _combos.asStateFlow()

    private val _prefs = MutableStateFlow(OverlayPrefs())
    val prefs: StateFlow<OverlayPrefs> = _prefs.asStateFlow()

    @Volatile
    private var store: SharedPreferences? = null

    @Synchronized
    fun init(context: Context) {
        if (store != null) return
        val sp = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        store = sp
        runCatching { sp.getString(KEY_PINS, null)?.let(::decodePins)?.let { _pins.value = it } }
        runCatching { sp.getString(KEY_COMBOS, null)?.let(::decodeCombos)?.let { _combos.value = it } }
        runCatching { sp.getString(KEY_PREFS, null)?.let(::decodePrefs)?.let { _prefs.value = it } }
    }

    // ---------------- 查询 ----------------

    fun modeOf(target: PinTarget, targetId: Long): PinMode {
        val pin = _pins.value.firstOrNull { it.id == OverlayPin.idFor(target, targetId) } ?: return PinMode.None
        return when {
            !pin.visible -> PinMode.None
            pin.placement == PinPlacement.Standalone -> PinMode.Standalone
            else -> PinMode.Rail
        }
    }

    fun comboById(id: Long): MacroCombo? = _combos.value.firstOrNull { it.id == id }

    // ---------------- pin ----------------

    /** 脚本卡片上的三态开关：None 不删除配置，只隐藏；再次打开恢复原位置。 */
    @Synchronized
    fun setMode(target: PinTarget, targetId: Long, mode: PinMode) {
        val id = OverlayPin.idFor(target, targetId)
        val current = _pins.value
        val existing = current.firstOrNull { it.id == id }
        val next = when {
            existing == null && mode == PinMode.None -> current
            existing == null -> current + newPin(target, targetId, mode, current)
            else -> current.map {
                if (it.id != id) it else when (mode) {
                    PinMode.None -> it.copy(visible = false)
                    PinMode.Rail -> it.copy(visible = true, placement = PinPlacement.Rail)
                    PinMode.Standalone -> it.copy(visible = true, placement = PinPlacement.Standalone)
                }
            }
        }
        commitPins(next)
    }

    @Synchronized
    fun setVisible(pinId: String, visible: Boolean) {
        commitPins(_pins.value.map { if (it.id == pinId) it.copy(visible = visible) else it })
    }

    @Synchronized
    fun updatePosition(pinId: String, fx: Float, fy: Float) {
        commitPins(
            _pins.value.map {
                if (it.id == pinId) it.copy(fx = fx.coerceIn(0f, 1f), fy = fy.coerceIn(0f, 1f)) else it
            },
        )
    }

    @Synchronized
    fun setSize(pinId: String, sizeDp: Int) {
        commitPins(
            _pins.value.map {
                if (it.id == pinId) {
                    it.copy(sizeDp = sizeDp.coerceIn(OverlayPin.MIN_SIZE_DP, OverlayPin.MAX_SIZE_DP))
                } else it
            },
        )
    }

    @Synchronized
    fun cycleSize(pinId: String) {
        val pin = _pins.value.firstOrNull { it.id == pinId } ?: return
        val next = when {
            pin.sizeDp < 48 -> 52
            pin.sizeDp < 60 -> 68
            else -> 40
        }
        setSize(pinId, next)
    }

    @Synchronized
    fun setLabel(pinId: String, label: String) {
        commitPins(_pins.value.map { if (it.id == pinId) it.copy(label = label.trim().take(8)) else it })
    }

    @Synchronized
    fun cycleColor(pinId: String) {
        commitPins(
            _pins.value.map {
                if (it.id == pinId) it.copy(colorIdx = (it.colorIdx + 1) % OverlayPin.COLOR_COUNT) else it
            },
        )
    }

    /** 在同一类(Rail/Standalone)里上移或下移一位。 */
    @Synchronized
    fun move(pinId: String, delta: Int) {
        val pin = _pins.value.firstOrNull { it.id == pinId } ?: return
        val group = _pins.value.filter { it.placement == pin.placement }.sortedBy { it.order }
        val index = group.indexOfFirst { it.id == pinId }
        val target = (index + delta).coerceIn(0, group.lastIndex)
        if (index < 0 || target == index) return
        val reordered = group.toMutableList().also {
            val item = it.removeAt(index)
            it.add(target, item)
        }
        val orderById = reordered.mapIndexed { i, p -> p.id to i }.toMap()
        commitPins(_pins.value.map { p -> orderById[p.id]?.let { p.copy(order = it) } ?: p })
    }

    @Synchronized
    fun remove(pinId: String) {
        commitPins(_pins.value.filterNot { it.id == pinId })
    }

    @Synchronized
    fun removeByTarget(target: PinTarget, targetId: Long) {
        remove(OverlayPin.idFor(target, targetId))
    }

    /** 全部独立窗口回到默认位置，解决拖到屏幕外或被遮挡。 */
    @Synchronized
    fun resetPositions() {
        var k = 0
        commitPins(
            _pins.value.map {
                if (it.placement == PinPlacement.Standalone) {
                    val slot = k++
                    it.copy(fx = 0.90f, fy = (0.22f + 0.11f * (slot % 6)).coerceAtMost(0.88f))
                } else it
            },
        )
        updatePrefs { it.copy(orbFx = 0.96f, orbFy = 0.55f) }
    }

    /** 删掉指向已不存在脚本/组合的按钮；返回清理数量。 */
    @Synchronized
    fun prune(existingMacroIds: Set<Long>): Int {
        val comboIds = _combos.value.map { it.id }.toSet()
        val keep = _pins.value.filter {
            when (it.target) {
                PinTarget.Macro -> it.targetId in existingMacroIds
                PinTarget.Combo -> it.targetId in comboIds
            }
        }
        val removed = _pins.value.size - keep.size
        if (removed > 0) commitPins(keep)
        // 组合里已删脚本的项一并清理
        val fixedCombos = _combos.value.map { c ->
            c.copy(items = c.items.filter { it.macroId in existingMacroIds })
        }
        if (fixedCombos != _combos.value) commitCombos(fixedCombos)
        return removed
    }

    // ---------------- combo ----------------

    @Synchronized
    fun saveCombo(id: Long?, name: String, items: List<ComboItem>): Long {
        val safeName = name.trim().ifBlank { "组合" }.take(12)
        val safeItems = items.take(MacroCombo.MAX_ITEMS).map {
            it.copy(gapMs = it.gapMs.coerceIn(0L, MacroCombo.MAX_GAP_MS))
        }
        val current = _combos.value
        return if (id != null && current.any { it.id == id }) {
            commitCombos(current.map { if (it.id == id) it.copy(name = safeName, items = safeItems) else it })
            id
        } else {
            val newId = (current.maxOfOrNull { it.id } ?: 0L) + 1L
            commitCombos(current + MacroCombo(newId, safeName, safeItems))
            newId
        }
    }

    @Synchronized
    fun deleteCombo(id: Long) {
        commitCombos(_combos.value.filterNot { it.id == id })
        removeByTarget(PinTarget.Combo, id)
    }

    // ---------------- 开关 ----------------

    @Synchronized
    fun updatePrefs(transform: (OverlayPrefs) -> OverlayPrefs) {
        _prefs.value = transform(_prefs.value)
        store?.edit()?.putString(KEY_PREFS, encodePrefs(_prefs.value))?.apply()
    }

    // ---------------- 内部 ----------------

    private fun newPin(
        target: PinTarget,
        targetId: Long,
        mode: PinMode,
        existing: List<OverlayPin>,
    ): OverlayPin {
        val placement = if (mode == PinMode.Standalone) PinPlacement.Standalone else PinPlacement.Rail
        val standaloneCount = existing.count { it.placement == PinPlacement.Standalone }
        return OverlayPin(
            id = OverlayPin.idFor(target, targetId),
            target = target,
            targetId = targetId,
            placement = placement,
            fx = 0.90f,
            fy = (0.22f + 0.11f * (standaloneCount % 6)).coerceAtMost(0.88f),
            colorIdx = existing.size % OverlayPin.COLOR_COUNT,
            order = (existing.maxOfOrNull { it.order } ?: -1) + 1,
        )
    }

    private fun commitPins(next: List<OverlayPin>) {
        _pins.value = next
        store?.edit()?.putString(KEY_PINS, encodePins(next))?.apply()
    }

    private fun commitCombos(next: List<MacroCombo>) {
        _combos.value = next
        store?.edit()?.putString(KEY_COMBOS, encodeCombos(next))?.apply()
    }

    private fun encodePins(list: List<OverlayPin>): String = JSONArray().also { arr ->
        list.forEach { p ->
            arr.put(
                JSONObject()
                    .put("id", p.id)
                    .put("t", p.target.name)
                    .put("tid", p.targetId)
                    .put("pl", p.placement.name)
                    .put("v", p.visible)
                    .put("fx", p.fx.toDouble())
                    .put("fy", p.fy.toDouble())
                    .put("sz", p.sizeDp)
                    .put("c", p.colorIdx)
                    .put("lb", p.label)
                    .put("o", p.order),
            )
        }
    }.toString()

    private fun decodePins(raw: String): List<OverlayPin> {
        val arr = JSONArray(raw)
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val target = runCatching { PinTarget.valueOf(o.getString("t")) }.getOrNull() ?: return@mapNotNull null
            val placement = runCatching { PinPlacement.valueOf(o.optString("pl", "Rail")) }
                .getOrDefault(PinPlacement.Rail)
            val tid = o.optLong("tid", -1L)
            if (tid < 0) return@mapNotNull null
            OverlayPin(
                id = OverlayPin.idFor(target, tid),
                target = target,
                targetId = tid,
                placement = placement,
                visible = o.optBoolean("v", true),
                fx = o.optDouble("fx", 0.9).toFloat().coerceIn(0f, 1f),
                fy = o.optDouble("fy", 0.4).toFloat().coerceIn(0f, 1f),
                sizeDp = o.optInt("sz", OverlayPin.DEFAULT_SIZE_DP)
                    .coerceIn(OverlayPin.MIN_SIZE_DP, OverlayPin.MAX_SIZE_DP),
                colorIdx = o.optInt("c", 0).coerceIn(0, OverlayPin.COLOR_COUNT - 1),
                label = o.optString("lb", ""),
                order = o.optInt("o", i),
            )
        }.distinctBy { it.id }
    }

    private fun encodeCombos(list: List<MacroCombo>): String = JSONArray().also { arr ->
        list.forEach { c ->
            arr.put(
                JSONObject()
                    .put("id", c.id)
                    .put("n", c.name)
                    .put(
                        "items",
                        JSONArray().also { items ->
                            c.items.forEach { items.put(JSONObject().put("m", it.macroId).put("g", it.gapMs)) }
                        },
                    ),
            )
        }
    }.toString()

    private fun decodeCombos(raw: String): List<MacroCombo> {
        val arr = JSONArray(raw)
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val itemsArr = o.optJSONArray("items") ?: JSONArray()
            val items = (0 until itemsArr.length()).mapNotNull { j ->
                val it = itemsArr.optJSONObject(j) ?: return@mapNotNull null
                ComboItem(it.optLong("m", -1L), it.optLong("g", 300L).coerceIn(0L, MacroCombo.MAX_GAP_MS))
            }.filter { it.macroId >= 0 }
            MacroCombo(o.optLong("id", -1L), o.optString("n", "组合"), items)
        }.filter { it.id >= 0 }
    }

    private fun encodePrefs(p: OverlayPrefs): String = JSONObject()
        .put("master", p.masterEnabled)
        .put("orb", p.orbVisible)
        .put("rec", p.recordChipVisible)
        .put("voice", p.voiceChipVisible)
        .put("ofx", p.orbFx.toDouble())
        .put("ofy", p.orbFy.toDouble())
        .put("mig", p.migratedLegacy)
        .toString()

    private fun decodePrefs(raw: String): OverlayPrefs {
        val o = JSONObject(raw)
        return OverlayPrefs(
            masterEnabled = o.optBoolean("master", true),
            orbVisible = o.optBoolean("orb", true),
            recordChipVisible = o.optBoolean("rec", true),
            voiceChipVisible = o.optBoolean("voice", true),
            orbFx = o.optDouble("ofx", 0.96).toFloat().coerceIn(0f, 1f),
            orbFy = o.optDouble("ofy", 0.55).toFloat().coerceIn(0f, 1f),
            migratedLegacy = o.optBoolean("mig", false),
        )
    }
}
