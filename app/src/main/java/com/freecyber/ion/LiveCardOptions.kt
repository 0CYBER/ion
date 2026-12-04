package com.freecyber.ion

import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Icon
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.LifecycleResumeEffect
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
    // Keep keyed lazy rows alive for their exit fade when the live toggle removes them.
    fun option(key: String, contentType: String, content: @Composable ColumnScope.() -> Unit) {
        item(key = key, contentType = contentType) {
            Column(Modifier.fillMaxWidth().animateItem(), content = content)
        }
    }
    option(key = "live-heading", contentType = "section") { header(stringResource(R.string.live_settings_title)) }
    option(key = "live-fields", contentType = "expander") {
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
    option(key = "live-bar", contentType = "expander") {
        expand(config.bar.icon, stringResource(R.string.live_setting_bar), stringResource(config.bar.label)) {
            LiveChoices(LiveBar.entries, config.bar, { it.label }, { it.icon }) { onChange(config.copy(bar = it)) }
        }
    }
    for (first in listOf(true, false)) {
        option(key = if (first) "live-action-1" else "live-action-2", contentType = "expander") {
            val selected = if (first) config.firstAction else config.secondAction
            val title = if (first) R.string.live_action_first else R.string.live_action_second
            expand(selected.icon, stringResource(title), stringResource(selected.label)) {
                LiveChoices(LiveAction.entries, selected, { it.label }, { it.icon }) { onChange(config.withAction(first, it)) }
            }
        }
    }
    option(key = "live-chip", contentType = "expander") {
        LiveChipSettings(config, onChange, expand)
    }
    if (Build.VERSION.SDK_INT >= 36 && config.chip == LiveChip.AUTO) {
        option(key = "live-chip-moving", contentType = "expander") {
            expand(Icons.Rounded.Speed, stringResource(R.string.live_chip_moving), stringResource(config.chipMoving.label)) {
                LiveChoices(LiveChip.entries.filter { it != LiveChip.AUTO }, config.chipMoving, { it.label }, { it.icon }) {
                    onChange(config.copy(chipMoving = it))
                }
            }
        }
        option(key = "live-chip-stopped", contentType = "expander") {
            expand(Icons.Rounded.Pause, stringResource(R.string.live_chip_stopped), stringResource(config.chipStopped.label)) {
                LiveChoices(LiveChip.entries.filter { it != LiveChip.AUTO }, config.chipStopped, { it.label }, { it.icon }) {
                    onChange(config.copy(chipStopped = it))
                }
            }
        }
    }
    option(key = "live-reset", contentType = "button") {
        TextButton(onClick = { onChange(LiveCardConfig()) }, enabled = config != LiveCardConfig()) {
            Text(stringResource(R.string.live_settings_reset))
        }
    }
}

@Composable
private fun LiveChipSettings(
    config: LiveCardConfig,
    onChange: (LiveCardConfig) -> Unit,
    expand: @Composable (ImageVector, String, String, @Composable ColumnScope.() -> Unit) -> Unit,
) {
    val context = LocalContext.current
    val available = Build.VERSION.SDK_INT >= 36
    var allowed by remember(context) { mutableStateOf(IonNotifications.canPromote(context)) }
    LifecycleResumeEffect(context) {
        allowed = IonNotifications.canPromote(context)
        onPauseOrDispose { }
    }
    val needsPermission = available && config.chip != LiveChip.OFF && !allowed
    val summary = when {
        !available -> stringResource(R.string.live_chip_requires_android)
        needsPermission -> stringResource(R.string.live_chip_needs_permission)
        else -> stringResource(config.chip.label)
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        expand(Icons.Rounded.NotificationsActive, stringResource(R.string.live_setting_chip), summary) {
            if (available) {
                LiveChoices(LiveChip.entries, config.chip, { it.label }, { it.icon }) { choice ->
                    // A changed mode is handled by MainActivity; tapping the selected mode is still an explicit request.
                    if (choice == config.chip && needsPermission) IonNotifications.openChipSettings(context)
                    onChange(config.copy(chip = choice))
                }
                if (!needsPermission) TextButton(onClick = { IonNotifications.openChipSettings(context) }) {
                    Text(stringResource(R.string.live_chip_system_settings))
                }
            }
        }
        if (needsPermission) androidx.compose.material3.FilledTonalButton(onClick = { IonNotifications.openChipSettings(context) }) {
            Text(stringResource(R.string.live_chip_allow))
        }
    }
}

@Composable
private fun <T> LiveChoices(options: List<T>, selected: T, label: (T) -> Int, icon: (T) -> ImageVector, onChange: (T) -> Unit) {
    Column(Modifier.selectableGroup()) {
        for (option in options) {
            val active = option == selected
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .selectable(active, role = Role.RadioButton) { onChange(option) }.padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                RadioButton(selected = active, onClick = null)
                Icon(icon(option), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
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
    LiveChip.PWM -> R.string.tile_pwm
    LiveChip.POWER -> R.string.tile_power
    LiveChip.VOLTAGE -> R.string.metric_voltage
    LiveChip.MOTOR_TEMP -> R.string.live_chip_motor_temperature
    LiveChip.MOS_TEMP -> R.string.live_chip_mos_temperature
    LiveChip.TRIP_DISTANCE -> R.string.live_setting_distance
    LiveChip.RANGE -> R.string.tile_range
    LiveChip.OFF -> R.string.live_option_off
}

internal val LiveBar.icon: ImageVector get() = when (this) {
    LiveBar.BATTERY -> Icons.Rounded.BatteryFull
    LiveBar.SPEED -> Icons.Rounded.Speed
    LiveBar.PWM -> Icons.Rounded.Equalizer
    LiveBar.OFF -> Icons.Rounded.VisibilityOff
}

internal val LiveAction.icon: ImageVector get() = when (this) {
    LiveAction.LOW_BEAM -> Icons.Rounded.Lightbulb
    LiveAction.HIGH_BEAM -> Icons.Rounded.Highlight
    LiveAction.DISCONNECT -> Icons.Rounded.LinkOff
    LiveAction.OPEN_APP -> Icons.AutoMirrored.Rounded.OpenInNew
    LiveAction.OFF -> Icons.Rounded.Close
}

internal val LiveChip.icon: ImageVector get() = when (this) {
    LiveChip.AUTO -> Icons.Rounded.Autorenew
    LiveChip.SPEED -> Icons.Rounded.Speed
    LiveChip.BATTERY -> Icons.Rounded.BatteryFull
    LiveChip.PWM -> Icons.Rounded.Equalizer
    LiveChip.POWER -> Icons.Rounded.Bolt
    LiveChip.VOLTAGE -> Icons.Rounded.ElectricBolt
    LiveChip.MOTOR_TEMP -> Icons.Rounded.Thermostat
    LiveChip.MOS_TEMP -> Icons.Rounded.Memory
    LiveChip.TRIP_DISTANCE -> Icons.Rounded.Route
    LiveChip.RANGE -> Icons.Rounded.Navigation
    LiveChip.OFF -> Icons.Rounded.VisibilityOff
}
