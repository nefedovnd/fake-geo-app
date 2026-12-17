package app.fakegeo.location

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
internal fun MotionDialog(settings: MotionSettings, close: () -> Unit, save: (MotionSettings) -> Unit) {
    var mode by rememberSaveable { mutableStateOf(settings.mode) }
    var radius by rememberSaveable { mutableStateOf(settings.radius.toString()) }
    var speed by rememberSaveable { mutableStateOf(motionNumber(settings.speed)) }
    var submitted by rememberSaveable { mutableStateOf(false) }
    val meters = radius.trim().toIntOrNull()?.takeIf { it in RadiusMeters }
    val kmh = speed.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it in SpeedKmh }
    val radiusValid = mode != MotionMode.RADIUS || meters != null
    val speedValid = mode == MotionMode.FIXED || kmh != null
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.motion_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.selectableGroup()) {
                    for (option in MotionMode.entries) {
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .selectable(mode == option, role = Role.RadioButton, onClick = { mode = option }),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            RadioButton(selected = mode == option, onClick = null)
                            Text(stringResource(option.label))
                        }
                    }
                }
                if (mode == MotionMode.RADIUS) {
                    OutlinedTextField(radius, { radius = it }, Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text(stringResource(R.string.motion_radius_input)) },
                        supportingText = { Text(stringResource(R.string.motion_radius_range, RadiusMeters.first, RadiusMeters.last)) },
                        isError = submitted && !radiusValid, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                }
                if (mode != MotionMode.FIXED) {
                    OutlinedTextField(speed, { speed = it }, Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text(stringResource(R.string.motion_speed_input)) },
                        supportingText = { Text(stringResource(R.string.motion_speed_range,
                            motionNumber(SpeedKmh.start), motionNumber(SpeedKmh.endInclusive))) },
                        isError = submitted && !speedValid, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                }
                if (mode == MotionMode.ROUTE) Text(stringResource(R.string.motion_route_hint), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                submitted = true
                if (radiusValid && speedValid) save(MotionSettings(mode, meters ?: settings.radius, kmh ?: settings.speed))
            }) { Text(stringResource(R.string.timer_save)) }
        },
        dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
internal fun RouteEditor(points: List<GeoPoint>, undo: () -> Unit, clear: () -> Unit) {
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    val length = routeMeters(points)
    val distance = if (length < 1_000) stringResource(R.string.motion_route_length_meters, length.roundToInt())
    else stringResource(R.string.motion_route_length, motionNumber(length / 1_000))
    val summary = when {
        points.isEmpty() -> stringResource(R.string.motion_route_hint)
        points.size == 1 -> stringResource(R.string.motion_route_need_point)
        points.size == MaxWaypoints -> stringResource(R.string.motion_route_limit, MaxWaypoints)
        else -> pluralStringResource(R.plurals.motion_waypoints, points.size, points.size) + " · " + distance
    }
    Row(Modifier.fillMaxWidth().padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(summary, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (points.isNotEmpty()) {
            TextButton(onClick = undo) { Text(stringResource(R.string.motion_undo)) }
        }
        if (points.size > 1) {
            IconButton(onClick = { confirmClear = true }) {
                Icon(Icons.Default.Delete, stringResource(R.string.motion_clear))
            }
        }
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.motion_clear_confirm)) },
            confirmButton = { TextButton(onClick = {
                confirmClear = false
                clear()
            }) { Text(stringResource(R.string.motion_clear_action)) } },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}
