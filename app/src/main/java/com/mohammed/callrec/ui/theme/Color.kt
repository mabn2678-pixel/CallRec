// app/src/main/java/com/mohammed/callrec/ui/theme/Color.kt
package com.mohammed.callrec.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import com.mohammed.callrec.settings.AccentColor

// ─── Clean Light Neutrals ───────────────────────────────────────────────────
val LightBackground = Color(0xFFF6F8FA)
val LightSurface = Color(0xFFF6F8FA)
val LightSurfaceCard = Color(0xFFFFFFFF)
val LightSurfaceContainerLow = Color(0xFFEEF2F6)
val LightSurfaceContainer = Color(0xFFFFFFFF)
val LightSurfaceContainerHigh = Color(0xFFE7EDF2)
val LightSurfaceContainerHighest = Color(0xFFDDE5EC)
val LightOnSurface = Color(0xFF0F172A)
val LightOnSurfaceVariant = Color(0xFF475569)
val LightOutline = Color(0xFFCBD5E1)
val LightOutlineVariant = Color(0xFFE2E8F0)

// ─── True AMOLED Dark Neutrals (#000000 bg + #101418 soft dark cards) ───────
val AmoledBackground = Color(0xFF000000)
val AmoledSurface = Color(0xFF000000)
val AmoledSurfaceContainerLow = Color(0xFF0A0D10)
val AmoledSurfaceContainer = Color(0xFF101418)
val AmoledSurfaceContainerHigh = Color(0xFF171D23)
val AmoledSurfaceContainerHighest = Color(0xFF1F2730)
val AmoledOnSurface = Color(0xFFF1F5F9)
val AmoledOnSurfaceVariant = Color(0xFF94A3B8)
val AmoledOutline = Color(0xFF2D3744)
val AmoledOutlineVariant = Color(0xFF1C232B)

// ─── 4 Professional Accent Palettes ─────────────────────────────────────────
// 1) Emerald (#00A896) — Default
val EmeraldSeed = Color(0xFF00A896)
val EmeraldLightPrimary = Color(0xFF008F80)
val EmeraldLightContainer = Color(0xFFD3F5F0)
val EmeraldLightOnContainer = Color(0xFF002B26)
val EmeraldDarkPrimary = Color(0xFF2DD4BF)
val EmeraldDarkOnPrimary = Color(0xFF00332D)
val EmeraldDarkContainer = Color(0xFF0A3834)
val EmeraldDarkOnContainer = Color(0xFF99F6EA)

// 2) Royal Blue (#2563EB)
val RoyalBlueSeed = Color(0xFF2563EB)
val RoyalBlueLightPrimary = Color(0xFF2563EB)
val RoyalBlueLightContainer = Color(0xFFDBEAFE)
val RoyalBlueLightOnContainer = Color(0xFF1E3A8A)
val RoyalBlueDarkPrimary = Color(0xFF60A5FA)
val RoyalBlueDarkOnPrimary = Color(0xFF0B2559)
val RoyalBlueDarkContainer = Color(0xFF132C5C)
val RoyalBlueDarkOnContainer = Color(0xFFBFDBFE)

// 3) Calm Indigo (#6366F1)
val IndigoSeed = Color(0xFF6366F1)
val IndigoLightPrimary = Color(0xFF5558E6)
val IndigoLightContainer = Color(0xFFE0E7FF)
val IndigoLightOnContainer = Color(0xFF1E1B4B)
val IndigoDarkPrimary = Color(0xFF818CF8)
val IndigoDarkOnPrimary = Color(0xFF1A1754)
val IndigoDarkContainer = Color(0xFF25245E)
val IndigoDarkOnContainer = Color(0xFFC7D2FE)

// 4) Warm Amber (#D97706)
val AmberSeed = Color(0xFFD97706)
val AmberLightPrimary = Color(0xFFC26A05)
val AmberLightContainer = Color(0xFFFEF3C7)
val AmberLightOnContainer = Color(0xFF451A03)
val AmberDarkPrimary = Color(0xFFFBBF24)
val AmberDarkOnPrimary = Color(0xFF3E2200)
val AmberDarkContainer = Color(0xFF422A08)
val AmberDarkOnContainer = Color(0xFFFDE68A)

