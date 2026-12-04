package com.freecyber.ion

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = "ru-w411dp-h1000dp-xhdpi")
class WheelActionLayoutTest {
    @get:Rule val rule = createComposeRule()

    private fun checkActions(orion: Boolean) {
        var width by mutableIntStateOf(320)
        var fontScale by mutableFloatStateOf(1f)
        var connected by mutableStateOf(true)
        var disconnects = 0
        var connects = 0
        val live = Samples.live()
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                val ui = if (connected) live else live.copy(wheel = WheelState())
                val actions = Actions(disconnect = { disconnects++ }, connect = { connects++ })
                val screen: @Composable () -> Unit = {
                    Box(Modifier.requiredWidth(width.dp).fillMaxSize()) {
                        if (orion) com.freecyber.ion.orion.WheelScreen(ui, actions, {}, {}, {})
                        else WheelScreen(ui, actions, {}, {}, {})
                    }
                }
                if (orion) com.freecyber.ion.orion.IonTheme(false) { screen() }
                else IonTheme(false) { screen() }
            }
        }
        for (isConnected in listOf(true, false)) {
            for ((dp, scale) in listOf(280 to 1f, 320 to 1f, 360 to 1f, 411 to 1f, 280 to 1.3f, 320 to 1.5f)) {
                rule.runOnIdle { width = dp; fontScale = scale; connected = isConnected }
                val label = if (isConnected) "Отключить" else "Подключить"
                rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(label))
                val layouts = mutableListOf<TextLayoutResult>()
                rule.onNodeWithText(label, useUnmergedTree = true)
                    .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                val layout = layouts.single()
                val context = "orion=$orion width=$dp font=$scale label=$label"
                assertEquals("$context must stay on one line", 1, layout.lineCount)
                assertTrue("$context must not clip: size=${layout.size} lineRight=${layout.getLineRight(0)} paragraphWidth=${layout.multiParagraph.width}",
                    layout.getLineRight(0) <= layout.size.width + 1f && !layout.didOverflowHeight && !layout.isLineEllipsized(0))
                rule.onNodeWithText(label).assertIsDisplayed()
            }
        }
        rule.onNodeWithText("Подключить").performClick()
        assertEquals(1, connects)
        rule.runOnIdle { connected = true }
        rule.onNodeWithText("Отключить").performClick()
        assertEquals(1, disconnects)
    }

    @Test fun materialActionsFitAcrossScreenSizesAndFontScales() = checkActions(false)
    @Test fun orionActionsFitAcrossScreenSizesAndFontScales() = checkActions(true)
}
