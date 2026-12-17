package app.fakegeo.location

import androidx.compose.ui.geometry.Offset

internal class RoadPath(val line: List<GeoPoint>, val legEnds: IntArray)

internal data class RoadEdit(val index: Int, val insert: Boolean) {
    fun applyTo(waypoints: List<GeoPoint>, point: GeoPoint): List<GeoPoint> {
        if (index !in waypoints.indices) return waypoints
        if (insert) {
            if (waypoints.size >= MaxWaypoints || index == 0 ||
                point.distanceTo(waypoints[index - 1]) <= .25 || point.distanceTo(waypoints[index]) <= .25
            ) return waypoints
            return waypoints.toMutableList().apply { add(index, point) }
        }
        if (point.distanceTo(waypoints[index]) <= .25) return waypoints
        return waypoints.toMutableList().apply { this[index] = point }
    }
}

internal fun RoadPath.editAt(
    waypoints: List<GeoPoint>, tap: Offset, radius: Float, project: (GeoPoint) -> Offset,
): RoadEdit? {
    var closest = radius * radius
    var target: RoadEdit? = null
    waypoints.forEachIndexed { index, point ->
        val distance = (tap - project(point)).getDistanceSquared()
        if (distance < closest) {
            closest = distance
            target = RoadEdit(index, insert = false)
        }
    }
    if (target != null || waypoints.size >= MaxWaypoints) return target

    var endIndex = 0
    var start = project(line.first())
    for (leg in legEnds.indices) {
        while (endIndex < legEnds[leg]) {
            val end = project(line[++endIndex])
            val distance = segmentDistanceSquared(tap, start, end)
            if (distance < closest) {
                closest = distance
                target = RoadEdit(leg + 1, insert = true)
            }
            start = end
        }
    }
    return target
}

private fun segmentDistanceSquared(tap: Offset, start: Offset, end: Offset): Float {
    val delta = end - start
    val length = delta.getDistanceSquared()
    if (length == 0f) return (tap - start).getDistanceSquared()
    val direction = tap - start
    val fraction = ((direction.x * delta.x + direction.y * delta.y) / length).coerceIn(0f, 1f)
    return (tap - (start + delta * fraction)).getDistanceSquared()
}
