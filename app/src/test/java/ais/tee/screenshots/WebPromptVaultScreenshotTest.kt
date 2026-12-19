package ais.tee.screenshots

import ais.tee.data.model.DEFAULT_PROJECT_ID
import ais.tee.data.model.LocalProject
import ais.tee.data.model.ProjectLibraryArchive
import ais.tee.data.model.ProjectLibraryAsset
import ais.tee.data.model.ProjectLibraryAssetKind
import ais.tee.data.model.WebAiService
import ais.tee.data.document.ExternalPromptVaultAdapters
import ais.tee.data.document.PortablePrompt
import ais.tee.ui.screens.PromptBulkExportState
import ais.tee.ui.screens.rememberPromptBulkExportState
import ais.tee.ui.viewmodel.PortablePromptBackupDraft
import ais.tee.ui.screens.WebPromptVaultDialog
import ais.tee.ui.theme.AisteeTheme
import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class)
class WebPromptVaultScreenshotTest {
    @get:Rule val compose = createComposeRule()
    private val workProject = LocalProject("work", "Work", 2)
    private val inboxProject = LocalProject(DEFAULT_PROJECT_ID, "Inbox", 1)
    private val prompt = "Be concise, cite your sources, and preserve the full context."

    @Test
    fun restoredPendingExportCannotUseARebuiltSnapshot() {
        val tester = StateRestorationTester(compose)
        lateinit var state: PromptBulkExportState
        val format = "bare-prompt-array"
        val document = requireNotNull(ExternalPromptVaultAdapters.encode(
            listOf(PortablePrompt.fromLibrary("Saved", prompt)), format, 4096,
        ))
        tester.setContent { state = rememberPromptBulkExportState() }
        compose.runOnIdle {
            state.format = format
            state.draft = PortablePromptBackupDraft(document, 1, 0)
        }
        tester.emulateSavedInstanceStateRestore()
        compose.runOnIdle {
            assertEquals(format, state.format)
            assertNull(state.take())
            assertNull(state.format)
            assertNull(state.draft)
        }
        compose.runOnIdle {
            state.format = format
            state.draft = PortablePromptBackupDraft(document, 1, 0)
            assertEquals(document.text, state.take()?.document?.text)
            assertNull(state.take())
        }
    }

    @Test
    @Config(qualifiers = "w400dp-h800dp-xxhdpi")
    fun compactLargeType() = capture("web_prompt_vault_compact_font150", 1.5f)

    @Test
    @Config(qualifiers = "w610dp-h500dp-xxhdpi")
    fun mediumLandscape() = capture("web_prompt_vault_medium")

    @Test
    @Config(qualifiers = "w400dp-h800dp-xxhdpi")
    fun promptImportPassesTheSelectedProject() {
        val inbox = inboxProject
        val work = workProject
        val destinations = mutableListOf<String>()
        compose.setContent {
            AisteeTheme {
                WebPromptVaultDialog(
                    service = WebAiService.CHATGPT,
                    archive = ProjectLibraryArchive(projects = listOf(inbox, work)),
                    libraryReady = true,
                    pendingDraft = false,
                    draftBusy = false,
                    loadText = { null },
                    onStage = { false },
                    onCopy = { false },
                    onImport = { destinations.add(it) },
                    onExport = {},
                    onExportAll = {},
                    transferBusy = false,
                    onDismiss = {},
                )
            }
        }
        compose.onNodeWithTag("web_prompt_vault_import").performClick()
        compose.runOnIdle { assertEquals(emptyList<String>(), destinations) }
        compose.onNodeWithText(work.name).performClick()
        compose.runOnIdle { assertEquals(listOf(work.id), destinations) }
    }

