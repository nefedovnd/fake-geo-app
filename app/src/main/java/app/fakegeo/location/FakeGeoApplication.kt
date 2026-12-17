package app.fakegeo.location

import android.app.Application
import android.content.res.Configuration

class FakeGeoApplication : Application() {
    private var systemIsDark = false

    override fun onCreate() {
        super.onCreate()
        systemIsDark = resources.configuration.isNightMode
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val dark = newConfig.isNightMode
        if (systemIsDark == dark) return
        systemIsDark = dark
        val appearance = getSharedPreferences(PreferencesFile, MODE_PRIVATE).readAppearance()
        if (appearance.mode == ThemeMode.SYSTEM) updateLauncherIcon(appearance, systemIsDark = dark)
    }
}
