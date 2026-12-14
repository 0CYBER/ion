package com.freecyber.ion

import android.app.Application
import android.app.Notification
import android.content.Intent
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35, 36], application = Application::class, qualifiers = "ru")
class LiveCardSessionTest {
    private val context get() = ApplicationProvider.getApplicationContext<Application>()
    private val ui get() = Samples.live()
    /** A chip at rest too, so promotion does not wait for the debounced start of a ride. */
    private val base = LiveCardConfig(chipStopped = LiveChip.BATTERY)
    private fun build(session: LiveCardSession, config: LiveCardConfig = base, state: WheelState = ui.wheel) =
        session.build(state, ui.trip, false, 0, config)
    private fun dismissal(card: Notification): Intent = shadowOf(card.deleteIntent).savedIntent

    @Test fun dismissingChipSurvivesUpdatesAndAutoModeTransitionsWithoutFreezingTelemetry() {
        val session = LiveCardSession(context)
        val first = build(session)
        assertTrue(NotificationCompat.isRequestPromotedOngoing(first))
        assertTrue(session.dismiss(dismissal(first)))
        for (speed in listOf(0.0, 15.0, 25.0)) {
            val state = ui.wheel.copy(telemetry = ui.wheel.telemetry!!.copy(speed = speed))
            val next = build(session, state = state)
            assertFalse(NotificationCompat.isRequestPromotedOngoing(next))
            assertNull(NotificationCompat.getShortCriticalText(next))
            assertTrue(next.extras.getCharSequence(Notification.EXTRA_TITLE).toString().contains(speed.fmt(1)))
            assertEquals(2, next.actions.size)
            assertEquals(first.`when`, next.`when`)
            assertEquals(first.deleteIntent, next.deleteIntent)
        }
    }

    @Test fun retriesAndUnrelatedPreferencesDoNotReenableChip() {
        val session = LiveCardSession(context)
        session.dismiss(dismissal(build(session)))
        val retry = session.build(ui.wheel.copy(phase = Phase.CONNECTING), ui.trip, true, 1, base)
        assertFalse(NotificationCompat.isRequestPromotedOngoing(retry))
        val config = base.copy(bar = LiveBar.PWM, firstAction = LiveAction.HIGH_BEAM)
            .withItem(LiveCardItem.RANGE, false)
        assertFalse(NotificationCompat.isRequestPromotedOngoing(build(session, config)))
        assertFalse(NotificationCompat.isRequestPromotedOngoing(build(session, config)))
    }

    @Test fun explicitChipSelectionAndNewSessionCanRestorePromotion() {
        val session = LiveCardSession(context)
        session.dismiss(dismissal(build(session)))
        val restored = build(session, LiveCardConfig(chip = LiveChip.PWM))
        assertTrue(NotificationCompat.isRequestPromotedOngoing(restored))
        session.dismiss(dismissal(restored))
        assertFalse(NotificationCompat.isRequestPromotedOngoing(build(session, LiveCardConfig(chip = LiveChip.PWM))))
        assertTrue(NotificationCompat.isRequestPromotedOngoing(build(LiveCardSession(context))))
    }

    @Test fun callbackFromPreviousSessionCannotDismissTheNextSession() {
        val previous = LiveCardSession(context)
        val next = LiveCardSession(context)
        val oldCard = build(previous)
        val newCard = build(next)
        assertNotEquals(oldCard.deleteIntent, newCard.deleteIntent)
        assertFalse(next.dismiss(dismissal(oldCard)))
        assertFalse(next.dismiss(Intent(WheelService.ACTION_DISMISS_LIVE)))
        assertTrue(NotificationCompat.isRequestPromotedOngoing(build(next)))
    }

