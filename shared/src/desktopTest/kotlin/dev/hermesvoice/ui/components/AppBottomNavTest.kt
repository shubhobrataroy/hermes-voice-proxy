package dev.hermesvoice.ui.components

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import dev.hermesvoice.ui.theme.AppTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class AppBottomNavTest {
    @Test
    fun showsFourLabelsAndReportsTheTappedTab() = runComposeUiTest {
        var tapped = -1
        setContent {
            AppTheme {
                AppBottomNav(currentIndex = 0, onTap = { tapped = it })
            }
        }

        for (label in listOf("Voice", "Chat", "Models", "Settings")) {
            onNodeWithText(label).assertIsDisplayed()
        }

        onNodeWithTag("nav-chat").performClick()
        assertEquals(1, tapped)
    }

    @Test
    fun barStaysABarNotAFullScreenPanel() = runComposeUiTest {
        setContent {
            AppTheme {
                AppBottomNav(currentIndex = 0, onTap = {})
            }
        }

        // Ported from shell_layout_test.dart: the bar is at least 48dp tall and under 100dp.
        val bar = onNodeWithTag("app-bottom-nav")
        bar.assertHeightIsAtLeast(48.dp)
        val heightDp = with(density) { bar.fetchSemanticsNode().size.height.toDp() }
        assertTrue(heightDp < 100.dp, "bar is $heightDp tall")
    }
}
