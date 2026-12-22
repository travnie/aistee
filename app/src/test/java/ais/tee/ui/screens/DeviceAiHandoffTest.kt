package ais.tee.ui.screens

import android.app.Application
import android.content.Intent
import ais.tee.data.engine.DEVICE_PROMPT_MAX_CHARS
import ais.tee.data.engine.NANO_MAX_OUTPUT_TOKENS
import ais.tee.data.engine.NanoAvailability
import ais.tee.data.engine.devicePromptAllowed
import ais.tee.data.engine.nanoAvailability
import ais.tee.data.engine.nanoInputFits
import com.google.mlkit.genai.common.FeatureStatus
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DeviceAiHandoffTest {
    @Test
    fun galleryPromptStaysPackageScopedAndEncoded() {
        val prompt = "hello & query=other # / 你好\n😀"
        val intent = DeviceAiHandoff.galleryPromptIntent(prompt)
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(DeviceAiHandoff.GALLERY_PACKAGE, intent.`package`)
        val data = requireNotNull(intent.data)
        assertEquals(DeviceAiHandoff.GALLERY_PACKAGE, data.scheme)
        assertEquals("llm_agent_chat", data.host)
        assertEquals(setOf("query"), data.queryParameterNames)
        assertEquals(prompt, data.getQueryParameter("query"))
        assertNull(data.fragment)
        assertNull(intent.extras)
    }

    @Test
    fun galleryModelManagerCarriesNoPrompt() {
        val intent = DeviceAiHandoff.galleryModelsIntent()
        assertEquals(DeviceAiHandoff.GALLERY_PACKAGE, intent.`package`)
        assertEquals("global_model_manager", intent.data?.host)
        assertNull(intent.data?.query)
    }

    @Test
    fun promptsAreBounded() {
        assertFalse(devicePromptAllowed(" "))
        assertTrue(devicePromptAllowed("x".repeat(DEVICE_PROMPT_MAX_CHARS)))
        assertFalse(devicePromptAllowed("x".repeat(DEVICE_PROMPT_MAX_CHARS + 1)))
        assertThrows(IllegalArgumentException::class.java) { DeviceAiHandoff.galleryPromptIntent("") }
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