    @Config(sdk = [36])
    @Test fun systemDemotionHoldsForTheRideAndRetriesOnTheNextOne() {
        var posted: Notification? = null
        var clock = 0L
        val session = LiveCardSession(context, { posted }) { clock }
        fun at(speed: Double, config: LiveCardConfig = LiveCardConfig()): Notification {
            clock += 1_000
            return build(session, config, wheelAt(speed))
        }
        repeat(4) { posted = at(20.0).apply { flags = flags or Notification.FLAG_PROMOTED_ONGOING } }
        assertTrue(NotificationCompat.isRequestPromotedOngoing(posted!!))
        // The flag can drop because the per-app Live Updates switch was turned off: not a swipe-away.
        posted!!.flags = posted!!.flags and Notification.FLAG_PROMOTED_ONGOING.inv()
        repeat(5) { posted = at(20.0); assertFalse(NotificationCompat.isRequestPromotedOngoing(posted!!)) }
        val retry = ui.wheel.copy(phase = Phase.CONNECTING)
        assertFalse(NotificationCompat.isRequestPromotedOngoing(build(session, LiveCardConfig(), retry)))
        repeat(10) { posted = at(0.0) }
        repeat(3) { posted = at(20.0) }
        assertTrue(NotificationCompat.isRequestPromotedOngoing(posted!!))
    }

    @Config(sdk = [36])
    @Test fun balancingJitterAtRestNeitherShowsNorFlapsTheAutoChip() {
        var clock = 0L
        val session = LiveCardSession(context, { null }) { clock }
        fun at(speed: Double): Boolean {
            clock += 1_000
            return NotificationCompat.isRequestPromotedOngoing(build(session, LiveCardConfig(), wheelAt(speed)))
        }
        for (speed in listOf(0.0, 1.2, 2.8, 0.4, 3.5, 0.9, 2.0, 1.1, 4.0, 0.0)) assertFalse("jitter $speed", at(speed))
        repeat(2) { assertFalse(at(12.0)) }
        assertTrue(at(12.0))
        // Short slow-downs keep the ride chip; only a sustained stop removes it.
        for (speed in listOf(0.5, 0.0, 2.0, 0.3, 0.0, 0.0, 0.0, 0.0)) assertTrue("slow $speed", at(speed))
        repeat(3) { assertTrue(at(0.0)) }
        assertFalse(at(0.0))
    }

    @Config(sdk = [36])
    @Test fun pendingGrantAndOtherSessionsAreNotMistakenForDemotion() {
        var posted: Notification? = null
        val session = LiveCardSession(context, { posted })
        posted = build(session)
        repeat(3) { assertTrue(NotificationCompat.isRequestPromotedOngoing(build(session))) }
        posted!!.flags = posted!!.flags or Notification.FLAG_PROMOTED_ONGOING
        build(session)
        // A missing active card or one from a different session does not prove a user demotion.
        posted = null
        assertTrue(NotificationCompat.isRequestPromotedOngoing(build(session)))
        posted = build(LiveCardSession(context))
        assertTrue(NotificationCompat.isRequestPromotedOngoing(build(session)))
    }

    @Config(sdk = [36])
    @Test fun reconnectAfterOurOwnNonPromotedCardDoesNotLookLikeSystemDemotion() {
        var posted: Notification? = null
        val session = LiveCardSession(context, { posted })
        posted = build(session).apply { flags = flags or Notification.FLAG_PROMOTED_ONGOING }
        build(session)
        posted = build(session, state = ui.wheel.copy(phase = Phase.CONNECTING))
        assertTrue(NotificationCompat.isRequestPromotedOngoing(build(session)))
    }

    private fun wheelAt(speed: Double): WheelState = ui.wheel.let { wheel ->
        wheel.copy(telemetry = wheel.telemetry!!.copy(speed = speed))
    }

    private fun capsule(hidden: Boolean, key: String = notificationKey()): String =
        """{"enable":${if (hidden) 1 else 0},"curState":1,"curList":["$key"]}"""

    private fun notificationKey(): String {
        val uid = context.applicationInfo.uid
        return "${uid / 100_000}|${context.packageName}|${IonNotifications.LIVE_ID}|null|$uid"
    }

    private val restChip = LiveCardConfig(chipStopped = LiveChip.BATTERY)

