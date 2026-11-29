package ais.tee.screenshots

import ais.tee.data.skills.AgentSkillDraftFactory
import ais.tee.data.skills.StudioMcpServer
import ais.tee.data.skills.StudioPackageBuilder
import ais.tee.data.skills.StudioPackageFiles
import ais.tee.data.skills.StudioPackageHost
import ais.tee.ui.screens.StudioPluginPackageReviewDialog
import ais.tee.ui.theme.AisteeTheme
import android.app.Application
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class)
class StudioPluginReviewScreenshotTest {
    @get:Rule val compose = createComposeRule()

    @Test
    @Config(qualifiers = "w400dp-h800dp-xxhdpi")
    fun compact() = render("studio_plugin_compact")

    @Test
    @Config(qualifiers = "w400dp-h800dp-xxhdpi")
    fun compactWithLargeText() = render("studio_plugin_compact_font150", fontScale = 1.5f)

    @Test
    @Config(qualifiers = "w610dp-h500dp-xxhdpi")
    fun medium() = render("studio_plugin_medium")

    @Test
    @Config(qualifiers = "w900dp-h1000dp-xxhdpi")
    fun expanded() = render("studio_plugin_expanded")

    private fun render(name: String, fontScale: Float = 1f) {
        val skill = AgentSkillDraftFactory.create("helper", "Help when asked", "# Instructions\nHelp.")
        val draft = StudioPackageBuilder.createPlugin(
            "sample", "Sample plugin", listOf(skill),
            listOf(StudioMcpServer("docs", "https://docs.example.org/mcp"))
        )
        var exported: StudioPackageFiles? = null
        compose.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, fontScale)) {
                AisteeTheme(darkTheme = true) {
                    var host by remember { mutableStateOf(StudioPackageHost.PORTABLE) }
                    StudioPluginPackageReviewDialog(
                        draft = draft,
                        host = host,
                        onHostChanged = { host = it },
                        preparing = false,
                        canExport = true,
                        onDismiss = {},
                        onExport = { exported = it },
                    )
                }
            }
        }
        compose.onNodeWithTag("studio_export_codex").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithTag("studio_export_codex").assertIsSelected()
        compose.onNodeWithText(".codex-plugin/plugin.json").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("studio_plugin_export").assertIsDisplayed()
        compose.onNode(isDialog()).captureRoboImage("build/outputs/roborazzi/$name.png")
        compose.onNodeWithTag("studio_plugin_export").performClick()
        compose.runOnIdle {
            assertNotNull(exported)
            assertEquals(
                setOf("plugin.json", "skills/helper/SKILL.md", "mcp.json",
                    ".codex-plugin/plugin.json", ".mcp.json"),
                exported!!.files.keys
            )
            assertEquals(skill, exported!!.files.getValue("skills/helper/SKILL.md"))
        }
    }
}
