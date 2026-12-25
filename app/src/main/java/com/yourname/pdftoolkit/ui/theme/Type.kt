/*
 * Modified from the original PDF Toolkit (Apache License 2.0): Onest type scale.
 * Onest is licensed under the SIL Open Font License 1.1.
 */
package com.yourname.pdftoolkit.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.yourname.pdftoolkit.R

/** Latin and Cyrillic. Arabic, Devanagari and CJK fall back to the phone's own fonts. */
val Onest = FontFamily(
    Font(R.font.onest_regular, FontWeight.Normal),
    Font(R.font.onest_medium, FontWeight.Medium),
    Font(R.font.onest_semibold, FontWeight.SemiBold),
    Font(R.font.onest_bold, FontWeight.Bold)
)

private fun style(size: Int, line: Int, weight: FontWeight, tracking: Double = 0.0) = TextStyle(
    fontFamily = Onest,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = line.sp,
    letterSpacing = tracking.sp
)

val Typography = Typography(
    displayLarge = style(44, 50, FontWeight.Bold, -1.2),
    displayMedium = style(38, 44, FontWeight.Bold, -1.0),
    displaySmall = style(32, 38, FontWeight.Bold, -0.8),
    headlineLarge = style(30, 36, FontWeight.Bold, -0.8),
    headlineMedium = style(28, 34, FontWeight.Bold, -0.7),
    headlineSmall = style(24, 30, FontWeight.Bold, -0.5),
    titleLarge = style(22, 28, FontWeight.Bold, -0.4),
    titleMedium = style(17, 24, FontWeight.SemiBold),
    titleSmall = style(16, 22, FontWeight.SemiBold),
    bodyLarge = style(16, 23, FontWeight.Normal),
    bodyMedium = style(15, 21, FontWeight.Normal),
    bodySmall = style(14, 20, FontWeight.Normal),
    labelLarge = style(16, 22, FontWeight.SemiBold),
    labelMedium = style(14, 18, FontWeight.SemiBold),
    labelSmall = style(13, 16, FontWeight.SemiBold)
)
