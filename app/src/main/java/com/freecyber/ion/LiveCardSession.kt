package com.freecyber.ion

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import java.util.UUID
import kotlin.math.abs

/** Owns user dismissal for one foreground-service session, independently of BLE reconnects. */
internal class LiveCardSession(
    private val context: Context,
    private val activeCard: () -> Notification? = {
        context.getSystemService(NotificationManager::class.java).activeNotifications
            .firstOrNull { it.id == IonNotifications.LIVE_ID && it.tag == null }?.notification
    },
) {
    private val identity = Uri.parse("ion://live-card/${UUID.randomUUID()}")
    private val dismissal = PendingIntent.getService(context, 4,
        Intent(context, WheelService::class.java).setAction(WheelService.ACTION_DISMISS_LIVE).setData(identity),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    private var dismissed = false
    private var selection: Triple<LiveChip, LiveChip, LiveChip>? = null
    private var requestedPromotion = false
    private var observedPromotion = false
    private var lastConfig: LiveCardConfig? = null

    fun dismiss(intent: Intent): Boolean {
        if (intent.action != WheelService.ACTION_DISMISS_LIVE || intent.data != identity) return false
        dismissed = true
        return true
    }

    fun build(state: WheelState, trip: TripStats, reconnecting: Boolean, attempt: Int, config: LiveCardConfig): Notification {
        val next = Triple(config.chip, config.chipMoving, config.chipStopped)
        // Only a deliberate change to the chip modes restores it; telemetry, retry and other preferences do not.
        if (selection != null && selection != next) {
            dismissed = false
            requestedPromotion = false
            observedPromotion = false
        }
        observePromotion()
        selection = next
        val effective = if (dismissed) config.copy(chip = LiveChip.OFF) else config
        return IonNotifications.live(context, state, trip, reconnecting, attempt, effective).apply {
            deleteIntent = dismissal
            lastConfig = config
            requestedPromotion = NotificationCompat.isRequestPromotedOngoing(this)
            // A disconnected/off card is our own demotion, not a system/user dismissal.
            if (!requestedPromotion) observedPromotion = false
        }
    }

    fun shouldDeferUpdate(state: WheelState, config: LiveCardConfig): Boolean {
        if (Build.VERSION.SDK_INT < 36 || dismissed || !requestedPromotion || config != lastConfig) return false
        val telemetry = state.telemetry ?: return false
        if (!state.verifiedV12 || state.phase != Phase.CONNECTED || config.chipAt(telemetry.speed) == LiveChip.OFF) return false
        // A hidden capsule stays quiet only while stationary; moving telemetry takes priority.
        if (!telemetry.speed.isFinite() || abs(telemetry.speed) >= TripRecorder.MOVING_KMH) return false
        if (!ColorOsCapsule.isHidden(context)) return false
        val active = try { activeCard() } catch (_: SecurityException) { null } ?: return false
        // A persisted OEM key from another service session is not evidence that this card was hidden.
        return active.deleteIntent == dismissal && active.flags and Notification.FLAG_PROMOTED_ONGOING != 0
    }

    private fun observePromotion() {
        if (Build.VERSION.SDK_INT < 36 || !requestedPromotion || dismissed) return
        val active = try { activeCard() } catch (_: SecurityException) { null } ?: return
        if (active.deleteIntent != dismissal) return
        if (active.flags and Notification.FLAG_PROMOTED_ONGOING != 0) {
            observedPromotion = true
        } else if (observedPromotion) {
            // Some system UIs demote without sending deleteIntent. Do not promote it again.
            dismissed = true
        }
    }
}
