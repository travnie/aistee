package ais.tee.screenshots

import ais.tee.data.engine.McpAuthorizationChallenge
import ais.tee.data.engine.McpDiscoveryOutcome
import ais.tee.data.model.AiProvider
import ais.tee.ui.screens.NativeMcpChatControls
import ais.tee.ui.theme.AisteeTheme
import ais.tee.ui.viewmodel.NativeMcpChatSessionTest
import android.app.Application
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w400dp-h850dp-xxhdpi")
class NativeMcpChatControlsTest {
    @get:Rule val compose = createComposeRule()

    private companion object {
        const val PICKER = "native_mcp_picker"
        const val DISCOVER = "native_mcp_discover"
        const val RUN = "native_mcp_run_once"
        const val SHARE = "native_mcp_share_result"
    }

    @Test fun compactLargeText() = exercise("compact", 1.5f)

    @Test @Config(qualifiers = "w610dp-h500dp-xxhdpi")
    fun medium() = exercise("medium", 1f)

    @Test @Config(qualifiers = "w900dp-h1000dp-xxhdpi")
    fun expanded() = exercise("expanded", 1f)

    @Test @Config(qualifiers = "w900dp-h1000dp-xxhdpi")
    fun protectedServerShowsExistingSignInFormWithoutAutomaticallyConnecting() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val h = NativeMcpChatSessionTest.Harness(scope)
        try {
            h.discoveryOutcome = McpDiscoveryOutcome.AuthorizationRequired(McpAuthorizationChallenge(h.server.endpoint))
            compose.setContent {
                val chat by h.chat.collectAsStateWithLifecycle()
                AisteeTheme(darkTheme = true) { Surface { NativeMcpChatControls(h.session, chat) } }
            }
            compose.onNodeWithTag(PICKER).performClick()
            compose.waitUntil(5_000) { !h.session.ui.value.busy }
            compose.runOnIdle {
                h.session.chooseServer(h.server)
                h.session.discover()
            }
            compose.waitUntil(5_000) { h.session.ui.value.authorizationRequired != null }
            compose.onNodeWithTag("mcp_inspect_resource").assertIsDisplayed()
            compose.onNodeWithTag("native_mcp_accept_authorization").assertIsNotEnabled()
            compose.onNodeWithText("Cancel").performClick()
            compose.runOnIdle {
                assertEquals(1, h.discoveries)
                assertEquals(0, h.calls)
                assertNull(h.session.ui.value.authorizationRequired)
            }
        } finally {
            scope.cancel()
        }
    }

    @Test @Config(qualifiers = "w610dp-h650dp-xhdpi")
    fun deferredLoadingIsOptionalAndOnlyAppliesToOneArmedSend() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val h = NativeMcpChatSessionTest.Harness(scope, paired = true)
        try {
            compose.setContent {
                val chat by h.chat.collectAsStateWithLifecycle()
                AisteeTheme(darkTheme = true) { Surface { NativeMcpChatControls(h.session, chat) } }
            }
            compose.onNodeWithTag(PICKER).performClick()
            compose.waitUntil(5_000) { !h.session.ui.value.busy }
            compose.runOnIdle {
                h.session.chooseServer(h.server)
                h.session.discover()
            }
            compose.waitUntil(5_000) { h.session.ui.value.catalog != null }
            val list = compose.onNodeWithTag("native_mcp_tool_list")
            val toggle = compose.onNodeWithTag("native_mcp_defer")
            h.catalog.browse().forEach { tool ->
                toggle.assertDoesNotExist()
                val tag = "native_mcp_tool_${tool.nativeName}"
                list.performScrollToNode(hasTestTag(tag))
                compose.onNodeWithTag(tag).performClick()
            }
            list.performScrollToNode(hasTestTag("native_mcp_defer"))
            toggle.assertIsOn().performClick().assertIsOff()
            list.captureRoboImage("build/outputs/roborazzi/native_mcp_defer.png")
            compose.onNodeWithTag("native_mcp_arm").performClick()
            compose.runOnIdle {
                val selection = requireNotNull(h.session.armedSelection())
                h.session.setDeferredLoading(true)
                assertFalse(h.session.providerScope(selection) { true }.preferDeferred)
                assertEquals(0, h.calls)
                h.session.clear()
                h.session.openPicker()
                assertTrue(h.session.ui.value.preferDeferred)
            }
        } finally {
            scope.cancel()
        }
    }

    private fun exercise(size: String, fontScale: Float) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val h = NativeMcpChatSessionTest.Harness(scope)
        var shared: String? = null
        try {
            compose.setContent {
                val chat by h.chat.collectAsStateWithLifecycle()
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                    AisteeTheme(darkTheme = true) {
                        Surface { NativeMcpChatControls(h.session, chat) }
                    }
                }
            }
            compose.onNodeWithTag(PICKER).performClick()
            compose.waitUntil(5_000) { !h.session.ui.value.busy }
            val pickerList = compose.onNodeWithTag("native_mcp_tool_list")
            pickerList.performScrollToNode(hasTestTag("native_mcp_server_demo"))
            compose.onNodeWithTag("native_mcp_server_demo").performClick()
            compose.runOnIdle { assertEquals(0, h.discoveries) }
            pickerList.performScrollToNode(hasTestTag(DISCOVER))
            compose.onNodeWithTag(DISCOVER).performClick()
            compose.waitUntil(5_000) { h.session.ui.value.catalog != null }
            val toolTag = "native_mcp_tool_${h.alias}"
            compose.onNodeWithTag(toolTag).assertIsDisplayed().performClick()
            compose.onNodeWithTag("native_mcp_arm").assertIsEnabled().performClick()
            compose.runOnIdle {
                val selection = requireNotNull(h.session.armedSelection())
                h.chat.value = h.chat.value.copy(isChatGenerating = true)
                scope.launch {
                    val tools = requireNotNull(h.session.start(selection) { true })
                    val result = tools.executeWithReceipt(AiProvider.CHATGPT, h.call()).result
                    if (!result.isError) shared = result.output
                    h.session.finish(selection)
                    h.chat.value = h.chat.value.copy(isChatGenerating = false)
                }
            }
            compose.waitUntil(5_000) {
                compose.onAllNodesWithTag(RUN).fetchSemanticsNodes().isNotEmpty()
            }
            compose.runOnIdle { assertEquals(0, h.calls) }
            compose.onNodeWithTag(RUN).performClick()
            compose.waitUntil(5_000) {
                compose.onAllNodesWithTag(SHARE).fetchSemanticsNodes().isNotEmpty()
            }
            compose.runOnIdle {
                assertEquals(1, h.calls)
                assertNull(shared)
            }
            compose.onNodeWithTag(SHARE).assertIsDisplayed()
            compose.onNodeWithTag("native_mcp_consent_dialog").captureRoboImage("build/outputs/roborazzi/native_mcp_share_$size.png")
            compose.onNodeWithTag(SHARE).performClick()
            compose.waitUntil(5_000) { !h.session.ui.value.running }
            compose.runOnIdle {
                assertEquals("private output", shared)
                assertNull(h.session.armedSelection())
            }
        } finally {
            scope.cancel()
        }
    }
}
