package com.freecyber.ion

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import kotlin.math.abs
import kotlin.math.roundToInt

/** Separate channels for ride updates, the background link service and alerts. */
object IonNotifications {
    const val CHANNEL_LIVE = "ride_live"
    const val CHANNEL_GPS = "ride_gps"
    const val CHANNEL_ALERTS = "ride_alerts"
    const val CHANNEL_LINK = "link_state"
    const val LIVE_ID = 1
    const val GPS_ID = 3
    private const val ALERT_BASE_ID = 100

    fun createChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.cancel(2)
        nm.deleteNotificationChannel("wheel_service")
        nm.createNotificationChannels(listOf(
            NotificationChannel(CHANNEL_LIVE, context.getString(R.string.channel_live), NotificationManager.IMPORTANCE_LOW).apply {
                description = context.getString(R.string.channel_live_hint); setShowBadge(false)
            },
            NotificationChannel(CHANNEL_GPS, context.getString(R.string.gps_recording_notification), NotificationManager.IMPORTANCE_LOW).apply {
                setSound(null, null)
                setShowBadge(false)
            },
            NotificationChannel(CHANNEL_ALERTS, context.getString(R.string.channel_alerts), NotificationManager.IMPORTANCE_HIGH).apply {
                description = context.getString(R.string.channel_alerts_hint); enableVibration(true)
            },
            NotificationChannel(CHANNEL_LINK, context.getString(R.string.channel_link), NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = context.getString(R.string.channel_link_hint)
            }))
    }

    fun canPost(context: Context): Boolean = Build.VERSION.SDK_INT < 33 ||
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun canPostLive(context: Context): Boolean = canPost(context) &&
        context.getSystemService(NotificationManager::class.java)
            ?.getNotificationChannel(CHANNEL_LIVE)?.importance != NotificationManager.IMPORTANCE_NONE

    fun canPromote(context: Context): Boolean = Build.VERSION.SDK_INT >= 36 &&
        context.getSystemService(NotificationManager::class.java)?.canPostPromotedNotifications() == true

    internal fun shouldRequestChipPermission(previous: BackgroundConfig, next: BackgroundConfig): Boolean =
        next.liveNotification && next.liveCard.chip != LiveChip.OFF && (
            !previous.liveNotification || previous.liveCard.chip != next.liveCard.chip ||
                previous.liveCard.chipMoving != next.liveCard.chipMoving ||
                previous.liveCard.chipStopped != next.liveCard.chipStopped)

    internal fun openChipSettings(context: Context) {
        val actions = if (Build.VERSION.SDK_INT >= 36) listOf(
            Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS, Settings.ACTION_APP_NOTIFICATION_SETTINGS
        ) else listOf(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        for (action in actions) {
            val intent = Intent(action).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { context.startActivity(intent) }.isSuccess) return
        }
    }

    internal fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(context, 0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    internal fun serviceAction(context: Context, action: String, code: Int): PendingIntent = PendingIntent.getService(context, code,
        Intent(context, WheelService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    fun gpsRecording(context: Context, status: GpsStatus = GpsStatus.WAITING): android.app.Notification =
        NotificationCompat.Builder(context, CHANNEL_GPS)
            .setSmallIcon(R.drawable.ic_stat_ion)
            .setContentTitle(context.getString(R.string.gps_recording_notification))
            .setContentText(context.getString(when (status) {
                GpsStatus.RECORDING -> R.string.gps_recording
                GpsStatus.DISABLED -> R.string.gps_disabled
                else -> R.string.gps_waiting
            }))
            .setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(openApp(context))
            .addAction(0, context.getString(R.string.disconnect), serviceAction(context, WheelService.ACTION_DISCONNECT, 1))
            .build()

    /** The ongoing card shown by the foreground service: telemetry and link status never mix. */
    fun live(
        context: Context, s: WheelState, trip: TripStats, reconnecting: Boolean, attempt: Int,
        config: LiveCardConfig = LiveCardConfig(),
        /** Debounced motion from [LiveMotion]; null falls back to the raw speed of this sample. */
        moving: Boolean? = null,
    ): android.app.Notification {
        val connected = s.verifiedV12 && s.phase == Phase.CONNECTED
        val t = s.telemetry.takeIf { connected }
        val items = config.items
        val speed = t?.speed?.takeIf { it.isFinite() }?.let(::abs)
        val battery = t?.battery?.takeIf { it.isFinite() }?.roundToInt()?.coerceIn(0, 100)
        val pwm = t?.pwm?.takeIf { it.isFinite() }?.let { abs(it).coerceIn(0.0, 100.0).roundToInt() }
        val speedMax = s.model?.maxSpeedKmh ?: 60
        val scale = when (config.bar) {
            LiveBar.BATTERY -> battery
            LiveBar.SPEED -> speed?.roundToInt()?.coerceAtMost(speedMax)
            LiveBar.PWM -> pwm
            LiveBar.OFF -> null
        }
        val retrying = reconnecting && s.phase in setOf(Phase.CONNECTING, Phase.DISCOVERING, Phase.IDENTIFYING, Phase.ERROR)
        val title = when {
            t != null -> buildList {
                if (t.charging && speed != null && speed < 1.0) add(context.getString(R.string.live_charging))
                else if (LiveCardItem.SPEED in items && speed != null) add(context.getString(R.string.widget_speed, speed.fmt(1)))
                if (LiveCardItem.BATTERY in items && battery != null) add(context.getString(R.string.live_chip_battery, battery))
            }.joinToString(" · ").ifEmpty { context.getString(R.string.live_connected) }
            connected -> context.getString(R.string.live_connected)
            retrying -> context.getString(R.string.live_title_reconnecting)
            else -> context.getString(when (s.phase) {
                Phase.OFFLINE -> if (s.powerOff == PowerOffStatus.OFF) R.string.ble_powered_off else R.string.live_disconnected
                Phase.SCANNING -> R.string.ble_scanning
                Phase.CONNECTING -> R.string.live_title_connecting
                Phase.DISCOVERING -> R.string.ble_discovering
                Phase.IDENTIFYING -> R.string.ble_identifying
                Phase.CONNECTED -> R.string.ble_identifying
                Phase.ERROR -> R.string.live_title_lost
            })
        }
        val text = when {
            t != null -> buildList {
                if (config.bar == LiveBar.PWM && pwm != null) add(context.getString(R.string.live_pwm, pwm))
                if (config.bar == LiveBar.SPEED && LiveCardItem.SPEED !in items && speed != null)
                    add(context.getString(R.string.widget_speed, speed.fmt(1)))
                if (LiveCardItem.TEMPERATURE in items) add(context.getString(R.string.live_temperature, maxOf(t.mosTemp, t.motorTemp)))
                if (LiveCardItem.RANGE in items && t.rangeKm.isFinite()) add(context.getString(R.string.live_range, t.rangeKm.roundToInt()))
                if (LiveCardItem.TRIP_DISTANCE in items && trip.distanceKm.isFinite()) add(context.getString(R.string.live_trip, trip.distanceKm.fmt(1)))
            }.joinToString(" · ").takeIf { it.isNotEmpty() }
            retrying -> if (attempt <= 0 || s.phase == Phase.ERROR) context.getString(R.string.live_retry_waiting)
                else context.getString(R.string.live_text_reconnecting, attempt)
            s.phase == Phase.ERROR -> s.message.takeIf { it.isNotBlank() && it != title }
            else -> null
        }
        val b = NotificationCompat.Builder(context, CHANNEL_LIVE)
            .setSmallIcon(R.drawable.ic_stat_ion)
            .setContentTitle(title).setContentText(text)
            .setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
            // These are current measurements, not new timed events on every telemetry packet.
            .setWhen(0L).setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openApp(context))
        if (connected && t != null) {
            if (scale != null) {
                val max = if (config.bar == LiveBar.SPEED) speedMax else 100
                if (Build.VERSION.SDK_INT >= 36) {
                    b.setStyle(NotificationCompat.ProgressStyle().addProgressSegment(NotificationCompat.ProgressStyle.Segment(max))
                        .setProgress(scale))
                } else {
                    b.setProgress(max, scale, false)
                }
            }
            val chip = when (if (moving != null) config.chipFor(moving) else config.chipAt(speed)) {
                LiveChip.SPEED -> speed?.let { speedChip(context, it) }
                LiveChip.BATTERY -> battery?.let { context.getString(R.string.live_chip_battery, it) }
                LiveChip.PWM -> pwm?.let { context.getString(R.string.live_chip_pwm, it) }
                LiveChip.POWER -> t.power.takeIf { it.isFinite() }?.let { power ->
                    if (abs(power) >= 1_000.0) context.getString(R.string.live_chip_kw, (power / 1_000).fmt(1))
                    else context.getString(R.string.live_chip_watts, power.roundToInt())
                }
                LiveChip.VOLTAGE -> t.voltage.takeIf { it.isFinite() && it >= 0.0 }?.let {
                    context.getString(R.string.live_chip_volts, it.fmt(1))
                }
                LiveChip.MOTOR_TEMP -> t.motorTemp.takeIf { it in -50..180 }?.let { context.getString(R.string.live_chip_temp, it) }
                LiveChip.MOS_TEMP -> t.mosTemp.takeIf { it in -50..180 }?.let { context.getString(R.string.live_chip_temp, it) }
                LiveChip.TRIP_DISTANCE -> trip.distanceKm.takeIf { it.isFinite() && it >= 0.0 }?.let {
                    context.getString(R.string.live_chip_km, it.fmt(if (it < 100) 1 else 0))
                }
                LiveChip.RANGE -> t.rangeKm.takeIf { it.isFinite() && it >= 0.0 }?.let {
                    context.getString(R.string.live_chip_km, it.roundToInt().toString())
                }
                LiveChip.AUTO, LiveChip.OFF -> null
            }
            if (chip != null) b.setRequestPromotedOngoing(true).setShortCriticalText(chip)
            if (LiveCardItem.MAX_SPEED in items && trip.maxSpeed.isFinite())
                b.setSubText(context.getString(R.string.live_subtext, trip.maxSpeed.fmt(1)))
        }
        val canCancel = retrying || s.phase in setOf(Phase.CONNECTING, Phase.DISCOVERING, Phase.IDENTIFYING, Phase.CONNECTED)
        for (action in listOf(config.firstAction, config.secondAction)) {
            when (action) {
                LiveAction.LOW_BEAM -> if (t != null) b.addAction(0,
                    context.getString(if (t.lowBeam) R.string.action_light_off else R.string.action_light_on),
                    serviceAction(context, WheelService.ACTION_TOGGLE_LIGHT, 2))
                LiveAction.HIGH_BEAM -> if (t != null) b.addAction(0,
                    context.getString(if (t.highBeam) R.string.live_high_beam_off else R.string.live_high_beam_on),
                    serviceAction(context, WheelService.ACTION_TOGGLE_HIGH_BEAM, 3))
                LiveAction.DISCONNECT -> if (canCancel) b.addAction(0,
                    context.getString(if (connected) R.string.disconnect else R.string.live_cancel_connection),
                    serviceAction(context, WheelService.ACTION_DISCONNECT, 1))
                LiveAction.OPEN_APP -> b.addAction(0, context.getString(R.string.live_open_app), openApp(context))
                LiveAction.OFF -> Unit
            }
        }
        val notification = b.build()
        if (Build.VERSION.SDK_INT >= 36 && NotificationCompat.isRequestPromotedOngoing(notification) &&
            !notification.hasPromotableCharacteristics()) {
            // Original API 36 requires colorized; newer releases forbid it. Ask the platform, not the brand.
            val colorized = b.setColorized(true).build()
            if (colorized.hasPromotableCharacteristics()) return colorized
        }
        return notification
    }

    private fun speedChip(context: Context, speed: Double): String =
        context.getString(R.string.live_chip_speed, speed.roundToInt())

    fun alert(context: Context, alert: Alert) {
        if (!canPost(context)) return
        val nm = NotificationManagerCompat.from(context)
        if (alert.kind == AlertKind.LINK_RESTORED) { nm.cancel(ALERT_BASE_ID + AlertKind.LINK_LOST.ordinal); return }
        val (title, text) = alertText(context, alert)
        val channel = if (alert.kind == AlertKind.LINK_LOST) CHANNEL_LINK else CHANNEL_ALERTS
        val n = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_stat_ion)
            .setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(if (channel == CHANNEL_ALERTS) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(if (channel == CHANNEL_ALERTS) NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            .setContentIntent(openApp(context))
            .build()
        try { nm.notify(ALERT_BASE_ID + alert.kind.ordinal, n) } catch (_: SecurityException) { }
    }

    internal fun alertText(context: Context, alert: Alert): Pair<String, String> = when (alert.kind) {
        AlertKind.BATTERY_LOW -> context.getString(R.string.alert_battery_title) to context.getString(R.string.alert_battery_text, alert.value)
        AlertKind.BATTERY_CRITICAL -> context.getString(R.string.alert_battery_critical_title) to context.getString(R.string.alert_battery_critical_text, alert.value)
        AlertKind.TEMPERATURE_HIGH -> context.getString(R.string.alert_temp_title) to context.getString(R.string.alert_temp_text, alert.value)
        AlertKind.SPEED_HIGH -> context.getString(R.string.alert_speed_title) to context.getString(R.string.alert_speed_text, alert.value)
        AlertKind.LINK_LOST -> context.getString(R.string.alert_link_title) to context.getString(R.string.alert_link_text)
        AlertKind.LINK_RESTORED -> context.getString(R.string.alert_link_restored) to ""
        AlertKind.WHEEL_ERROR -> context.getString(R.string.alert_error_title) to alert.detail.joinToString(", ") { WheelErrors.label(it) }
        AlertKind.CHARGE_TARGET -> context.getString(R.string.alert_charge_title) to context.getString(R.string.alert_charge_text, alert.value)
    }
}
