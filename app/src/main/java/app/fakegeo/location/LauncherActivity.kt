package app.fakegeo.location

import android.app.Activity
import android.content.Intent
import android.os.Bundle

class LauncherActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The visible activity must outlive changes to the enabled launcher entry.
        startActivity(Intent(this, GeoActivity::class.java))
        finish()
    }
}
