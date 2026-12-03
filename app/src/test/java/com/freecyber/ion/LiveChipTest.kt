package com.freecyber.ion

import android.app.Application
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import org.junit.Before
import org.junit.After
import java.util.Locale
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class, qualifiers = "ru")
class LiveChipTest {
    private val context get() = ApplicationProvider.getApplicationContext<Application>()
    private var previousLocale = IonFormat.locale
    @Before fun configureLocale() {
        previousLocale = IonFormat.locale
        IonFormat.locale = Locale.forLanguageTag(context.getString(R.string.format_locale))
    }
    @After fun restoreLocale() { IonFormat.locale = previousLocale }
    private val sample get() = Samples.live()
    private fun text(config: LiveCardConfig, state: WheelState = sample.wheel, trip: TripStats = sample.trip): String? =
        NotificationCompat.getShortCriticalText(IonNotifications.live(context, state, trip, false, 0, config))

    @Test fun newMetricsHaveCompactUnitsAndPowerKeepsRegenerationSign() {
        val ui = sample
        val wheel = ui.wheel.copy(telemetry = ui.wheel.telemetry!!.copy(
            voltage = 84.2, current = -20.0, pwm = -72.6, motorTemp = 65, mosTemp = 48, rangeKm = 31.7))
        val expected = mapOf(LiveChip.PWM to "73%PWM", LiveChip.POWER to "-1,7кВт",
            LiveChip.VOLTAGE to "84,2В", LiveChip.MOTOR_TEMP to "65°C", LiveChip.MOS_TEMP to "48°C",
            LiveChip.TRIP_DISTANCE to "12,3км", LiveChip.RANGE to "32км")
        for ((metric, value) in expected) {
            assertEquals(metric.name, value, text(LiveCardConfig(chip = metric), wheel, ui.trip.copy(distanceKm = 12.3)))
        }
        assertEquals("842Вт", text(LiveCardConfig(chip = LiveChip.POWER), wheel.copy(
            telemetry = wheel.telemetry!!.copy(current = 10.0))))
    }

    @Test fun autoUsesSeparateMovingAndStoppedSelections() {
        val ui = sample
        val config = LiveCardConfig(chipMoving = LiveChip.PWM, chipStopped = LiveChip.VOLTAGE)
        fun wheel(speed: Double) = ui.wheel.copy(telemetry = ui.wheel.telemetry!!.copy(speed = speed, pwm = 70.0, voltage = 84.2))
        assertEquals("84,2В", text(config, wheel(0.9)))
        assertEquals("70%PWM", text(config, wheel(1.0)))
        assertEquals("70%PWM", text(config, wheel(-1.0)))
        assertNull(text(config.copy(chipStopped = LiveChip.OFF), wheel(0.0)))
        assertEquals(LiveChip.SPEED, LiveCardConfig(chipMoving = LiveChip.AUTO).chipAt(5.0))
        assertEquals(LiveChip.BATTERY, LiveCardConfig(chipStopped = LiveChip.AUTO).chipAt(Double.NaN))
    }

    @Test fun invalidDataAndDisconnectDoNotProduceMisleadingChips() {
        val ui = sample
        val invalid = ui.wheel.copy(telemetry = ui.wheel.telemetry!!.copy(
            voltage = Double.NaN, current = Double.NaN, pwm = Double.NaN, motorTemp = 999, mosTemp = 999, rangeKm = Double.NaN))
        for (metric in listOf(LiveChip.POWER, LiveChip.VOLTAGE, LiveChip.PWM, LiveChip.MOTOR_TEMP, LiveChip.MOS_TEMP, LiveChip.RANGE)) {
            assertNull(metric.name, text(LiveCardConfig(chip = metric), invalid))
        }
        assertNull(text(LiveCardConfig(chip = LiveChip.TRIP_DISTANCE), ui.wheel, ui.trip.copy(distanceKm = Double.NaN)))
        for (metric in LiveChip.entries) {
            val card = IonNotifications.live(context, ui.wheel.copy(phase = Phase.OFFLINE), ui.trip, false, 0, LiveCardConfig(chip = metric))
            assertNull(NotificationCompat.getShortCriticalText(card))
            assertFalse(NotificationCompat.isRequestPromotedOngoing(card))
        }
    }

    @Test fun allModesAndAutoSelectionsSurviveReload() {
        val prefs = AppPrefs(context)
        for (metric in LiveChip.entries) {
            val config = LiveCardConfig(chip = metric, chipMoving = LiveChip.MOTOR_TEMP, chipStopped = LiveChip.OFF)
            prefs.setBackground(prefs.background.value.copy(liveCard = config))
            assertEquals(config, AppPrefs(context).background.value.liveCard)
        }
    }

    @Test fun olderSettingsKeepTheOriginalAutoPairAndInvalidNestedAutoIsIgnored() {
        val stored = context.getSharedPreferences("vela_preferences", Context.MODE_PRIVATE)
        stored.edit().putString("live_card_chip", "AUTO").commit()
        assertEquals(LiveChip.SPEED, AppPrefs(context).background.value.liveCard.chipMoving)
        assertEquals(LiveChip.BATTERY, AppPrefs(context).background.value.liveCard.chipStopped)
        stored.edit().putString("live_chip_moving", "AUTO").putString("live_chip_stopped", "unknown").commit()
        assertEquals(LiveChip.SPEED, AppPrefs(context).background.value.liveCard.chipMoving)
        assertEquals(LiveChip.BATTERY, AppPrefs(context).background.value.liveCard.chipStopped)
    }

    @Test fun permissionIsOfferedOnlyForExplicitChipOrLiveNotificationChanges() {
        val off = BackgroundConfig(liveNotification = false)
        val on = off.copy(liveNotification = true)
        assertTrue(IonNotifications.shouldRequestChipPermission(off, on))
        assertFalse(IonNotifications.shouldRequestChipPermission(on, on))
        assertFalse(IonNotifications.shouldRequestChipPermission(on, on.copy(keepScreenOn = !on.keepScreenOn)))
        assertFalse(IonNotifications.shouldRequestChipPermission(on, on.copy(liveCard = on.liveCard.withItem(LiveCardItem.RANGE, false))))
        assertFalse(IonNotifications.shouldRequestChipPermission(on, off))
        assertFalse(IonNotifications.shouldRequestChipPermission(off, on.copy(liveCard = LiveCardConfig(chip = LiveChip.OFF))))
        assertTrue(IonNotifications.shouldRequestChipPermission(on, on.copy(liveCard = LiveCardConfig(chip = LiveChip.PWM))))
        assertTrue(IonNotifications.shouldRequestChipPermission(on, on.copy(liveCard = LiveCardConfig(chipStopped = LiveChip.POWER))))
    }

    @Config(qualifiers = "en")
    @Test fun englishChipUsesEnglishUnits() {
        val ui = sample
        val wheel = ui.wheel.copy(telemetry = ui.wheel.telemetry!!.copy(voltage = 84.2, current = 20.0))
        assertEquals("84.2V", text(LiveCardConfig(chip = LiveChip.VOLTAGE), wheel))
        assertEquals("1.7kW", text(LiveCardConfig(chip = LiveChip.POWER), wheel))
    }
}