    @Test
    @Config(qualifiers = "w400dp-h800dp-xxhdpi")
    fun projectFilterScopesVisiblePromptsAndCanBeCleared() {
        val inbox = inboxProject
        val work = workProject
        fun asset(id: String, projectId: String, title: String) = ProjectLibraryAsset(
            id = id, projectId = projectId, title = title, mediaType = "text/plain",
            fileName = "$id.md", sizeBytes = 32, createdAtEpochMs = 1L, kind = ProjectLibraryAssetKind.PROMPT,
        )
        val inboxTitle = "Inbox prompt"
        val workTitle = "Work prompt"
        var exportId: String? = null
        val filterTag = "web_prompt_vault_project_filter"
        val archive = ProjectLibraryArchive(
            projects = listOf(inbox, work),
            assets = listOf(asset("a", inbox.id, inboxTitle), asset("b", work.id, workTitle)),
        )
        compose.setContent {
            AisteeTheme {
                WebPromptVaultDialog(
                    service = WebAiService.CHATGPT, archive = archive, libraryReady = true,
                    pendingDraft = false, draftBusy = false, loadText = { prompt },
                    onStage = { false }, onCopy = { false }, onImport = {}, onExport = {},
                    onExportAll = { exportId = it }, transferBusy = false, onDismiss = {},
                )
            }
        }
        compose.onNodeWithTag(filterTag).performClick()
        compose.onNodeWithText(work.name).performClick()
        compose.onNodeWithText("Project: Work").assertIsDisplayed()
        compose.onNodeWithText(workTitle).assertIsDisplayed()
        compose.onNodeWithText(inboxTitle).assertDoesNotExist()
        compose.onNodeWithTag(filterTag).performClick()
        compose.onNodeWithText("All projects").performClick()
        compose.onNodeWithText("Project: All projects").assertIsDisplayed()
        compose.onNodeWithText(inboxTitle).assertIsDisplayed()
        compose.onNodeWithTag("web_prompt_vault_content")
            .performScrollToNode(hasTestTag("web_prompt_vault_export_external"))
        compose.onNodeWithTag("web_prompt_vault_export_external").performClick()
        compose.onNodeWithText("Voyager / Claude Nexus v1").performClick()
        compose.runOnIdle { assertEquals("gemini-voyager.prompts.v1", exportId) }
    }

    private fun capture(name: String, scale: Float = 1f) {
        val archive = ProjectLibraryArchive(
            projects = listOf(LocalProject(DEFAULT_PROJECT_ID, "Inbox", 1L)),
            assets = listOf(
                ProjectLibraryAsset(
                    id = "p1", projectId = DEFAULT_PROJECT_ID, title = "Source-aware writing",
                    mediaType = "text/plain", fileName = "source-aware.md", sizeBytes = 64,
                    createdAtEpochMs = 1L, kind = ProjectLibraryAssetKind.PROMPT,
                ),
                ProjectLibraryAsset(
                    id = "d1", projectId = DEFAULT_PROJECT_ID, title = "Not a prompt",
                    mediaType = "text/plain", fileName = "notes.txt", sizeBytes = 64,
                    createdAtEpochMs = 1L, kind = ProjectLibraryAssetKind.DOCUMENT,
                ),
            )
        )
        var stageCalls = 0
        var exportAllCalls = 0
        var staged: String? = null
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, scale)) {
                AisteeTheme(darkTheme = true) {
                    WebPromptVaultDialog(
                        service = WebAiService.CHATGPT, archive = archive, libraryReady = true,
                        pendingDraft = false, draftBusy = false,
                        loadText = { id -> if (id == "p1") prompt else null },
                        onStage = { text -> stageCalls++; staged = text; true },
                        onCopy = { false }, onImport = {}, onExport = {}, onExportAll = { exportAllCalls++ },
                        transferBusy = false, onDismiss = {},
                    )
                }
            }
        }
        compose.onNodeWithTag("web_prompt_vault_search_open").assertIsDisplayed()
        compose.onNodeWithText("Not a prompt").assertDoesNotExist()
        compose.onNodeWithTag("web_prompt_vault_dialog")
            .captureRoboImage("build/outputs/roborazzi/$name.png")
        assertEquals(0, stageCalls)
        compose.onNodeWithTag("web_prompt_vault_export_all").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(1, exportAllCalls)
        compose.onNodeWithText("Source-aware writing").assertIsDisplayed().performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText(prompt).fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(0, stageCalls)
        // Stage stays off until the local safety check for this preview has finished.
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasTestTag("web_prompt_vault_stage") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("web_prompt_vault_safety").assertDoesNotExist()
        compose.onNodeWithTag("web_prompt_vault_stage").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(1, stageCalls)
        assertEquals(prompt, staged)
    }
}
