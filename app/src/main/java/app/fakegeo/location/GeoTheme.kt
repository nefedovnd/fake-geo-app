package app.fakegeo.location

import android.content.SharedPreferences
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

internal enum class ThemePalette(val label: Int) {
    PURPLE(R.string.palette_purple), BLUE(R.string.palette_blue),
}

internal data class Appearance(
    val mode: ThemeMode = ThemeMode.SYSTEM,
    val palette: ThemePalette = ThemePalette.PURPLE,
)

internal const val PreferencesFile = "point"

internal fun SharedPreferences.readAppearance(): Appearance {
    val mode = getString("theme_mode", null)
    val palette = getString("theme_palette", null)
    return Appearance(
        mode = ThemeMode.entries.firstOrNull { it.name == mode } ?: ThemeMode.SYSTEM,
        palette = ThemePalette.entries.firstOrNull { it.name == palette } ?: ThemePalette.PURPLE,
    )
}

private val PurpleLight = lightColorScheme(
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

private val PurpleDark = darkColorScheme(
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

private val BlueLight = lightColorScheme(
    primary = Color(0xFF0B57D0), onPrimary = Color.White,
    primaryContainer = Color(0xFFD7E3FF), onPrimaryContainer = Color(0xFF001B3F),
    secondary = Color(0xFF24599B), onSecondary = Color.White,
    secondaryContainer = Color(0xFFD5E4FD), onSecondaryContainer = Color(0xFF0B3664),
    background = Color.White, onBackground = Color(0xFF171B23),
    surface = Color.White, onSurface = Color(0xFF171B23), onSurfaceVariant = Color(0xFF424754),
    surfaceContainerLow = Color(0xFFF3F6FC), surfaceContainer = Color(0xFFECF1FA),
    outline = Color(0xFF777D8D), outlineVariant = Color(0xFFC1C8D7),
)

private val BlueDark = darkColorScheme(
    primary = Color(0xFFA8C7FA), onPrimary = Color(0xFF082F67),
    primaryContainer = Color(0xFF1F4175), onPrimaryContainer = Color(0xFFD7E3FF),
    secondary = Color(0xFFACC9F5), onSecondary = Color(0xFF123353),
    secondaryContainer = Color(0xFF233F63), onSecondaryContainer = Color(0xFFD5E4FD),
    background = Color(0xFF111318), onBackground = Color(0xFFE2E5EE),
    surface = Color(0xFF111318), onSurface = Color(0xFFE2E5EE), onSurfaceVariant = Color(0xFFC2C8D5),
    surfaceContainerLow = Color(0xFF1A1E27), surfaceContainer = Color(0xFF212633),
    outline = Color(0xFF8A91A0), outlineVariant = Color(0xFF414753),
)

internal fun ThemePalette.colors(dark: Boolean) = when (this) {
    ThemePalette.PURPLE -> if (dark) PurpleDark else PurpleLight
    ThemePalette.BLUE -> if (dark) BlueDark else BlueLight
}

@Composable
internal fun GeoTheme(palette: ThemePalette, dark: Boolean, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = palette.colors(dark), content = content)
}
