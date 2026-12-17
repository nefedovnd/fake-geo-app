package app.fakegeo.location

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.min

private data class Camera(val latitude: Double, val longitude: Double, val zoom: Float = 1f) {
    fun scale(width: Float, height: Float) = min(width / 300f, height / 150f) * zoom

    fun transform(pan: Offset, factor: Float, anchor: Offset, width: Float, height: Float, maxZoom: Float): Camera {
        val nextZoom = (zoom * factor).coerceIn(MinZoom, maxZoom)
        val before = scale(width, height)
        val after = before * nextZoom / zoom
        val x = anchor.x - width / 2
        val y = anchor.y - height / 2
        return Camera(
            latitude = (latitude - y / before + (y + pan.y) / after).coerceIn(-90.0, 90.0),
            longitude = wrapLongitude(longitude + x / before - (x + pan.x) / after),
            zoom = nextZoom,
        )
    }

    fun selectedAt(tap: Offset, width: Float, height: Float): GeoPoint? {
        val scale = scale(width, height)
        return GeoPoint.checked(
            latitude - (tap.y - height / 2) / scale,
            wrapLongitude(longitude + (tap.x - width / 2) / scale),
        )?.rounded()
    }

    fun project(point: GeoPoint, origin: Offset, scale: Float) = Offset(
        origin.x + (wrapLongitude(point.longitude - longitude) * scale).toFloat(),
        origin.y + ((latitude - point.latitude) * scale).toFloat(),
    )

    fun projectPath(points: List<GeoPoint>, origin: Offset, scale: Float, world: Int, closed: Boolean): Path {
        var previousLongitude = longitude
        return Path().apply {
            points.forEachIndexed { index, point ->
                previousLongitude += wrapLongitude(point.longitude - previousLongitude)
                val x = origin.x + ((previousLongitude - longitude + 360 * world) * scale).toFloat()
                val y = origin.y + ((latitude - point.latitude) * scale).toFloat()
                if (index == 0) moveTo(x, y) else lineTo(x, y)
            }
            if (closed) close()
        }
    }
}

private const val MinZoom = .8f
private const val MaxZoom = 48f
private const val MaxRouteZoom = 750_000f
internal val DeviceMarkerColor = Color(0xFF3789EF)
private val CameraSaver = listSaver<Camera, Double>(
    save = { listOf(it.latitude, it.longitude, it.zoom.toDouble()) },
    restore = { Camera(it[0], it[1], it[2].toFloat()) },
)

