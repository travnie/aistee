package ais.tee

import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.lifecycle.ViewModelProvider
import ais.tee.data.model.WebAiService
import ais.tee.data.preferences.WebChatPreferencesStore
import ais.tee.ui.viewmodel.StudioViewModel
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WebProviderSelectionStateTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun aiStudioShowsLocalToolsAndRetainsThePreviousWebView() {
        val chatGptId = WebAiService.CHATGPT.id
        switchProvider(chatGptId)
        val chatGpt = composeRule.runOnIdle {
            requireNotNull(visibleWebView(composeRule.activity.window.decorView))
        }

        switchProvider(WebAiService.AI_STUDIO.id)
        composeRule.onNodeWithTag("btn_open_browser_chat").assertIsDisplayed()
        composeRule.onNodeWithTag("btn_web_draft_vault").assertExists()
        composeRule.onNodeWithTag("btn_web_prompt_vault").assertExists()
        composeRule.onNodeWithTag("btn_browser_studio_instructions").assertExists()
        composeRule.runOnIdle {
            assertNull(visibleWebView(composeRule.activity.window.decorView))
        }
        composeRule.onNodeWithTag("btn_web_more").performClick()
        composeRule.onNodeWithTag("btn_clear_provider_sessions").performClick()
        composeRule.onNodeWithTag("btn_confirm_clear_provider_sessions").assertIsDisplayed()
        composeRule.onNodeWithText("Cancel").performClick()

        switchProvider(chatGptId)
        composeRule.runOnIdle {
            assertSame(chatGpt, visibleWebView(composeRule.activity.window.decorView))
        }
    }

    @Test
    fun retainedProviderPageFinishUsesCurrentSelection() {
        switchProvider("chatgpt")
        val fixtureUrl = "https://chatgpt.com/aistee-selection-fixture"
        val chatGpt = composeRule.runOnIdle {
            requireNotNull(visibleWebView(composeRule.activity.window.decorView)).also { webView ->
                webView.stopLoading()
                webView.loadDataWithBaseURL(
                    fixtureUrl,
                    "<html><body><p>Selection fixture</p></body></html>",
                    "text/html", "UTF-8", fixtureUrl,
                )
            }
        }
        val fixtureReady = AtomicReference<String?>(null)
        composeRule.waitUntil(5_000) {
            composeRule.runOnIdle {
                chatGpt.evaluateJavascript("document.body.innerText === 'Selection fixture'") {
                    fixtureReady.set(it)
                }
            }
            fixtureReady.get() == "true"
        }
        composeRule.runOnIdle {
            assertEquals(fixtureUrl, chatGpt.url)
            chatGpt.webViewClient.onPageFinished(chatGpt, chatGpt.url)
        }
        awaitTrackerSelection(chatGpt, selected = true)

        val callbackSelection = AtomicReference<String?>(null)
        composeRule.runOnIdle {
            // Incoming shares update the ViewModel synchronously, before Compose receives
            // the new selection. Invoke the real retained client in that same UI turn.
            ViewModelProvider(composeRule.activity)[StudioViewModel::class.java]
                .selectWebService(WebAiService.CLAUDE)
            chatGpt.webViewClient.onPageFinished(chatGpt, chatGpt.url)
            // Queue this snapshot immediately after the client's installation script,
            // before later recomposition effects can correct a stale tracker value.
            chatGpt.evaluateJavascript("window.__llmbenchGenerationTracker?.selected") {
                callbackSelection.set(it)
            }
        }
        composeRule.waitUntil(5_000) { callbackSelection.get() != null }
        assertEquals("Page-finished callback must observe the new ViewModel selection", "false", callbackSelection.get())
        awaitTrackerSelection(chatGpt, selected = false)

        switchProvider("chatgpt")
        composeRule.runOnIdle {
            assertSame(chatGpt, visibleWebView(composeRule.activity.window.decorView))
            chatGpt.webViewClient.onPageFinished(chatGpt, chatGpt.url)
        }
        awaitTrackerSelection(chatGpt, selected = true)
    }

    @Test
    fun webToolsKeepsTrackerBlockingPerProviderAndExposesLocalVaults() {
        val preferences = WebChatPreferencesStore(composeRule.activity)
        val chatGpt = WebAiService.CHATGPT
        val claude = WebAiService.CLAUDE
        val previousChatGpt = preferences.loadTrackerBlocking(chatGpt)
        val previousClaude = preferences.loadTrackerBlocking(claude)
        preferences.saveTrackerBlocking(chatGpt, false)
        preferences.saveTrackerBlocking(claude, false)
        val done = composeRule.onNodeWithText(composeRule.activity.getString(R.string.web_tools_done))
        try {
            // Recreate selected-provider state even if the test launches on ChatGPT.
            switchProvider(claude.id)
            switchProvider(chatGpt.id)
            openWebTools()
            val trackerSwitch = composeRule.onNodeWithTag("toggle_web_tracker_blocking")
            trackerSwitch.assertIsOff().performClick().assertIsOn()
            composeRule.onNodeWithTag("btn_web_prompt_vault").assertExists()
            composeRule.onNodeWithTag("btn_web_draft_vault").assertExists()
            done.performClick()

            switchProvider(claude.id)
            openWebTools()
            trackerSwitch.assertIsOff()
            done.performClick()

            switchProvider(chatGpt.id)
            openWebTools()
            trackerSwitch.assertIsOn().performClick().assertIsOff()
            done.performClick()
        } finally {
            preferences.saveTrackerBlocking(chatGpt, previousChatGpt)
            preferences.saveTrackerBlocking(claude, previousClaude)
        }
    }

    private fun openWebTools() {
        composeRule.onNodeWithTag("btn_web_more").performClick()
        composeRule.onNodeWithTag("btn_web_tools").performClick()
    }

    private fun awaitTrackerSelection(webView: WebView, selected: Boolean) {
        val result = AtomicReference<String?>(null)
        composeRule.waitUntil(5_000) {
            composeRule.runOnIdle {
                webView.evaluateJavascript(
                    "window.__llmbenchGenerationTracker?.selected",
                ) { value -> result.set(value) }
            }
            result.get() == selected.toString()
        }
    }

    private fun switchProvider(id: String) {
        composeRule.onNodeWithTag("btn_web_provider_drawer").performClick()
        composeRule.onNodeWithTag("tab_web_service_$id").performClick()
        composeRule.waitForIdle()
    }

    private fun visibleWebView(view: View): WebView? {
        if (view is WebView && view.isShown && view.width > 0 && view.height > 0) return view
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                visibleWebView(view.getChildAt(index))?.let { return it }
            }
        }
        return null
    }
}
