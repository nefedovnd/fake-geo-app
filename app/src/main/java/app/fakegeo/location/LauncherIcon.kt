package app.fakegeo.location

import android.app.Activity
import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import android.os.Build
import androidx.core.graphics.drawable.toBitmap

private enum class LauncherIcon(val alias: String, val palette: ThemePalette, val mode: ThemeMode, val resource: Int) {
    PURPLE_SYSTEM("MainActivity", ThemePalette.PURPLE, ThemeMode.SYSTEM, R.mipmap.ic_launcher),
    PURPLE_LIGHT("PurpleLightLauncher", ThemePalette.PURPLE, ThemeMode.LIGHT, R.mipmap.ic_launcher_purple_light),
    PURPLE_DARK("PurpleDarkLauncher", ThemePalette.PURPLE, ThemeMode.DARK, R.mipmap.ic_launcher_purple_dark),
    BLUE_SYSTEM("BlueSystemLauncher", ThemePalette.BLUE, ThemeMode.SYSTEM, R.mipmap.ic_launcher_blue),
    BLUE_LIGHT("BlueLightLauncher", ThemePalette.BLUE, ThemeMode.LIGHT, R.mipmap.ic_launcher_blue_light),
    BLUE_DARK("BlueDarkLauncher", ThemePalette.BLUE, ThemeMode.DARK, R.mipmap.ic_launcher_blue_dark),
}

internal val Configuration.isNightMode: Boolean
    get() = (uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

@Suppress("DEPRECATION")
internal fun Activity.updateTaskIcon(appearance: Appearance, systemIsDark: Boolean = resources.configuration.isNightMode) {
    val mode = if (appearance.mode.usesDarkColors(systemIsDark)) ThemeMode.DARK else ThemeMode.LIGHT
    val icon = LauncherIcon.entries.first { it.palette == appearance.palette && it.mode == mode }.resource
    val drawable = getDrawable(icon) ?: return
    val size = getSystemService(ActivityManager::class.java).launcherLargeIconSize
    val bitmap = drawable.toBitmap(size, size)
    val background = (drawable as? AdaptiveIconDrawable)?.background as? ColorDrawable
    // Some Recents implementations load task bitmaps but ignore task icon resource IDs.
    setTaskDescription(ActivityManager.TaskDescription(getString(R.string.app_name), bitmap, background?.color ?: 0))
}

internal fun Context.updateLauncherIcon(appearance: Appearance, systemIsDark: Boolean = resources.configuration.isNightMode) {
    val manager = packageManager
    // Choose a different launcher entry in system night mode because some launchers cache the daytime icon.
    val mode = if (appearance.mode == ThemeMode.SYSTEM && systemIsDark) ThemeMode.DARK else appearance.mode
    val selected = LauncherIcon.entries.first { it.palette == appearance.palette && it.mode == mode }
    val changes = (listOf(selected) + LauncherIcon.entries.filter { it != selected }).mapNotNull { icon ->
        val component = ComponentName(packageName, "$packageName.${icon.alias}")
        val enabled = when (manager.getComponentEnabledSetting(component)) {
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> icon == LauncherIcon.PURPLE_SYSTEM
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
            else -> false
        }
        val shouldEnable = icon == selected
        if (enabled == shouldEnable) return@mapNotNull null
        component to if (shouldEnable) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
    }
    if (changes.isEmpty()) return

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        manager.setComponentEnabledSettings(changes.map { (component, state) ->
            PackageManager.ComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP)
        })
    } else {
        for ((component, state) in changes) {
            manager.setComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP)
        }
    }
}
