/*
 * Modified from the original PDF Toolkit (Apache License 2.0): the app now has its own
 * light, dark and true black themes instead of taking colours from the wallpaper.
 */
package com.yourname.pdftoolkit.ui.theme

import androidx.compose.ui.graphics.compositeOver
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.yourname.pdftoolkit.util.ThemeManager

/** Shared access to the palette: `Lightbox.colors.accent`. */
object Lightbox {
    val colors: LightboxColors
        @Composable get() = LocalLightboxColors.current
}

private val LightboxShapes = Shapes(
    extraSmall = RoundedCornerShape(12.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(22.dp),
    large = RoundedCornerShape(26.dp),
    extraLarge = RoundedCornerShape(30.dp)
)

/** Maps the palette onto Material, so screens not redesigned yet already use the new colours. */
private fun LightboxColors.toMaterial(): ColorScheme {
    val base = if (isDark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = accentLine,
        onPrimary = if (isDark) LightboxLight.ink else onAccent,
        primaryContainer = surface,
        onPrimaryContainer = ink,
        inversePrimary = accentLine,
        secondary = ink,
        onSecondary = ground,
        secondaryContainer = ink,
        onSecondaryContainer = if (isDark) LightboxLight.ink else surface,
        tertiary = ink,
        onTertiary = ground,
        tertiaryContainer = surface,
        onTertiaryContainer = ink,
        background = ground,
        onBackground = ink,
        surface = ground,
        onSurface = ink,
        // Slider and switch tracks, and filled fields: they must show on a white card.
        surfaceVariant = outline.copy(alpha = 0.28f).compositeOver(surface),
        onSurfaceVariant = muted,
        surfaceTint = ground,
        inverseSurface = ink,
        inverseOnSurface = ground,
        error = danger,
        onError = if (isDark) LightboxLight.ink else onAccent,
        errorContainer = surface,
        onErrorContainer = danger,
        outline = outline,
        outlineVariant = outline.copy(alpha = 0.35f)
    )
}

@Composable
fun PDFToolkitTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val isDark = when (AppCompatDelegate.getDefaultNightMode()) {
        AppCompatDelegate.MODE_NIGHT_YES -> true
        AppCompatDelegate.MODE_NIGHT_NO -> false
        else -> darkTheme
    }
    val isBlack by ThemeManager.isAmoledMode.collectAsState()
    val colors = when {
        isDark && isBlack -> LightboxBlack
        isDark -> LightboxDark
        else -> LightboxLight
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            view.context.findActivity()?.window?.let { window ->
                WindowCompat.getInsetsController(window, view).run {
                    isAppearanceLightStatusBars = !isDark
                    isAppearanceLightNavigationBars = !isDark
                }
            }
        }
    }

    CompositionLocalProvider(LocalLightboxColors provides colors) {
        MaterialTheme(
            colorScheme = colors.toMaterial(),
            typography = Typography,
            shapes = LightboxShapes,
            content = content
        )
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
