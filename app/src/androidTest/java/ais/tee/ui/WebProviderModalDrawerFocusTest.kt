package ais.tee.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import ais.tee.data.model.WebAiService
import ais.tee.data.model.WebProviderLayout
import ais.tee.ui.screens.WebProviderDrawer
import ais.tee.ui.theme.AisteeTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Same drawer without the Web chat around it: tells the component apart from the screen wiring. */
@RunWith(AndroidJUnit4::class)
class WebProviderModalDrawerFocusTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun openingModalDrawerAloneDoesNotFocusSearch() {
        lateinit var drawerState: DrawerState
        lateinit var scope: CoroutineScope
        composeRule.setContent {
            AisteeTheme {
                drawerState = rememberDrawerState(DrawerValue.Closed)
                scope = rememberCoroutineScope()
                ModalNavigationDrawer(
                    drawerState = drawerState,
                    gesturesEnabled = false,
                    drawerContent = {
                        WebProviderDrawer(
                            persistent = false,
                            modalDrawerState = drawerState,
                            selectedService = WebAiService.CLAUDE,
                            activityStatuses = emptyMap(),
                            providerFavicons = emptyMap(),
                            providerLayout = WebProviderLayout(favorites = setOf(WebAiService.CHATGPT)),
                            onToggleFavorite = {},
                            onSaveProviderLayout = {},
                            onSelectService = {},
                            onOpenNativeCompare = {},
                            onOpenStudio = {},
                        )
                    },
                ) {
                    Box(Modifier.fillMaxSize())
                }
            }
        }
        composeRule.runOnIdle { scope.launch { drawerState.open() } }
        composeRule.onNodeWithTag("web_provider_search").assertIsDisplayed()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("web_provider_search").assertIsNotFocused()
        // Asking for the field still works.
        composeRule.onNodeWithTag("web_provider_search").performClick().assertIsFocused()
    }
}
