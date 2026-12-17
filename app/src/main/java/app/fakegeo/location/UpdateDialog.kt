package app.fakegeo.location

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@Composable
internal fun UpdateNotice(version: String, open: () -> Unit, dismiss: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Surface(modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        shape = RoundedCornerShape(18.dp), color = colors.primaryContainer, contentColor = colors.onPrimaryContainer) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.updates_available, version),
                Modifier.weight(1f).clickable(role = Role.Button, onClick = open)
                    .heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 14.dp),
                style = MaterialTheme.typography.titleSmall,
            )
            IconButton(onClick = dismiss) {
                Icon(Icons.Default.Close, stringResource(R.string.updates_hide_notice))
            }
        }
    }
}

@Composable
internal fun UpdateDialog(
    version: String,
    state: AppUpdate,
    mockActive: Boolean,
    close: () -> Unit,
    check: () -> Unit,
    download: (AppRelease) -> Unit,
    install: (AppUpdate.Ready) -> Unit,
) {
    val action: Pair<Int, () -> Unit>? = when (state) {
        AppUpdate.Checking, is AppUpdate.Downloading -> null
        is AppUpdate.Available -> R.string.updates_download to { download(state.release) }
        is AppUpdate.DownloadFailed -> R.string.updates_download to { download(state.release) }
        is AppUpdate.Ready -> R.string.updates_install to { install(state) }
        else -> R.string.updates_check to check
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.updates_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.updates_version, version), color = MaterialTheme.colorScheme.onSurfaceVariant)
                when (state) {
                    AppUpdate.Idle -> Unit
                    AppUpdate.Checking -> {
                        Text(stringResource(R.string.updates_checking))
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    AppUpdate.Current -> Text(stringResource(R.string.updates_current))
                    AppUpdate.CheckFailed -> Text(stringResource(R.string.updates_check_failed), color = MaterialTheme.colorScheme.error)
                    is AppUpdate.Available -> Text(stringResource(R.string.updates_available, state.release.version.toString()))
                    is AppUpdate.Downloading -> {
                        Text(stringResource(R.string.updates_downloading, state.percent))
                        LinearProgressIndicator(progress = { state.percent / 100f }, modifier = Modifier.fillMaxWidth())
                    }
                    is AppUpdate.Ready -> {
                        Text(stringResource(R.string.updates_ready, state.release.version.toString()))
                        if (mockActive) Text(stringResource(R.string.updates_stops_mock))
                    }
                    is AppUpdate.DownloadFailed -> Text(
                        stringResource(if (state.verification) R.string.updates_verification_failed else R.string.updates_download_failed),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            if (action != null) TextButton(onClick = action.second) { Text(stringResource(action.first)) }
        },
        dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.close)) } },
    )
}
