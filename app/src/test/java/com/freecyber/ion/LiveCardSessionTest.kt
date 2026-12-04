package com.freecyber.ion

import android.app.Application
import android.app.Notification
import android.content.Intent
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
    private fun build(session: LiveCardSession, config: LiveCardConfig = LiveCardConfig(), state: WheelState = ui.wheel) =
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
        val retry = session.build(ui.wheel.copy(phase = Phase.CONNECTING), ui.trip, true, 1, LiveCardConfig())
        assertFalse(NotificationCompat.isRequestPromotedOngoing(retry))
        val config = LiveCardConfig(bar = LiveBar.PWM, firstAction = LiveAction.HIGH_BEAM)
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
    @Test fun systemDemotionWithoutDeleteCallbackSurvivesTelemetryAndRetries() {
        var posted: Notification? = null
        val session = LiveCardSession(context) { posted }
        posted = build(session).apply { flags = flags or Notification.FLAG_PROMOTED_ONGOING }
        // Observe an actual grant before interpreting a missing flag as demotion.
        posted = build(session).apply { flags = flags or Notification.FLAG_PROMOTED_ONGOING }
        posted!!.flags = posted!!.flags and Notification.FLAG_PROMOTED_ONGOING.inv()
        assertFalse(NotificationCompat.isRequestPromotedOngoing(build(session)))
        val retry = ui.wheel.copy(phase = Phase.CONNECTING)
        assertFalse(NotificationCompat.isRequestPromotedOngoing(build(session, state = retry)))
        assertFalse(NotificationCompat.isRequestPromotedOngoing(build(session)))
        assertTrue(NotificationCompat.isRequestPromotedOngoing(build(session, LiveCardConfig(chip = LiveChip.PWM))))
    }

    @Config(sdk = [36])
    @Test fun pendingGrantAndOtherSessionsAreNotMistakenForDemotion() {
        var posted: Notification? = null
        val session = LiveCardSession(context) { posted }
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
        val session = LiveCardSession(context) { posted }
        posted = build(session).apply { flags = flags or Notification.FLAG_PROMOTED_ONGOING }
        build(session)
        posted = build(session, state = ui.wheel.copy(phase = Phase.CONNECTING))
        assertTrue(NotificationCompat.isRequestPromotedOngoing(build(session)))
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
