package com.ghostpin.app.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.ghostpin.app.domain.model.ThemeMode

val GhostCyan = Color(0xFF00D4AA)
val GhostCyanDim = Color(0xFF009B7D)
val GhostBlue = Color(0xFF38BDF8)
val GhostAmber = Color(0xFFFBBF24)
val GhostRed = Color(0xFFFF5252)

private val GhostLightColors = lightColorScheme(
    primary = Color(0xFF006B55),
    onPrimary = Color.White,
    secondary = Color(0xFF0369A1),
    onSecondary = Color.White,
    background = Color(0xFFF8FAFC),
    onBackground = Color(0xFF0F172A),
    surface = Color.White,
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFE2E8F0),
    onSurfaceVariant = Color(0xFF334155),
    error = Color(0xFFB91C1C),
    onError = Color.White
)

private val GhostDarkColors = darkColorScheme(
    primary = GhostCyan,
    onPrimary = Color(0xFF04201B),
    secondary = GhostBlue,
    onSecondary = Color(0xFF041C2C),
    background = Color(0xFF0B1117),
    surface = Color(0xFF121A24),
    surfaceVariant = Color(0xFF1C2735),
    surfaceContainerLow = Color(0xFF101821),
    surfaceContainer = Color(0xFF141E29),
    surfaceContainerHigh = Color(0xFF192634),
    onBackground = Color(0xFFE2E8F0),
    onSurface = Color(0xFFE2E8F0),
    onSurfaceVariant = Color(0xFF94A3B8),
    error = GhostRed,
    onError = Color(0xFF1A0000)
)

private val GhostOledColors = darkColorScheme(
    primary = GhostCyan,
    onPrimary = Color(0xFF001C16),
    secondary = GhostBlue,
    onSecondary = Color(0xFF041C2C),
    background = Color(0xFF000000),
    surface = Color(0xFF000000),
    surfaceVariant = Color(0xFF121212),
    surfaceContainerLowest = Color(0xFF000000),
    surfaceContainerLow = Color(0xFF080808),
    surfaceContainer = Color(0xFF0E0E0E),
    surfaceContainerHigh = Color(0xFF151515),
    surfaceContainerHighest = Color(0xFF1C1C1C),
    onBackground = Color(0xFFF1F5F9),
    onSurface = Color(0xFFF1F5F9),
    onSurfaceVariant = Color(0xFF94A3B8),
    error = GhostRed,
    onError = Color(0xFF1A0000)
)

/** WCAG AAA/AA compliant high-contrast accessible color scheme. */
private val GhostHighContrastColors = darkColorScheme(
    primary = Color(0xFF00FFD0),
    onPrimary = Color(0xFF000000),
    secondary = Color(0xFFFFD600),
    onSecondary = Color(0xFF000000),
    tertiary = Color(0xFF7CE8FF),
    onTertiary = Color(0xFF000000),
    background = Color(0xFF000000),
    onBackground = Color(0xFFFFFFFF),
    surface = Color(0xFF000000),
    onSurface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFF1A1A1A),
    onSurfaceVariant = Color(0xFFF1F5F9),
    surfaceContainerLowest = Color(0xFF000000),
    surfaceContainerLow = Color(0xFF0A0A0A),
    surfaceContainer = Color(0xFF121212),
    surfaceContainerHigh = Color(0xFF1E1E1E),
    surfaceContainerHighest = Color(0xFF282828),
    outline = Color(0xFFFFFFFF),
    outlineVariant = Color(0xFFCCCCCC),
    error = Color(0xFFFF6B6B),
    onError = Color(0xFF000000)
)

@Composable
fun GhostPinTheme(
    themeMode: ThemeMode = ThemeMode.OLED_BLACK,
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val systemDark = isSystemInDarkTheme()
    val useDark = when (themeMode) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK, ThemeMode.OLED_BLACK, ThemeMode.HIGH_CONTRAST -> true
        ThemeMode.SYSTEM -> systemDark
    }

    val colorScheme = when {
        themeMode == ThemeMode.HIGH_CONTRAST -> GhostHighContrastColors
        themeMode == ThemeMode.OLED_BLACK -> {
            if (dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                dynamicDarkColorScheme(context).copy(
                    background = Color.Black,
                    surface = Color.Black,
                    surfaceContainerLowest = Color.Black,
                    surfaceContainerLow = Color(0xFF070707),
                    surfaceContainer = Color(0xFF0E0E0E),
                    surfaceContainerHigh = Color(0xFF161616),
                    surfaceContainerHighest = Color(0xFF1D1D1D)
                )
            } else {
                GhostOledColors
            }
        }
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (useDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        useDark -> GhostDarkColors
        else -> GhostLightColors
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                WindowCompat.getInsetsController(window, view).apply {
                    isAppearanceLightStatusBars = !useDark
                    isAppearanceLightNavigationBars = !useDark
                }
            }
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        content = content
    )
}
