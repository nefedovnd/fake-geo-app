package app.fakegeo.location

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

internal enum class ThemeMode(val label: Int) {
    SYSTEM(R.string.theme_system), LIGHT(R.string.theme_light), DARK(R.string.theme_dark);

    fun usesDarkColors(systemIsDark: Boolean): Boolean = when (this) {
        SYSTEM -> systemIsDark
        LIGHT -> false
        DARK -> true
    }
}

private val LightColors = lightColorScheme(
    primary = Color(0xFF5C408E), onPrimary = Color.White,
    primaryContainer = Color(0xFFEADDFF), onPrimaryContainer = Color(0xFF2C174D),
    secondary = Color(0xFF256653), secondaryContainer = Color(0xFFBCEED9),
    onSecondaryContainer = Color(0xFF15392F),
    background = Color(0xFFFAF8FF), onBackground = Color(0xFF211B2C),
    surface = Color(0xFFFAF8FF), onSurface = Color(0xFF211B2C),
    onSurfaceVariant = Color(0xFF4F4759),
    surfaceContainerLow = Color(0xFFF5F0FC), surfaceContainer = Color(0xFFF0EAF8),
    outline = Color(0xFF82778D), outlineVariant = Color(0xFFD8CFE2),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFD6BEFF), onPrimary = Color(0xFF362352),
    primaryContainer = Color(0xFF513879), onPrimaryContainer = Color(0xFFF2E6FF),
    secondary = Color(0xFFACE6D0), secondaryContainer = Color(0xFF204D40),
    onSecondaryContainer = Color(0xFFBCEED9),
    background = Color(0xFF15111D), onBackground = Color(0xFFEDE5F5),
    surface = Color(0xFF15111D), onSurface = Color(0xFFEDE5F5),
    onSurfaceVariant = Color(0xFFD8CDE3),
    surfaceContainerLow = Color(0xFF201929), surfaceContainer = Color(0xFF241D2E),
    outline = Color(0xFFA194AF), outlineVariant = Color(0xFF4C4256),
)

@Composable
internal fun GeoTheme(dark: Boolean, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (dark) DarkColors else LightColors, content = content)
}
