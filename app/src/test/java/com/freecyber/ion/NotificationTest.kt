package com.freecyber.ion

import android.app.Application
import android.app.Notification
import android.content.Context
import android.content.Intent
import android.os.Looper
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
import java.time.Duration

/** The ongoing ride card: figures while live, a status-bar chip request, and actions that match the state. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "ru")
class NotificationTest {
    private val context get() = ApplicationProvider.getApplicationContext<Application>()

    // contentView/bigContentView are deprecated, but they are exactly what Android 16 checks before promoting.
    @Suppress("DEPRECATION")
    @Test fun liveCardShowsFiguresChipAndActions() {
        val ui = Samples.live()
        val n = IonNotifications.live(context, ui.wheel, ui.trip, reconnecting = false, attempt = 0)
        val title = n.extras.getCharSequence(Notification.EXTRA_TITLE).toString()
        assertTrue(title, title.contains("23,4"))
        assertTrue(NotificationCompat.isRequestPromotedOngoing(n))
        // API 35 stays plain. Actual API 36 promotion eligibility is checked in the next test.
        assertFalse(n.extras.getBoolean(Notification.EXTRA_COLORIZED))
        assertNull(n.contentView); assertNull(n.bigContentView)
        assertNull(n.extras.getString(Notification.EXTRA_TEMPLATE))
        assertEquals("23км/ч", NotificationCompat.getShortCriticalText(n))
        assertEquals(2, n.actions.size)
        assertTrue(n.flags and Notification.FLAG_ONGOING_EVENT != 0)
    }

    @Config(sdk = [36])
    @Test fun android16LiveCardsMeetActualPromotionRequirements() {
        val ui = Samples.live()
        for (bar in LiveBar.entries) for (chip in LiveChip.entries.filter { it != LiveChip.OFF }) {
            val n = IonNotifications.live(context, ui.wheel, ui.trip, false, 0, LiveCardConfig(bar = bar, chip = chip))
            assertTrue("bar=$bar chip=$chip", n.hasPromotableCharacteristics())
            assertTrue(NotificationCompat.isRequestPromotedOngoing(n))
        }
    }

    @Config(sdk = [36])
    @Test fun android16ChipOffDoesNotEnablePromotionOrColorization() {
        val ui = Samples.live()
        val n = IonNotifications.live(context, ui.wheel, ui.trip, false, 0, LiveCardConfig(chip = LiveChip.OFF))
        assertFalse(NotificationCompat.isRequestPromotedOngoing(n))
        assertFalse(n.extras.getBoolean(Notification.EXTRA_COLORIZED))
    }

    @Config(sdk = [36])
    @Test fun opensSystemPromotionPermissionForIon() {
        IonNotifications.openChipSettings(context)
        val intent = shadowOf(context).nextStartedActivity
        assertEquals(Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS, intent.action)
        assertEquals(context.packageName, intent.getStringExtra(Settings.EXTRA_APP_PACKAGE))
    }

    @Test fun liveUpdatesDoNotLookLikeNewAlertEvents() {
        val ui = Samples.live()
        val first = IonNotifications.live(context, ui.wheel, ui.trip, false, 0)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
        val second = IonNotifications.live(context, ui.wheel, ui.trip.copy(distanceKm = 15.0), false, 0)
        assertEquals("Telemetry updates must keep the same notification time", first.`when`, second.`when`)
        assertFalse(second.extras.getBoolean(Notification.EXTRA_SHOW_WHEN))
        assertTrue(second.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
    }

    @Config(application = IonApplication::class)
    @Test fun serviceLiveCardTracksUserDismissal() {
        val graph = context.ionGraph
        shadowOf(context).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        graph.prefs.setBackground(graph.prefs.background.value.copy(liveNotification = true))
        val controller = Robolectric.buildService(WheelService::class.java).create()
        try {
            val service = controller.get()
            service.onStartCommand(Intent(context, WheelService::class.java).setAction(WheelService.ACTION_START), 0, 1)
            assertNotNull(shadowOf(service).lastForegroundNotification.deleteIntent)
        } finally { controller.destroy() }
    }

    @Test fun chargingWheelTitleShowsChargeInsteadOfZeroSpeed() {
        val ui = Samples.live()
        val charging = ui.wheel.copy(telemetry = ui.wheel.telemetry!!.copy(speed = 0.0, battery = 87.0, charging = true))
        val title = IonNotifications.live(context, charging, ui.trip, reconnecting = false, attempt = 0)
            .extras.getCharSequence(Notification.EXTRA_TITLE).toString()
        assertEquals("Зарядка · 87%", title)
    }

    @Test fun offlineCardDoesNotPretendToConnect() {
        val ui = Samples.live()
        val offline = ui.wheel.copy(phase = Phase.OFFLINE, message = "Колесо отключено")
        val n = IonNotifications.live(context, offline, ui.trip, reconnecting = false, attempt = 0)
        assertEquals("Колесо отключено", n.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertNull(n.extras.getCharSequence(Notification.EXTRA_TEXT))
        assertTrue(n.actions.isNullOrEmpty())
        assertFalse(NotificationCompat.isRequestPromotedOngoing(n))
    }

    @Test fun poweredOffCardHasNoRetryOrDisconnectAction() {
        val ui = Samples.live()
        val off = WheelState(powerOff = PowerOffStatus.OFF)
        val n = IonNotifications.live(context, off, ui.trip, reconnecting = false, attempt = 0)
        assertEquals("Колесо выключено", n.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertNull(n.extras.getCharSequence(Notification.EXTRA_TEXT))
        assertTrue(n.actions.isNullOrEmpty())
    }

    @Test fun reconnectingCardHasNoLiveExtras() {
        val ui = Samples.live()
        val n = IonNotifications.live(context, ui.wheel.copy(phase = Phase.CONNECTING), ui.trip, reconnecting = true, attempt = 2)
        assertNull(NotificationCompat.getShortCriticalText(n))
        assertEquals(1, n.actions.size)
        assertEquals("Попытка 2", n.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertEquals("Отменить подключение", n.actions.single().title.toString())
    }

    @Config(application = IonApplication::class)
    @Test fun switchingLiveOffStopsForegroundServiceWithoutAReplacementCard() {
        val graph = context.ionGraph
        shadowOf(context).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        graph.prefs.setBackground(graph.prefs.background.value.copy(liveNotification = true))
        val controller = Robolectric.buildService(WheelService::class.java).create()
        try {
            val service = controller.get()
            val shadow = shadowOf(service)
            val start = Intent(context, WheelService::class.java).setAction(WheelService.ACTION_START)
            service.onStartCommand(start, 0, 1)
            assertEquals(IonNotifications.LIVE_ID, shadow.lastForegroundNotificationId)

            graph.prefs.setBackground(graph.prefs.background.value.copy(liveNotification = false))
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(WheelService.UPDATE_INTERVAL_MS))
            assertTrue(shadow.isStoppedBySelf)
            assertFalse(graph.companionWheel.usesForegroundService())
            assertEquals(IonNotifications.LIVE_ID, shadow.lastForegroundNotificationId)
        } finally {
            controller.destroy()
        }
    }

    @Config(application = IonApplication::class)
    @Test fun liveCardReplacesGpsCardWithoutStoppingGps() {
        val app = context as IonApplication
        val graph = app.ionGraph
        shadowOf(context).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS,
            android.Manifest.permission.ACCESS_FINE_LOCATION)
        graph.prefs.setBackground(graph.prefs.background.value.copy(gpsTrack = true))
        graph.track.start(android.os.SystemClock.elapsedRealtime())
        val controller = Robolectric.buildService(WheelService::class.java).create()
        try {
            val service = controller.get()
            val shadow = shadowOf(service)
            val notifications = context.getSystemService(android.app.NotificationManager::class.java)
            val start = Intent(context, WheelService::class.java).setAction(WheelService.ACTION_START)
            service.onStartCommand(start, 0, 1)
            assertEquals(IonNotifications.GPS_ID, shadow.lastForegroundNotificationId)
            notifications.notify(IonNotifications.GPS_ID, shadow.lastForegroundNotification)

            graph.prefs.setBackground(graph.prefs.background.value.copy(liveNotification = true))
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(WheelService.UPDATE_INTERVAL_MS))
            assertEquals(IonNotifications.LIVE_ID, shadow.lastForegroundNotificationId)
            assertFalse(notifications.activeNotifications.any { it.id == IonNotifications.GPS_ID })
            assertTrue(graph.track.listening)
        } finally {
            controller.destroy()
            graph.track.stop()
        }
    }

    @Test fun voicePhrasesUseRussianPlurals() {
        fun battery(v: Int) = VoiceAnnouncer.phrase(context, Alert(AlertKind.BATTERY_LOW, v))
        assertEquals("Низкий заряд, 21 процент", battery(21))
        assertEquals("Низкий заряд, 22 процента", battery(22))
        assertEquals("Низкий заряд, 15 процентов", battery(15))
        assertEquals("Перегрев, 81 градус", VoiceAnnouncer.phrase(context, Alert(AlertKind.TEMPERATURE_HIGH, 81)))
    }

    @Config(qualifiers = "en")
    @Test fun englishUiGetsEnglishPhrasesAndVoice() {
        assertEquals("Overheating, 1 degree", VoiceAnnouncer.phrase(context, Alert(AlertKind.TEMPERATURE_HIGH, 1)))
        assertEquals("Low battery, 15 percent", VoiceAnnouncer.phrase(context, Alert(AlertKind.BATTERY_LOW, 15)))
        assertEquals("en-US", context.getString(R.string.voice_locale))
        assertEquals("en", context.getString(R.string.format_locale))
    }

    @Test fun liveCardCanHideAllMetricsAndActions() {
        val ui = Samples.live()
        val config = LiveCardConfig(emptySet(), LiveChip.OFF, LiveBar.OFF, LiveAction.OFF, LiveAction.OFF)
        val n = IonNotifications.live(context, ui.wheel, ui.trip, false, 0, config)
        assertEquals("Колесо подключено", n.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertNull(n.extras.getCharSequence(Notification.EXTRA_TEXT))
        assertNull(n.extras.getCharSequence(Notification.EXTRA_SUB_TEXT))
        assertEquals(0, n.extras.getInt(Notification.EXTRA_PROGRESS_MAX))
        assertTrue(n.actions.isNullOrEmpty())
        assertFalse(NotificationCompat.isRequestPromotedOngoing(n))
    }

    @Test fun metricsAndChipModesAreIndependent() {
        val ui = Samples.live()
        val wheel = ui.wheel.copy(telemetry = ui.wheel.telemetry!!.copy(speed = 0.4, battery = 55.0))
        val config = LiveCardConfig(setOf(LiveCardItem.TRIP_DISTANCE), LiveChip.BATTERY, bar = LiveBar.OFF)
        fun card(mode: LiveChip) = IonNotifications.live(context, wheel, ui.trip, false, 0, config.copy(chip = mode))
        val n = card(LiveChip.BATTERY)
        assertEquals("Колесо подключено", n.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertEquals("поездка "+ui.trip.distanceKm.fmt(1)+" км", n.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertEquals("55%", NotificationCompat.getShortCriticalText(n))
        // AUTO hides the chip at rest by default; a chosen stopped metric is still honoured.
        assertNull(NotificationCompat.getShortCriticalText(card(LiveChip.AUTO)))
        assertFalse(NotificationCompat.isRequestPromotedOngoing(card(LiveChip.AUTO)))
        assertEquals("55%", NotificationCompat.getShortCriticalText(IonNotifications.live(context, wheel, ui.trip, false, 0,
            config.copy(chip = LiveChip.AUTO, chipStopped = LiveChip.BATTERY))))
        assertEquals("0км/ч", NotificationCompat.getShortCriticalText(card(LiveChip.SPEED)))
    }

    @Test fun emptyItemsAndSelectedChipSurviveReload() {
        val prefs = AppPrefs(context)
        val config = LiveCardConfig(emptySet(), LiveChip.SPEED, LiveBar.PWM, LiveAction.HIGH_BEAM, LiveAction.OPEN_APP)
        assertEquals(LiveCardConfig(), prefs.background.value.liveCard)
        prefs.setBackground(prefs.background.value.copy(liveCard = config))
        assertEquals(config, AppPrefs(context).background.value.liveCard)
    }

    @Test fun previousTogglesBecomeBarAndButtonChoices() {
        context.getSharedPreferences("vela_preferences", Context.MODE_PRIVATE).edit()
            .putStringSet("live_card_items", setOf("SPEED", "DISCONNECT_ACTION"))
            .putString("live_card_chip", "OFF").commit()
        val prefs = AppPrefs(context)
        val expected = LiveCardConfig(setOf(LiveCardItem.SPEED), LiveChip.OFF, LiveBar.OFF,
            LiveAction.OFF, LiveAction.DISCONNECT)
        assertEquals(expected, prefs.background.value.liveCard)
        prefs.setBackground(prefs.background.value)
        assertEquals(expected, AppPrefs(context).background.value.liveCard)
    }

    @Test fun barUsesSelectedMetricAndNeverShowsStaleProgress() {
        val ui = Samples.live()
        val wheel = ui.wheel.copy(telemetry = ui.wheel.telemetry!!.copy(speed = -23.6, battery = 55.0, pwm = -72.6))
        fun extras(bar: LiveBar, state: WheelState = wheel) =
            IonNotifications.live(context, state, ui.trip, false, 0, LiveCardConfig(bar = bar)).extras
        assertEquals(55, extras(LiveBar.BATTERY).getInt(Notification.EXTRA_PROGRESS))
        assertEquals(24, extras(LiveBar.SPEED).getInt(Notification.EXTRA_PROGRESS))
        assertEquals(wheel.model?.maxSpeedKmh ?: 60, extras(LiveBar.SPEED).getInt(Notification.EXTRA_PROGRESS_MAX))
        assertEquals(73, extras(LiveBar.PWM).getInt(Notification.EXTRA_PROGRESS))
        assertTrue(extras(LiveBar.PWM).getCharSequence(Notification.EXTRA_TEXT).toString().contains("PWM 73%"))
        assertEquals(0, extras(LiveBar.OFF).getInt(Notification.EXTRA_PROGRESS_MAX))
        assertEquals(0, extras(LiveBar.PWM, wheel.copy(phase = Phase.OFFLINE)).getInt(Notification.EXTRA_PROGRESS_MAX))
    }

    @Test fun choosingAnOccupiedActionSwapsSlotsAndUsesMatchingIntents() {
        val ui = Samples.live()
        val config = LiveCardConfig(firstAction = LiveAction.HIGH_BEAM, secondAction = LiveAction.OPEN_APP)
            .withAction(first = true, action = LiveAction.OPEN_APP)
        val card = IonNotifications.live(context, ui.wheel, ui.trip, false, 0, config)
        assertEquals(2, card.actions.size)
        assertEquals(IonNotifications.openApp(context), card.actions[0].actionIntent)
        assertEquals(IonNotifications.serviceAction(context, WheelService.ACTION_TOGGLE_HIGH_BEAM, 3), card.actions[1].actionIntent)
        val offline = IonNotifications.live(context, ui.wheel.copy(phase = Phase.OFFLINE), ui.trip, false, 0, config)
        assertEquals(1, offline.actions.size)
        assertEquals(IonNotifications.openApp(context), offline.actions[0].actionIntent)
    }

    @Test fun waitingForRetryDoesNotShowStaleAttemptOrTelemetry() {
        val ui = Samples.live()
        val error = ui.wheel.copy(phase = Phase.ERROR, message = "Соединение прервано")
        val waiting = IonNotifications.live(context, error, ui.trip, true, 1)
        assertEquals("Ожидание попытки подключения", waiting.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertNull(NotificationCompat.getShortCriticalText(waiting))
        val failed = IonNotifications.live(context, error, ui.trip, false, 0)
        assertEquals("Нет связи с колесом", failed.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertEquals(error.message, failed.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertTrue(failed.actions.isNullOrEmpty())
    }
}
