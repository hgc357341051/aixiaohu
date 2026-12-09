package com.aixiaohuadb.hud

enum class OrbCorner {
    TopStart,
    TopEnd,
    BottomStart,
    BottomEnd,
}

data class HudSnapshot(
    val corner: OrbCorner = OrbCorner.BottomEnd,
    val railOpen: Boolean = false,
    val label: String = "听",
)