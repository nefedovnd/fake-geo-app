package app.fakegeo.location

import android.app.Activity
import android.content.Intent
import android.os.Bundle

internal const val OpenFromLauncher = "app.fakegeo.location.OPEN"

class LauncherActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The visible activity must outlive changes to the enabled launcher entry.
        startActivity(Intent(this, GeoActivity::class.java).setAction(OpenFromLauncher))
        finish()
    }
}
