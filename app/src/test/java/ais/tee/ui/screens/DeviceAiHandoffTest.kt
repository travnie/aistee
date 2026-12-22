package ais.tee.ui.screens

import android.app.Application
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Looper
import ais.tee.data.engine.DEVICE_PROMPT_MAX_CHARS
import ais.tee.data.engine.NANO_MAX_OUTPUT_TOKENS
import ais.tee.data.engine.NanoAvailability
import ais.tee.data.engine.devicePromptAllowed
import ais.tee.data.engine.nanoAvailability
import ais.tee.data.engine.nanoInputFits
import com.google.mlkit.genai.common.FeatureStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DeviceAiHandoffTest {
    @Test
    fun galleryPromptStaysPackageScopedAndEncoded() {
        val prompt = "hello & query=other # / 你好\n😀"
        val intent = DeviceAiHandoff.galleryPromptIntent(GalleryInstall.APK, prompt)
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals("com.google.aiedge.gallery", intent.`package`)
        val data = requireNotNull(intent.data)
        assertEquals("com.google.ai.edge.gallery", data.scheme)
        assertEquals("llm_agent_chat", data.host)
        assertEquals(setOf("query"), data.queryParameterNames)
        assertEquals(prompt, data.getQueryParameter("query"))
        assertNull(data.fragment)
        assertNull(intent.extras)
    }

    @Test
    fun galleryModelManagerCarriesNoPrompt() {
        val intent = DeviceAiHandoff.galleryModelsIntent(GalleryInstall.PLAY)
        assertEquals("com.google.ai.edge.gallery", intent.`package`)
        assertEquals("global_model_manager", intent.data?.host)
        assertNull(intent.data?.query)
    }

    @Test
    fun promptHandoffRequiresVerifiedGalleryVersion() {
        assertFalse(DeviceAiHandoff.supportedGalleryPromptVersion(null))
        assertFalse(DeviceAiHandoff.supportedGalleryPromptVersion("1.0.24"))
        assertTrue(DeviceAiHandoff.supportedGalleryPromptVersion("1.0.25"))
        assertTrue(DeviceAiHandoff.supportedGalleryPromptVersion("1.1.0"))
        assertFalse(DeviceAiHandoff.supportedGalleryPromptVersion("unknown"))
        val intent = DeviceAiHandoff.galleryPromptIntent(GalleryInstall.PLAY, "test")
        assertEquals("com.google.ai.edge.gallery", intent.`package`)
        assertEquals("com.google.ai.edge.gallery", intent.data?.scheme)
    }

    @Test
    fun promptsAreBounded() {
        assertFalse(devicePromptAllowed(" "))
        assertTrue(devicePromptAllowed("x".repeat(DEVICE_PROMPT_MAX_CHARS)))
        assertFalse(devicePromptAllowed("x".repeat(DEVICE_PROMPT_MAX_CHARS + 1)))
        assertThrows(IllegalArgumentException::class.java) { DeviceAiHandoff.galleryPromptIntent(GalleryInstall.APK, "") }
    }

    @Test
    fun invalidGalleryPromptIsRejectedBeforePackageLookup() {
        val context = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            override fun getPackageManager(): PackageManager = error("Unexpected package lookup")
        }
        runBlocking {
            for (prompt in listOf("", " ", "x".repeat(DEVICE_PROMPT_MAX_CHARS + 1))) {
                assertFalse(DeviceAiHandoff.openGalleryPrompt(context, GalleryInstall.APK, prompt) {
                    error("Unexpected launch")
                })
            }
        }
    }

    @Test
    fun gallerySelectionRequiresExplicitChoiceBetweenInstallations() {
        val both = mapOf(GalleryInstall.APK to true, GalleryInstall.PLAY to false)
        assertNull(chooseGalleryInstall(null, both))
        assertEquals(GalleryInstall.PLAY, chooseGalleryInstall(GalleryInstall.PLAY, both))
        assertEquals(GalleryInstall.APK, chooseGalleryInstall(GalleryInstall.PLAY, mapOf(GalleryInstall.APK to true)))
        assertNull(chooseGalleryInstall(GalleryInstall.APK, emptyMap()))
    }

    @Test
    fun geminiLauncherLookupRunsOffMainAndFailsClosed() {
        val context = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            override fun getPackageManager(): PackageManager {
                assertNotSame(Looper.getMainLooper(), Looper.myLooper())
                throw SecurityException("Package unavailable")
            }
        }
        runBlocking {
            assertFalse(DeviceAiHandoff.openGemini(context) { error("Unexpected launch") })
        }
    }

    @Test
    fun deviceOperationCompletionRunsEvenWhenCancelledBeforeStart() {
        runBlocking {
            val finished = CompletableDeferred<Throwable?>()
            val operation = launchDeviceOperation(
                onStarted = { it.cancel() },
                onFinished = { _, cause -> finished.complete(cause) },
            ) { error("Cancelled operation must not execute") }
            assertTrue(withTimeout(5_000) { finished.await() } is CancellationException)
            assertTrue(operation.isCancelled)
        }
    }

    @Test
    fun localModelStatesAndInputBudgetFailClosed() {
        assertEquals(NanoAvailability.AVAILABLE, nanoAvailability(FeatureStatus.AVAILABLE))
        assertEquals(NanoAvailability.DOWNLOADABLE, nanoAvailability(FeatureStatus.DOWNLOADABLE))
        assertEquals(NanoAvailability.DOWNLOADING, nanoAvailability(FeatureStatus.DOWNLOADING))
        assertEquals(NanoAvailability.UNAVAILABLE, nanoAvailability(FeatureStatus.UNAVAILABLE))
        assertEquals(NanoAvailability.UNAVAILABLE, nanoAvailability(-99))
        assertTrue(nanoInputFits(1, NANO_MAX_OUTPUT_TOKENS + 1))
        assertFalse(nanoInputFits(2, NANO_MAX_OUTPUT_TOKENS + 1))
        assertFalse(nanoInputFits(0, 4096))
        assertFalse(nanoInputFits(Int.MAX_VALUE, Int.MAX_VALUE))
    }
}
