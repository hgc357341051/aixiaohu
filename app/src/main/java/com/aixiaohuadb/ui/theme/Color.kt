package com.aixiaohuadb.ui.theme

import androidx.compose.ui.graphics.Color

// App 浅色工具风（RUNTIME）：冷灰底 + 实心青绿强调。
// 保留旧语义名，避免无意义的全量引用改名。
// 游戏内 HUD 不读本文件——OverlayHost 使用独立深色半透明硬编码色。

val Brand = Color(0xFF0B9B7A)
val BrandStrong = Color(0xFF087A60)
val BrandSoft = Color(0xFFE0F5EF)
val BrandTint = Color(0xFFF0FAF7)
val OnBrand = Color(0xFFFFFFFF)

val Bg = Color(0xFFF3F6FA)
val Surface = Color(0xFFFFFFFF)
val Surface2 = Color(0xFFE8EEF5)
val Ink = Color(0xFF152033)
val Ink2 = Color(0xFF3A4A63)
val Muted = Color(0xFF5C6F88)
val Line = Color(0xFFD0DAE6)
val LineStrong = Color(0xFFA8B8CC)

val Ok = Color(0xFF0B9B7A)
val OkBg = Color(0xFFE0F5EF)
val OkBd = Color(0xFF8FD4C0)

val Warn = Color(0xFFB86A00)
val WarnBg = Color(0xFFFFF3E0)
val WarnBd = Color(0xFFE0B878)

val Danger = Color(0xFFC6284A)
val DangerBg = Color(0xFFFDE8ED)
val DangerBd = Color(0xFFE59AAB)

val Info = Color(0xFF1B6FBF)
val InfoBg = Color(0xFFE5F0FB)

val Violet = Color(0xFF5B4DB8)
val VioletBg = Color(0xFFEDEBFA)
val VioletBd = Color(0xFFB5AEE0)

val Panel = Color(0xFFFFFFFF)
val Panel2 = Color(0xFFE8EEF5)
val PanelInk = Color(0xFF152033)
val PanelMuted = Color(0xFF5C6F88)
val PanelFaint = Color(0xFF8A9BB0)

// 状态灯：与旧 7 态 key 保持一致（App 内会话指示）
val StIdle = Color(0xFF8A9BB0)
val StListening = Color(0xFF0B9B7A)
val StWindow = Color(0xFF5B4DB8)
val StExecuting = Color(0xFF0B9B7A)
val StPaused = Color(0xFFB86A00)
val StRecogOff = Color(0xFF8A9BB0)
val StSilent = Color(0xFF5C6F88)

/**
 * 游戏内 HUD 深色半透明色板（文档用）。
 * OverlayHostService 目前使用自有硬编码 ARGB，不依赖 Compose Theme，避免 App 浅色污染 HUD。
 */
object HudColors {
    val Bg = Color(0xE6060A12)
    val Panel = Color(0xF20E1626)
    val Ink = Color(0xFFEAF3FF)
    val Muted = Color(0xFF8CA2BE)
    val Accent = Color(0xFF3DF5C8)
}
