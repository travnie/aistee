package ais.tee

import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import ais.tee.ui.viewmodel.StudioViewModel
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.text.TextRange
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WebViewNavigationRetentionTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    @TestExpandedWidth
    fun nativeWorkspaceLeavesWebViewAndDraftIntact() {
        val before = awaitWebViewIdentities()
        val model = composeRule.runOnIdle { ViewModelProvider(composeRule.activity)[StudioViewModel::class.java] }
        composeRule.waitUntil(10_000) {
            model.uiState.value.isNativeConversationStoreReady && model.uiState.value.isProjectLibraryReady
        }
        val id = composeRule.runOnIdle {
            val existing = model.uiState.value.nativeChat.conversations.map { it.id }
            model.openNewNativeConversation()
            model.uiState.value.nativeChat.activeConversationId.also { check(it !in existing) }
        }
        try {
            val input = composeRule.onNodeWithTag("chat_input_field")
            input.assertIsDisplayed().performTextInput("one three")
            input.performTextInputSelection(TextRange(4))
            composeRule.onNodeWithTag("native_library_toggle").assertIsDisplayed().performClick()
            composeRule.onNodeWithTag("native_library_pane").assertIsDisplayed()
            input.performTextInput("two ")
            input.assertTextContains("one two three")
            assertEquals(id, model.uiState.value.nativeChat.activeConversationId)
            composeRule.onNodeWithTag("native_library_close").performClick()
            composeRule.onNodeWithTag("native_conversations_pane").assertIsDisplayed()
            assertEquals(before, webViewIdentities())
            composeRule.onNodeWithTag("nav_tab_web_chats").performClick()
            assertEquals(before, webViewIdentities())
            assertEquals("one two three", model.uiState.value.nativeChatDraft)
        } finally {
            composeRule.runOnIdle { model.deleteNativeConversation(id) }
        }
    }

    @Test
    fun webViewInstanceSurvivesNavigationAwayAndBack() {
        val before = awaitWebViewIdentities()

        if (composeRule.onAllNodesWithTag("btn_web_provider_drawer").fetchSemanticsNodes().isNotEmpty()) {
            composeRule.onNodeWithTag("btn_web_provider_drawer").performClick()
            composeRule.waitForIdle()
        }
        composeRule.onNodeWithTag("btn_switch_to_studio").performClick()
        composeRule.waitForIdle()
        assertEquals(before, webViewIdentities())

        composeRule.onNodeWithTag("nav_tab_web_chats").performClick()
        composeRule.waitForIdle()
        assertEquals(before, webViewIdentities())
    }

    private fun awaitWebViewIdentities(): Set<Int> {
        repeat(50) {
            webViewIdentities().takeIf { it.isNotEmpty() }?.let { return it }
            Thread.sleep(100)
        }
        val identities = webViewIdentities()
        assertTrue("Expected at least one provider WebView", identities.isNotEmpty())
        return identities
    }

    private fun webViewIdentities(): Set<Int> {
        var identities = emptySet<Int>()
        composeRule.runOnIdle {
            identities = collectWebViewIdentities(composeRule.activity.window.decorView)
        }
        return identities
    }

    private fun collectWebViewIdentities(view: View): Set<Int> {
        val identities = mutableSetOf<Int>()
        if (view is WebView) identities += System.identityHashCode(view)
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                identities += collectWebViewIdentities(view.getChildAt(index))
            }
        }
        return identities
    }
}
