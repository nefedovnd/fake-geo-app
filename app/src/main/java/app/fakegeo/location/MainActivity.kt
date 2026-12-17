package app.fakegeo.location

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle

class MainActivity : ComponentActivity() {
    private val preferences by lazy { getSharedPreferences("point", MODE_PRIVATE) }
    private var allowed by mutableStateOf(false)
    private var point by mutableStateOf(GeoPoint.Initial)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val savedLatitude = preferences.getString("latitude", null)?.toDoubleOrNull()
        val savedLongitude = preferences.getString("longitude", null)?.toDoubleOrNull()
        if (savedLatitude != null && savedLongitude != null) {
            GeoPoint.checked(savedLatitude, savedLongitude)?.let { point = it }
        }
        setContent {
            val status by MockLocationService.status.collectAsStateWithLifecycle()
            val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
                MockLocationService.start(this, point)
            }
            GeoTheme {
                GeoScreen(
                    point = point, status = status, allowed = allowed,
                    select = ::selectPoint,
                    start = {
                        if (Build.VERSION.SDK_INT >= 33 &&
                            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
                            !preferences.getBoolean("notification_prompted", false)
                        ) {
                            preferences.edit { putBoolean("notification_prompted", true) }
                            notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            MockLocationService.start(this, point)
                        }
                    },
                    stop = { MockLocationService.stop(this) },
                    openSetup = ::openSetup,
                    openLocation = { openSettings(Settings.ACTION_LOCATION_SOURCE_SETTINGS) },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        allowed = canMockLocation()
    }

    private fun selectPoint(newPoint: GeoPoint) {
        point = newPoint
        preferences.edit {
            putString("latitude", point.latitude.toString())
            putString("longitude", point.longitude.toString())
        }
    }

    private fun openSetup() {
        val developerMode = Settings.Global.getInt(contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) != 0
        openSettings(if (developerMode) Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS else Settings.ACTION_DEVICE_INFO_SETTINGS)
    }

    private fun openSettings(action: String) {
        try {
            startActivity(Intent(action))
        } catch (_: ActivityNotFoundException) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }
}

@Composable
private fun GeoScreen(
    point: GeoPoint,
    status: MockStatus,
    allowed: Boolean,
    select: (GeoPoint) -> Unit,
    start: () -> Unit,
    stop: () -> Unit,
    openSetup: () -> Unit,
    openLocation: () -> Unit,
) {
    var showEditor by rememberSaveable { mutableStateOf(false) }
    var showSetup by rememberSaveable { mutableStateOf(false) }
    var focusRequest by rememberSaveable { mutableIntStateOf(0) }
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
                Header { showSetup = true }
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
                        WorldMap(point, active, !status.locksPoint, focusRequest, select,
                            Modifier.fillMaxWidth().height(246.dp))
                        if (!status.locksPoint) {
                            Text(stringResource(R.string.map_help), Modifier.padding(horizontal = 5.dp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    PointCard(point, active, !status.locksPoint) { showEditor = true }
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
                    onClick = action, enabled = !transient,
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
            select(it)
            focusRequest++
            showEditor = false
        }
    }
    if (showSetup) {
        AlertDialog(
            onDismissRequest = { showSetup = false },
            icon = { Icon(Icons.Default.Settings, null) },
            title = { Text(stringResource(R.string.setup_title)) },
            text = { Text(stringResource(R.string.setup_instructions)) },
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
private fun Header(openSetup: () -> Unit) {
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
        IconButton(onClick = openSetup) {
            Icon(Icons.Default.Settings, stringResource(R.string.setup_title), tint = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun PointCard(point: GeoPoint, active: Boolean, editable: Boolean, edit: () -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.padding(start = 16.dp, end = 12.dp, top = 10.dp, bottom = 15.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.selected_point), Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                if (!editable) {
                    StatusPill(active)
                } else {
                    FilledTonalButton(onClick = edit) { Text(stringResource(R.string.edit_point)) }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CoordinateValue(R.string.latitude, point.latitude, Modifier.weight(1f))
                CoordinateValue(R.string.longitude, point.longitude, Modifier.weight(1f))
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
private fun CoordinateDialog(point: GeoPoint, close: () -> Unit, save: (GeoPoint) -> Unit) {
    var latitude by rememberSaveable { mutableStateOf(formatCoordinate(point.latitude)) }
    var longitude by rememberSaveable { mutableStateOf(formatCoordinate(point.longitude)) }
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
