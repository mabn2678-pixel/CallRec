// app/src/main/java/com/mohammed/callrec/ui/theme/Type.kt
package com.mohammed.callrec.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.mohammed.callrec.R

/**
 * Bundled Cairo font family for Arabic UI (`res/font/cairo.ttf`).
 */
val CairoFont = FontFamily(
    Font(resId = R.font.cairo, weight = FontWeight.Light),
    Font(resId = R.font.cairo, weight = FontWeight.Normal),
    Font(resId = R.font.cairo, weight = FontWeight.Medium),
    Font(resId = R.font.cairo, weight = FontWeight.SemiBold),
    Font(resId = R.font.cairo, weight = FontWeight.Bold)
)

/**
 * Bundled Plus Jakarta Sans font family for English UI (`res/font/plus_jakarta_sans.ttf`).
 */
val PlusJakartaSansFont = FontFamily(
    Font(resId = R.font.plus_jakarta_sans, weight = FontWeight.Light),
    Font(resId = R.font.plus_jakarta_sans, weight = FontWeight.Normal),
    Font(resId = R.font.plus_jakarta_sans, weight = FontWeight.Medium),
    Font(resId = R.font.plus_jakarta_sans, weight = FontWeight.SemiBold),
    Font(resId = R.font.plus_jakarta_sans, weight = FontWeight.Bold)
)

fun buildCallRecTypography(fontFamily: FontFamily): Typography = Typography(
    displayLarge = TextStyle(
        fontFamily = fontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 48.sp,
        lineHeight = 58.sp
    ),
    displayMedium = TextStyle(
        fontFamily = fontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 38.sp,
        lineHeight = 48.sp
    ),
    displaySmall = TextStyle(
        fontFamily = fontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 30.sp,
        lineHeight = 40.sp
    ),
    headlineLarge = TextStyle(
        fontFamily = fontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 28.sp,
        lineHeight = 38.sp
    ),
    headlineMedium = TextStyle(
        fontFamily = fontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 24.sp,
        lineHeight = 34.sp
    ),
    headlineSmall = TextStyle(
        fontFamily = fontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        lineHeight = 28.sp
    ),
    titleLarge = TextStyle(
        fontFamily = fontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 18.sp,
        lineHeight = 26.sp
    ),
    titleMedium = TextStyle(
        fontFamily = fontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 22.sp
    ),
    titleSmall = TextStyle(
        fontFamily = fontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 20.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = fontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 24.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = fontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 20.sp
    ),
    bodySmall = TextStyle(
        fontFamily = fontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 18.sp
    ),
    labelLarge = TextStyle(
        fontFamily = fontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 18.sp
    ),
    labelMedium = TextStyle(
        fontFamily = fontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp
    ),
    labelSmall = TextStyle(
        fontFamily = fontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 15.sp
    )
)

val CallRecArabicTypography: Typography = buildCallRecTypography(CairoFont)
val CallRecEnglishTypography: Typography = buildCallRecTypography(PlusJakartaSansFont)
val CallRecTypography: Typography = CallRecArabicTypography
