package app.fakegeo.location

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ComponentCallbacks
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class GeoActivity : ComponentActivity() {
    private val preferences by lazy { getSharedPreferences(PreferencesFile, MODE_PRIVATE) }
    private val updates by viewModels<AppUpdates>()
    private val roadRouting by viewModels<RoadRouting>()
    private var allowed by mutableStateOf(false)
    private var point by mutableStateOf<GeoPoint?>(null)
    private var actualPoint by mutableStateOf<GeoPoint?>(null)
    private var mapFocus by mutableStateOf<MapFocus?>(null)
    private var deviceLocation by mutableStateOf(DeviceLocationState.IDLE)
    private var dismissedUpdate by mutableStateOf<String?>(null)
    private var locateOnResume = false
    private var locationJob: Job? = null
    private var minutes by mutableIntStateOf(0)
    private var motion by mutableStateOf(MotionSettings())
    private var route by mutableStateOf<List<GeoPoint>>(emptyList())
    private var routeBeforeDrag by mutableStateOf<List<GeoPoint>?>(null)
    private var appearance by mutableStateOf(Appearance())
    private val taskIconConfiguration = object : ComponentCallbacks {
        private var systemIsDark: Boolean? = null

        override fun onConfigurationChanged(newConfig: Configuration) {
            val dark = newConfig.isNightMode
            if (systemIsDark != dark && appearance.mode == ThemeMode.SYSTEM) updateTaskIcon(appearance, dark)
            systemIsDark = dark
        }

        @Suppress("OVERRIDE_DEPRECATION")
        override fun onLowMemory() = Unit
    }
    private var preferStreetMap by mutableStateOf(true)
    private val installSettings = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val ready = updates.state.value as? AppUpdate.Ready
        if (ready != null && packageManager.canRequestPackageInstalls()) installUpdate(ready)
    }
    private val locationPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (hasDeviceLocationPermission()) {
            locateOnResume = true
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) locateWhenReady()
        } else {
            deviceLocation = DeviceLocationState.NEEDS_PERMISSION
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val session = MockLocationService.session.value
        point = savedInstanceState?.readPoint("point") ?: session.plan?.takeUnless { it is MotionPlan.Route }?.start
        route = savedInstanceState?.readRoute() ?: (session.plan as? MotionPlan.Route)?.waypoints.orEmpty()
        routeBeforeDrag = savedInstanceState?.readRoute("route_before_drag")
        actualPoint = session.devicePoint ?: savedInstanceState?.readPoint("device")
        mapFocus = savedInstanceState?.readPoint("focus")?.let { MapFocus(it, savedInstanceState.getInt("map_focus")) }
        dismissedUpdate = preferences.getString("dismissed_update", null)
        locateOnResume = savedInstanceState?.getBoolean("locate_on_resume") ?: true
        minutes = preferences.getInt("mock_minutes", 0).coerceIn(0, MaxMockMinutes)
        motion = MotionSettings(
            mode = MotionMode.entries.firstOrNull { it.name == preferences.getString("motion_mode", null) } ?: MotionMode.FIXED,
            radius = preferences.getInt("motion_radius", 100).coerceIn(RadiusMeters),
            speed = preferences.getString("motion_speed", null)?.toDoubleOrNull()?.takeIf { it in SpeedKmh } ?: 5.0,
            routeKind = RouteKind.entries.firstOrNull { it.name == preferences.getString("route_kind", null) } ?: RouteKind.DIRECT,
        )
        updateRoadRoute()
        appearance = preferences.readAppearance()
        updateTaskIcon(appearance)
        updateLauncherIcon(appearance)
        application.registerComponentCallbacks(taskIconConfiguration)
        preferStreetMap = preferences.getBoolean("street_map", true)
        updates.check()
        setContent {
            val session by MockLocationService.session.collectAsStateWithLifecycle()
            val update by updates.state.collectAsStateWithLifecycle()
            var askInstallPermission by rememberSaveable { mutableStateOf(false) }
            val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
                startSimulation()
            }
            val dark = appearance.mode.usesDarkColors(isSystemInDarkTheme())
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
            GeoTheme(appearance.palette, dark) {
                GeoScreen(
                    point = session.point ?: if (motion.mode == MotionMode.ROUTE) route.firstOrNull() else point,
                    session = session, allowed = allowed,
                    motion = motion, route = route, changeMotion = ::selectMotion,
                    roadRoute = roadRouting.state, retryRoadRoute = roadRouting::retry,
                    undoRoute = { replaceRoute(routeBeforeDrag ?: route.dropLast(1)) }, clearRoute = { replaceRoute(emptyList()) },
                    undoDrag = routeBeforeDrag != null, editRoad = ::editRoad,
                    devicePoint = session.devicePoint ?: actualPoint,
                    focus = mapFocus, deviceLocation = deviceLocation,
                    locate = { locateDevice(manual = true) },
                    minutes = minutes, changeMinutes = ::selectDuration,
                    appearance = appearance, dark = dark, changeAppearance = ::selectAppearance,
                    preferStreetMap = preferStreetMap, changeMap = ::selectMap,
                    version = updates.installedVersion, update = update,
                    updateNotice = update.availableVersion?.takeUnless { it == dismissedUpdate },
                    dismissUpdate = ::dismissUpdate,
                    checkUpdate = { updates.check(manual = true) }, downloadUpdate = updates::download,
                    installUpdate = { ready ->
                        if (packageManager.canRequestPackageInstalls()) installUpdate(ready) else askInstallPermission = true
                    },
                    select = ::selectPoint,
                    start = {
                        stopLocating()
                        if (Build.VERSION.SDK_INT >= 33 &&
                            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
                            !preferences.getBoolean("notification_prompted", false)
                        ) {
                            preferences.edit { putBoolean("notification_prompted", true) }
                            notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            startSimulation()
                        }
                    },
                    stop = {
                        stopLocating()
                        MockLocationService.stop(this)
                    },
                    openSetup = { openSettings(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS) },
                    openAboutPhone = { openSettings(Settings.ACTION_DEVICE_INFO_SETTINGS) },
                    openLocation = { openSettings(Settings.ACTION_LOCATION_SOURCE_SETTINGS) },
                )
                if (askInstallPermission) {
                    AlertDialog(
                        onDismissRequest = { askInstallPermission = false },
                        title = { Text(stringResource(R.string.updates_install)) },
                        text = { Text(stringResource(R.string.updates_install_permission)) },
                        confirmButton = {
                            TextButton(onClick = {
                                askInstallPermission = false
                                openInstallSettings()
                            }) { Text(stringResource(R.string.updates_allow_install)) }
                        },
                        dismissButton = {
                            TextButton(onClick = { askInstallPermission = false }) { Text(stringResource(R.string.cancel)) }
                        },
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        allowed = canMockLocation()
        locateWhenReady()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == OpenFromLauncher) {
            updateTaskIcon(appearance)
            locateOnResume = true
            updates.check()
        }
    }

    override fun onStop() {
        if (locationJob?.isActive == true) {
            stopLocating()
            locateOnResume = true
        }
        super.onStop()
    }

    override fun onDestroy() {
        application.unregisterComponentCallbacks(taskIconConfiguration)
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.writePoint("point", point)
        outState.writePoint("device", actualPoint)
        outState.writeRoute("route", route)
        routeBeforeDrag?.let { outState.writeRoute("route_before_drag", it) }
        mapFocus?.let {
            outState.writePoint("focus", it.point)
            outState.putInt("map_focus", it.revision)
        }
        outState.putBoolean("locate_on_resume", locateOnResume || locationJob?.isActive == true)
    }

    private fun locateWhenReady() {
        if (!locateOnResume) return
        locateOnResume = false
        locateDevice(manual = false)
    }

    private fun locateDevice(manual: Boolean) {
        val session = MockLocationService.session.value
        if (session.status.locksPoint) {
            if (manual) {
                val lastReal = session.devicePoint ?: actualPoint
                deviceLocation = if (lastReal == null) DeviceLocationState.MOCK_ACTIVE else DeviceLocationState.BEFORE_MOCK
                lastReal?.let(::focusOn)
            }
            return
        }
        if (locationJob?.isActive == true) return
        if (!getSystemService(LocationManager::class.java).isLocationEnabled) {
            deviceLocation = DeviceLocationState.DISABLED
            if (manual) {
                locateOnResume = true
                openSettings(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
            }
            return
        }
        if (!hasDeviceLocationPermission()) {
            deviceLocation = DeviceLocationState.NEEDS_PERMISSION
            val prompted = preferences.getBoolean("location_prompted", false)
            if (prompted && !manual) return
            if (prompted && !shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_COARSE_LOCATION) &&
                !shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION)) {
                locateOnResume = true
                openSettings(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
            } else {
                preferences.edit { putBoolean("location_prompted", true) }
                locationPermissions.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            }
            return
        }

        deviceLocation = DeviceLocationState.SEARCHING
        if (manual) actualPoint?.let(::focusOn)
        locationJob = lifecycleScope.launch {
            val current = readDeviceLocation()
            deviceLocation = if (current == null) DeviceLocationState.UNAVAILABLE else DeviceLocationState.IDLE
            if (current != null && !MockLocationService.session.value.status.locksPoint) {
                actualPoint = current
                if (point == null) point = current
                focusOn(current)
            }
        }
    }

    private fun stopLocating() {
        locateOnResume = false
        locationJob?.cancel()
        locationJob = null
        deviceLocation = DeviceLocationState.IDLE
    }

    private fun selectPoint(newPoint: GeoPoint, recenter: Boolean) {
        stopLocating()
        if (motion.mode == MotionMode.ROUTE) {
            if (recenter) {
                replaceRoute(listOf(newPoint) + route.drop(1))
            } else if (route.size < MaxWaypoints && (route.lastOrNull()?.distanceTo(newPoint) ?: 1.0) > .25) {
                replaceRoute(route + newPoint)
            }
        } else {
            point = newPoint
        }
        if (recenter) focusOn(newPoint)
    }

    private fun replaceRoute(points: List<GeoPoint>, saveBeforeDrag: Boolean = false) {
        if (route == points) return
        routeBeforeDrag = route.takeIf { saveBeforeDrag }
        route = points
        updateRoadRoute()
    }

    private fun editRoad(edit: RoadEdit, point: GeoPoint) {
        if (motion.mode != MotionMode.ROUTE || motion.routeKind != RouteKind.ROADS ||
            roadRouting.state !is RoadRoute.Ready || MockLocationService.session.value.status.locksPoint) return
        stopLocating()
        replaceRoute(edit.applyTo(route, point), saveBeforeDrag = true)
    }

    private fun updateRoadRoute() {
        val usesRoads = motion.mode == MotionMode.ROUTE && motion.routeKind == RouteKind.ROADS
        val running = (MockLocationService.session.value.plan as? MotionPlan.Route)
            ?.takeIf { it.kind == RouteKind.ROADS && it.waypoints == route }
        roadRouting.update(if (usesRoads) route else emptyList(), running?.roadPath)
    }

    private fun selectMotion(settings: MotionSettings) {
        val modeChanged = motion.mode != settings.mode
        motion = settings
        updateRoadRoute()
        preferences.edit {
            putString("motion_mode", settings.mode.name)
            putInt("motion_radius", settings.radius)
            putString("motion_speed", settings.speed.toString())
            putString("route_kind", settings.routeKind.name)
        }
        if (modeChanged) {
            val origin = if (motion.mode == MotionMode.ROUTE) route.firstOrNull() else point
            origin?.let(::focusOn)
        }
    }

    private fun startSimulation() {
        val plan = motion.plan(point, route, (roadRouting.state as? RoadRoute.Ready)?.path) ?: return
        MockLocationService.start(this, plan, minutes, actualPoint)
    }

    private fun focusOn(target: GeoPoint) {
        mapFocus = MapFocus(target, (mapFocus?.revision ?: 0) + 1)
    }

    private fun dismissUpdate(version: String) {
        dismissedUpdate = version
        preferences.edit { putString("dismissed_update", version) }
    }

    private fun selectDuration(newMinutes: Int) {
        minutes = newMinutes
        preferences.edit { putInt("mock_minutes", newMinutes) }
    }

    private fun selectAppearance(choice: Appearance) {
        if (appearance == choice) return
        appearance = choice
        preferences.edit {
            putString("theme_mode", choice.mode.name)
            putString("theme_palette", choice.palette.name)
        }
        updateTaskIcon(choice)
        updateLauncherIcon(choice)
    }

    private fun selectMap(useStreets: Boolean) {
        preferStreetMap = useStreets
        preferences.edit { putBoolean("street_map", useStreets) }
    }

    private fun openInstallSettings() {
        try {
            installSettings.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", packageName, null)))
        } catch (_: ActivityNotFoundException) {
            showInstallerError()
        }
    }

    private fun installUpdate(ready: AppUpdate.Ready) {
        if (!ready.apk.isFile) {
            updates.download(ready.release)
            return
        }
        lifecycleScope.launch {
            val sessions = MockLocationService.session
            if (sessions.first { it.status != MockStatus.STARTING }.status == MockStatus.ACTIVE) {
                MockLocationService.stop(this@GeoActivity)
            }
            sessions.first { !it.status.locksPoint }
            try {
                val uri = FileProvider.getUriForFile(this@GeoActivity, "$packageName.updates", ready.apk)
                startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            } catch (_: ActivityNotFoundException) {
                showInstallerError()
            } catch (_: SecurityException) {
                showInstallerError()
            }
        }
    }

    private fun showInstallerError() {
        Toast.makeText(this, R.string.updates_install_failed, Toast.LENGTH_LONG).show()
    }

    private fun openSettings(action: String, data: Uri? = null) {
        try {
            startActivity(Intent(action, data))
        } catch (_: ActivityNotFoundException) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }
}

@Composable
private fun MapAndPanels(modifier: Modifier, map: @Composable () -> Unit, panels: @Composable () -> Unit) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val viewport = maxHeight
        val minimumMap = minOf(270.dp, viewport * .65f)
        Layout(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            content = {
                Box(Modifier.fillMaxWidth()) { map() }
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) { panels() }
            },
        ) { (mapContent, panelContent), constraints ->
            val gap = 10.dp.roundToPx()
            val bottom = panelContent.measure(constraints.copy(minHeight = 0))
            val height = maxOf(minimumMap.roundToPx(), viewport.roundToPx() - bottom.height - gap)
            val top = mapContent.measure(constraints.copy(minHeight = height, maxHeight = height))
            layout(constraints.maxWidth, top.height + gap + bottom.height) {
                top.placeRelative(0, 0)
                bottom.placeRelative(0, top.height + gap)
            }
        }
    }
}

