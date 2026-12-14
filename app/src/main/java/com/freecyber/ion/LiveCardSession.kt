package com.freecyber.ion

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import java.util.UUID

/**
 * Owns the live chip for one foreground-service session, independently of BLE reconnects:
 * debounced motion, the user's swipe-away (whole session) and soft demotions that last until the next ride.
 */
internal class LiveCardSession(
    private val context: Context,
    private val activeCard: () -> Notification? = {
        context.getSystemService(NotificationManager::class.java).activeNotifications
            .firstOrNull { it.id == IonNotifications.LIVE_ID && it.tag == null }?.notification
    },
    private val now: () -> Long = SystemClock::elapsedRealtime,
) {
    private val identity = Uri.parse("ion://live-card/${UUID.randomUUID()}")
    private val dismissal = PendingIntent.getService(context, 4,
        Intent(context, WheelService::class.java).setAction(WheelService.ACTION_DISMISS_LIVE).setData(identity),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    private val motion = LiveMotion()
    /** The card was swiped away (deleteIntent): no chip for the rest of this session. */
    private var dismissed = false
    /** The system demoted the chip, or the capsule was hidden at rest: no chip until the next ride starts. */
    private var heldUntilRide = false
    private var selection: Triple<LiveChip, LiveChip, LiveChip>? = null
    private var requestedPromotion = false
    private var observedPromotion = false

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
            heldUntilRide = false
            requestedPromotion = false
            observedPromotion = false
        }
        selection = next
        val moving = updateMotion(state)
        observePromotion()
        if (!moving && isOursAndPromoted() && ColorOsCapsule.isHidden(context)) {
            // ColorOS re-opens a hidden capsule on every notify(). Hand back a plain card that keeps updating
            // instead of freezing it; the chip returns when the wheel starts moving again.
            heldUntilRide = true
        }
        val effective = if (dismissed || heldUntilRide) config.copy(chip = LiveChip.OFF) else config
        return IonNotifications.live(context, state, trip, reconnecting, attempt, effective, moving).apply {
            deleteIntent = dismissal
            requestedPromotion = NotificationCompat.isRequestPromotedOngoing(this)
            // A disconnected/off card is our own demotion, not a system/user dismissal.
            if (!requestedPromotion) observedPromotion = false
        }
    }

    private fun updateMotion(state: WheelState): Boolean {
        val telemetry = state.telemetry.takeIf { state.verifiedV12 && state.phase == Phase.CONNECTED }
        if (telemetry == null) {
            motion.reset()
            return false
        }
        val wasMoving = motion.moving
        val moving = motion.update(telemetry.speed, now())
        if (moving && !wasMoving) heldUntilRide = false
        return moving
    }

    private fun isOursAndPromoted(): Boolean {
        if (Build.VERSION.SDK_INT < 36 || !requestedPromotion) return false
        val active = try { activeCard() } catch (_: SecurityException) { null } ?: return false
        // A persisted OEM key from another service session is not evidence that this card was hidden.
        return active.deleteIntent == dismissal && active.flags and Notification.FLAG_PROMOTED_ONGOING != 0
    }

    private fun observePromotion() {
        if (Build.VERSION.SDK_INT < 36 || !requestedPromotion || dismissed || heldUntilRide) return
        val active = try { activeCard() } catch (_: SecurityException) { null } ?: return
        if (active.deleteIntent != dismissal) return
        if (active.flags and Notification.FLAG_PROMOTED_ONGOING != 0) {
            observedPromotion = true
        } else if (observedPromotion) {
            // The flag also drops when the user turns off the per-app Live Updates / Live Alerts switch or an OEM
            // rule fails, so this is not a swipe-away: stop asking for this ride and try once more on the next one.
            heldUntilRide = true
            observedPromotion = false
        }
    }
}
