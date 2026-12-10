// app/src/main/java/com/mohammed/callrec/ui/theme/Color.kt
package com.mohammed.callrec.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

// Primary calm professional Teal (#006A6A) & Blue-Slate Neutrals
val TealPrimaryLight = Color(0xFF006A6A)
val TealOnPrimaryLight = Color(0xFFFFFFFF)
val TealContainerLight = Color(0xFFD6F1F0)
val TealOnContainerLight = Color(0xFF002020)

val SlateSecondaryLight = Color(0xFF3E6373)
val SlateOnSecondaryLight = Color(0xFFFFFFFF)
val SlateContainerLight = Color(0xFFE1EEF4)
val SlateOnContainerLight = Color(0xFF102A36)

val LightBackground = Color(0xFFF4F8F9)
val LightSurface = Color(0xFFF4F8F9)
val LightSurfaceCard = Color(0xFFFFFFFF)
val LightSurfaceContainerLow = Color(0xFFEDF3F5)
val LightSurfaceContainer = Color(0xFFFFFFFF)
val LightSurfaceContainerHigh = Color(0xFFE6EFF2)
val LightSurfaceContainerHighest = Color(0xFFDCE7EB)
val LightOnSurface = Color(0xFF132026)
val LightOnSurfaceVariant = Color(0xFF4D606A)
val LightOutline = Color(0xFFBFD0D7)
val LightOutlineVariant = Color(0xFFD9E5EA)

// Dark Theme (AMOLED-friendly Deep Slate-Navy + Calm Teal)
val TealPrimaryDark = Color(0xFF4DD0CE)
val TealOnPrimaryDark = Color(0xFF003737)
val TealContainerDark = Color(0xFF0A3E40)
val TealOnContainerDark = Color(0xFF9CF2F0)

val SlateSecondaryDark = Color(0xFF8EC5DB)
val SlateOnSecondaryDark = Color(0xFF0D2E3C)
val SlateContainerDark = Color(0xFF163544)
val SlateOnContainerDark = Color(0xFFCDE9F5)

val DarkBackground = Color(0xFF0A1016)
val DarkSurface = Color(0xFF0A1016)
val DarkSurfaceContainerLow = Color(0xFF0F1720)
val DarkSurfaceContainer = Color(0xFF131E29)
val DarkSurfaceContainerHigh = Color(0xFF1A2735)
val DarkSurfaceContainerHighest = Color(0xFF223344)
val DarkOnSurface = Color(0xFFECF3F7)
val DarkOnSurfaceVariant = Color(0xFF9BB0BE)
val DarkOutline = Color(0xFF2E4254)
val DarkOutlineVariant = Color(0xFF1E2D3B)

// Semantic Status Colors (Ready Green / Problem Red / Warning Amber / Info Blue)
val StatusReadyLight = Color(0xFF15803D)
val StatusReadyContainerLight = Color(0xFFDCFCE7)
val StatusOnReadyContainerLight = Color(0xFF0F4C25)

val StatusReadyDark = Color(0xFF22C55E)
val StatusReadyContainerDark = Color(0xFF0C321E)
val StatusOnReadyContainerDark = Color(0xFF86EFAC)

val StatusProblemLight = Color(0xFFDC2626)
val StatusProblemContainerLight = Color(0xFFFEE2E2)
val StatusOnProblemContainerLight = Color(0xFF7F1D1D)

val StatusProblemDark = Color(0xFFF43F5E)
val StatusProblemContainerDark = Color(0xFF3A101B)
val StatusOnProblemContainerDark = Color(0xFFFDA4AF)

val StatusWarningLight = Color(0xFFB45309)
val StatusWarningContainerLight = Color(0xFFFEF3C7)
val StatusOnWarningContainerLight = Color(0xFF78350F)

val StatusWarningDark = Color(0xFFF59E0B)
val StatusWarningContainerDark = Color(0xFF342409)
val StatusOnWarningContainerDark = Color(0xFFFDE68A)

val StatusInfoLight = Color(0xFF0F6CBD)
val StatusInfoContainerLight = Color(0xFFDBEAFE)
val StatusOnInfoContainerLight = Color(0xFF1E3A8A)

val StatusInfoDark = Color(0xFF38BDF8)
val StatusInfoContainerDark = Color(0xFF0E2B40)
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
