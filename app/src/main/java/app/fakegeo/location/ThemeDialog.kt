package app.fakegeo.location

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

@Composable
internal fun ThemeDialog(selected: Appearance, choose: (Appearance) -> Unit, close: () -> Unit) {
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.theme_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.theme_mode_label), style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Column(Modifier.selectableGroup()) {
                    for (mode in ThemeMode.entries) {
                        ThemeOption(mode.label, selected.mode == mode, { choose(selected.copy(mode = mode)) })
                    }
                }
                Text(stringResource(R.string.theme_palette_label), Modifier.padding(top = 12.dp),
                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Column(Modifier.selectableGroup()) {
                    for (palette in ThemePalette.entries) {
                        ThemeOption(palette.label, selected.palette == palette, { choose(selected.copy(palette = palette)) }) {
                            PaletteSwatches(palette)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text(stringResource(R.string.close)) } },
    )
}

@Composable
private fun ThemeOption(label: Int, checked: Boolean, choose: () -> Unit, swatches: @Composable () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(checked, role = Role.RadioButton, onClick = choose),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RadioButton(selected = checked, onClick = null)
        Text(stringResource(label), Modifier.weight(1f))
        swatches()
    }
}

@Composable
private fun PaletteSwatches(palette: ThemePalette) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (dark in listOf(false, true)) {
            val colors = palette.colors(dark)
            Box(Modifier.size(24.dp).background(colors.surface, CircleShape)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape), contentAlignment = Alignment.Center) {
                Box(Modifier.size(10.dp).background(colors.primary, CircleShape))
            }
        }
    }
}
