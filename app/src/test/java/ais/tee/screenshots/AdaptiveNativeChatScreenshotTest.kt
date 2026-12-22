package ais.tee.screenshots

import ais.tee.data.model.AiProvider
import ais.tee.data.model.CHAT_ROLE_ASSISTANT
import ais.tee.data.model.CHAT_ROLE_USER
import ais.tee.data.model.ModelChatMessage
import ais.tee.data.model.NativeChatConversation
import ais.tee.ui.screens.ChatMessageItem
import ais.tee.ui.screens.ChatScreen
import ais.tee.ui.screens.NativeConversationsPane
import ais.tee.ui.screens.chatBubbleMaxWidth
import ais.tee.ui.theme.AisteeTheme
import ais.tee.ui.viewmodel.StudioViewModel
import android.app.Application
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import org.junit.After
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Record-only adaptive coverage for the native (non-WebView) chat surfaces: the conversations
 * pane, a message column and the full chat hub.
 *
 * CI runs with `roborazzi.test.record=true`: the PNGs join the `aistee-screenshots-jvm`
 * artifact for manual comparison; there are no committed pixel baselines yet.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class)
class AdaptiveNativeChatScreenshotTest {
    @get:Rule val compose = createComposeRule()

    // Owns hub view models so onCleared() runs (network callback, scoped jobs) after each test.
    private val viewModelStore = ViewModelStore()

    @After
    fun clearViewModels() = viewModelStore.clear()

    @Test
    @Config(qualifiers = "w400dp-h800dp-xxhdpi")
    fun conversationsCompactWithLargeText() =
        conversationsPane("native_conversations_compact_font150", fontScale = 1.5f)

    @Test
    @Config(qualifiers = "w400dp-h800dp-xxhdpi")
    fun conversationsCompactWithExtraLargeText() =
        conversationsPane("native_conversations_compact_font200", fontScale = 2.0f)

    @Test
    @Config(qualifiers = "w610dp-h500dp-xxhdpi")
    fun conversationsMedium() = conversationsPane("native_conversations_medium")

    @Test
    @Config(qualifiers = "w900dp-h1000dp-xxhdpi")
    fun conversationsExpanded() = conversationsPane("native_conversations_expanded")

    @Test
    @Config(qualifiers = "w400dp-h800dp-xxhdpi")
    fun messagesCompactWithLargeText() =
        messagesColumn("native_messages_compact_font150", widthDp = 400, fontScale = 1.5f)

    @Test
    @Config(qualifiers = "w400dp-h800dp-xxhdpi")
    fun messagesCompactWithExtraLargeText() =
        messagesColumn("native_messages_compact_font200", widthDp = 400, fontScale = 2.0f)

    @Test
    @Config(qualifiers = "w610dp-h500dp-xxhdpi")
    fun messagesMedium() = messagesColumn("native_messages_medium", widthDp = 610)

    @Test
    @Config(qualifiers = "w900dp-h1000dp-xxhdpi")
    fun messagesExpanded() = messagesColumn("native_messages_expanded", widthDp = 900)

    @Test
    @Config(qualifiers = "w400dp-h800dp-xxhdpi")
    fun hubCompactWithLargeText() = hub("native_hub_compact_font150", fontScale = 1.5f)

    @Test
    @Config(qualifiers = "w610dp-h500dp-xxhdpi")
    fun hubMedium() = hub("native_hub_medium")

    @Test
    @Config(qualifiers = "w900dp-h1000dp-xxhdpi")
    fun hubExpanded() = hub("native_hub_expanded")

    @Test
    @Config(qualifiers = "w400dp-h800dp-xxhdpi")
    fun deepSeekThinkingCompactWithLargeText() =
        deepSeekThinkingPicker("native_deepseek_thinking_compact_font150", fontScale = 1.5f)

    @Test
    @Config(qualifiers = "w610dp-h500dp-xxhdpi")
    fun deepSeekThinkingMedium() = deepSeekThinkingPicker("native_deepseek_thinking_medium")

    @Test
    @Config(qualifiers = "w900dp-h1000dp-xxhdpi")
    fun deepSeekThinkingExpanded() = deepSeekThinkingPicker("native_deepseek_thinking_expanded")

