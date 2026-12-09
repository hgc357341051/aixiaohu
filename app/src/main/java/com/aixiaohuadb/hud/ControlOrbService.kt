package com.aixiaohuadb.hud

import android.content.Context
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * 兼容旧调用名：实际宿主为 [HudHostService]。
 */
object ControlOrbService {
    val railOpen: StateFlow<Boolean> get() = HudHostService.railOpen
    val running: StateFlow<Boolean> get() = HudHostService.running
    val actions: SharedFlow<HudAction> get() = HudHostService.actions

    fun start(context: Context) = HudHostService.start(context)
    fun stop(context: Context) = HudHostService.stop(context)
}
