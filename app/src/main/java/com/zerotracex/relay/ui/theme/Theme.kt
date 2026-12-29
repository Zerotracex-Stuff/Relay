package com.zerotracex.relay.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

/**
 * Relay's palette: warm paper and ink, with a single burnt-signal accent.
 * The status plate is the one ink surface in light mode and the one rich
 * moment on the home screen.
 */
@Immutable
data class RelayColors(
    val background: Color,
    val raised: Color,
    val plate: Color,
    val plateBorder: Color,
    val onPlate: Color,
    val onPlateMuted: Color,
    val ink: Color,
    val inkSecondary: Color,
    val inkMuted: Color,
    val accent: Color,
    val accentFill: Color,
    val onAccentFill: Color,
    val hairline: Color,
    val hairlineStrong: Color,
    val plateDot: Color,
    val plateHairline: Color,
    val danger: Color,
)

val LightRelayColors = RelayColors(
    background = Color(0xFFF4F1EA),
    raised = Color(0xFFFBF9F4),
    plate = Color(0xFF1B1A17),
    plateBorder = Color(0xFF2E2B26),
    onPlate = Color(0xFFF4F1EA),
    onPlateMuted = Color(0xFFB8B1A4),
    ink = Color(0xFF1B1A17),
    inkSecondary = Color(0xFF5C564D),
    inkMuted = Color(0xFF6E675C),
    accent = Color(0xFFA63E1C),
    accentFill = Color(0xFFB23A16),
    onAccentFill = Color(0xFFFFFFFF),
    hairline = Color(0x171B1A17),
    hairlineStrong = Color(0x381B1A17),
    plateDot = Color(0xFFEF7F52),
    plateHairline = Color(0x24F4F1EA),
    danger = Color(0xFFA63E1C),
)

val DarkRelayColors = RelayColors(
    background = Color(0xFF141310),
    raised = Color(0xFF1E1C18),
    plate = Color(0xFF24211D),
    plateBorder = Color(0xFF3A352E),
    onPlate = Color(0xFFF4F1EA),
    onPlateMuted = Color(0xFFB8B1A4),
    ink = Color(0xFFF4F1EA),
    inkSecondary = Color(0xFFB8B1A4),
    inkMuted = Color(0xFFA39C90),
    accent = Color(0xFFEF7F52),
    accentFill = Color(0xFFF4F1EA),
    onAccentFill = Color(0xFF1B1A17),
    hairline = Color(0x1AF4F1EA),
    hairlineStrong = Color(0x38F4F1EA),
    plateDot = Color(0xFFEF7F52),
    plateHairline = Color(0x24F4F1EA),
    danger = Color(0xFFEF7F52),
)

val LocalRelayColors = staticCompositionLocalOf { LightRelayColors }

private val RelayShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(20.dp),
)

@Composable
fun RelayTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colors = if (darkTheme) DarkRelayColors else LightRelayColors
    val scheme = if (darkTheme) {
        darkColorScheme(
            primary = colors.accentFill,
            onPrimary = colors.onAccentFill,
            primaryContainer = colors.accentFill,
            onPrimaryContainer = colors.onAccentFill,
            secondary = colors.accent,
            onSecondary = Color(0xFF1B1A17),
            secondaryContainer = colors.raised,
            onSecondaryContainer = colors.ink,
            tertiary = colors.accent,
            onTertiary = Color(0xFF1B1A17),
            background = colors.background,
            onBackground = colors.ink,
            surface = colors.background,
            onSurface = colors.ink,
            surfaceVariant = colors.raised,
            onSurfaceVariant = colors.inkSecondary,
            outline = colors.inkMuted,
            outlineVariant = colors.hairlineStrong,
            surfaceTint = colors.accent,
            surfaceBright = colors.raised,
            surfaceDim = colors.background,
            surfaceContainerLowest = colors.raised,
            surfaceContainerLow = colors.raised,
            surfaceContainer = colors.raised,
            surfaceContainerHigh = colors.raised,
            surfaceContainerHighest = colors.raised,
            inverseSurface = colors.plate,
            inverseOnSurface = colors.onPlate,
            inversePrimary = colors.accent,
            tertiaryContainer = colors.raised,
            onTertiaryContainer = colors.ink,
            errorContainer = colors.raised,
            onErrorContainer = colors.danger,
            error = colors.danger,
            onError = Color(0xFF1B1A17),
            scrim = Color(0xFF000000),
        )
    } else {
        lightColorScheme(
            primary = colors.accentFill,
            onPrimary = colors.onAccentFill,
            primaryContainer = colors.accentFill,
            onPrimaryContainer = colors.onAccentFill,
            secondary = colors.accent,
            onSecondary = Color.White,
            secondaryContainer = colors.raised,
            onSecondaryContainer = colors.ink,
            tertiary = colors.accent,
            onTertiary = Color.White,
            background = colors.background,
            onBackground = colors.ink,
            surface = colors.background,
            onSurface = colors.ink,
            surfaceVariant = colors.raised,
            onSurfaceVariant = colors.inkSecondary,
            outline = colors.inkMuted,
            outlineVariant = colors.hairlineStrong,
            surfaceTint = colors.accent,
            surfaceBright = colors.raised,
            surfaceDim = colors.background,
            surfaceContainerLowest = colors.raised,
            surfaceContainerLow = colors.raised,
            surfaceContainer = colors.raised,
            surfaceContainerHigh = colors.raised,
            surfaceContainerHighest = colors.raised,
            inverseSurface = colors.plate,
            inverseOnSurface = colors.onPlate,
            inversePrimary = colors.accent,
            tertiaryContainer = colors.raised,
            onTertiaryContainer = colors.ink,
            errorContainer = colors.raised,
            onErrorContainer = colors.danger,
            error = colors.danger,
            onError = Color.White,
            scrim = Color(0xFF000000),
        )
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !darkTheme
            controller.isAppearanceLightNavigationBars = !darkTheme
        }
    }

    CompositionLocalProvider(LocalRelayColors provides colors) {
        MaterialTheme(
            colorScheme = scheme,
            typography = RelayTypography,
            shapes = RelayShapes,
            content = content,
        )
    }
}
