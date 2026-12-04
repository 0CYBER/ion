package com.freecyber.ion

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import java.util.UUID

/** Owns user dismissal for one foreground-service session, independently of BLE reconnects. */
internal class LiveCardSession(private val context: Context) {
    private val identity = Uri.parse("ion://live-card/${UUID.randomUUID()}")
    private val dismissal = PendingIntent.getService(context, 4,
        Intent(context, WheelService::class.java).setAction(WheelService.ACTION_DISMISS_LIVE).setData(identity),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    private var dismissed = false
    private var selection: Triple<LiveChip, LiveChip, LiveChip>? = null

    fun dismiss(intent: Intent): Boolean {
        if (intent.action != WheelService.ACTION_DISMISS_LIVE || intent.data != identity) return false
        dismissed = true
        return true
    }

    fun build(state: WheelState, trip: TripStats, reconnecting: Boolean, attempt: Int, config: LiveCardConfig): Notification {
        val next = Triple(config.chip, config.chipMoving, config.chipStopped)
        // Only a deliberate change to the chip modes restores it; telemetry, retry and other preferences do not.
        if (selection != null && selection != next) dismissed = false
        selection = next
        val effective = if (dismissed) config.copy(chip = LiveChip.OFF) else config
        return IonNotifications.live(context, state, trip, reconnecting, attempt, effective).apply {
            deleteIntent = dismissal
        }
    }
}
