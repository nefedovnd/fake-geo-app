package app.fakegeo.location

import java.util.Locale
import kotlin.math.round

internal data class GeoPoint(val latitude: Double, val longitude: Double) {
    init {
        require(latitude in -90.0..90.0 && longitude in -180.0..180.0)
    }

    fun formatted() = "${formatCoordinate(latitude)}, ${formatCoordinate(longitude)}"

    fun rounded() = GeoPoint(
        round(latitude * 1_000_000) / 1_000_000,
        round(longitude * 1_000_000) / 1_000_000,
    )

    companion object {
        fun checked(latitude: Double, longitude: Double): GeoPoint? =
            if (latitude in -90.0..90.0 && longitude in -180.0..180.0) GeoPoint(latitude, longitude) else null
    }
}

internal data class MapFocus(val point: GeoPoint, val revision: Int)

private val CoordinatePattern = Regex("[+-]?(?:[0-9]+(?:[.,][0-9]*)?|[.,][0-9]+)")

internal fun parseCoordinate(text: String, limit: Int): Double? {
    val value = text.trim().replace('−', '-')
    if (!CoordinatePattern.matches(value)) return null
    return value.replace(',', '.').toDoubleOrNull()?.takeIf { it in -limit.toDouble()..limit.toDouble() }
}

internal fun formatCoordinate(value: Double): String = String.format(Locale.ROOT, "%.6f", value)

internal fun wrapLongitude(value: Double): Double = ((value + 180) % 360 + 360) % 360 - 180
