package app.fakegeo.location

import java.text.NumberFormat
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

internal enum class MotionMode(val label: Int) {
    FIXED(R.string.motion_fixed), RADIUS(R.string.motion_radius), ROUTE(R.string.motion_route),
}

internal const val MaxWaypoints = 128
internal val RadiusMeters = 10..10_000
internal val SpeedKmh = 0.1..300.0
private const val EarthRadius = 6_371_008.8

internal data class MotionSettings(val mode: MotionMode = MotionMode.FIXED, val radius: Int = 100, val speed: Double = 5.0)

internal sealed interface MotionPlan {
    val start: GeoPoint

    data class Fixed(override val start: GeoPoint) : MotionPlan
    data class Radius(override val start: GeoPoint, val meters: Int, val speedKmh: Double) : MotionPlan
    data class Route(val points: List<GeoPoint>, val speedKmh: Double) : MotionPlan {
        override val start get() = points.first()
    }
}

internal fun MotionSettings.plan(point: GeoPoint?, waypoints: List<GeoPoint>): MotionPlan? = when (mode) {
    MotionMode.FIXED -> point?.let { MotionPlan.Fixed(it) }
    MotionMode.RADIUS -> point?.let { MotionPlan.Radius(it, radius, speed) }
    MotionMode.ROUTE -> if (waypoints.size >= 2 && routeMeters(waypoints) > .25) MotionPlan.Route(waypoints, speed) else null
}

internal data class MotionFrame(val point: GeoPoint, val metersPerSecond: Float = 0f, val bearing: Float? = null, val finished: Boolean = false)

internal class MotionPlayback(plan: MotionPlan, random: Random = Random.Default) {
    private val start = plan.start
    private val loops = plan is MotionPlan.Radius
    private val legs = when (plan) {
        is MotionPlan.Fixed -> emptyList()
        is MotionPlan.Radius -> buildList {
            add(start)
            repeat(128) {
                add(start.offset(plan.meters * sqrt(random.nextDouble()), random.nextDouble(360.0)))
            }
            add(start)
        }.legs()
        is MotionPlan.Route -> plan.points.legs()
    }
    private val speed = when (plan) {
        is MotionPlan.Fixed -> 0.0
        is MotionPlan.Radius -> plan.speedKmh / 3.6
        is MotionPlan.Route -> plan.speedKmh / 3.6
    }
    private val length = legs.sumOf { it.meters }
    val durationMillis: Long? = if (plan is MotionPlan.Route) ceil(length / speed * 1_000).toLong() else null

    fun at(elapsedMillis: Long): MotionFrame {
        if (legs.isEmpty()) return MotionFrame(start, finished = durationMillis != null)
        val total = elapsedMillis.coerceAtLeast(0L) * speed / 1_000
        if (!loops && total >= length) return MotionFrame(legs.last().end, finished = true)
        var remaining = if (loops) total % length else total
        for (leg in legs) {
            if (remaining < leg.meters) {
                val point = leg.start.offset(remaining, leg.bearing)
                return MotionFrame(point, speed.toFloat(), point.bearingTo(leg.end).toFloat())
            }
            remaining -= leg.meters
        }
        return MotionFrame(legs.last().end, finished = !loops)
    }
}

private data class Leg(val start: GeoPoint, val end: GeoPoint) {
    val meters = start.distanceTo(end)
    val bearing = start.bearingTo(end)
}

private fun List<GeoPoint>.legs() = zipWithNext(::Leg).filter { it.meters > 1e-6 }

internal fun routeMeters(points: List<GeoPoint>): Double = points.zipWithNext().sumOf { (a, b) -> a.distanceTo(b) }

internal fun GeoPoint.distanceTo(other: GeoPoint): Double {
    val from = Math.toRadians(latitude)
    val to = Math.toRadians(other.latitude)
    val lon = Math.toRadians(wrapLongitude(other.longitude - longitude))
    val latPart = sin((to - from) / 2)
    val lonPart = sin(lon / 2)
    val haversine = latPart * latPart + cos(from) * cos(to) * lonPart * lonPart
    return 2 * EarthRadius * asin(sqrt(haversine.coerceIn(0.0, 1.0)))
}

internal fun GeoPoint.bearingTo(other: GeoPoint): Double {
    val from = Math.toRadians(latitude)
    val to = Math.toRadians(other.latitude)
    val lon = Math.toRadians(wrapLongitude(other.longitude - longitude))
    val y = sin(lon) * cos(to)
    val x = cos(from) * sin(to) - sin(from) * cos(to) * cos(lon)
    return (Math.toDegrees(atan2(y, x)) + 360) % 360
}

internal fun GeoPoint.offset(meters: Double, bearing: Double): GeoPoint {
    if (meters == 0.0) return this
    val lat = Math.toRadians(latitude)
    val lon = Math.toRadians(longitude)
    val heading = Math.toRadians(bearing)
    val arc = meters / EarthRadius
    val newLat = asin((sin(lat) * cos(arc) + cos(lat) * sin(arc) * cos(heading)).coerceIn(-1.0, 1.0))
    val newLon = lon + atan2(sin(heading) * sin(arc) * cos(lat), cos(arc) - sin(lat) * sin(newLat))
    return GeoPoint(Math.toDegrees(newLat), wrapLongitude(Math.toDegrees(newLon)))
}

internal data class MotionPreview(val waypoints: List<GeoPoint> = emptyList(), val boundary: List<GeoPoint> = emptyList()) {
    val route = buildList {
        waypoints.firstOrNull()?.let { add(it) }
        for ((start, end) in waypoints.zipWithNext()) {
            val length = start.distanceTo(end)
            val segments = ceil(length / 200_000).toInt()
            if (segments > 1) {
                val bearing = start.bearingTo(end)
                for (index in 1 until segments) add(start.offset(length * index / segments, bearing))
            }
            add(end)
        }
    }
}

internal fun MotionSettings.preview(point: GeoPoint?, route: List<GeoPoint>) = when (mode) {
    MotionMode.FIXED -> MotionPreview()
    MotionMode.RADIUS -> MotionPreview(boundary = point?.let { center ->
        (0 until 360 step 8).map { center.offset(radius.toDouble(), it.toDouble()) }
    }.orEmpty())
    MotionMode.ROUTE -> MotionPreview(waypoints = route)
}

internal fun motionNumber(value: Double): String = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 }.format(value)