    @Config(sdk = [36])
    @Test fun colorOsCapsuleHiddenAtRestBecomesALiveUpdatingPlainCardUntilTheNextRide() {
        var posted: Notification? = null
        var clock = 0L
        val session = LiveCardSession(context, { posted }) { clock }
        fun at(speed: Double, battery: Double = 80.0): Notification {
            clock += 1_000
            val wheel = wheelAt(speed).let { it.copy(telemetry = it.telemetry!!.copy(battery = battery)) }
            return build(session, restChip, wheel).also { card ->
                if (NotificationCompat.isRequestPromotedOngoing(card)) card.flags = card.flags or Notification.FLAG_PROMOTED_ONGOING
                posted = card
            }
        }
        assertTrue(NotificationCompat.isRequestPromotedOngoing(at(0.0)))
        Settings.Global.putString(context.contentResolver, "statusbar_input_transfer", capsule(true))
        val plain = at(0.0, battery = 79.0)
        assertFalse(NotificationCompat.isRequestPromotedOngoing(plain))
        assertTrue(plain.extras.getCharSequence(Notification.EXTRA_TITLE).toString().contains("79"))
        Settings.Global.putString(context.contentResolver, "statusbar_input_transfer", capsule(false))
        repeat(5) { assertFalse(NotificationCompat.isRequestPromotedOngoing(at(0.0))) }
        repeat(2) { at(15.0) }
        assertTrue(NotificationCompat.isRequestPromotedOngoing(at(15.0)))
    }

    @Config(sdk = [36])
    @Test fun hiddenCapsuleNeverDemotesARideOrLinkStatus() {
        var posted: Notification? = null
        var clock = 0L
        val session = LiveCardSession(context, { posted }) { clock }
        repeat(3) {
            clock += 1_000
            posted = build(session, restChip, wheelAt(20.0)).apply { flags = flags or Notification.FLAG_PROMOTED_ONGOING }
        }
        Settings.Global.putString(context.contentResolver, "statusbar_input_transfer", capsule(true))
        // Riding takes priority over a hidden capsule; a brief slow-down is still part of the ride.
        for (speed in listOf(20.0, 0.5, 0.0, 18.0)) {
            clock += 1_000
            posted = build(session, restChip, wheelAt(speed)).apply { flags = flags or Notification.FLAG_PROMOTED_ONGOING }
            assertTrue("speed $speed", NotificationCompat.isRequestPromotedOngoing(posted!!))
        }
        assertFalse(NotificationCompat.isRequestPromotedOngoing(build(session, restChip, wheelAt(0.0).copy(phase = Phase.OFFLINE))))
    }

    @Config(sdk = [36])
    @Test fun invalidForeignOrOldCapsuleStateKeepsTheRestChip() {
        var posted: Notification? = null
        val session = LiveCardSession(context, { posted })
        posted = build(session, restChip, wheelAt(0.0)).apply { flags = flags or Notification.FLAG_PROMOTED_ONGOING }
        for (raw in listOf(null, "", "bad-json", "{}", capsule(false),
            capsule(true, "0|other.app|1|null|12345"),
            capsule(true).replace("\"curState\":1", "\"curState\":32"))) {
            Settings.Global.putString(context.contentResolver, "statusbar_input_transfer", raw)
            posted = build(session, restChip, wheelAt(0.0)).apply { flags = flags or Notification.FLAG_PROMOTED_ONGOING }
            assertTrue(raw, NotificationCompat.isRequestPromotedOngoing(posted!!))
        }
        // A hidden key persisted by the OEM for an earlier card is ignored until this session's card is promoted.
        Settings.Global.putString(context.contentResolver, "statusbar_input_transfer", capsule(true))
        val newSession = LiveCardSession(context, { posted })
        assertTrue(NotificationCompat.isRequestPromotedOngoing(build(newSession, restChip, wheelAt(0.0))))
    }

    @Test fun lateDismissalDoesNotPromoteOrReviveAnEndedService() {
        val oldIntent = dismissal(build(LiveCardSession(context)))
        val controller = Robolectric.buildService(WheelService::class.java).create()
        try {
            val service = controller.get()
            service.onStartCommand(oldIntent, 0, 1)
            assertTrue(shadowOf(service).isStoppedBySelf)
            assertEquals(0, shadowOf(service).lastForegroundNotificationId)
        } finally { controller.destroy() }
    }
}