fun accentSwatchColor(accent: AccentColor): Color = when (accent) {
    AccentColor.EMERALD -> EmeraldSeed
    AccentColor.ROYAL_BLUE -> RoyalBlueSeed
    AccentColor.INDIGO -> IndigoSeed
    AccentColor.AMBER -> AmberSeed
}

fun buildCallRecColorScheme(darkTheme: Boolean, accent: AccentColor): ColorScheme {
    return if (darkTheme) {
        val (primary, onPrimary, container, onContainer) = when (accent) {
            AccentColor.EMERALD -> AccentQuad(EmeraldDarkPrimary, EmeraldDarkOnPrimary, EmeraldDarkContainer, EmeraldDarkOnContainer)
            AccentColor.ROYAL_BLUE -> AccentQuad(RoyalBlueDarkPrimary, RoyalBlueDarkOnPrimary, RoyalBlueDarkContainer, RoyalBlueDarkOnContainer)
            AccentColor.INDIGO -> AccentQuad(IndigoDarkPrimary, IndigoDarkOnPrimary, IndigoDarkContainer, IndigoDarkOnContainer)
            AccentColor.AMBER -> AccentQuad(AmberDarkPrimary, AmberDarkOnPrimary, AmberDarkContainer, AmberDarkOnContainer)
        }
        darkColorScheme(
            primary = primary,
            onPrimary = onPrimary,
            primaryContainer = container,
            onPrimaryContainer = onContainer,
            secondary = primary.copy(alpha = 0.85f),
            onSecondary = onPrimary,
            secondaryContainer = AmoledSurfaceContainerHigh,
            onSecondaryContainer = AmoledOnSurface,
            tertiary = StatusWarningDark,
            onTertiary = AmoledBackground,
            tertiaryContainer = StatusWarningContainerDark,
            onTertiaryContainer = StatusOnWarningContainerDark,
            error = StatusProblemDark,
            onError = AmoledBackground,
            errorContainer = StatusProblemContainerDark,
            onErrorContainer = StatusOnProblemContainerDark,
            background = AmoledBackground,
            onBackground = AmoledOnSurface,
            surface = AmoledSurface,
            onSurface = AmoledOnSurface,
            surfaceVariant = AmoledSurfaceContainerHigh,
            onSurfaceVariant = AmoledOnSurfaceVariant,
            surfaceContainerLowest = AmoledBackground,
            surfaceContainerLow = AmoledSurfaceContainerLow,
            surfaceContainer = AmoledSurfaceContainer,
            surfaceContainerHigh = AmoledSurfaceContainerHigh,
            surfaceContainerHighest = AmoledSurfaceContainerHighest,
            outline = AmoledOutline,
            outlineVariant = AmoledOutlineVariant
        )
    } else {
        val (primary, onPrimary, container, onContainer) = when (accent) {
            AccentColor.EMERALD -> AccentQuad(EmeraldLightPrimary, Color.White, EmeraldLightContainer, EmeraldLightOnContainer)
            AccentColor.ROYAL_BLUE -> AccentQuad(RoyalBlueLightPrimary, Color.White, RoyalBlueLightContainer, RoyalBlueLightOnContainer)
            AccentColor.INDIGO -> AccentQuad(IndigoLightPrimary, Color.White, IndigoLightContainer, IndigoLightOnContainer)
            AccentColor.AMBER -> AccentQuad(AmberLightPrimary, Color.White, AmberLightContainer, AmberLightOnContainer)
        }
        lightColorScheme(
            primary = primary,
            onPrimary = onPrimary,
            primaryContainer = container,
            onPrimaryContainer = onContainer,
            secondary = primary.copy(alpha = 0.82f),
            onSecondary = Color.White,
            secondaryContainer = LightSurfaceContainerHigh,
            onSecondaryContainer = LightOnSurface,
            tertiary = StatusWarningLight,
            onTertiary = Color.White,
            tertiaryContainer = StatusWarningContainerLight,
            onTertiaryContainer = StatusOnWarningContainerLight,
            error = StatusProblemLight,
            onError = Color.White,
            errorContainer = StatusProblemContainerLight,
            onErrorContainer = StatusOnProblemContainerLight,
            background = LightBackground,
            onBackground = LightOnSurface,
            surface = LightSurface,
            onSurface = LightOnSurface,
            surfaceVariant = LightSurfaceContainerHigh,
            onSurfaceVariant = LightOnSurfaceVariant,
            surfaceContainerLowest = LightSurfaceCard,
            surfaceContainerLow = LightSurfaceContainerLow,
            surfaceContainer = LightSurfaceContainer,
            surfaceContainerHigh = LightSurfaceContainerHigh,
            surfaceContainerHighest = LightSurfaceContainerHighest,
            outline = LightOutline,
            outlineVariant = LightOutlineVariant
        )
    }
}

