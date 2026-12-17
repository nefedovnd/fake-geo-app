package app.fakegeo.location

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

class MotionTest {
    @Test
    fun routeFollowsLegsAtRequestedSpeedAndStopsAtTheLastPoint() {
        val start = GeoPoint(0.0, 0.0)
        val corner = start.offset(100.0, 90.0)
        val end = corner.offset(100.0, 0.0)
        val playback = MotionPlayback(MotionPlan.Route(listOf(start, corner, end), 36.0))

        val firstLeg = playback.at(5_000)
        assertEquals(50.0, start.distanceTo(firstLeg.point), .01)
        assertEquals(10f, firstLeg.metersPerSecond, .001f)
        assertEquals(90f, firstLeg.bearing!!, .01f)
        val secondLeg = playback.at(15_000)
        assertEquals(50.0, corner.distanceTo(secondLeg.point), .01)
        assertTrue(secondLeg.point.latitude > corner.latitude)
        val last = playback.at(25_000)
        assertTrue(last.finished)
        assertEquals(end, last.point)
        assertEquals(0f, last.metersPerSecond, 0f)
    }

    @Test
    fun radiusStaysBoundedAndContinuousEvenWhenSamplingLongAfterStart() {
        val origin = GeoPoint(55.7558, 179.9999)
        val playback = MotionPlayback(MotionPlan.Radius(origin, 150, 18.0), Random(42))
        assertEquals(origin, playback.at(0).point)
        for (elapsed in 172_800_000L..173_000_000L step 1_000L) {
            val current = playback.at(elapsed)
            val next = playback.at(elapsed + 500)
            assertTrue(origin.distanceTo(current.point) <= 150.01)
            assertTrue(current.point.distanceTo(next.point) <= 2.51)
            assertFalse(current.finished)
        }
    }

    @Test
    fun routeCrossesTheAntimeridianByTheShortPathAndRejectsDuplicateOnlyRoutes() {
        val first = GeoPoint(0.0, 179.999)
        val last = GeoPoint(0.0, -179.999)
        val playback = MotionPlayback(MotionPlan.Route(listOf(first, last), 36.0))
        val middle = playback.at(playback.durationMillis!! / 2).point
        assertTrue(abs(abs(middle.longitude) - 180) < .0001)
        assertNull(MotionSettings(mode = MotionMode.ROUTE).plan(null, listOf(first, first)))
    }

    @Test
    fun roadRouteUsesRoadGeometryAndTheManualSpeed() {
        val start = GeoPoint(0.0, 0.0)
        val turn = start.offset(200.0, 90.0)
        val end = turn.offset(100.0, 0.0)
        val waypoints = listOf(start, end)
        val geometry = listOf(start, turn, end)
        val settings = MotionSettings(mode = MotionMode.ROUTE, speed = 36.0, routeKind = RouteKind.ROADS)

        assertNull(settings.plan(null, waypoints))
        assertTrue(settings.preview(null, waypoints, null).route.isEmpty())
        assertEquals(geometry, settings.preview(null, waypoints, geometry).route)
        val plan = settings.plan(null, waypoints, RoadPath(geometry, intArrayOf(2))) as MotionPlan.Route
        assertEquals(waypoints, plan.waypoints)
        val playback = MotionPlayback(plan)
        assertEquals(30_000.0, playback.durationMillis!!.toDouble(), 1.0)
        val fix = playback.at(10_000)
        assertEquals(0.0, fix.point.latitude, 1e-8)
        assertEquals(10f, fix.metersPerSecond, .001f)
        assertEquals(waypoints, settings.copy(routeKind = RouteKind.DIRECT).preview(null, waypoints, geometry).route)
    }

    @Test
    fun routeBoundsIncludeAllBendsAndUseOneWorldAcrossTheDateLine() {
        val bounds = listOf(GeoPoint(52.0, 179.1), GeoPoint(51.0, -179.7), GeoPoint(53.0, -179.9)).routeBounds()!!
        assertEquals(51.0, bounds.south, 1e-8)
        assertEquals(53.0, bounds.north, 1e-8)
        assertEquals(179.1, bounds.west, 1e-8)
        assertEquals(180.3, bounds.east, 1e-8)
    }

    @Test
    fun draggingTheBentSecondLegInsertsBeforeItsDestination() {
        val start = GeoPoint(0.0, 0.0)
        val via = GeoPoint(0.0, 2.0)
        val bend = GeoPoint(1.0, 2.0)
        val end = GeoPoint(1.0, 4.0)
        val points = listOf(start, via, end)
        val path = RoadPath(listOf(start, via, bend, end), intArrayOf(1, 3))
        val newVia = GeoPoint(0.5, 2.5)
        val project = { point: GeoPoint -> Offset(point.longitude.toFloat() * 100, point.latitude.toFloat() * 100) }

        val onBend = path.editAt(points, Offset(198f, 50f), 12f, project)!!
        assertEquals(listOf(start, via, newVia, end), onBend.applyTo(points, newVia))
        val onMarker = path.editAt(points, Offset(200f, 3f), 12f, project)!!
        assertEquals(listOf(start, newVia, end), onMarker.applyTo(points, newVia))
        assertNull(path.editAt(points, Offset(100f, 70f), 12f, project))
    }
}
