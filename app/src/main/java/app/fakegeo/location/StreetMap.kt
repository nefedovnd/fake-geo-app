package app.fakegeo.location

import android.content.ComponentCallbacks
import android.content.Context
import android.content.res.Configuration
import android.net.ConnectivityManager
import android.net.Network
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon
import kotlin.math.abs

private const val MercatorLatitude = 85.05112878
private const val StreetZoom = 15.5
private const val MinStreetZoom = 1.0
private const val MaxStreetZoom = 20.0
private const val LightStyle = "https://tiles.openfreemap.org/styles/bright"
private const val DarkStyle = "https://tiles.openfreemap.org/styles/fiord"
private const val MarkerSource = "fake-geo-points"
private const val MarkerHalo = "fake-geo-marker-halo"
private const val MarkerCenter = "fake-geo-marker-center"
private const val DeviceMarker = "fake-geo-device-marker"
private const val HouseNumbers = "fake-geo-house-numbers"
private const val MotionSource = "fake-geo-motion"
private const val RadiusFill = "fake-geo-radius-fill"
private const val MotionLine = "fake-geo-motion-line"
private const val MotionLineCasing = "fake-geo-motion-line-casing"
private const val RouteWaypoints = "fake-geo-waypoints"

@Composable
internal fun MapPanel(
    point: GeoPoint?,
    devicePoint: GeoPoint?,
    active: Boolean,
    pointEditable: Boolean,
    focus: MapFocus?,
    preview: MotionPreview,
    roadBounds: RouteBounds?,
    dark: Boolean,
    palette: ThemePalette,
    preferStreetMap: Boolean,
    changeMap: (Boolean) -> Unit,
    onPoint: (GeoPoint) -> Unit,
    locate: () -> Unit,
    locating: Boolean,
    modifier: Modifier = Modifier,
) {
    val online = rememberNetworkAvailable()
    val mapCenter = focus?.point ?: point ?: devicePoint
    val supportsStreetMap = online && (mapCenter == null || abs(mapCenter.latitude) <= MercatorLatitude)
    var failed by remember(online, dark) { mutableStateOf(false) }
    var camera by rememberSaveable { mutableStateOf<CameraPosition?>(null) }
    val showStreets = preferStreetMap && supportsStreetMap && !failed
    LaunchedEffect(focus) {
        if (!showStreets && focus != null) camera = null
    }

    Box(modifier) {
        if (showStreets) {
            StreetMap(
                point, devicePoint, active, pointEditable, focus, preview, roadBounds, dark, camera,
                onCamera = { camera = it },
                onPoint = onPoint,
                onOffline = { changeMap(false) },
                onFailure = { failed = true },
                locate = locate, locating = locating,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            WorldMap(point, devicePoint, active, pointEditable, focus, preview, roadBounds, dark, palette, onPoint = {
                camera = null
                onPoint(it)
            }, locate = locate, locating = locating, modifier = Modifier.fillMaxSize())
            if (supportsStreetMap) {
                MapModeButton(
                    label = if (failed) R.string.map_retry else R.string.map_show_streets,
                    onClick = {
                        failed = false
                        changeMap(true)
                    },
                    modifier = Modifier.align(Alignment.TopEnd).padding(10.dp),
                )
            }
        }
    }
}

@Composable
private fun rememberNetworkAvailable(): Boolean {
    val context = LocalContext.current.applicationContext
    val connectivity = remember(context) { context.getSystemService(ConnectivityManager::class.java) }
    var available by remember(connectivity) { mutableStateOf(connectivity.activeNetwork != null) }
    DisposableEffect(connectivity) {
        var current = connectivity.activeNetwork
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                current = network
                available = true
            }
            override fun onLost(network: Network) {
                if (current == network) {
                    current = null
                    available = false
                }
            }
        }
        connectivity.registerDefaultNetworkCallback(callback, Handler(Looper.getMainLooper()))
        onDispose { connectivity.unregisterNetworkCallback(callback) }
    }
    return available
}

