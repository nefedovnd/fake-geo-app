package app.fakegeo.location

import android.app.AppOpsManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.location.Location
import android.location.LocationManager
import android.location.provider.ProviderProperties
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class MockStatus {
    IDLE, STARTING, ACTIVE, STOPPING, SETUP_REQUIRED, LOCATION_DISABLED, FAILED, STOP_FAILED;

    val locksPoint: Boolean get() = this == STARTING || this == ACTIVE || this == STOPPING
}

@Suppress("DEPRECATION")
internal fun Context.canMockLocation(): Boolean {
    val appOps = getSystemService(AppOpsManager::class.java)
    return appOps.checkOpNoThrow(AppOpsManager.OPSTR_MOCK_LOCATION, Process.myUid(), packageName) ==
        AppOpsManager.MODE_ALLOWED
}

internal class MockLocationService : Service() {
    private val manager by lazy { getSystemService(LocationManager::class.java) }
    private val handler = Handler(Looper.getMainLooper())
    private val registeredProviders = mutableListOf<String>()
    private var point: GeoPoint? = null
    private val refresh = Runnable {
        point?.let { publish(it) }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == StopAction) {
            state.value = MockStatus.STOPPING
            finish(MockStatus.IDLE)
            return START_NOT_STICKY
        }

        val requested = intent?.let {
            GeoPoint.checked(it.getDoubleExtra(Latitude, Double.NaN), it.getDoubleExtra(Longitude, Double.NaN))
        }
        if (requested == null) {
            finish(MockStatus.FAILED)
            return START_NOT_STICKY
        }

        try {
            startForeground(NotificationId, notification(requested))
            when {
                !canMockLocation() -> finish(MockStatus.SETUP_REQUIRED)
                !manager.isLocationEnabled -> finish(MockStatus.LOCATION_DISABLED)
                else -> {
                    if (registeredProviders.isEmpty()) registerProviders()
                    point = requested
                    publish(requested)
                }
            }
        } catch (_: SecurityException) {
            finish(if (canMockLocation()) MockStatus.FAILED else MockStatus.SETUP_REQUIRED)
        } catch (_: RuntimeException) {
            finish(MockStatus.FAILED)
        }
        return START_NOT_STICKY
    }

    @Suppress("DEPRECATION")
    private fun registerProviders() {
        val existing = manager.allProviders
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, "fused")
        providers.filter { it == LocationManager.GPS_PROVIDER || it in existing }.forEach { provider ->
            manager.addTestProvider(
                provider,
                provider == LocationManager.NETWORK_PROVIDER,
                provider == LocationManager.GPS_PROVIDER,
                false, false, true, true, true,
                ProviderProperties.POWER_USAGE_LOW, ProviderProperties.ACCURACY_FINE,
            )
            registeredProviders.add(provider)
            manager.setTestProviderEnabled(provider, true)
        }
    }

    private fun publish(point: GeoPoint) {
        handler.removeCallbacks(refresh)
        try {
            if (!manager.isLocationEnabled) {
                finish(MockStatus.LOCATION_DISABLED)
                return
            }
            if (!canMockLocation()) {
                finish(MockStatus.SETUP_REQUIRED)
                return
            }
            val time = System.currentTimeMillis()
            val elapsed = SystemClock.elapsedRealtimeNanos()
            registeredProviders.forEach { provider ->
                val location = Location(provider).apply {
                    latitude = point.latitude
                    longitude = point.longitude
                    accuracy = 3f
                    speed = 0f
                    this.time = time
                    elapsedRealtimeNanos = elapsed
                }
                manager.setTestProviderLocation(provider, location)
            }
            state.value = MockStatus.ACTIVE
            handler.postDelayed(refresh, 1_000L)
        } catch (_: SecurityException) {
            finish(if (canMockLocation()) MockStatus.FAILED else MockStatus.SETUP_REQUIRED)
        } catch (_: RuntimeException) {
            finish(MockStatus.FAILED)
        }
    }

    private fun clearProviders(): Boolean {
        point = null
        handler.removeCallbacks(refresh)
        var cleared = true
        registeredProviders.asReversed().forEach { provider ->
            try {
                manager.removeTestProvider(provider)
            } catch (_: IllegalArgumentException) {
                // This provider has already been removed by Android.
            } catch (_: SecurityException) {
                cleared = false
            }
        }
        registeredProviders.clear()
        return cleared
    }

    private fun finish(result: MockStatus) {
        state.value = if (!clearProviders() && result == MockStatus.IDLE) MockStatus.STOP_FAILED else result
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        val cleared = clearProviders()
        if (state.value.locksPoint) state.value = if (cleared) MockStatus.IDLE else MockStatus.STOP_FAILED
        super.onDestroy()
    }

    private fun notification(point: GeoPoint): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(Channel, getString(R.string.service_channel), NotificationManager.IMPORTANCE_LOW)
        )
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), flags)
        val stop = PendingIntent.getService(
            this, 1, Intent(this, MockLocationService::class.java).setAction(StopAction), flags,
        )
        return Notification.Builder(this, Channel)
            .setSmallIcon(R.drawable.ic_target)
            .setContentTitle(getString(R.string.notification_active))
            .setContentText(point.formatted())
            .setContentIntent(open)
            .setVisibility(Notification.VISIBILITY_SECRET)
            .setShowWhen(false)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.notification_stop), stop).build())
            .build()
    }

    companion object {
        private const val Channel = "mock_location"
        private const val StartAction = "app.fakegeo.location.START"
        private const val StopAction = "app.fakegeo.location.STOP"
        private const val Latitude = "latitude"
        private const val Longitude = "longitude"
        private const val NotificationId = 1
        private val state = MutableStateFlow(MockStatus.IDLE)
        val status = state.asStateFlow()

        fun start(context: Context, point: GeoPoint) {
            if (state.value.locksPoint) return
            state.value = MockStatus.STARTING
            try {
                context.startForegroundService(
                    Intent(context, MockLocationService::class.java).setAction(StartAction)
                        .putExtra(Latitude, point.latitude).putExtra(Longitude, point.longitude)
                )
            } catch (_: RuntimeException) {
                state.value = MockStatus.FAILED
            }
        }

        fun stop(context: Context) {
            if (state.value != MockStatus.ACTIVE) return
            state.value = MockStatus.STOPPING
            if (!context.stopService(Intent(context, MockLocationService::class.java))) {
                state.value = MockStatus.IDLE
            }
        }
    }
}
