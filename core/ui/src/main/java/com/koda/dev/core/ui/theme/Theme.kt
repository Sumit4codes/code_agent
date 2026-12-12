package com.koda.dev.core.ui.theme

import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily

// -------------------------------------------------------------------------
// Material 3 Expressive ColorSchemes for Koda Dev
// -------------------------------------------------------------------------

val KodaDarkColorScheme = darkColorScheme(
    primary = CyberCyan,
    onPrimary = Color.White,
    primaryContainer = CyberCyanContainer,
    onPrimaryContainer = OnCyberCyanContainer,
    secondary = ElectricViolet,
    onSecondary = Color(0xFF041A36),
    secondaryContainer = Color(0xFF1B2B44),
    onSecondaryContainer = OnElectricVioletContainer,
    tertiary = Color(0xFFD2A8FF),
    onTertiary = Color(0xFF2B124C),
    tertiaryContainer = Color(0xFF2E1E4A),
    onTertiaryContainer = Color(0xFFEBD6FF),
    background = VoidObsidian,
    onBackground = ContentPrimary,
    surface = VoidObsidian,
    onSurface = ContentPrimary,
    surfaceVariant = ObsidianSurfaceVariant,
    onSurfaceVariant = ContentSecondary,
    surfaceTint = CyberCyan,
    surfaceDim = Color(0xFF090C10),
    surfaceBright = ObsidianSurfaceVariant,
    surfaceContainerLowest = Color(0xFF090C10),
    surfaceContainerLow = Color(0xFF13171F),
    surfaceContainer = ObsidianSurface,
    surfaceContainerHigh = Color(0xFF1D232D),
    surfaceContainerHighest = Color(0xFF252C38),
    outline = Color(0xFF484F58),
    outlineVariant = ObsidianBorder,
    error = TerminalError,
    onError = Color.White,
    errorContainer = TerminalErrorContainer,
    onErrorContainer = Color(0xFFFFB4AE)
)

val KodaLightColorScheme = lightColorScheme(
    primary = Color(0xFF0969DA),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDDF4FF),
    onPrimaryContainer = Color(0xFF0A3069),
    secondary = Color(0xFF5438DC),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFEDE9FE),
    onSecondaryContainer = Color(0xFF2E1065),
    tertiary = Color(0xFF7C3AED),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFF3E8FF),
    onTertiaryContainer = Color(0xFF3B0764),
    background = Color(0xFFF8FAFC),
    onBackground = Color(0xFF0F172A),
    surface = Color(0xFFF8FAFC),
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFF1F5F9),
    onSurfaceVariant = Color(0xFF475569),
    surfaceTint = Color(0xFF0969DA),
    surfaceDim = Color(0xFFE2E8F0),
    surfaceBright = Color(0xFFFFFFFF),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF1F5F9),
    surfaceContainer = Color(0xFFEAEFF5),
    surfaceContainerHigh = Color(0xFFE2E8F0),
    surfaceContainerHighest = Color(0xFFD5DEE8),
    outline = Color(0xFF94A3B8),
    outlineVariant = Color(0xFFCBD5E1),
    error = Color(0xFFDC2626),
    onError = Color.White,
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D)
)

// -------------------------------------------------------------------------
// KodaTheme Accessor
// -------------------------------------------------------------------------

object KodaTheme {
    val colors: KodaSemanticColors
        @Composable
        @ReadOnlyComposable
        get() = LocalKodaSemanticColors.current

    val codeTypography: KodaCodeTypography
        @Composable
        @ReadOnlyComposable
        get() = LocalKodaCodeTypography.current

    val monospaceFont: FontFamily
        get() = JetBrainsMono
}

// -------------------------------------------------------------------------
// Root App Theme
// -------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun KodaDevTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) KodaDarkColorScheme else KodaLightColorScheme
    val semanticColors = if (darkTheme) KodaDarkSemanticColors else KodaLightSemanticColors

    CompositionLocalProvider(
        LocalKodaSemanticColors provides semanticColors,
        LocalKodaCodeTypography provides KodaCodeTypographyDefaults
    ) {
        MaterialExpressiveTheme(
            colorScheme = colorScheme,
            motionScheme = MotionScheme.expressive(),
            shapes = KodaShapes,
            typography = KodaTypography,
            content = content
        )
    }
}
