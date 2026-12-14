package com.freecyber.ion

import android.app.Application
import android.app.NotificationManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowNotificationManager

@Implements(NotificationManager::class, minSdk = 36)
class ChipPermissionShadow : ShadowNotificationManager() {
    companion object { @JvmField var allowed = false }
    @Implementation protected fun canPostPromotedNotifications(): Boolean = allowed
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "ru-w411dp-h900dp-xhdpi", shadows = [ChipPermissionShadow::class])
class LiveChipOptionsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private var config by mutableStateOf(LiveCardConfig())
    private var liveEnabled by mutableStateOf(true)

    @Before fun reset() { ChipPermissionShadow.allowed = false }

    private fun show(orion: Boolean = false) {
        rule.setContent {
            val content: @Composable () -> Unit = {
                LazyColumn(Modifier.fillMaxSize().testTag("chip-list")) {
                    if (liveEnabled) {
                        liveCardOptions(config, { config = it }, header = { Text(it) },
                            expand = { icon, title, summary, children ->
                                if (orion) com.freecyber.ion.orion.ExpandRow(icon, title, summary, children)
                                else ExpandRow(icon, title, summary, children)
                            }, switchRow = { _, _, _, _ -> })
                    }
                }
            }
            if (orion) com.freecyber.ion.orion.IonTheme(false) { content() } else IonTheme(false) { content() }
        }
    }

    @Test fun missingPermissionIsVisibleWithoutExpandingAndRefreshesOnResume() {
        show()
        rule.onNodeWithTag("chip-list").performScrollToNode(hasText("Разрешить чип"))
        rule.onNodeWithText("Разрешить чип").assertIsDisplayed()
        rule.onNodeWithText("Нужно разрешение").assertIsDisplayed()
        ChipPermissionShadow.allowed = true
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        rule.waitForIdle()
        rule.onNodeWithText("Разрешить чип").assertDoesNotExist()
        rule.onNodeWithText("Нужно разрешение").assertDoesNotExist()
    }

    private fun chooseMovingPwm(orion: Boolean) {
        ChipPermissionShadow.allowed = true
        show(orion)
        rule.onNodeWithTag("chip-list").performScrollToNode(hasText("Чип в движении"))
        rule.onNodeWithText("Чип в движении").performClick()
        val pwmLabel = rule.activity.getString(R.string.tile_pwm)
        rule.onNodeWithTag("chip-list").performScrollToNode(hasText(pwmLabel))
        rule.onNodeWithText(pwmLabel).performClick()
        rule.runOnIdle {
            assertEquals(LiveChip.AUTO, config.chip)
            assertEquals(LiveChip.PWM, config.chipMoving)
            assertEquals(LiveCardConfig().chipStopped, config.chipStopped)
        }
    }

    @Test fun materialAutoModeCanBeConfigured() = chooseMovingPwm(false)
    @Test fun orionAutoModeCanBeConfigured() = chooseMovingPwm(true)

    private fun toggleLiveOptions(orion: Boolean) {
        show(orion)
        val heading = rule.activity.getString(R.string.live_settings_title)
        rule.onNodeWithText(heading).assertIsDisplayed()
        rule.runOnIdle { liveEnabled = false }
        rule.waitForIdle() // Includes the keyed lazy rows' exit animations.
        rule.onNodeWithText(heading).assertDoesNotExist()
        rule.runOnIdle { liveEnabled = true }
        rule.waitForIdle()
        rule.onNodeWithText(heading).assertIsDisplayed()
    }

    @Test fun materialLiveOptionsCanHideAndReappear() = toggleLiveOptions(false)
    @Test fun orionLiveOptionsCanHideAndReappear() = toggleLiveOptions(true)

    private fun chooseStoppedTemperature(orion: Boolean) {
        ChipPermissionShadow.allowed = true
        show(orion)
        val title = rule.activity.getString(R.string.live_chip_stopped)
        rule.onNodeWithTag("chip-list").performScrollToNode(hasText(title))
        rule.onNodeWithText(title).performClick()
        val temperature = rule.activity.getString(R.string.live_chip_mos_temperature)
        rule.onNodeWithTag("chip-list").performScrollToNode(hasText(temperature))
        rule.onNodeWithText(temperature).performClick()
        rule.runOnIdle {
            assertEquals(LiveChip.MOS_TEMP, config.chipStopped)
            assertEquals(LiveCardConfig().chipMoving, config.chipMoving)
        }
    }

    @Test fun materialStoppedChipCanUseDistinctTemperatureLabel() = chooseStoppedTemperature(false)
    @Test fun orionStoppedChipCanUseDistinctTemperatureLabel() = chooseStoppedTemperature(true)

    @Test fun notificationChoicesUseMetricAndActionIcons() {
        assertEquals(Icons.Rounded.Equalizer, LiveBar.PWM.icon)
        assertEquals(Icons.Rounded.Speed, LiveBar.SPEED.icon)
        assertEquals(Icons.Rounded.Autorenew, LiveChip.AUTO.icon)
        assertEquals(Icons.Rounded.Thermostat, LiveChip.MOTOR_TEMP.icon)
        assertEquals(Icons.Rounded.Memory, LiveChip.MOS_TEMP.icon)
        assertEquals(Icons.Rounded.Lightbulb, LiveAction.LOW_BEAM.icon)
        assertEquals(Icons.Rounded.Highlight, LiveAction.HIGH_BEAM.icon)
        assertEquals(Icons.Rounded.LinkOff, LiveAction.DISCONNECT.icon)
        assertEquals(Icons.AutoMirrored.Rounded.OpenInNew, LiveAction.OPEN_APP.icon)
        assertEquals(LiveBar.entries.size, LiveBar.entries.map { it.icon.name }.distinct().size)
        assertEquals(LiveChip.entries.size, LiveChip.entries.map { it.icon.name }.distinct().size)
        assertEquals(LiveAction.entries.size, LiveAction.entries.map { it.icon.name }.distinct().size)
    }
}
