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

    private fun wheelAt(speed: Double): WheelState = ui.wheel.let { wheel ->
        wheel.copy(telemetry = wheel.telemetry!!.copy(speed = speed))
    }

    private fun capsule(hidden: Boolean, key: String = notificationKey()): String =
        """{"enable":${if (hidden) 1 else 0},"curState":1,"curList":["$key"]}"""

    private fun notificationKey(): String {
        val uid = context.applicationInfo.uid
        return "${uid / 100_000}|${context.packageName}|${IonNotifications.LIVE_ID}|null|$uid"
    }

    @Config(sdk = [36])
    @Test fun colorOsCollapsePausesPostsAndNativeRevealResumesWithoutDismissingChip() {
        var posted: Notification? = null
        val session = LiveCardSession(context) { posted }
        posted = build(session).apply { flags = flags or Notification.FLAG_PROMOTED_ONGOING }
        Settings.Global.putString(context.contentResolver, "statusbar_input_transfer", capsule(true))
        repeat(3) { assertTrue(session.shouldDeferUpdate(wheelAt(0.0), LiveCardConfig())) }
        Settings.Global.putString(context.contentResolver, "statusbar_input_transfer", capsule(false))
        assertFalse(session.shouldDeferUpdate(wheelAt(0.0), LiveCardConfig()))
        assertTrue(NotificationCompat.isRequestPromotedOngoing(build(session)))
    }

    @Config(sdk = [36])
    @Test fun collapseNeverBlocksLinkStatusOrExplicitSettingsChanges() {
        var posted: Notification? = null
        val session = LiveCardSession(context) { posted }
        posted = build(session).apply { flags = flags or Notification.FLAG_PROMOTED_ONGOING }
        Settings.Global.putString(context.contentResolver, "statusbar_input_transfer", capsule(true))
        assertTrue(session.shouldDeferUpdate(wheelAt(0.0), LiveCardConfig()))
        assertFalse(session.shouldDeferUpdate(wheelAt(0.0).copy(phase = Phase.OFFLINE), LiveCardConfig()))
        assertFalse(session.shouldDeferUpdate(wheelAt(0.0).copy(phase = Phase.CONNECTING), LiveCardConfig()))
        assertFalse(session.shouldDeferUpdate(wheelAt(0.0).copy(telemetry = null), LiveCardConfig()))
        assertFalse(session.shouldDeferUpdate(wheelAt(0.0), LiveCardConfig(chip = LiveChip.PWM)))
        assertFalse(session.shouldDeferUpdate(wheelAt(0.0), LiveCardConfig(bar = LiveBar.OFF)))
    }

    @Config(sdk = [36])
    @Test fun invalidForeignOrOldCapsuleStateDoesNotFreezeNotifications() {
        var posted: Notification? = null
        val session = LiveCardSession(context) { posted }
        posted = build(session)
        for (raw in listOf(null, "", "bad-json", "{}", capsule(false),
            capsule(true, "0|other.app|1|null|12345"),
            capsule(true).replace("\"curState\":1", "\"curState\":32"))) {
            Settings.Global.putString(context.contentResolver, "statusbar_input_transfer", raw)
            assertFalse(raw, session.shouldDeferUpdate(wheelAt(0.0), LiveCardConfig()))
        }
        Settings.Global.putString(context.contentResolver, "statusbar_input_transfer", capsule(true))
        val newSession = LiveCardSession(context) { posted }
        assertFalse(newSession.shouldDeferUpdate(wheelAt(0.0), LiveCardConfig()))
        build(newSession)
        assertFalse(newSession.shouldDeferUpdate(wheelAt(0.0), LiveCardConfig()))
    }

    @Config(sdk = [36])
    @Test fun hiddenChipDefersOnlyStationaryTelemetryAndMovementKeepsPromotion() {
        var posted: Notification? = null
        val session = LiveCardSession(context) { posted }
        posted = build(session).apply { flags = flags or Notification.FLAG_PROMOTED_ONGOING }
        Settings.Global.putString(context.contentResolver, "statusbar_input_transfer", capsule(true))
        for (speed in listOf(0.0, 0.99, -0.99)) {
            assertTrue("Stationary: $speed", session.shouldDeferUpdate(wheelAt(speed), LiveCardConfig()))
        }
        for (speed in listOf(1.0, -1.0, 20.0, -20.0, Double.NaN, Double.POSITIVE_INFINITY)) {
            assertFalse("Moving or invalid: $speed", session.shouldDeferUpdate(wheelAt(speed), LiveCardConfig()))
        }
        posted = build(session, state = wheelAt(10.0)).apply { flags = flags or Notification.FLAG_PROMOTED_ONGOING }
        assertTrue(NotificationCompat.isRequestPromotedOngoing(posted))
        // After another user collapse at rest, pausing remains available in the same session.
        assertTrue(session.shouldDeferUpdate(wheelAt(0.0), LiveCardConfig()))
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