@Composable
private fun StreetMap(
    point: GeoPoint?,
    devicePoint: GeoPoint?,
    active: Boolean,
    pointEditable: Boolean,
    focus: MapFocus?,
    preview: MotionPreview,
    roadBounds: RouteBounds?,
    dark: Boolean,
    savedCamera: CameraPosition?,
    onCamera: (CameraPosition) -> Unit,
    onPoint: (GeoPoint) -> Unit,
    onOffline: () -> Unit,
    onFailure: () -> Unit,
    locate: () -> Unit,
    locating: Boolean,
    modifier: Modifier,
) {
    val context = LocalContext.current
    val fitMargin = with(LocalDensity.current) { 24.dp.roundToPx() }
    val fitControlsPadding = with(LocalDensity.current) { 68.dp.roundToPx() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val accent = MaterialTheme.colorScheme.primary
    val markerInk = if (active) MaterialTheme.colorScheme.secondary else accent
    val markerOutline = MaterialTheme.colorScheme.surface
    val styleUrl = if (dark) DarkStyle else LightStyle
    val mapDescription = stringResource(R.string.map_detailed)
    val latestPoint by rememberUpdatedState(point)
    val latestDevicePoint by rememberUpdatedState(devicePoint)
    val latestFocus by rememberUpdatedState(focus)
    val latestEditable by rememberUpdatedState(pointEditable)
    val latestSelection by rememberUpdatedState(onPoint)
    val latestCamera by rememberUpdatedState(onCamera)
    val latestFailure by rememberUpdatedState(onFailure)
    val mapView = remember(context) {
        MapLibre.getInstance(context)
        val options = MapLibreMapOptions.createFromAttributes(context)
            .textureMode(true).logoEnabled(false).attributionEnabled(false).compassEnabled(false)
        MapView(context, options).apply { onCreate(null) }
    }
    var map by remember(mapView) { mutableStateOf<MapLibreMap?>(null) }
    var style by remember(mapView, styleUrl) { mutableStateOf<Style?>(null) }
    var rendered by remember(mapView) { mutableStateOf(false) }
    var zoom by remember(mapView) { mutableStateOf(savedCamera?.zoom ?: if (point == null) MinStreetZoom else StreetZoom) }
    var handledFocus by remember(mapView) { mutableStateOf(focus) }

    DisposableEffect(mapView, lifecycle) {
        val fail = MapView.OnDidFailLoadingMapListener { latestFailure() }
        val idle = MapView.OnDidBecomeIdleListener { rendered = true }
        mapView.addOnDidFailLoadingMapListener(fail)
        mapView.addOnDidBecomeIdleListener(idle)
        mapView.getMapAsync { ready ->
            ready.setMinZoomPreference(MinStreetZoom)
            ready.setMaxZoomPreference(MaxStreetZoom)
            ready.setPrefetchZoomDelta(0)
            ready.uiSettings.isRotateGesturesEnabled = false
            ready.uiSettings.isTiltGesturesEnabled = false
            val initialPoint = latestFocus?.point ?: latestPoint ?: latestDevicePoint
            ready.cameraPosition = savedCamera ?: CameraPosition.Builder()
                .target(initialPoint?.asLatLng() ?: LatLng(0.0, 0.0))
                .zoom(if (initialPoint == null) MinStreetZoom else StreetZoom)
                .build()
            ready.addOnCameraIdleListener {
                zoom = ready.cameraPosition.zoom
                latestCamera(ready.cameraPosition)
            }
            ready.addOnMapClickListener { position ->
                if (!latestEditable) false else {
                    val selected = GeoPoint.checked(position.latitude, wrapLongitude(position.longitude))
                    selected?.rounded()?.let(latestSelection)
                    selected != null
                }
            }
            map = ready
        }
        mapView.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> view.parent?.requestDisallowInterceptTouchEvent(true)
                MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_UP -> view.parent?.requestDisallowInterceptTouchEvent(false)
            }
            false
        }
        val removeLifecycle = connectMapLifecycle(mapView, lifecycle, context.applicationContext)
        onDispose {
            mapView.removeOnDidFailLoadingMapListener(fail)
            mapView.removeOnDidBecomeIdleListener(idle)
            removeLifecycle()
        }
    }

    LaunchedEffect(map, styleUrl) {
        rendered = false
        map?.setStyle(Style.Builder().fromUri(styleUrl)) { ready ->
            ready.addAddressLabels()
            ready.addMotionLayers()
            ready.addSource(GeoJsonSource(MarkerSource, markerFeatures(latestPoint, latestDevicePoint)))
            val target = Expression.eq(Expression.get("kind"), Expression.literal("target"))
            ready.addLayer(CircleLayer(MarkerHalo, MarkerSource).withFilter(target).withProperties(
                PropertyFactory.circleRadius(16f), PropertyFactory.circleOpacity(.22f),
            ))
            ready.addLayer(CircleLayer(MarkerCenter, MarkerSource).withFilter(target).withProperties(
                PropertyFactory.circleRadius(7f), PropertyFactory.circleStrokeWidth(2.5f),
            ))
            ready.addLayer(CircleLayer(DeviceMarker, MarkerSource)
                .withFilter(Expression.eq(Expression.get("kind"), Expression.literal("device")))
                .withProperties(
                    PropertyFactory.circleRadius(5.5f), PropertyFactory.circleStrokeWidth(2f),
                    PropertyFactory.circleColor(DeviceMarkerColor.toArgb()), PropertyFactory.circleStrokeColor(-1),
                ))
            style = ready
        }
    }
    LaunchedEffect(style, preview, accent, markerOutline) {
        val ready = style ?: return@LaunchedEffect
        ready.getSourceAs<GeoJsonSource>(MotionSource)?.setGeoJson(preview.features())
        ready.getLayerAs<FillLayer>(RadiusFill)?.setProperties(PropertyFactory.fillColor(accent.toArgb()))
        ready.getLayerAs<LineLayer>(MotionLine)?.setProperties(PropertyFactory.lineColor(accent.toArgb()))
        ready.getLayerAs<LineLayer>(MotionLineCasing)?.setProperties(PropertyFactory.lineColor(markerOutline.toArgb()))
        ready.getLayerAs<CircleLayer>(RouteWaypoints)?.setProperties(
            PropertyFactory.circleColor(accent.toArgb()), PropertyFactory.circleStrokeColor(markerOutline.toArgb()),
        )
    }
    LaunchedEffect(styleUrl, rendered) {
        if (!rendered) {
            delay(24_000L)
            if (style == null) latestFailure() else rendered = true
        }
    }
    LaunchedEffect(style, point, devicePoint, accent, markerInk, markerOutline) {
        val ready = style ?: return@LaunchedEffect
        ready.getSourceAs<GeoJsonSource>(MarkerSource)?.setGeoJson(markerFeatures(point, devicePoint))
        ready.getLayerAs<CircleLayer>(MarkerHalo)?.setProperties(PropertyFactory.circleColor(markerInk.toArgb()))
        ready.getLayerAs<CircleLayer>(MarkerCenter)?.setProperties(
            PropertyFactory.circleColor(markerInk.toArgb()), PropertyFactory.circleStrokeColor(markerOutline.toArgb()),
        )
        ready.getLayerAs<SymbolLayer>(HouseNumbers)?.setProperties(
            PropertyFactory.textColor(accent.toArgb()), PropertyFactory.textHaloColor(markerOutline.toArgb()),
        )
    }
    LaunchedEffect(map, focus) {
        val ready = map ?: return@LaunchedEffect
        if (focus != null && focus != handledFocus) {
            handledFocus = focus
            rendered = false
            ready.focusPoint(focus.point)
        }
    }

    Box(modifier.clip(RoundedCornerShape(32.dp)).background(MaterialTheme.colorScheme.surfaceContainerLow)) {
        AndroidView(
            factory = { mapView },
            modifier = Modifier.fillMaxSize().semantics { contentDescription = mapDescription },
        )
        MapModeButton(R.string.map_show_offline, onOffline, Modifier.align(Alignment.TopStart).padding(10.dp))
        if (style != null && roadBounds != null) {
            MapModeButton(R.string.route_fit, onClick = {
                val left = minOf(fitMargin, mapView.width / 4)
                val right = minOf(fitControlsPadding, mapView.width / 4)
                val vertical = minOf(fitControlsPadding, mapView.height / 4)
                if (left > 0 && vertical > 0) map?.fitRoute(roadBounds, intArrayOf(left, vertical, right, vertical))
            }, modifier = Modifier.align(Alignment.TopEnd).padding(10.dp))
        }
        if (style == null || !rendered) {
            Surface(shape = RoundedCornerShape(16.dp), modifier = Modifier.align(Alignment.Center)) {
                Text(stringResource(R.string.map_loading), Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
            }
        }
        if (style != null) {
            MapAttribution(Modifier.align(Alignment.BottomStart).padding(start = 9.dp, end = 66.dp, bottom = 9.dp))
        }
        MapControls(
            zoomIn = { map?.animateCamera(CameraUpdateFactory.zoomIn(), 200) },
            zoomOut = { map?.animateCamera(CameraUpdateFactory.zoomOut(), 200) },
            locate = locate,
            canZoomIn = zoom < MaxStreetZoom,
            canZoomOut = zoom > MinStreetZoom,
            canLocate = !locating,
            modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp),
        )
    }
}

