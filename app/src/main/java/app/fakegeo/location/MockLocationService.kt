package app.fakegeo.location

import android.app.AlarmManager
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

internal data class MockSession(
    val status: MockStatus,
    val endsAt: Long? = null,
    val point: GeoPoint? = null,
    val devicePoint: GeoPoint? = null,
)

internal const val MaxMockMinutes = 1_440

@Suppress("DEPRECATION")
internal fun Context.canMockLocation(): Boolean {
    val appOps = getSystemService(AppOpsManager::class.java)
    return appOps.checkOpNoThrow(AppOpsManager.OPSTR_MOCK_LOCATION, Process.myUid(), packageName) ==
        AppOpsManager.MODE_ALLOWED
}

internal class MockLocationService : Service() {
    private val manager by lazy { getSystemService(LocationManager::class.java) }
    private val alarms by lazy { getSystemService(AlarmManager::class.java) }
    private val handler = Handler(Looper.getMainLooper())
    private val registeredProviders = mutableListOf<String>()
    private var point: GeoPoint? = null
    private var endsAt: Long? = null
    private var expiryAlarm: PendingIntent? = null
    private val refresh = Runnable {
        point?.let { publish(it) }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) {
            finish(MockStatus.FAILED)
            return START_NOT_STICKY
        }
        if (intent.action == StopAction || intent.action == ExpireAction) {
            val expires = intent.action == ExpireAction
            if (!expires || endsAt == intent.getLongExtra(Deadline, -1)) {
                state.value = state.value.copy(status = MockStatus.STOPPING)
                finish(MockStatus.IDLE)
            } else if (point == null) {
                stopSelf(startId)
            }
            return START_NOT_STICKY
        }

        val requested = GeoPoint.checked(
            intent.getDoubleExtra(Latitude, Double.NaN), intent.getDoubleExtra(Longitude, Double.NaN),
        )
        if (requested == null) {
            finish(MockStatus.FAILED)
            return START_NOT_STICKY
        }

        try {
            val minutes = intent.getIntExtra(Minutes, 0).coerceIn(0, MaxMockMinutes)
            endsAt = minutes.takeIf { it > 0 }?.let { SystemClock.elapsedRealtime() + it * 60_000L }
            startForeground(NotificationId, notification(requested))
            when {
                !canMockLocation() -> finish(MockStatus.SETUP_REQUIRED)
                !manager.isLocationEnabled -> finish(MockStatus.LOCATION_DISABLED)
                else -> {
                    if (registeredProviders.isEmpty()) registerProviders()
                    point = requested
                    endsAt?.let(::scheduleExpiry)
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

    private fun scheduleExpiry(deadline: Long) {
        val intent = Intent(this, MockLocationService::class.java).setAction(ExpireAction)
            .putExtra(Deadline, deadline)
        val alarm = PendingIntent.getService(this, 2, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        expiryAlarm = alarm
        alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, deadline, alarm)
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
            if (endsAt?.let { SystemClock.elapsedRealtime() >= it } == true) {
                finish(MockStatus.IDLE)
                return
            }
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
            state.value = MockSession(MockStatus.ACTIVE, endsAt, point, state.value.devicePoint)
            val delay = endsAt?.let { (it - SystemClock.elapsedRealtime()).coerceIn(0L, 1_000L) } ?: 1_000L
            handler.postDelayed(refresh, delay)
        } catch (_: SecurityException) {
            finish(if (canMockLocation()) MockStatus.FAILED else MockStatus.SETUP_REQUIRED)
        } catch (_: RuntimeException) {
            finish(MockStatus.FAILED)
        }
    }

    private fun clearProviders(): Boolean {
        point = null
        endsAt = null
        handler.removeCallbacks(refresh)
        expiryAlarm?.let(alarms::cancel)
        expiryAlarm = null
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
        val cleared = clearProviders()
        state.value = MockSession(if (!cleared && result == MockStatus.IDLE) MockStatus.STOP_FAILED else result)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        val cleared = clearProviders()
        if (state.value.status.locksPoint) {
            state.value = MockSession(if (cleared) MockStatus.IDLE else MockStatus.STOP_FAILED)
        }
        super.onDestroy()
    }

    private fun notification(point: GeoPoint): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(Channel, getString(R.string.service_channel), NotificationManager.IMPORTANCE_LOW)
        )
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(this, 0, Intent(this, GeoActivity::class.java), flags)
        val stop = PendingIntent.getService(
            this, 1, Intent(this, MockLocationService::class.java).setAction(StopAction), flags,
        )
        val builder = Notification.Builder(this, Channel)
            .setSmallIcon(R.drawable.ic_target)
            .setContentTitle(getString(R.string.notification_active))
            .setContentText(point.formatted())
            .setContentIntent(open)
            .setVisibility(Notification.VISIBILITY_SECRET)
            .setShowWhen(false)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.notification_stop), stop).build())
        endsAt?.let { deadline ->
            builder.setWhen(System.currentTimeMillis() + deadline - SystemClock.elapsedRealtime())
                .setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true)
        }
        return builder.build()
    }

    companion object {
        private const val Channel = "mock_location"
        private const val StartAction = "app.fakegeo.location.START"
        private const val StopAction = "app.fakegeo.location.STOP"
        private const val ExpireAction = "app.fakegeo.location.EXPIRE"
        private const val Latitude = "latitude"
        private const val Longitude = "longitude"
        private const val Minutes = "minutes"
        private const val Deadline = "deadline"
        private const val NotificationId = 1
        private val state = MutableStateFlow(MockSession(MockStatus.IDLE))
        val session = state.asStateFlow()

        fun start(context: Context, point: GeoPoint, minutes: Int, devicePoint: GeoPoint?) {
            if (state.value.status.locksPoint) return
            state.value = MockSession(MockStatus.STARTING, point = point, devicePoint = devicePoint)
            try {
                context.startForegroundService(
                    Intent(context, MockLocationService::class.java).setAction(StartAction)
                        .putExtra(Latitude, point.latitude).putExtra(Longitude, point.longitude).putExtra(Minutes, minutes)
                )
            } catch (_: RuntimeException) {
                state.value = MockSession(MockStatus.FAILED)
            }
        }

        fun stop(context: Context) {
            if (state.value.status != MockStatus.ACTIVE) return
            state.value = state.value.copy(status = MockStatus.STOPPING)
            if (!context.stopService(Intent(context, MockLocationService::class.java))) {
                state.value = MockSession(MockStatus.IDLE)
            }
        }
    }
}