@Composable
internal fun WorldMap(
    point: GeoPoint?,
    devicePoint: GeoPoint?,
    active: Boolean,
    pointEditable: Boolean,
    focus: MapFocus?,
    preview: MotionPreview,
    roadBounds: RouteBounds?,
    dark: Boolean,
    palette: ThemePalette,
    onPoint: (GeoPoint) -> Unit,
    locate: () -> Unit,
    locating: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current.applicationContext
    val land by produceState<Path?>(null, context) {
        value = withContext(Dispatchers.IO) { readLand(context) }
    }
    var camera by rememberSaveable(stateSaver = CameraSaver) {
        val initial = focus?.point ?: point ?: devicePoint
        mutableStateOf(Camera((initial?.latitude ?: 0.0) / 2, initial?.longitude ?: 0.0))
    }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    val zoomLimit = if (roadBounds != null || camera.zoom > MaxZoom) MaxRouteZoom else MaxZoom
    LaunchedEffect(focus) {
        focus?.point?.let { camera = camera.copy(latitude = it.latitude, longitude = it.longitude) }
    }
    val mapLabel = stringResource(R.string.map_label)
    val colors = MaterialTheme.colorScheme
    val ink = when {
        palette == ThemePalette.BLUE -> colors.onPrimaryContainer
        dark -> Color(0xFFF9F2FF)
        else -> Color(0xFF452F69)
    }
    val landColor = when {
        palette == ThemePalette.BLUE -> colors.primary
        dark -> Color(0xFFBDA9E8)
        else -> Color(0xFF8066B0)
    }
    val markerColor = if (active) colors.secondary else ink
    val background = when {
        palette == ThemePalette.BLUE -> listOf(colors.primaryContainer, lerp(colors.primaryContainer, colors.primary, .22f))
        dark -> listOf(Color(0xFF37245C), Color(0xFF695098))
        else -> listOf(Color(0xFFE9DDFB), Color(0xFFCFC0EE))
    }

    Box(modifier.clip(RoundedCornerShape(32.dp)).background(Brush.linearGradient(background)).onSizeChanged { viewport = it }) {
        Canvas(
            Modifier.fillMaxSize()
                .semantics { contentDescription = mapLabel }
                .pointerInput(pointEditable, onPoint) {
                    if (pointEditable) detectTapGestures { tap ->
                        camera.selectedAt(tap, size.width.toFloat(), size.height.toFloat())?.let(onPoint)
                    }
                }
                .pointerInput(zoomLimit) {
                    detectTransformGestures { anchor, pan, zoom, _ ->
                        camera = camera.transform(pan, zoom, anchor, size.width.toFloat(), size.height.toFloat(), zoomLimit)
                    }
                }
        ) {
            val scale = camera.scale(size.width, size.height)
            val mapTop = center.y + ((camera.latitude - 90) * scale).toFloat()
            val mapBottom = center.y + ((camera.latitude + 90) * scale).toFloat()
            val grid = ink.copy(alpha = .16f)
            val gridStep = when {
                camera.zoom >= 18f -> 2
                camera.zoom >= 6f -> 5
                camera.zoom >= 2.5f -> 15
                else -> 30
            }
            clipRect {
                land?.let { landPath ->
                    for (wrap in -1..1) {
                        val originX = center.x - ((camera.longitude - wrap * 360) * scale).toFloat()
                        val originY = center.y + (camera.latitude * scale).toFloat()
                        withTransform({
                            translate(originX, originY)
                            scale(scale, scale, Offset.Zero)
                        }) {
                            drawPath(landPath, landColor.copy(alpha = .38f))
                        }
                    }
                }
                for (latitude in -90..90 step gridStep) {
                    val y = center.y + ((camera.latitude - latitude) * scale).toFloat()
                    if (y in 0f..size.height) drawLine(grid, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                }
                for (longitude in -360..360 step gridStep) {
                    val x = center.x + ((longitude - camera.longitude) * scale).toFloat()
                    if (x in 0f..size.width) drawLine(grid, Offset(x, mapTop), Offset(x, mapBottom), 1.dp.toPx())
                }
                for (world in -1..1) {
                    if (preview.boundary.isNotEmpty()) {
                        val area = camera.projectPath(preview.boundary, center, scale, world, closed = true)
                        drawPath(area, colors.primary.copy(alpha = .20f))
                        drawPath(area, colors.primary, style = Stroke(1.5.dp.toPx()))
                    }
                    if (preview.route.size >= 2) {
                        val path = camera.projectPath(preview.route, center, scale, world, closed = false)
                        drawPath(path, colors.surface, style = Stroke(6.dp.toPx(), cap = StrokeCap.Round))
                        drawPath(path, colors.primary, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
                    }
                }
                preview.waypoints.forEach { drawCircle(colors.primary, 4.dp.toPx(), camera.project(it, center, scale)) }
                if (point != null) {
                    val marker = camera.project(point, center, scale)
                    drawCircle(markerColor.copy(alpha = .19f), 19.dp.toPx(), marker)
                    drawCircle(markerColor, 10.dp.toPx(), marker, style = Stroke(2.dp.toPx()))
                    drawCircle(markerColor, 4.dp.toPx(), marker)
                }
                if (devicePoint != null && devicePoint != point) {
                    val marker = camera.project(devicePoint, center, scale)
                    drawCircle(Color.White, 7.dp.toPx(), marker)
                    drawCircle(DeviceMarkerColor, 5.dp.toPx(), marker)
                }
            }
        }

        Text(
            mapLabel,
            Modifier.align(Alignment.TopStart).padding(14.dp)
                .background(MaterialTheme.colorScheme.surfaceContainer, CircleShape).padding(horizontal = 12.dp, vertical = 7.dp),
            color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.labelMedium,
        )
        if (roadBounds != null) {
            MapModeButton(R.string.route_fit, onClick = {
                val width = viewport.width.toFloat()
                val height = viewport.height.toFloat()
                val baseScale = Camera(0.0, 0.0).scale(width, height)
                if (baseScale > 0) {
                    val widthScale = width * .74 / (roadBounds.east - roadBounds.west).coerceAtLeast(.000001)
                    val heightScale = height * .74 / (roadBounds.north - roadBounds.south).coerceAtLeast(.000001)
                    camera = Camera(
                        (roadBounds.north + roadBounds.south) / 2,
                        wrapLongitude((roadBounds.east + roadBounds.west) / 2),
                        (minOf(widthScale, heightScale) / baseScale).toFloat().coerceIn(MinZoom, MaxRouteZoom),
                    )
                }
            }, modifier = Modifier.align(Alignment.TopStart).padding(start = 10.dp, top = 50.dp))
        }
        MapControls(
            zoomIn = {
                camera = camera.copy(zoom = (camera.zoom * 1.65f).coerceAtMost(zoomLimit))
            },
            zoomOut = {
                camera = camera.copy(zoom = (camera.zoom / 1.65f).coerceAtLeast(MinZoom))
            },
            locate = locate,
            canZoomIn = camera.zoom < zoomLimit,
            canZoomOut = camera.zoom > MinZoom,
            canLocate = !locating,
            modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp),
        )
    }
}

@Composable
internal fun MapControls(
    zoomIn: () -> Unit,
    zoomOut: () -> Unit,
    locate: () -> Unit,
    canZoomIn: Boolean,
    canZoomOut: Boolean,
    canLocate: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        MapButton(R.string.zoom_in, canZoomIn, zoomIn) { ZoomMark(plus = true) }
        MapButton(R.string.zoom_out, canZoomOut, zoomOut) { ZoomMark(plus = false) }
        MapButton(R.string.my_location, canLocate, locate) {
            Icon(painterResource(R.drawable.ic_target), null, Modifier.size(19.dp))
        }
    }
}

