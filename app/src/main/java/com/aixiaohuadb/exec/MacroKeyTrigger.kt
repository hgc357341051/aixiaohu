package com.aixiaohuadb.exec

import com.aixiaohuadb.domain.macro.MacroStep

/**
 * 单条脚本指令的按键映射触发器。
 *
 * 音量加/音量减对应系统音量键；单击/双击对应耳机/媒体键（HEADSETHOOK）的
 * 单次/350ms 内两次按下。映射只作用于配置了它的那一条指令，不写全局配置。
 */
enum class MacroKeyTrigger(
    val label: String,
    val storageKey: String,
) {
    NONE("不映射", "none"),
    VOLUME_UP("声音加", "vol_up"),
    VOLUME_DOWN("声音减", "vol_down"),
    SINGLE_CLICK("单击", "click"),
    DOUBLE_CLICK("双击", "double"),
    ;

    companion object {
        /** 严格解析 storageKey；未知值一律视为非法数据，不做静默降级。 */
        fun fromStorageOrNull(key: String?): MacroKeyTrigger? =
            entries.firstOrNull { it.storageKey == key }

        /** 需要短路到异常的路径使用；UI 与 codec 必须显式处理非法值。 */
        fun fromStorage(key: String?): MacroKeyTrigger =
            fromStorageOrNull(key) ?: throw IllegalArgumentException("未知按键映射：$key")
    }
}

/** 改写步骤的按键映射，保留 id、坐标、时长与延迟；列表 key 和展开态不会丢。 */
fun MacroStep.withKeyTrigger(trigger: MacroKeyTrigger): MacroStep = when (this) {
    is MacroStep.Tap -> copy(keyTrigger = trigger)
    is MacroStep.Swipe -> copy(keyTrigger = trigger)
    is MacroStep.LongPress -> copy(keyTrigger = trigger)
    is MacroStep.Wait -> copy(keyTrigger = trigger)
}
