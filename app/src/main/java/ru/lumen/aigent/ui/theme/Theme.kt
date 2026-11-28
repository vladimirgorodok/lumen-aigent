package ru.lumen.aigent.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import ru.lumen.aigent.data.settings.ThemeMode

private val SkyBlue = Color(0xFF38BDF8)
private val DarkBg = Color(0xFF0F172A)
private val DarkSurface = Color(0xFF1E293B)

/** Тёмная палитра. */
private val DarkColors = darkColorScheme(
    primary = SkyBlue,
    background = DarkBg,
    surface = DarkSurface,
    surfaceVariant = Color(0xFF334155),
    onPrimary = Color(0xFF0F172A),
    onBackground = Color(0xFFE2E8F0),
    onSurface = Color(0xFFE2E8F0),
    onError = Color(0xFFF87171),
)

/** Светлая палитра. */
private val LightColors = lightColorScheme(
    primary = Color(0xFF0284C7),
    background = Color(0xFFF8FAFC),
    surface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFFE2E8F0),
    onPrimary = Color.White,
    onBackground = Color(0xFF0F172A),
    onSurface = Color(0xFF0F172A),
    onError = Color(0xFFB91C1C),
)

/**
 * Тема приложения. Режим задаётся в настройках:
 * SYSTEM — как в системе, DARK — всегда тёмная, LIGHT — всегда светлая.
 */
@Composable
fun LumenTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    content: @Composable () -> Unit,
) {
    val useDark = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    MaterialTheme(
        colorScheme = if (useDark) DarkColors else LightColors,
        content = content,
    )
}