@Composable
private fun MapButton(label: Int, enabled: Boolean, action: () -> Unit, content: @Composable () -> Unit) {
    val description = stringResource(label)
    val colors = MaterialTheme.colorScheme
    IconButton(
        onClick = action, enabled = enabled,
        modifier = Modifier.size(48.dp).semantics { contentDescription = description },
        colors = IconButtonDefaults.filledIconButtonColors(
            containerColor = colors.surfaceContainer, contentColor = colors.primary,
            disabledContainerColor = colors.surfaceContainer.copy(alpha = .78f),
            disabledContentColor = colors.onSurface.copy(alpha = .38f),
        ),
        content = content,
    )
}

@Composable
private fun ZoomMark(plus: Boolean) {
    val ink = androidx.compose.material3.LocalContentColor.current
    Canvas(Modifier.size(18.dp)) {
        val start = 3.dp.toPx()
        val end = size.width - start
        drawLine(ink, Offset(start, center.y), Offset(end, center.y), 2.dp.toPx(), StrokeCap.Round)
        if (plus) drawLine(ink, Offset(center.x, start), Offset(center.x, end), 2.dp.toPx(), StrokeCap.Round)
    }
}

private fun readLand(context: Context): Path {
    val source = context.assets.open("world-land.geojson").bufferedReader().use { it.readText() }
    val features = JSONObject(source).getJSONArray("features")
    val path = Path().apply { fillType = PathFillType.EvenOdd }
    for (index in 0 until features.length()) {
        val geometry = features.getJSONObject(index).getJSONObject("geometry")
        val coordinates = geometry.getJSONArray("coordinates")
        when (geometry.getString("type")) {
            "Polygon" -> path.addPolygon(coordinates)
            "MultiPolygon" -> for (part in 0 until coordinates.length()) {
                path.addPolygon(coordinates.getJSONArray(part))
            }
        }
    }
    return path
}

private fun Path.addPolygon(rings: JSONArray) {
    for (ringIndex in 0 until rings.length()) {
        val ring = rings.getJSONArray(ringIndex)
        for (pointIndex in 0 until ring.length()) {
            val point = ring.getJSONArray(pointIndex)
            val longitude = point.getDouble(0).toFloat()
            val latitude = -point.getDouble(1).toFloat()
            if (pointIndex == 0) moveTo(longitude, latitude) else lineTo(longitude, latitude)
        }
        close()
    }
}
