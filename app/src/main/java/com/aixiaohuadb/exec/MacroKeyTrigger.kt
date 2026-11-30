package com.aixiaohuadb.exec

/**
 * 宏级按键映射触发器。
 *
 * 音量加/音量减对应系统音量键；单击/双击对应耳机/媒体键（HEADSETHOOK）的
 * 单次/350ms 内两次按下。映射只存在于宏面板的按键绑定表，不再写进任何步骤。
 */
enum class MacroKeyTrigger(
    val label: String,
    val storageKey: String,
) {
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
