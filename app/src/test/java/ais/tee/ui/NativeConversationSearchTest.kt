package ais.tee.ui

import android.app.Application
import ais.tee.data.model.AiProvider
import ais.tee.data.model.NativeChatConversation
import ais.tee.ui.screens.NativeConversationsPane
import ais.tee.ui.theme.AisteeTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w400dp-h800dp-xxhdpi")
class NativeConversationSearchTest {
    @get:Rule val compose = createComposeRule()
    private val searchTag = "native_conversations_search"

    @Test
    fun searchMatchesTitleAndProviderAndOpensSelectedConversation() {
        val chats = listOf(
            NativeChatConversation(id = "one", title = "Launch notes", createdAtEpochMs = 1,
                selectedProvider = AiProvider.CLAUDE),
            NativeChatConversation(id = "two", title = "Other chat", createdAtEpochMs = 2,
                selectedProvider = AiProvider.GEMINI),
        )
        val opened = mutableListOf<String>()
        compose.setContent {
            AisteeTheme {
                NativeConversationsPane(
                    conversations = chats,
                    activeConversationId = "one",
                    incognitoConversationId = null,
                    onNew = {},
                    onNewIncognito = {},
                    onSelect = { opened.add(it) },
                    onDelete = {},
                )
            }
        }
        val search = compose.onNodeWithTag(searchTag)
        val first = compose.onNodeWithTag("native_conversation_one")
        val second = compose.onNodeWithTag("native_conversation_two")
        search.performTextReplacement("  LAUNCH  ")
        first.assertIsDisplayed()
        second.assertDoesNotExist()
        search.performTextReplacement("gemini")
        first.assertDoesNotExist()
        second.assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(listOf("two"), opened) }
        search.performTextReplacement("missing")
        compose.onNodeWithText("No matching conversations.").assertIsDisplayed()
        compose.onNodeWithContentDescription("Clear conversation search").performClick()
        first.assertIsDisplayed()
        second.assertIsDisplayed()
    }

    @Test
    fun searchAndResultsAreReachableInShortViewport() {
        val chat = NativeChatConversation(id = "short", title = "Short window", createdAtEpochMs = 1)
        compose.setContent {
            AisteeTheme {
                Box(Modifier.height(160.dp)) {
                    NativeConversationsPane(
                        conversations = listOf(chat),
                        activeConversationId = chat.id,
                        incognitoConversationId = null,
                        onNew = {},
                        onNewIncognito = {},
                        onSelect = {},
                        onDelete = {},
                    )
                }
            }
        }
        val list = compose.onNodeWithTag("native_conversations_list")
        val resultTag = "native_conversation_${chat.id}"
        list.performScrollToNode(hasTestTag(searchTag))
        compose.onNodeWithTag(searchTag).performTextReplacement("window")
        list.performScrollToNode(hasTestTag(resultTag))
        compose.onNodeWithTag(resultTag).assertIsDisplayed()
    }
}
