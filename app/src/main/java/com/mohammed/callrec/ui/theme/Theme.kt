// app/src/main/java/com/mohammed/callrec/ui/theme/Theme.kt
package com.mohammed.callrec.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.mohammed.callrec.settings.AccentColor
import com.mohammed.callrec.settings.ThemeMode
import java.util.Locale

private val CallRecShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

val LocalCallRecStatusColors = staticCompositionLocalOf { DarkStatusColors }

object CallRecTheme {
    val statusColors: CallRecStatusColors
        @Composable
        @ReadOnlyComposable
        get() = LocalCallRecStatusColors.current
}

@Composable
fun CallRecTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    accentColor: AccentColor = AccentColor.EMERALD,
    darkTheme: Boolean = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    },
    content: @Composable () -> Unit
) {
    val configuration = LocalConfiguration.current
    val primaryLocale = if (!configuration.locales.isEmpty) {
        configuration.locales[0]
    } else {
        Locale.getDefault()
    }
    val isArabic = primaryLocale?.language.equals("ar", ignoreCase = true)

    val colorScheme = buildCallRecColorScheme(darkTheme = darkTheme, accent = accentColor)
    val statusColors = if (darkTheme) DarkStatusColors else LightStatusColors
    val layoutDirection = if (isArabic) LayoutDirection.Rtl else LayoutDirection.Ltr
    val typography = if (isArabic) CallRecArabicTypography else CallRecEnglishTypography

    CompositionLocalProvider(
        LocalLayoutDirection provides layoutDirection,
        LocalCallRecStatusColors provides statusColors
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = typography,
            shapes = CallRecShapes,
            content = content
        )
    }
}