private fun connectMapLifecycle(view: MapView, lifecycle: Lifecycle, application: Context): () -> Unit {
    var started = false
    var resumed = false
    val observer = LifecycleEventObserver { _, event ->
        when (event) {
            Lifecycle.Event.ON_START -> {
                view.onStart()
                started = true
            }
            Lifecycle.Event.ON_RESUME -> {
                view.onResume()
                resumed = true
            }
            Lifecycle.Event.ON_PAUSE -> {
                view.onPause()
                resumed = false
            }
            Lifecycle.Event.ON_STOP -> {
                view.onStop()
                started = false
            }
            else -> Unit
        }
    }
    val callbacks = object : ComponentCallbacks {
        override fun onConfigurationChanged(newConfig: Configuration) = Unit
        @Suppress("OVERRIDE_DEPRECATION")
        override fun onLowMemory() = view.onLowMemory()
    }
    lifecycle.addObserver(observer)
    application.registerComponentCallbacks(callbacks)
    return {
        lifecycle.removeObserver(observer)
        application.unregisterComponentCallbacks(callbacks)
        if (resumed) view.onPause()
        if (started) view.onStop()
        view.onDestroy()
    }
}

private fun MapLibreMap.focusPoint(point: GeoPoint) {
    moveCamera(CameraUpdateFactory.newLatLngZoom(point.asLatLng(), cameraPosition.zoom.coerceAtLeast(StreetZoom)))
}

