/*
 * Modified from the original PDF Toolkit (Apache License 2.0): new "Lightbox" palette.
 */
package com.yourname.pdftoolkit.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * The Lightbox palette: ink on a cool grey table, white sheets, and one blue.
 * Blue is only for the main action and for what is selected.
 */
@Immutable
data class LightboxColors(
    val ground: Color,
    val surface: Color,
    val ink: Color,
    val muted: Color,
    val outline: Color,
    val accent: Color,
    val onAccent: Color,
    /** Accent for lines and rings, light enough to see on a dark ground. */
    val accentLine: Color,
    val danger: Color,
    val paper: Color,
    val isDark: Boolean
)

private val Accent = Color(0xFF1B3FE0)

val LightboxLight = LightboxColors(
    ground = Color(0xFFE4E7EA),
    surface = Color(0xFFFFFFFF),
    ink = Color(0xFF0A0B0C),
    muted = Color(0xFF50565B),
    outline = Color(0xFF6B7176),
    accent = Accent,
    onAccent = Color.White,
    accentLine = Accent,
    danger = Color(0xFFB3261E),
    paper = Color.White,
    isDark = false
)

val LightboxDark = LightboxColors(
    ground = Color(0xFF121416),
    surface = Color(0xFF26292C),
    ink = Color(0xFFF5F6F7),
    muted = Color(0xFFA9B0B6),
    outline = Color(0xFF8B9298),
    accent = Accent,
    onAccent = Color.White,
    accentLine = Color(0xFF8FA5FF),
    danger = Color(0xFFFFB4AB),
    paper = Color.White,
    isDark = true
)

val LightboxBlack = LightboxDark.copy(
    ground = Color.Black,
    surface = Color(0xFF161819),
    ink = Color.White,
    muted = Color(0xFFB4BABF)
)

val LocalLightboxColors = staticCompositionLocalOf { LightboxLight }
