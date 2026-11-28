package ru.lumen.aigent.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import ru.lumen.aigent.data.settings.ThemeMode

// ---------- Палитра ----------
private val Sky = Color(0xFF38BDF8)
private val SkyDeep = Color(0xFF0EA5E9)
private val Violet = Color(0xFF8B5CF6)
private val Ink = Color(0xFF0B1220)
private val InkSurface = Color(0xFF131C2E)
private val InkSurfaceHigh = Color(0xFF1C2941)
private val OutlineDark = Color(0xFF2A3A55)

private val LightBg = Color(0xFFF6F8FC)
private val LightSurface = Color(0xFFFFFFFF)
private val LightSurfaceHigh = Color(0xFFEDF2FA)
private val LightOutline = Color(0xFFD5DDEC)
private val PrimaryLight = Color(0xFF0369A1)

/** Тёмная палитра — глубокий синий, не серый. */
private val DarkColors = darkColorScheme(
    primary = Sky,
    onPrimary = Ink,
    primaryContainer = SkyDeep.copy(alpha = 0.25f),
    onPrimaryContainer = Color(0xFFBAE6FD),
    secondary = Violet,
    onSecondary = Color.White,
    background = Ink,
    onBackground = Color(0xFFE6EDF7),
    surface = InkSurface,
    onSurface = Color(0xFFE6EDF7),
    surfaceVariant = InkSurfaceHigh,
    onSurfaceVariant = Color(0xFF9FB0C9),
    surfaceTint = Color.Transparent,
    outline = OutlineDark,
    error = Color(0xFFF87171),
)

/** Светлая палитра. */
private val LightColors = lightColorScheme(
    primary = PrimaryLight,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD3ECFB),
    onPrimaryContainer = Color(0xFF06364F),
    secondary = Color(0xFF6D28D9),
    onSecondary = Color.White,
    background = LightBg,
    onBackground = Color(0xFF101828),
    surface = LightSurface,
    onSurface = Color(0xFF101828),
    surfaceVariant = LightSurfaceHigh,
    onSurfaceVariant = Color(0xFF475467),
    surfaceTint = Color.Transparent,
    outline = LightOutline,
    error = Color(0xFFB42318),
)

/** Современные скругления: пузыри, карточки, кнопки. */
private val LumenShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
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
        shapes = LumenShapes,
        content = content,
    )
}
