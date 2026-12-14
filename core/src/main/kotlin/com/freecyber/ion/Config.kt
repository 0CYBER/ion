package com.freecyber.ion

/** User-tunable alert thresholds; 0 disables a numeric alert. Pure data so AlertEngine stays testable. */
data class AlertConfig(
    val batteryLowPercent: Int = 20,
    val temperatureHighC: Int = 75,
    val speedHighKmh: Int = 0,
    val disconnect: Boolean = true,
    val wheelErrors: Boolean = true,
    /** Speak alerts aloud (text-to-speech). */
    val voice: Boolean = false,
    /** Speak the battery level at every 10 % lost. */
    val voiceBattery: Boolean = false,
    /** Tell the rider when charging reaches this level (0 = off); many riders stop at 80-90 % to spare the pack. */
    val chargeTargetPercent: Int = 0,
    /** Distinct vibration pattern per alert kind, readable through a pocket without looking at the phone. */
    val vibrate: Boolean = false,
) {
    companion object {
        val CHARGE_RANGE = 0..100
        const val CHARGE_STEP = 5
        val BATTERY_RANGE = 0..60
        val TEMPERATURE_RANGE = 0..100
        val SPEED_RANGE = 0..70
    }
}

/** Background behaviour; the defaults keep the link alive while the screen is off, as a companion app should. */
data class BackgroundConfig(
    val keepAlive: Boolean = true,
    val autoReconnect: Boolean = true,
    val liveNotification: Boolean = true,
    val keepScreenOn: Boolean = false,
    /** Reconnect to the saved wheel when the app is opened. */
    val connectOnLaunch: Boolean = true,
    /** Record a GPS track with every ride. */
    val gpsTrack: Boolean = true,
    /** Automatic reconnect attempts after the link drops; 0 is "no limit" (see [ReconnectPolicy.limit]). */
    val reconnectAttempts: Int = ReconnectPolicy.DEFAULT_ATTEMPTS,
    val liveCard: LiveCardConfig = LiveCardConfig(),
)

enum class LiveCardItem { SPEED, BATTERY, TEMPERATURE, RANGE, TRIP_DISTANCE, MAX_SPEED }

enum class LiveBar { BATTERY, SPEED, PWM, OFF }
enum class LiveAction { LOW_BEAM, HIGH_BEAM, DISCONNECT, OPEN_APP, OFF }

enum class LiveChip { AUTO, SPEED, BATTERY, PWM, POWER, VOLTAGE, MOTOR_TEMP, MOS_TEMP, TRIP_DISTANCE, RANGE, OFF }

data class LiveCardConfig(
    val items: Set<LiveCardItem> = LiveCardItem.entries.toSet(),
    val chip: LiveChip = LiveChip.AUTO,
    val bar: LiveBar = LiveBar.BATTERY,
    val firstAction: LiveAction = LiveAction.LOW_BEAM,
    val secondAction: LiveAction = LiveAction.DISCONNECT,
    val chipMoving: LiveChip = LiveChip.SPEED,
    /** Off by default: a Live Update belongs to the ride itself, not to a wheel standing still or charging. */
    val chipStopped: LiveChip = LiveChip.OFF,
) {
    fun withItem(item: LiveCardItem, visible: Boolean) = copy(items = if (visible) items + item else items - item)

    /** Undebounced fallback for callers without a [LiveMotion] (previews, widgets). */
    fun chipAt(speed: Double?): LiveChip =
        chipFor(speed != null && speed.isFinite() && kotlin.math.abs(speed) >= TripRecorder.MOVING_KMH)

    fun chipFor(moving: Boolean): LiveChip {
        if (chip != LiveChip.AUTO) return chip
        val selected = if (moving) chipMoving else chipStopped
        return selected.takeUnless { it == LiveChip.AUTO } ?: if (moving) LiveChip.SPEED else LiveChip.BATTERY
    }

    // Choosing an action already in the other slot swaps the buttons rather than duplicating it.
    fun withAction(first: Boolean, action: LiveAction): LiveCardConfig = when {
        first -> copy(firstAction = action, secondAction = if (action == secondAction && action != LiveAction.OFF) firstAction else secondAction)
        else -> copy(secondAction = action, firstAction = if (action == firstAction && action != LiveAction.OFF) secondAction else firstAction)
    }
}