    private fun conversationsPane(name: String, fontScale: Float = 1f) {
        setThemedContent(fontScale) {
            NativeConversationsPane(
                conversations = SAMPLE_CONVERSATIONS,
                activeConversationId = ACTIVE_CONVERSATION_ID,
                incognitoConversationId = INCOGNITO_CONVERSATION_ID,
                onNew = {},
                onNewIncognito = {},
                onSelect = {},
                onDelete = {},
            )
        }
        // The create controls and the search field are the first two list items, so they stay
        // reachable even at 2x font on a compact width.
        compose.onNodeWithText("New conversation").assertIsDisplayed()
        compose.onNodeWithText("Find conversations").assertIsDisplayed()
        captureRoot(name)
    }

    private fun messagesColumn(name: String, widthDp: Int, fontScale: Float = 1f) {
        setThemedContent(fontScale) {
            // Themed background: without a Surface the window default (white) shows through.
            Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    SAMPLE_MESSAGES.forEach { message ->
                        ChatMessageItem(
                            message = message,
                            maxBubbleWidth = chatBubbleMaxWidth(widthDp.dp),
                            canOpenMarkdown = false,
                            onCopyText = {},
                            onOpenMarkdown = {},
                            onRetryPrompt = {},
                        )
                    }
                }
            }
        }
        captureRoot(name)
    }

    private fun hub(name: String, fontScale: Float = 1f) {
        val app = RuntimeEnvironment.getApplication()
        val viewModel = ViewModelProvider(
            viewModelStore,
            viewModelFactory { initializer { StudioViewModel(app) } },
        )[StudioViewModel::class.java]
        setThemedContent(fontScale) {
            val state by viewModel.uiState.collectAsState()
            ChatScreen(viewModel, state)
        }
        // Native chat restores on Dispatchers.IO; capture the ready hub, not the loading one.
        compose.waitUntil(5_000) { viewModel.uiState.value.isNativeConversationStoreReady }
        compose.waitForIdle()
        captureRoot(name)
    }

    private fun deepSeekThinkingPicker(name: String, fontScale: Float = 1f) {
        val app = RuntimeEnvironment.getApplication()
        val viewModel = ViewModelProvider(
            viewModelStore,
            viewModelFactory { initializer { StudioViewModel(app) } },
        )[StudioViewModel::class.java]
        setThemedContent(fontScale) {
            val state by viewModel.uiState.collectAsState()
            ChatScreen(viewModel, state)
        }
        compose.waitUntil(5_000) { viewModel.uiState.value.isNativeConversationStoreReady }
        viewModel.setChatProvider(AiProvider.DEEPSEEK)
        viewModel.setDeepSeekReasoningEffort("max")
        compose.waitForIdle()
        compose.onNodeWithText("Thinking: max").assertIsDisplayed()
        compose.onNodeWithTag("deepseek_thinking_menu").performClick()
        compose.onNodeWithTag("deepseek_thinking_none").assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals("none", viewModel.uiState.value.deepSeekReasoningEffort)
        compose.onNodeWithText("Thinking: none").assertIsDisplayed()
        captureRoot(name)
    }

    private fun setThemedContent(fontScale: Float, content: @Composable () -> Unit) {
        compose.setContent {
            val currentDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(currentDensity.density, fontScale)
            ) {
                AisteeTheme(darkTheme = true) { content() }
            }
        }
        compose.waitForIdle()
    }

    private fun captureRoot(name: String) {
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }
}

private const val ACTIVE_CONVERSATION_ID = "conv-active"
private const val INCOGNITO_CONVERSATION_ID = "conv-incognito"