private fun Bundle.readPoint(prefix: String) =
    GeoPoint.checked(getDouble("${prefix}_latitude", Double.NaN), getDouble("${prefix}_longitude", Double.NaN))

private fun Bundle.writePoint(prefix: String, point: GeoPoint?) {
    if (point == null) return
    putDouble("${prefix}_latitude", point.latitude)
    putDouble("${prefix}_longitude", point.longitude)
}

private fun Bundle.writeRoute(key: String, points: List<GeoPoint>) {
    putDoubleArray(key, DoubleArray(points.size * 2) { index ->
        val point = points[index / 2]
        if (index % 2 == 0) point.latitude else point.longitude
    })
}

private fun Bundle.readRoute(key: String = "route"): List<GeoPoint>? {
    val values = getDoubleArray(key) ?: return null
    return (0 until minOf(values.size / 2, MaxWaypoints)).mapNotNull { index ->
        GeoPoint.checked(values[index * 2], values[index * 2 + 1])
    }
}

@Composable
private fun GeoScreen(
    point: GeoPoint?,
    devicePoint: GeoPoint?,
    session: MockSession,
    allowed: Boolean,
    focus: MapFocus?,
    deviceLocation: DeviceLocationState,
    locate: () -> Unit,
    minutes: Int,
    changeMinutes: (Int) -> Unit,
    motion: MotionSettings,
    route: List<GeoPoint>,
    roadRoute: RoadRoute,
    retryRoadRoute: () -> Unit,
    changeMotion: (MotionSettings) -> Unit,
    undoRoute: () -> Unit,
    clearRoute: () -> Unit,
    undoDrag: Boolean,
    editRoad: (RoadEdit, GeoPoint) -> Unit,
    appearance: Appearance,
    dark: Boolean,
    changeAppearance: (Appearance) -> Unit,
    preferStreetMap: Boolean,
    changeMap: (Boolean) -> Unit,
    version: String,
    update: AppUpdate,
    updateNotice: String?,
    dismissUpdate: (String) -> Unit,
    checkUpdate: () -> Unit,
    downloadUpdate: (AppRelease) -> Unit,
    installUpdate: (AppUpdate.Ready) -> Unit,
    select: (GeoPoint, Boolean) -> Unit,
    start: () -> Unit,
    stop: () -> Unit,
    openSetup: () -> Unit,
    openAboutPhone: () -> Unit,
    openLocation: () -> Unit,
) {
    var editingCoordinate by rememberSaveable { mutableStateOf<CoordinateAxis?>(null) }
    var showTimer by rememberSaveable { mutableStateOf(false) }
    var showMotion by rememberSaveable { mutableStateOf(false) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var showTheme by rememberSaveable { mutableStateOf(false) }
    var showSetup by rememberSaveable { mutableStateOf(false) }
    var showUpdates by rememberSaveable { mutableStateOf(false) }
    val status = session.status
    val active = status == MockStatus.ACTIVE
    val transient = status == MockStatus.STARTING || status == MockStatus.STOPPING
    val needsSetup = !allowed && !status.locksPoint
    val locationOff = status == MockStatus.LOCATION_DISABLED
    val routeMode = motion.mode == MotionMode.ROUTE
    val usesRoads = routeMode && motion.routeKind == RouteKind.ROADS
    val roadPath = (session.plan as? MotionPlan.Route)?.roadPath ?: (roadRoute as? RoadRoute.Ready)?.path
    val roadLine = roadPath?.line
    val roadBounds = remember(roadLine) { roadLine?.routeBounds() }
    val canStart = remember(motion, route, roadPath, point != null) {
        if (routeMode) motion.plan(null, route, roadPath) != null else point != null
    }
    val anchor = session.plan?.start ?: point
    val preview = remember(motion, anchor, route, roadLine) { motion.preview(anchor, route, roadLine) }
    val primaryLabel = when {
        status == MockStatus.STARTING -> R.string.starting
        status == MockStatus.STOPPING -> R.string.stopping
        active -> R.string.stop
        needsSetup -> R.string.setup_button
        else -> R.string.start
    }
    val action: () -> Unit = when {
        active -> stop
        needsSetup -> { { showSetup = true } }
        else -> start
    }

    Scaffold(contentWindowInsets = WindowInsets.safeDrawing) { insets ->
        Box(Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 600.dp).fillMaxSize()) {
                Header { showSettings = true }
                updateNotice?.let { newVersion ->
                    UpdateNotice(newVersion, open = { showUpdates = true }, dismiss = { dismissUpdate(newVersion) },
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp))
                }
                MapAndPanels(Modifier.weight(1f), map = {
                    MapPanel(point, devicePoint, active, !status.locksPoint, focus, preview, roadBounds, dark, appearance.palette,
                        preferStreetMap, changeMap, onPoint = { select(it, false) }, locate = locate,
                        roadPath = roadPath.takeIf { usesRoads && !status.locksPoint }, editRoad = editRoad,
                        locating = deviceLocation == DeviceLocationState.SEARCHING, modifier = Modifier.fillMaxSize())
                }) {
                    val locationMessage = when {
                        !status.locksPoint && deviceLocation in listOf(DeviceLocationState.BEFORE_MOCK, DeviceLocationState.MOCK_ACTIVE) -> null
                        deviceLocation.message != null -> deviceLocation.message
                        point == null && !routeMode -> R.string.map_help
                        else -> null
                    }
                    locationMessage?.let {
                        Text(stringResource(it), Modifier.padding(horizontal = 4.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    }
                    SimulationBar(minutes, session, motion, editTimer = { showTimer = true }, editMotion = { showMotion = true })
                    if (routeMode && !status.locksPoint) {
                        RouteEditor(route, if (usesRoads) roadLine else route, undoDrag, undoRoute, clearRoute)
                        if (usesRoads) RoadRouteStatus(roadRoute, retryRoadRoute)
                        if (usesRoads && roadPath != null && preferStreetMap) {
                            Text(stringResource(R.string.route_drag_hint), Modifier.padding(horizontal = 4.dp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (usesRoads && roadLine != null) RoadAttribution()
                    val pointLabel = when {
                        active && motion.mode != MotionMode.FIXED -> R.string.motion_live_point
                        routeMode && point != null -> R.string.motion_route_start
                        point == null -> R.string.point_not_selected
                        else -> R.string.selected_point
                    }
                    PointCard(point, pointLabel, active, !status.locksPoint) { editingCoordinate = it }
                    val notice = when {
                        locationOff -> R.string.enable_location
                        status == MockStatus.STOP_FAILED -> R.string.stop_failed
                        status == MockStatus.FAILED -> R.string.start_failed
                        status == MockStatus.ROUTE_COMPLETE -> R.string.motion_route_finished
                        needsSetup -> R.string.setup_required
                        else -> null
                    }
                    notice?.let {
                        Text(stringResource(it), Modifier.padding(horizontal = 5.dp), style = MaterialTheme.typography.bodySmall,
                            color = if (status == MockStatus.FAILED || status == MockStatus.STOP_FAILED) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            })
                    }
                    if (locationOff) {
                        TextButton(onClick = openLocation) { Text(stringResource(R.string.location_settings)) }
                    }
                }
                Button(
                    onClick = action, enabled = !transient && (active || needsSetup || canStart),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).heightIn(min = 56.dp),
                    colors = if (active) ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    ) else ButtonDefaults.buttonColors(),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        when {
                            transient -> CircularProgressIndicator(Modifier.size(17.dp), strokeWidth = 2.dp)
                            active -> Box(Modifier.size(12.dp).background(MaterialTheme.colorScheme.onSecondaryContainer, RectangleShape))
                            needsSetup -> Icon(Icons.Default.Settings, null, Modifier.size(19.dp))
                            else -> Icon(Icons.Default.PlayArrow, null, Modifier.size(21.dp))
                        }
                        Text(stringResource(primaryLabel), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }

    if (!status.locksPoint) {
        editingCoordinate?.let { target ->
            CoordinateDialog(point, target, close = { editingCoordinate = null }) {
                select(it, true)
                editingCoordinate = null
            }
        }
    }
    if (showTimer && !status.locksPoint) {
        TimerDialog(minutes, close = { showTimer = false }) {
            changeMinutes(it)
            showTimer = false
        }
    }
    if (showMotion && !status.locksPoint) {
        MotionDialog(motion, close = { showMotion = false }) {
            changeMotion(it)
            showMotion = false
        }
    }
    if (showSettings) {
        AlertDialog(
            onDismissRequest = { showSettings = false },
            title = { Text(stringResource(R.string.settings)) },
            text = {
                Column {
                    TextButton(onClick = {
                        showSettings = false
                        showTheme = true
                    }) {
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(stringResource(R.string.theme_title))
                            Text(stringResource(R.string.theme_summary, stringResource(appearance.mode.label),
                                stringResource(appearance.palette.label)), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    TextButton(onClick = {
                        showSettings = false
                        showSetup = true
                    }) { Text(stringResource(R.string.setup_title)) }
                    TextButton(onClick = {
                        showSettings = false
                        showUpdates = true
                    }) { Text(stringResource(R.string.updates_title)) }
                }
            },
            confirmButton = { TextButton(onClick = { showSettings = false }) { Text(stringResource(R.string.close)) } },
        )
    }
    if (showTheme) {
        ThemeDialog(appearance, choose = changeAppearance, close = { showTheme = false })
    }
    if (showUpdates) {
        UpdateDialog(version, update, status.locksPoint, close = { showUpdates = false }, checkUpdate, downloadUpdate, installUpdate)
    }
    if (showSetup) {
        AlertDialog(
            onDismissRequest = { showSetup = false },
            icon = { Icon(Icons.Default.Settings, null) },
            title = { Text(stringResource(R.string.setup_title)) },
            text = {
                Column {
                    Text(stringResource(R.string.setup_instructions))
                    TextButton(onClick = {
                        showSetup = false
                        openAboutPhone()
                    }) { Text(stringResource(R.string.open_about_phone)) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showSetup = false
                    openSetup()
                }) { Text(stringResource(R.string.open_settings)) }
            },
            dismissButton = { TextButton(onClick = { showSetup = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun Header(openSettings: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 6.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(36.dp).background(MaterialTheme.colorScheme.primary, RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_target), null,
                Modifier.size(21.dp), tint = MaterialTheme.colorScheme.onPrimary)
        }
        Text(stringResource(R.string.app_name), Modifier.weight(1f),
            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        IconButton(onClick = openSettings) {
            Icon(Icons.Default.Settings, stringResource(R.string.settings), tint = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun PointCard(point: GeoPoint?, label: Int, active: Boolean, editable: Boolean, edit: (CoordinateAxis) -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.padding(horizontal = 8.dp, vertical = 7.dp)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 36.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(label), Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                if (!editable) StatusPill(active)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                CoordinateValue(CoordinateAxis.LATITUDE, point?.latitude, Modifier.weight(1f), editable, edit)
                CoordinateValue(CoordinateAxis.LONGITUDE, point?.longitude, Modifier.weight(1f), editable, edit)
            }
        }
    }
}

@Composable
private fun StatusPill(active: Boolean) {
    val colors = MaterialTheme.colorScheme
    val color = if (active) colors.onSecondaryContainer else colors.onSurfaceVariant
    Row(Modifier.background(if (active) colors.secondaryContainer else colors.surfaceContainer, CircleShape)
        .padding(horizontal = 11.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(6.dp).background(color, CircleShape))
        Text(stringResource(if (active) R.string.status_active else R.string.status_inactive),
            style = MaterialTheme.typography.labelMedium, color = color)
    }
}

private enum class CoordinateAxis(val label: Int) {
    LATITUDE(R.string.latitude), LONGITUDE(R.string.longitude),
}

@Composable
private fun CoordinateValue(axis: CoordinateAxis, value: Double?, modifier: Modifier, editable: Boolean, edit: (CoordinateAxis) -> Unit) {
    val input = if (editable) Modifier.clickable(role = Role.Button, onClick = { edit(axis) }) else Modifier
    Column(modifier.clip(RoundedCornerShape(14.dp)).then(input).padding(horizontal = 8.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(stringResource(axis.label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value?.let(::formatCoordinate) ?: stringResource(R.string.coordinate_empty),
            style = MaterialTheme.typography.bodyLarge, fontFamily = FontFamily.Monospace,
            color = if (editable) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun CoordinateDialog(point: GeoPoint?, axis: CoordinateAxis, close: () -> Unit, save: (GeoPoint) -> Unit) {
    fun draft(value: Double?): TextFieldValue {
        val text = value?.let(::formatCoordinate).orEmpty()
        return TextFieldValue(text, selection = TextRange(0, text.length))
    }
    var latitude by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(draft(point?.latitude)) }
    var longitude by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(draft(point?.longitude)) }
    var submitted by rememberSaveable { mutableStateOf(false) }
    val lat = parseCoordinate(latitude.text, 90)
    val lon = parseCoordinate(longitude.text, 180)
    val focus = remember { FocusRequester() }
    val submit = {
        submitted = true
        if (lat != null && lon != null) save(GeoPoint(lat, lon).rounded())
    }

    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.coordinates)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.verticalScroll(rememberScrollState())) {
                CoordinateField(latitude, { latitude = it }, R.string.latitude, R.string.latitude_range, submitted && lat == null,
                    KeyboardOptions(imeAction = ImeAction.Next),
                    modifier = if (axis == CoordinateAxis.LATITUDE) Modifier.focusRequester(focus) else Modifier)
                CoordinateField(longitude, { longitude = it }, R.string.longitude, R.string.longitude_range, submitted && lon == null,
                    KeyboardOptions(imeAction = ImeAction.Done), KeyboardActions(onDone = { submit() }),
                    modifier = if (axis == CoordinateAxis.LONGITUDE) Modifier.focusRequester(focus) else Modifier)
            }
            val keyboard = LocalSoftwareKeyboardController.current
            LaunchedEffect(axis) {
                focus.requestFocus()
                keyboard?.show()
            }
        },
        confirmButton = { TextButton(onClick = submit) { Text(stringResource(R.string.save_point)) } },
        dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun CoordinateField(
    text: TextFieldValue,
    onChange: (TextFieldValue) -> Unit,
    label: Int,
    error: Int,
    invalid: Boolean,
    keyboard: KeyboardOptions,
    actions: KeyboardActions = KeyboardActions.Default,
    modifier: Modifier = Modifier,
) {
    OutlinedTextField(text, onChange, modifier.fillMaxWidth(), label = { Text(stringResource(label)) },
        singleLine = true, isError = invalid, supportingText = if (invalid) { { Text(stringResource(error)) } } else null,
        keyboardOptions = keyboard, keyboardActions = actions)
}