private fun MapLibreMap.fitRoute(bounds: RouteBounds, padding: IntArray) {
    val area = LatLngBounds.from(
        bounds.north.coerceIn(-MercatorLatitude, MercatorLatitude), bounds.east,
        bounds.south.coerceIn(-MercatorLatitude, MercatorLatitude), bounds.west,
    )
    val target = getCameraForLatLngBounds(area, padding) ?: return
    val fitted = CameraPosition.Builder(target).zoom(target.zoom.coerceIn(MinStreetZoom, MaxStreetZoom)).build()
    animateCamera(CameraUpdateFactory.newCameraPosition(fitted), 350)
}

private fun GeoPoint.asLatLng() = LatLng(latitude, longitude)
private fun markerFeatures(point: GeoPoint?, devicePoint: GeoPoint?): FeatureCollection {
    fun marker(location: GeoPoint?, kind: String): Feature? = location?.takeIf { abs(it.latitude) <= MercatorLatitude }
        ?.let { Feature.fromGeometry(Point.fromLngLat(it.longitude, it.latitude)).apply { addStringProperty("kind", kind) } }
    val distinctDevicePoint = devicePoint?.takeUnless { it == point }
    return FeatureCollection.fromFeatures(listOfNotNull(marker(point, "target"), marker(distinctDevicePoint, "device")))
}

