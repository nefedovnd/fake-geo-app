package app.fakegeo.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import androidx.core.location.LocationCompat
import androidx.core.location.LocationManagerCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

internal enum class DeviceLocationState(val message: Int? = null) {
    IDLE,
    SEARCHING(R.string.finding_device_location),
    NEEDS_PERMISSION(R.string.device_location_permission),
    DISABLED(R.string.enable_location),
    UNAVAILABLE(R.string.device_location_unavailable),
    BEFORE_MOCK(R.string.device_location_before_mock),
    MOCK_ACTIVE(R.string.device_location_mock_active),
}

internal fun Context.hasDeviceLocationPermission(): Boolean =
    checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

@SuppressLint("MissingPermission")
internal suspend fun Context.readDeviceLocation(): GeoPoint? {
    if (!hasDeviceLocationPermission()) return null
    val manager = getSystemService(LocationManager::class.java)
    if (!manager.isLocationEnabled) return null
    val precise = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    val supported = manager.allProviders
    val providers = listOf("fused", LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
        .filter { it in supported && manager.isProviderEnabled(it) && (precise || it != LocationManager.GPS_PROVIDER) }
    if (providers.isEmpty()) return null

    val executor = ContextCompat.getMainExecutor(this)
    return withTimeoutOrNull(12_000L) {
        suspendCancellableCoroutine { result ->
            val requests = providers.associateWith { CancellationSignal() }
            result.invokeOnCancellation { requests.values.forEach(CancellationSignal::cancel) }
            var pending = requests.size
            fun complete(location: Location?) {
                if (!result.isActive) return
                val point = location?.takeUnless(LocationCompat::isMock)?.let {
                    GeoPoint.checked(it.latitude, it.longitude)?.rounded()
                }
                pending--
                if (point != null || pending == 0) {
                    requests.values.forEach(CancellationSignal::cancel)
                    result.resume(point)
                }
            }
            for ((provider, signal) in requests) {
                if (!result.isActive) break
                try {
                    LocationManagerCompat.getCurrentLocation(manager, provider, signal, executor, ::complete)
                } catch (_: IllegalArgumentException) {
                    complete(null)
                } catch (_: SecurityException) {
                    complete(null)
                }
            }
        }
    }
}
