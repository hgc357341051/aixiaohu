package com.aixiaohuadb.ui.theme

import android.provider.Settings
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.platform.LocalContext

val LocalReduceMotion = compositionLocalOf { false }

/** App 浅色工具风（RUNTIME）；游戏内 HUD 保持独立深色，不走本 Theme。 */
private val ToolColors = lightColorScheme(
    primary = Brand,
    onPrimary = OnBrand,
    primaryContainer = BrandSoft,
    onPrimaryContainer = BrandStrong,
    secondary = Violet,
    onSecondary = OnBrand,
    secondaryContainer = VioletBg,
    onSecondaryContainer = Violet,
    error = Danger,
    onError = OnBrand,
    errorContainer = DangerBg,
    onErrorContainer = Danger,
    background = Bg,
    onBackground = Ink,
    surface = Surface,
    onSurface = Ink,
    surfaceVariant = Surface2,
    onSurfaceVariant = Muted,
    outline = LineStrong,
    outlineVariant = Line,
)

@Composable
fun VoiceCtlTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val reduceMotion = runCatching {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }.getOrDefault(false)

    CompositionLocalProvider(
        LocalReduceMotion provides reduceMotion,
    ) {
        MaterialTheme(
            colorScheme = ToolColors,
            typography = AppTypography,
            shapes = AppShapes,
            content = content,
        )
    }
}