private fun Style.addMotionLayers() {
    addSource(GeoJsonSource(MotionSource, FeatureCollection.fromFeatures(emptyList<Feature>())))
    addLayer(FillLayer(RadiusFill, MotionSource)
        .withFilter(Expression.eq(Expression.geometryType(), Expression.literal("Polygon")))
        .withProperties(PropertyFactory.fillOpacity(.22f)))
    addLayer(LineLayer(MotionLineCasing, MotionSource)
        .withFilter(Expression.eq(Expression.geometryType(), Expression.literal("LineString")))
        .withProperties(PropertyFactory.lineWidth(7f), PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)))
    addLayer(LineLayer(MotionLine, MotionSource).withProperties(
        PropertyFactory.lineWidth(3.5f), PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
        PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
    ))
    addLayer(CircleLayer(RouteWaypoints, MotionSource)
        .withFilter(Expression.eq(Expression.geometryType(), Expression.literal("Point")))
        .withProperties(PropertyFactory.circleRadius(4.5f), PropertyFactory.circleStrokeWidth(1.5f)))
}

private fun MotionPreview.features(): FeatureCollection {
    val features = buildList {
        if (boundary.isNotEmpty()) {
            val ring = boundary.unwrappedPath()
            add(Feature.fromGeometry(Polygon.fromLngLats(listOf(ring + ring.first()))))
        }
        if (route.size >= 2) add(Feature.fromGeometry(LineString.fromLngLats(route.unwrappedPath())))
        waypoints.filter { abs(it.latitude) <= MercatorLatitude }.forEach { point ->
            add(Feature.fromGeometry(Point.fromLngLat(point.longitude, point.latitude)))
        }
    }
    return FeatureCollection.fromFeatures(features)
}

private fun List<GeoPoint>.unwrappedPath(): List<Point> {
    var previous = first().longitude
    return map { point ->
        previous += wrapLongitude(point.longitude - previous)
        Point.fromLngLat(previous, point.latitude.coerceIn(-MercatorLatitude, MercatorLatitude))
    }
}

private fun Style.addAddressLabels() {
    addLayer(SymbolLayer(HouseNumbers, "openmaptiles").withSourceLayer("housenumber")
        .withProperties(
            PropertyFactory.textField(Expression.get("housenumber")),
            PropertyFactory.textFont(arrayOf("Noto Sans Regular")),
            PropertyFactory.textSize(11f),
            PropertyFactory.textHaloWidth(1f),
        ).apply { minZoom = 17.2f })
}

@Composable
internal fun MapModeButton(label: Int, onClick: () -> Unit, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    FilledTonalButton(
        onClick = onClick, modifier = modifier,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 5.dp),
        colors = ButtonDefaults.filledTonalButtonColors(containerColor = colors.surfaceContainer, contentColor = colors.primary),
    ) {
        Text(stringResource(label), style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun MapAttribution(modifier: Modifier) {
    var open by rememberSaveable { mutableStateOf(false) }
    val links = LocalUriHandler.current
    Surface(onClick = { open = true }, modifier = modifier, shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = .94f)) {
        Text(stringResource(R.string.map_copyright), Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface)
    }
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(stringResource(R.string.map_data)) },
            text = {
                Column {
                    TextButton(onClick = { links.openUri("https://www.openstreetmap.org/copyright") }) { Text("© OpenStreetMap") }
                    TextButton(onClick = { links.openUri("https://openfreemap.org/") }) { Text("OpenFreeMap") }
                    TextButton(onClick = { links.openUri("https://openmaptiles.org/") }) { Text("© OpenMapTiles") }
                }
            },
            confirmButton = { TextButton(onClick = { open = false }) { Text(stringResource(R.string.close)) } },
        )
    }
}
