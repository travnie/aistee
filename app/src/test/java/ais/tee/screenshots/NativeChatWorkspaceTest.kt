package ais.tee.screenshots

import ais.tee.data.model.DEFAULT_PROJECT_ID
import ais.tee.data.model.LocalProject
import ais.tee.data.model.ProjectLibraryArchive
import ais.tee.data.model.ProjectLibraryAsset
import ais.tee.data.preferences.NativeChatWriter
import ais.tee.data.preferences.ProjectLibraryStore
import ais.tee.ui.screens.ChatScreen
import ais.tee.ui.theme.AisteeTheme
import ais.tee.ui.viewmodel.NavigationTab
import ais.tee.ui.viewmodel.StudioViewModel
import android.app.Application
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w1400dp-h840dp-mdpi")
class NativeChatWorkspaceTest {
    private companion object {
        val fixtureJson = Json { encodeDefaults = true }
    }

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val chatWriterScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var vm: StudioViewModel
    private var width by mutableStateOf(1400.dp)

    @After
    fun releaseChatWriter() {
        NativeChatWriter.replaceInstanceForTest(null)
        chatWriterScope.cancel()
    }

    private fun start(fontScale: Float = 1f): StateRestorationTester {
        // A process-wide writer would carry chats and drafts between otherwise isolated activities.
        NativeChatWriter.replaceInstanceForTest(NativeChatWriter.createForTest(save = { true }, scope = chatWriterScope))
        // Seed an existing Library. Android directory fsync on save requires a real device.
        val app = compose.activity.application
        val directory = app.noBackupFilesDir
        val root = File(directory, ProjectLibraryStore.DIRECTORY_NAME)
        val files = File(root, "assets").apply { mkdirs() }
        fun fixture(id: String, project: String, title: String, body: String = title): ProjectLibraryAsset {
            File(files, "$id.txt").writeText(body)
            return ProjectLibraryAsset(id, project, title, "text/plain", "$id.txt", body.toByteArray().size, 1)
        }
        val library = ProjectLibraryArchive(
            projects = listOf(LocalProject(DEFAULT_PROJECT_ID, "Inbox", 1), LocalProject("orion", "Orion", 1)),
            assets = listOf(
                fixture("inbox", DEFAULT_PROJECT_ID, "Inbox only"),
                fixture("brief", "orion", "Release brief", "Release brief\nCheck the migration notes before rollout."),
                fixture("questions", "orion", "Questions for the design review"),
            ),
        )
        File(root, "index.json").writeText(fixtureJson.encodeToString(library))
        assertEquals("Fixture must open in the production Library reader", library, ProjectLibraryStore(directory).load())
        // AndroidViewModelFactory can retain an earlier Robolectric test's Application.
        vm = compose.runOnIdle {
            ViewModelProvider(
                compose.activity,
                viewModelFactory { initializer { StudioViewModel(app) } },
            )[StudioViewModel::class.java]
        }
        compose.waitUntil(5_000) {
            vm.uiState.value.isNativeConversationStoreReady && vm.uiState.value.isProjectLibraryReady
        }
        compose.runOnIdle {
            assertEquals("Studio must load the seeded project", library, vm.uiState.value.projectLibrary)
            vm.selectTab(NavigationTab.COMPARE_HUB)
            vm.newNativeConversation()
        }
        return StateRestorationTester(compose).also { tester ->
            tester.setContent {
                val state by vm.uiState.collectAsState()
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                    AisteeTheme(darkTheme = true) {
                        Surface {
                            Box(Modifier.fillMaxSize()) { ChatScreen(vm, state, Modifier.width(width)) }
                        }
                    }
                }
            }
        }
    }

    private fun asset(id: String) = vm.uiState.value.projectLibrary.assets.single { it.id == id }

    private fun back() {
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun capture(name: String) {
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    @Test
    fun onlyHidingTheChatBehindTheCompactListRevokesLibraryAccess() {
        start()
        compose.waitForIdle()
        val visible = compose.runOnIdle { vm.deepCodeRouteRevision }
        width = 400.dp
        compose.waitForIdle()
        compose.runOnIdle { assertEquals("Folding keeps the chat shown", visible, vm.deepCodeRouteRevision) }
        back()
        compose.runOnIdle { assertEquals(visible + 1, vm.deepCodeRouteRevision) }
    }

    @Test
    fun projectReviewStagesOnlyTheSelectedRevisionInTheActiveDraft() {
        start()
        val unrelated = asset("inbox")
        compose.runOnIdle { assertTrue(vm.moveActiveConversationToProject("orion")) }
        val brief = asset("brief")
        val other = asset("questions")
        val chatId = vm.uiState.value.nativeChat.activeConversationId
        val input = compose.onNodeWithTag("chat_input_field")
        input.performTextInput("Review this")
        compose.onNodeWithTag("native_library_pane").assertDoesNotExist()
        compose.onNodeWithTag("native_library_toggle").assertIsOff().performClick()
        compose.onNodeWithTag("native_library_pane").assertIsDisplayed()
        compose.onNodeWithTag("native_conversations_pane").assertIsDisplayed()
        compose.onNodeWithTag("native_library_file_${unrelated.id}").assertDoesNotExist()
        compose.onNodeWithTag("native_library_file_${other.id}").assertIsDisplayed()
        capture("native_workspace_three_panes")
        compose.onNodeWithTag("native_library_search").performTextInput("brief")
        compose.onNodeWithTag("native_library_file_${other.id}").assertDoesNotExist()
        compose.onNodeWithTag("native_library_file_${brief.id}").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("native_library_insert").fetchSemanticsNodes().isNotEmpty() }
        assertEquals("Review this", vm.uiState.value.nativeChatDraft)
        capture("native_workspace_preview")
        compose.onNodeWithTag("native_library_insert").performClick()
        compose.waitUntil(5_000) { vm.uiState.value.nativeChatDraft.contains("migration notes") }
        val current = requireNotNull(vm.uiState.value.nativeChat.activeConversation)
        assertEquals(chatId, current.id)
        assertEquals("Review this\n\nRelease brief\nCheck the migration notes before rollout.\n", current.draft)
        assertEquals(listOf(brief.id), current.draftSourceAssetIds)
        assertFalse(vm.uiState.value.isChatGenerating)
        compose.onNodeWithTag("library_source_chip_0").assertIsDisplayed()
        compose.onNodeWithTag("native_library_search").assertTextContains("brief")
        compose.runOnIdle { runBlocking {
            assertFalse(vm.insertProjectLibraryAssetIntoDraft(brief.copy(revision = 42), 4096, chatId))
            assertFalse(vm.insertProjectLibraryAssetIntoDraft(brief, 4096, "another-chat"))
            assertFalse(vm.insertProjectLibraryAssetIntoDraft(brief, 10, chatId))
            assertFalse(vm.insertProjectLibraryAssetIntoDraft(unrelated, 4096, chatId))
        } }
        assertEquals(current.draft, vm.uiState.value.nativeChatDraft)
        compose.runOnIdle { assertTrue(vm.moveActiveConversationToProject(DEFAULT_PROJECT_ID)) }
        compose.onNodeWithTag("native_library_file_${brief.id}").assertDoesNotExist()
        compose.onNodeWithTag("native_library_file_${unrelated.id}").assertIsDisplayed()
    }

    @Test
    fun openingLibraryAfterUnfoldingTheConversationListReturnsToChatOnTheNextFold() {
        width = 400.dp
        start()
        val composer = compose.onNodeWithTag("chat_input_field")
        val conversations = compose.onNodeWithTag("native_conversations_pane")
        composer.performTextInput("Keep my draft")
        compose.onNodeWithTag("btn_native_conversations").performClick()
        conversations.assertIsDisplayed()
        compose.runOnIdle { width = 900.dp }
        compose.onNodeWithTag("native_library_toggle").assertIsDisplayed().performClick()
        compose.onNodeWithTag("native_library_pane").assertIsDisplayed()
        compose.runOnIdle { width = 400.dp }
        composer.assertIsDisplayed().assertTextContains("Keep my draft")
        compose.onNodeWithTag("native_library_pane").assertDoesNotExist()
        back()
        conversations.assertIsDisplayed()
        compose.onNodeWithTag("native_library_toggle").assertDoesNotExist()
    }

    @Test
    fun resizingKeepsTheComposerCaretAndNeverNavigatesToACompactLibrary() {
        val tester = start()
        val chatId = vm.uiState.value.nativeChat.activeConversationId
        val input = compose.onNodeWithTag("chat_input_field")
        compose.onNodeWithTag("native_library_toggle").performClick()
        input.performTextInput("one three")
        input.performTextInputSelection(TextRange(4))
        compose.runOnIdle { width = 900.dp }
        compose.onNodeWithTag("native_conversations_pane").assertDoesNotExist()
        compose.onNodeWithTag("native_library_pane").assertIsDisplayed()
        input.assertIsFocused()
        compose.runOnIdle { width = 400.dp }
        compose.onNodeWithTag("native_library_pane").assertDoesNotExist()
        compose.onNodeWithTag("native_conversations_pane").assertDoesNotExist()
        input.assertIsFocused().performTextInput("two ")
        assertEquals("one two three", vm.uiState.value.nativeChatDraft)
        compose.runOnIdle { width = 1400.dp }
        compose.onNodeWithTag("native_conversations_pane").assertIsDisplayed()
        compose.onNodeWithTag("native_library_pane").assertIsDisplayed()
        tester.emulateSavedInstanceStateRestore()
        compose.onNodeWithTag("native_library_pane").assertIsDisplayed()
        input.assertTextContains("one two three")
        back()
        compose.onNodeWithTag("native_library_pane").assertDoesNotExist()
        compose.onNodeWithTag("btn_native_conversations").performClick()
        compose.onNodeWithTag("native_conversations_pane").assertDoesNotExist()
        input.assertIsDisplayed()
        back()
        compose.onNodeWithTag("native_conversations_pane").assertIsDisplayed()
        assertEquals(chatId, vm.uiState.value.nativeChat.activeConversationId)
    }

    @Test @Config(qualifiers = "w900dp-h600dp-mdpi")
    fun largeFontLibraryReturnsToFilteredConversationsOnBackAndClosesForIncognito() {
        start(fontScale = 1.5f)
        val file = asset("inbox")
        val history = compose.onNodeWithTag("native_conversations_search")
        history.performTextInput("Inbox")
        compose.onNodeWithTag("native_conversations_list").performScrollToIndex(0)
        compose.onNodeWithTag("native_library_toggle").performClick()
        compose.onNodeWithTag("native_library_file_${file.id}").assertIsDisplayed().performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("native_library_insert").fetchSemanticsNodes().isNotEmpty() }
        capture("native_workspace_expanded_font150")
        val backDispatcher = compose.activity.onBackPressedDispatcher
        compose.runOnIdle {
            backDispatcher.dispatchOnBackStarted(BackEventCompat(0f, 50f, 0f, BackEventCompat.EDGE_LEFT))
            backDispatcher.dispatchOnBackProgressed(BackEventCompat(80f, 50f, 0.6f, BackEventCompat.EDGE_LEFT))
        }
        compose.runOnIdle { backDispatcher.dispatchOnBackCancelled() }
        compose.onNodeWithTag("native_library_insert").assertIsDisplayed()
        back()
        compose.onNodeWithTag("native_library_search").assertIsDisplayed()
        back()
        history.assertTextContains("Inbox")
        compose.onNodeWithTag("native_library_toggle").performClick()
        compose.runOnIdle { vm.newIncognitoConversation() }
        compose.onNodeWithTag("native_library_pane").assertDoesNotExist()
        compose.onNodeWithTag("native_library_toggle").assertDoesNotExist()
        compose.onNodeWithTag("chat_input_field").assertIsDisplayed()
    }
}
