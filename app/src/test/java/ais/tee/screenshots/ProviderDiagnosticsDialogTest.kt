package ais.tee.screenshots

import ais.tee.data.model.WebAiService
import ais.tee.data.model.WebChatActivityStatus
import ais.tee.ui.screens.ProviderDiagnosticsDialog
import ais.tee.ui.theme.AisteeTheme
import ais.tee.web.ProviderDiagnosticLog
import ais.tee.web.ProviderHealthCheck
import ais.tee.web.ProviderHealthStore
import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w400dp-h840dp-mdpi")
class ProviderDiagnosticsDialogTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun recordingAResultUpdatesTheChecklistAndPersists() {
        var tracking by mutableStateOf(true)
        compose.setContent {
            AisteeTheme(darkTheme = true) {
                ProviderDiagnosticsDialog(
                    service = WebAiService.CHATGPT,
                    host = "chatgpt.com",
                    providerOwned = true,
                    webViewPackage = "webview 1",
                    isDesktopMode = false,
                    activityTrackingSupported = true,
                    activityTrackingEnabled = tracking,
                    onToggleActivityTracking = { tracking = it },
                    activityStatus = WebChatActivityStatus.IDLE,
                    fileChooserRequests = 0,
                    fileChooserMode = null,
                    fileChooserHost = null,
                    fileChooserAcceptTypes = null,
                    fileChooserOutcome = null,
                    probeResult = null,
                    diagnosticLogEnabled = false,
                    onToggleDiagnosticLog = {},
                    diagnosticLog = ProviderDiagnosticLog(),
                    onCopyLog = {},
                    onRefresh = {},
                    onDismiss = {},
                    onCopyReport = {},
                )
            }
        }

        compose.onNodeWithTag("health_works_sign-in").performScrollTo().performClick()

        compose.onNodeWithText("Supported.", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("switch_activity_tracking").performScrollTo().performClick()
        compose.onNodeWithText("Limited. Turned off", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("health_works_activity").assertDoesNotExist()
        compose.onNode(isDialog()).captureRoboImage("build/outputs/roborazzi/provider_health_checklist.png")
        val stored = ProviderHealthStore(compose.activity).load(WebAiService.CHATGPT, desktopSite = false)
        assertEquals(true, stored[ProviderHealthCheck.SIGN_IN]?.works)
    }
}