private val SAMPLE_CONVERSATIONS = listOf(
    NativeChatConversation(
        id = ACTIVE_CONVERSATION_ID,
        title = "Weekly planning notes",
        createdAtEpochMs = 1_700_000_000_000L,
        updatedAtEpochMs = 1_700_000_600_000L,
        messages = listOf(
            ModelChatMessage(id = "conv-active-u1", sender = CHAT_ROLE_USER, text = "Summarize last week"),
            ModelChatMessage(id = "conv-active-a1", sender = CHAT_ROLE_ASSISTANT, provider = AiProvider.GEMINI, text = "Done"),
            ModelChatMessage(id = "conv-active-u2", sender = CHAT_ROLE_USER, text = "And the budget?"),
        ),
        selectedProvider = AiProvider.GEMINI,
    ),
    NativeChatConversation(
        id = "conv-long-title",
        title = "Comparing long-running local benchmark notes across many imported documents, export formats and provider round trips",
        createdAtEpochMs = 1_700_000_000_000L,
        updatedAtEpochMs = 1_700_000_500_000L,
        messages = listOf(
            ModelChatMessage(id = "conv-long-u1", sender = CHAT_ROLE_USER, text = "Compare the notes"),
        ),
        selectedProvider = AiProvider.CHATGPT,
    ),
    NativeChatConversation(
        id = INCOGNITO_CONVERSATION_ID,
        title = "Private draft chat",
        createdAtEpochMs = 1_700_000_000_000L,
        updatedAtEpochMs = 1_700_000_400_000L,
        messages = listOf(
            ModelChatMessage(id = "conv-incognito-u1", sender = CHAT_ROLE_USER, text = "Draft one"),
            ModelChatMessage(id = "conv-incognito-u2", sender = CHAT_ROLE_USER, text = "Draft two"),
            ModelChatMessage(id = "conv-incognito-u3", sender = CHAT_ROLE_USER, text = "Draft three"),
        ),
    ),
    NativeChatConversation(
        id = "conv-docs",
        title = "Docbench import review",
        createdAtEpochMs = 1_700_000_000_000L,
        updatedAtEpochMs = 1_700_000_300_000L,
        messages = listOf(
            ModelChatMessage(id = "conv-docs-u1", sender = CHAT_ROLE_USER, text = "Review the import"),
            ModelChatMessage(id = "conv-docs-u2", sender = CHAT_ROLE_USER, text = "And the merge"),
        ),
        selectedProvider = AiProvider.DEEPSEEK,
    ),
    NativeChatConversation(
        id = "conv-bench",
        title = "Benchmark comparison",
        createdAtEpochMs = 1_700_000_000_000L,
        updatedAtEpochMs = 1_700_000_200_000L,
        messages = listOf(
            ModelChatMessage(id = "conv-bench-u1", sender = CHAT_ROLE_USER, text = "Which run is faster?"),
        ),
        selectedProvider = AiProvider.KIMI,
    ),
    NativeChatConversation(
        id = "conv-old",
        title = "Older archive chat",
        createdAtEpochMs = 1_700_000_000_000L,
        updatedAtEpochMs = 1_700_000_100_000L,
        messages = listOf(
            ModelChatMessage(id = "conv-old-u1", sender = CHAT_ROLE_USER, text = "Old prompt"),
        ),
    ),
)

private val SAMPLE_MESSAGES = listOf(
    ModelChatMessage(
        id = "msg-user-1",
        sender = CHAT_ROLE_USER,
        text = "How do adaptive widths change the chat bubbles?",
        timestamp = 1_700_000_000_000L,
    ),
    // Error before the long Markdown reply: compact large-text captures show only the first viewport.
    ModelChatMessage(
        id = "msg-error-1",
        sender = CHAT_ROLE_ASSISTANT,
        provider = AiProvider.GEMINI,
        isError = true,
        text = "The request failed before a reply arrived. Check the funding route and try again.",
        timestamp = 1_700_000_001_000L,
    ),
    ModelChatMessage(
        id = "msg-assistant-1",
        sender = CHAT_ROLE_ASSISTANT,
        provider = AiProvider.GEMINI,
        text = "Bubbles cap at a readable width and reflow:\n\n" +
            "- compact phones keep a narrow bubble\n" +
            "- medium widths widen it\n" +
            "- large text wraps instead of clipping\n\n" +
            "| Width | Max bubble |\n" +
            "| --- | --- |\n" +
            "| 400 dp | 368 dp |\n" +
            "| 900 dp | 640 dp |\n",
        timestamp = 1_700_000_002_000L,
    ),
)
