package app.fakegeo.location

import android.os.SystemClock
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import java.util.Locale

private val PresetMinutes = listOf(5, 15, 30, 60)

@Composable
internal fun SimulationBar(minutes: Int, session: MockSession, motion: MotionSettings, editTimer: () -> Unit, editMotion: () -> Unit) {
    val deadline = session.endsAt
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val remaining by produceState(secondsLeft(deadline), deadline, lifecycle) {
        value = secondsLeft(deadline)
        if (deadline != null) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            do {
                val millis = (deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
                value = (millis + 999) / 1_000
                if (millis > 0) delay((millis % 1_000).let { if (it == 0L) 1_000L else it })
            } while (millis > 0)
        }
    }
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        val motionLabel = when (motion.mode) {
            MotionMode.FIXED -> stringResource(R.string.motion_fixed)
            MotionMode.RADIUS -> stringResource(R.string.motion_radius_summary, motion.radius, motionNumber(motion.speed))
            MotionMode.ROUTE -> stringResource(R.string.motion_route_summary, stringResource(motion.routeKind.label), motionNumber(motion.speed))
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            val editable = !session.status.locksPoint
            SimulationOption(
                if (deadline == null) R.string.timer_title else R.string.timer_remaining,
                if (deadline == null) durationLabel(minutes) else formatCountdown(remaining),
                editable, editTimer, Modifier.weight(1f),
            )
            SimulationOption(R.string.motion_title, motionLabel, editable, editMotion, Modifier.weight(1f))
        }
    }
}

@Composable
private fun SimulationOption(label: Int, value: String, editable: Boolean, edit: () -> Unit, modifier: Modifier) {
    val action = if (editable) Modifier.clickable(role = Role.Button, onClick = edit) else Modifier
    Column(modifier.clip(RoundedCornerShape(16.dp)).then(action).heightIn(min = 60.dp).padding(horizontal = 12.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically)) {
        Text(stringResource(label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
            color = if (editable) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
internal fun TimerDialog(minutes: Int, close: () -> Unit, save: (Int) -> Unit) {
    var selected by rememberSaveable { mutableStateOf(minutes.takeIf { it == 0 || it in PresetMinutes }) }
    var custom by rememberSaveable { mutableStateOf(if (selected == null) minutes.toString() else "") }
    var submitted by rememberSaveable { mutableStateOf(false) }
    val duration = selected ?: custom.toIntOrNull()?.takeIf { it in 1..MaxMockMinutes }
    val submit = {
        submitted = true
        if (duration != null) save(duration)
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.timer_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    for (preset in listOf(0) + PresetMinutes) {
                        FilterChip(selected = selected == preset, onClick = {
                            selected = preset
                            custom = ""
                        },
                            label = { Text(durationLabel(preset)) })
                    }
                }
                val invalid = submitted && duration == null
                OutlinedTextField(
                    value = custom,
                    onValueChange = {
                        selected = null
                        custom = it.take(4)
                    },
                    label = { Text(stringResource(R.string.timer_custom)) },
                    supportingText = { Text(stringResource(R.string.timer_range, MaxMockMinutes)) },
                    isError = invalid,
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                )
            }
        },
        confirmButton = { TextButton(onClick = submit) { Text(stringResource(R.string.timer_save)) } },
        dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun durationLabel(minutes: Int): String =
    if (minutes == 0) stringResource(R.string.timer_unlimited) else stringResource(R.string.timer_minutes, minutes)

private fun secondsLeft(deadline: Long?): Long =
    deadline?.let { ((it - SystemClock.elapsedRealtime()).coerceAtLeast(0L) + 999) / 1_000 } ?: 0L

internal fun formatCountdown(seconds: Long): String {
    val hours = seconds / 3_600
    val minutes = seconds / 60 % 60
    val remainder = seconds % 60
    return if (hours > 0) String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, remainder)
    else String.format(Locale.ROOT, "%02d:%02d", minutes, remainder)
}
