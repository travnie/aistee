package ais.tee.ui.screens

import ais.tee.data.model.AiProvider
import ais.tee.data.model.ProjectLibraryArchive
import ais.tee.data.model.ProjectLibraryAsset
import ais.tee.data.model.ProviderInputBudgetPreflight
import ais.tee.data.preferences.LoadedProjectLibraryAsset
import ais.tee.data.tokenizer.measureForArena
import ais.tee.data.tokenizer.providerPreflightRequest
import ais.tee.data.tokenizer.withBudget
import ais.tee.ui.theme.AisteeTheme
import ais.tee.ui.viewmodel.TokenArenaSession
import android.app.Application
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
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
class TokenArenaPanelTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun confirmationSendsOnlyTheReviewedTextAndKeepsProviderProvenance() {
        val asset = ProjectLibraryAsset("brief", "inbox", "Brief", "text/plain", "brief.txt", 15, 1L)
        val calls = mutableListOf<Triple<AiProvider, String, String>>()
        val input = "Draft prompt\n\nProject context"
        val session = TokenArenaSession()
        compose.setContent {
            AisteeTheme {
                TokenArenaPanelContent(
                    session = session,
                    library = ProjectLibraryArchive(assets = listOf(asset)),
                    hasProviderKey = { true },
                    loadAsset = { LoadedProjectLibraryAsset(asset, "Project context") },
                    measureProvider = { provider, model, variant ->
                        calls.add(Triple(provider, model, variant.prompt))
                        val request = variant.providerPreflightRequest("test-count")
                        request.withBudget(
                            ProviderInputBudgetPreflight(
                                provider, model, 20, 200,
                                requestTag = request.requestTag,
                                requestContextFingerprint = request.requestContextFingerprint,
                            )
                        ).measureForArena(variant)
                    },
                )
            }
        }

        compose.onNode(hasSetTextAction()).performTextInput("Draft prompt")
        compose.onNodeWithText("Add Library text").performClick()
        compose.onNodeWithText(asset.title).performClick()
        compose.onNodeWithText("Claude").performScrollTo().performClick()

        val review = compose.onNodeWithText("Review provider count")
        review.performScrollTo().performClick()
        compose.onNodeWithText(input).assertIsDisplayed()
        compose.runOnIdle { assertEquals(emptyList<Triple<AiProvider, String, String>>(), calls) }
        compose.onNodeWithText("Cancel").performClick()

        review.performScrollTo().performClick()
        compose.onNodeWithText("Send for count").performClick()
        compose.runOnIdle { assertEquals(listOf(Triple(AiProvider.CLAUDE, AiProvider.CLAUDE.defaultModel, input)), calls) }
        compose.onNodeWithText("20 tokens · Provider estimate").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Claude messages/count_tokens · ${AiProvider.CLAUDE.defaultModel}")
            .performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("200 input limit · 180 left").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun localCountWithoutAKeySurvivesNavigation() {
        val session = TokenArenaSession()
        val visible = mutableStateOf(true)
        val oversized = ProjectLibraryAsset("large", "inbox", "Large", "text/plain", "large.txt", 64_001, 1L)
        compose.setContent {
            AisteeTheme {
                if (visible.value) {
                    TokenArenaPanelContent(
                        session = session,
                        library = ProjectLibraryArchive(assets = listOf(oversized)),
                        hasProviderKey = { false },
                        loadAsset = { null },
                        measureProvider = { _, _, _ -> error("Provider count must remain disabled") },
                    )
                }
            }
        }
        compose.onNode(hasSetTextAction()).performTextInput("One local prompt")
        compose.onNodeWithText("Add Library text").assertIsNotEnabled()
        compose.onNodeWithText("Review provider count").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("Count locally").performScrollTo().performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Exact for o200k_base", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.runOnIdle { visible.value = false }
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
        compose.runOnIdle { visible.value = true }
        compose.onNodeWithText("One local prompt").assertIsDisplayed()
        compose.onNodeWithText("Exact for o200k_base", substring = true).performScrollTo().assertIsDisplayed()
    }
}
