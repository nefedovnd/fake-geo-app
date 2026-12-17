package app.fakegeo.location

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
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
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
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
    private var allowed by mutableStateOf(false)
    private var point by mutableStateOf<GeoPoint?>(null)
    private var mapFocus by mutableIntStateOf(0)
    private var deviceLocation by mutableStateOf(DeviceLocationState.IDLE)
    private var locateOnResume = false
    private var locationJob: Job? = null
    private var minutes by mutableIntStateOf(0)
    private var appearance by mutableStateOf(Appearance())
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
        point = MockLocationService.session.value.point ?: savedInstanceState?.let {
            GeoPoint.checked(it.getDouble("point_latitude", Double.NaN), it.getDouble("point_longitude", Double.NaN))
        }
        mapFocus = savedInstanceState?.getInt("map_focus") ?: 0
        locateOnResume = savedInstanceState?.getBoolean("locate_on_resume") ?: true
        minutes = preferences.getInt("mock_minutes", 0).coerceIn(0, MaxMockMinutes)
        appearance = preferences.readAppearance()
        updateLauncherIcon(appearance)
        preferStreetMap = preferences.getBoolean("street_map", true)
        updates.check()
        setContent {
            val session by MockLocationService.session.collectAsStateWithLifecycle()
            val update by updates.state.collectAsStateWithLifecycle()
            var askInstallPermission by rememberSaveable { mutableStateOf(false) }
            val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
                point?.let { MockLocationService.start(this, it, minutes) }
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
                    point = session.point ?: point, session = session, allowed = allowed,
                    focusRequest = mapFocus, deviceLocation = deviceLocation,
                    locate = { locateDevice(manual = true) },
                    minutes = minutes, changeMinutes = ::selectDuration,
                    appearance = appearance, dark = dark, changeAppearance = ::selectAppearance,
                    preferStreetMap = preferStreetMap, changeMap = ::selectMap,
                    version = updates.installedVersion, update = update,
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
                            point?.let { MockLocationService.start(this, it, minutes) }
                        }
                    },
                    stop = { MockLocationService.stop(this) },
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
        if (intent.action == OpenFromLauncher) locateOnResume = true
    }

    override fun onStop() {
        if (locationJob?.isActive == true) {
            stopLocating()
            locateOnResume = true
        }
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        point?.let {
            outState.putDouble("point_latitude", it.latitude)
            outState.putDouble("point_longitude", it.longitude)
        }
        outState.putInt("map_focus", mapFocus)
        outState.putBoolean("locate_on_resume", locateOnResume || locationJob?.isActive == true)
    }

    private fun locateWhenReady() {
        if (!locateOnResume) return
        locateOnResume = false
        locateDevice(manual = false)
    }

    private fun locateDevice(manual: Boolean) {
        if (MockLocationService.session.value.status.locksPoint || locationJob?.isActive == true) return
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
        locationJob = lifecycleScope.launch {
            val current = readDeviceLocation()
            deviceLocation = if (current == null) DeviceLocationState.UNAVAILABLE else DeviceLocationState.IDLE
            if (current != null && !MockLocationService.session.value.status.locksPoint) {
                point = current
                mapFocus++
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
        point = newPoint
        if (recenter) mapFocus++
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
private fun GeoScreen(
    point: GeoPoint?,
    session: MockSession,
    allowed: Boolean,
    focusRequest: Int,
    deviceLocation: DeviceLocationState,
    locate: () -> Unit,
    minutes: Int,
    changeMinutes: (Int) -> Unit,
    appearance: Appearance,
    dark: Boolean,
    changeAppearance: (Appearance) -> Unit,
    preferStreetMap: Boolean,
    changeMap: (Boolean) -> Unit,
    version: String,
    update: AppUpdate,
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
    var showEditor by rememberSaveable { mutableStateOf(false) }
    var showTimer by rememberSaveable { mutableStateOf(false) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var showTheme by rememberSaveable { mutableStateOf(false) }
    var showSetup by rememberSaveable { mutableStateOf(false) }
    var showUpdates by rememberSaveable { mutableStateOf(false) }
    val status = session.status
    val active = status == MockStatus.ACTIVE
    val transient = status == MockStatus.STARTING || status == MockStatus.STOPPING
    val needsSetup = !allowed && !status.locksPoint
    val locationOff = status == MockStatus.LOCATION_DISABLED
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
        Box(Modifier.fillMaxWidth().padding(insets).consumeWindowInsets(insets), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 600.dp).fillMaxWidth()) {
                Header { showSettings = true }
                Column(
                    Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 3.dp)) {
                        Text(stringResource(R.string.screen_title), style = MaterialTheme.typography.headlineLarge,
                            fontWeight = FontWeight.SemiBold)
                        Text(stringResource(R.string.screen_description), color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyMedium)
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        MapPanel(point, active, !status.locksPoint, focusRequest, dark, appearance.palette, preferStreetMap, changeMap,
                            { select(it, false) },
                            Modifier.fillMaxWidth().height(310.dp))
                        if (!status.locksPoint) {
                            Row(Modifier.fillMaxWidth().padding(start = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(stringResource(deviceLocation.message ?: R.string.map_help), Modifier.weight(1f),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                                TextButton(onClick = locate, enabled = deviceLocation != DeviceLocationState.SEARCHING) {
                                    Text(stringResource(R.string.my_location))
                                }
                            }
                        }
                    }
                    PointCard(point, active, !status.locksPoint) { showEditor = true }
                    TimerRow(minutes, session) { showTimer = true }
                    val available = when (update) {
                        is AppUpdate.Available -> update.release.version
                        is AppUpdate.Ready -> update.release.version
                        else -> null
                    }
                    available?.let { newVersion ->
                        TextButton(onClick = { showUpdates = true }) {
                            Text(stringResource(R.string.updates_available, newVersion.toString()))
                        }
                    }
                    val notice = when {
                        locationOff -> R.string.enable_location
                        status == MockStatus.STOP_FAILED -> R.string.stop_failed
                        status == MockStatus.FAILED -> R.string.start_failed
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
                    onClick = action, enabled = !transient && (active || needsSetup || point != null),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 13.dp).heightIn(min = 56.dp),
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

    if (showEditor && !status.locksPoint) {
        CoordinateDialog(point, close = { showEditor = false }) {
            select(it, true)
            showEditor = false
        }
    }
    if (showTimer && !status.locksPoint) {
        TimerDialog(minutes, close = { showTimer = false }) {
            changeMinutes(it)
            showTimer = false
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
private fun PointCard(point: GeoPoint?, active: Boolean, editable: Boolean, edit: () -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.padding(start = 16.dp, end = 12.dp, top = 10.dp, bottom = 15.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(if (point == null) R.string.point_not_selected else R.string.selected_point), Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                if (!editable) {
                    StatusPill(active)
                } else {
                    FilledTonalButton(onClick = edit) {
                        Text(stringResource(if (point == null) R.string.enter_coordinates else R.string.edit_point))
                    }
                }
            }
            if (point != null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CoordinateValue(R.string.latitude, point.latitude, Modifier.weight(1f))
                    CoordinateValue(R.string.longitude, point.longitude, Modifier.weight(1f))
                }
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

@Composable
private fun CoordinateValue(label: Int, value: Double, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(stringResource(label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(formatCoordinate(value), style = MaterialTheme.typography.bodyLarge, fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun CoordinateDialog(point: GeoPoint?, close: () -> Unit, save: (GeoPoint) -> Unit) {
    var latitude by rememberSaveable { mutableStateOf(point?.let { formatCoordinate(it.latitude) }.orEmpty()) }
    var longitude by rememberSaveable { mutableStateOf(point?.let { formatCoordinate(it.longitude) }.orEmpty()) }
    var submitted by rememberSaveable { mutableStateOf(false) }
    val lat = parseCoordinate(latitude, 90)
    val lon = parseCoordinate(longitude, 180)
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
                    KeyboardOptions(imeAction = ImeAction.Next))
                CoordinateField(longitude, { longitude = it }, R.string.longitude, R.string.longitude_range, submitted && lon == null,
                    KeyboardOptions(imeAction = ImeAction.Done), KeyboardActions(onDone = { submit() }))
            }
        },
        confirmButton = { TextButton(onClick = submit) { Text(stringResource(R.string.save_point)) } },
        dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun CoordinateField(
    text: String,
    onChange: (String) -> Unit,
    label: Int,
    error: Int,
    invalid: Boolean,
    keyboard: KeyboardOptions,
    actions: KeyboardActions = KeyboardActions.Default,
) {
    OutlinedTextField(text, onChange, Modifier.fillMaxWidth(), label = { Text(stringResource(label)) },
        singleLine = true, isError = invalid, supportingText = if (invalid) { { Text(stringResource(error)) } } else null,
        keyboardOptions = keyboard, keyboardActions = actions)
}
