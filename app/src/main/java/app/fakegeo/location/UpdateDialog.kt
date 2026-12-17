package app.fakegeo.location

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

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
