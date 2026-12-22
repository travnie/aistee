package ais.tee.ui.screens

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import ais.tee.data.model.WebAiService
import ais.tee.ui.theme.AisteeTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class)
class BrowserChatContentTest {
    @get:Rule val compose = createComposeRule()

    @Test
    @Config(qualifiers = "w400dp-h320dp-xxhdpi")
    fun compactLargeTextActionsAreReachable() = assertActionsReachable(fontScale = 1.5f)

    @Test
    @Config(qualifiers = "w610dp-h500dp-xxhdpi")
    fun mediumActionsAreReachable() = assertActionsReachable()

    @Test
    @Config(qualifiers = "w900dp-h1000dp-xxhdpi")
    fun expandedActionsAreReachable() = assertActionsReachable()

    @Test
    @Config(qualifiers = "w400dp-h320dp-xxhdpi")
    fun notebookLmUsesSameBrowserActions() = assertActionsReachable(
        fontScale = 1.5f,
        service = WebAiService.NOTEBOOKLM,
    )

    private fun assertActionsReachable(fontScale: Float = 1f, service: WebAiService = WebAiService.AI_STUDIO) {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                AisteeTheme {
                    BrowserChatContent(
                        service = service,
                        onOpenBrowser = {},
                        onShowDraftVault = {},
                        onShowPromptVault = {},
                        onShowStudioInstructions = {},
                    )
                }
            }
        }
        compose.onNodeWithTag("btn_open_browser_chat").assertIsDisplayed()
        for (tag in listOf("btn_web_draft_vault", "btn_web_prompt_vault", "btn_browser_studio_instructions")) {
            compose.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
        }
    }
}