private data class AccentQuad(
    val primary: Color,
    val onPrimary: Color,
    val container: Color,
    val onContainer: Color
)

// ─── Semantic Status Colors ─────────────────────────────────────────────────
val StatusReadyLight = Color(0xFF15803D)
val StatusReadyContainerLight = Color(0xFFDCFCE7)
val StatusOnReadyContainerLight = Color(0xFF0F4C25)

val StatusReadyDark = Color(0xFF22C55E)
val StatusReadyContainerDark = Color(0xFF0A2918)
val StatusOnReadyContainerDark = Color(0xFF86EFAC)

val StatusProblemLight = Color(0xFFDC2626)
val StatusProblemContainerLight = Color(0xFFFEE2E2)
val StatusOnProblemContainerLight = Color(0xFF7F1D1D)

val StatusProblemDark = Color(0xFFF43F5E)
val StatusProblemContainerDark = Color(0xFF330D17)
val StatusOnProblemContainerDark = Color(0xFFFDA4AF)

val StatusWarningLight = Color(0xFFB45309)
val StatusWarningContainerLight = Color(0xFFFEF3C7)
val StatusOnWarningContainerLight = Color(0xFF78350F)

val StatusWarningDark = Color(0xFFF59E0B)
val StatusWarningContainerDark = Color(0xFF2E1F06)
val StatusOnWarningContainerDark = Color(0xFFFDE68A)

val StatusInfoLight = Color(0xFF0F6CBD)
val StatusInfoContainerLight = Color(0xFFDBEAFE)
val StatusOnInfoContainerLight = Color(0xFF1E3A8A)

val StatusInfoDark = Color(0xFF38BDF8)
val StatusInfoContainerDark = Color(0xFF0B2538)
val StatusOnInfoContainerDark = Color(0xFFBAE6FD)

@Immutable
data class CallRecStatusColors(
    val ready: Color,
    val readyContainer: Color,
    val onReadyContainer: Color,
    val problem: Color,
    val problemContainer: Color,
    val onProblemContainer: Color,
    val warning: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
    val info: Color,
    val infoContainer: Color,
    val onInfoContainer: Color
)

val LightStatusColors = CallRecStatusColors(
    ready = StatusReadyLight,
    readyContainer = StatusReadyContainerLight,
    onReadyContainer = StatusOnReadyContainerLight,
    problem = StatusProblemLight,
    problemContainer = StatusProblemContainerLight,
    onProblemContainer = StatusOnProblemContainerLight,
    warning = StatusWarningLight,
    warningContainer = StatusWarningContainerLight,
    onWarningContainer = StatusOnWarningContainerLight,
    info = StatusInfoLight,
    infoContainer = StatusInfoContainerLight,
    onInfoContainer = StatusOnInfoContainerLight
)

val DarkStatusColors = CallRecStatusColors(
    ready = StatusReadyDark,
    readyContainer = StatusReadyContainerDark,
    onReadyContainer = StatusOnReadyContainerDark,
    problem = StatusProblemDark,
    problemContainer = StatusProblemContainerDark,
    onProblemContainer = StatusOnProblemContainerDark,
    warning = StatusWarningDark,
    warningContainer = StatusWarningContainerDark,
    onWarningContainer = StatusOnWarningContainerDark,
    info = StatusInfoDark,
    infoContainer = StatusInfoContainerDark,
    onInfoContainer = StatusOnInfoContainerDark
)
