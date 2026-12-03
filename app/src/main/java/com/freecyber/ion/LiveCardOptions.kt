package com.freecyber.ion

import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

internal fun LazyListScope.liveCardOptions(
    config: LiveCardConfig,
    onChange: (LiveCardConfig) -> Unit,
    header: @Composable (String) -> Unit,
    expand: @Composable (ImageVector, String, String, @Composable ColumnScope.() -> Unit) -> Unit,
    switchRow: @Composable (ImageVector, String, Boolean, (Boolean) -> Unit) -> Unit,
) {
    item(key = "live-heading", contentType = "section") { header(stringResource(R.string.live_settings_title)) }
    item(key = "live-fields", contentType = "expander") {
        expand(Icons.Rounded.Analytics, stringResource(R.string.live_fields),
            stringResource(R.string.live_fields_count, config.items.size, LiveCardItem.entries.size)) {
            LiveCardItem.entries.forEach { item ->
                val (icon, label) = when (item) {
                    LiveCardItem.SPEED -> Icons.Rounded.Speed to R.string.tile_speed
                    LiveCardItem.BATTERY -> Icons.Rounded.BatteryChargingFull to R.string.tile_battery
                    LiveCardItem.TEMPERATURE -> Icons.Rounded.Thermostat to R.string.live_setting_temperature
                    LiveCardItem.RANGE -> Icons.Rounded.Route to R.string.tile_range
                    LiveCardItem.TRIP_DISTANCE -> Icons.Rounded.Timeline to R.string.live_setting_distance
                    LiveCardItem.MAX_SPEED -> Icons.Rounded.Speed to R.string.trip_max
                }
                switchRow(icon, stringResource(label), item in config.items) { onChange(config.withItem(item, it)) }
            }
        }
    }
    item(key = "live-bar", contentType = "expander") {
        expand(Icons.Rounded.LinearScale, stringResource(R.string.live_setting_bar), stringResource(config.bar.label)) {
            LiveChoices(LiveBar.entries, config.bar, { it.label }) { onChange(config.copy(bar = it)) }
        }
    }
    for (first in listOf(true, false)) {
        item(key = if (first) "live-action-1" else "live-action-2", contentType = "expander") {
            val selected = if (first) config.firstAction else config.secondAction
            val title = if (first) R.string.live_action_first else R.string.live_action_second
            expand(Icons.Rounded.TouchApp, stringResource(title), stringResource(selected.label)) {
                LiveChoices(LiveAction.entries, selected, { it.label }) { onChange(config.withAction(first, it)) }
            }
        }
    }
    item(key = "live-chip", contentType = "expander") {
        val available = Build.VERSION.SDK_INT >= 36
        val summary = if (available) config.chip.label else R.string.live_chip_requires_android
        expand(Icons.Rounded.NotificationsActive, stringResource(R.string.live_setting_chip), stringResource(summary)) {
            if (available) {
                LiveChoices(LiveChip.entries, config.chip, { it.label }) { onChange(config.copy(chip = it)) }
                val context = LocalContext.current
                TextButton(onClick = { IonNotifications.openChipSettings(context) }) {
                    Text(stringResource(R.string.live_chip_system_settings))
                }
            }
        }
    }
    item(key = "live-reset", contentType = "button") {
        TextButton(onClick = { onChange(LiveCardConfig()) }, enabled = config != LiveCardConfig()) {
            Text(stringResource(R.string.live_settings_reset))
        }
    }
}

@Composable
private fun <T> LiveChoices(options: List<T>, selected: T, label: (T) -> Int, onChange: (T) -> Unit) {
    Column(Modifier.selectableGroup()) {
        for (option in options) {
            val active = option == selected
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .selectable(active, role = Role.RadioButton) { onChange(option) }.padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                RadioButton(selected = active, onClick = null)
                Text(stringResource(label(option)), style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

private val LiveBar.label get() = when (this) {
    LiveBar.BATTERY -> R.string.tile_battery
    LiveBar.SPEED -> R.string.live_bar_speed
    LiveBar.PWM -> R.string.tile_pwm
    LiveBar.OFF -> R.string.live_option_off
}

private val LiveAction.label get() = when (this) {
    LiveAction.LOW_BEAM -> R.string.live_low_beam
    LiveAction.HIGH_BEAM -> R.string.control_high_beam
    LiveAction.DISCONNECT -> R.string.disconnect
    LiveAction.OPEN_APP -> R.string.live_open_app
    LiveAction.OFF -> R.string.live_action_none
}

private val LiveChip.label get() = when (this) {
    LiveChip.AUTO -> R.string.live_setting_chip_auto
    LiveChip.SPEED -> R.string.tile_speed
    LiveChip.BATTERY -> R.string.tile_battery
    LiveChip.OFF -> R.string.live_option_off
}
