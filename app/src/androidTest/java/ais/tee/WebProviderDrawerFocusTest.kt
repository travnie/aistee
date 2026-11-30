package ais.tee

import android.os.SystemClock
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WebProviderDrawerFocusTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun openingProviderDrawerDoesNotFocusSearch() {
        composeRule.onNodeWithTag("btn_web_provider_drawer").performClick()
        composeRule.onNodeWithTag("web_provider_search").assertIsDisplayed()
        // Focus may arrive after the open animation, from outside the Compose clock.
        composeRule.waitForIdle()
        SystemClock.sleep(2_000)
        composeRule.onNodeWithTag("web_provider_search").assertIsNotFocused()
    }
}
