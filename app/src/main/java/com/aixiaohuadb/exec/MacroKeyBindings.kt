package com.aixiaohuadb.exec

/** 宏级按键绑定：每个物理按键最多指向一个宏；未配置即交还系统原行为。 */
data class MacroKeyBindings(
    val targets: Map<MacroKeyTrigger, Long> = emptyMap(),
) {
    fun target(trigger: MacroKeyTrigger): Long? = targets[trigger]

    fun with(trigger: MacroKeyTrigger, macroId: Long?): MacroKeyBindings {
        val next = LinkedHashMap(targets)
        if (macroId == null) next.remove(trigger) else next[trigger] = macroId
        return MacroKeyBindings(next)
    }

    /** 删除宏时清理悬空绑定；保留其余按键配置。 */
    fun prune(validMacroIds: Set<Long>): MacroKeyBindings =
        MacroKeyBindings(targets.filterValues { it in validMacroIds })

    /** 只保留给定宏集合内的绑定，用于宏级备份。 */
    fun filterTo(macroIds: Set<Long>): MacroKeyBindings =
        MacroKeyBindings(targets.filterValues { it in macroIds })

    /** 稳定紧凑编码：vol_up=1000;click=1001。顺序固定，便于 checksum。 */
    fun encode(): String = MacroKeyTrigger.entries
        .mapNotNull { trigger -> targets[trigger]?.let { "${trigger.storageKey}=$it" } }
        .joinToString(";")

    companion object {
        const val MIN_MACRO_ID = 1_000L
        val EMPTY = MacroKeyBindings()

        /** 严格解析；重复键、非法键、非法宏 id 都直接拒绝。 */
        fun decode(raw: String): MacroKeyBindings {
            if (raw.isEmpty()) return EMPTY
            val result = LinkedHashMap<MacroKeyTrigger, Long>()
            raw.split(';').forEach { part ->
                val pieces = part.split('=')
                require(pieces.size == 2) { "按键绑定字段非法：$part" }
                val trigger = MacroKeyTrigger.fromStorage(pieces[0])
                val macroId = pieces[1].toLongOrNull()
                    ?: throw IllegalArgumentException("按键绑定宏 id 非法：${pieces[1]}")
                require(macroId >= MIN_MACRO_ID) { "按键绑定宏 id 非法：$macroId" }
                require(result.put(trigger, macroId) == null) { "按键绑定重复：$trigger" }
            }
            return MacroKeyBindings(result)
        }
    }
}
