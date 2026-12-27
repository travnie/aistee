package ais.tee.data.preferences

import android.app.Application
import android.content.Context
import ais.tee.data.model.ProviderIdentityMethod
import ais.tee.data.model.WebAiService
import ais.tee.data.model.WebProviderLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class WebChatSettingsBackupTest {
    private lateinit var context: Context
    private lateinit var store: WebChatPreferencesStore

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("web_chat_preferences", Context.MODE_PRIVATE).edit().clear().commit()
        store = WebChatPreferencesStore(context)
    }

    @Test
    fun exportImportRoundTripsAllSettingsSections() {
        store.saveProviderLayout(
            WebProviderLayout(
                favorites = setOf(WebAiService.CHATGPT),
                hidden = setOf(WebAiService.GROK),
                order = listOf(WebAiService.CHATGPT, WebAiService.CLAUDE),
            )
        )
        store.savePreferredIdentityMethod(ProviderIdentityMethod.GOOGLE)
        store.saveComfortableWidth(WebAiService.CLAUDE, true)
        store.saveTrackerBlocking(WebAiService.CLAUDE, true)
        store.saveTextZoom(WebAiService.CLAUDE, 150)
        store.saveDisabledTurnNavigationServices(setOf(WebAiService.GEMINI))

        val archive = store.exportSettingsArchive()
        assertTrue(archive.startsWith("{"))
        assertTrue(archive.contains("\"version\":1"))

        context.getSharedPreferences("web_chat_preferences", Context.MODE_PRIVATE).edit().clear().commit()
        val restored = WebChatPreferencesStore(context)
        val result = restored.importSettingsArchive(archive)

        assertEquals(WebChatSettingsImportResult.Imported(providers = WebAiService.entries.size), result)
        assertEquals(
            WebProviderLayout(
                favorites = setOf(WebAiService.CHATGPT),
                hidden = setOf(WebAiService.GROK),
                order = listOf(WebAiService.CHATGPT, WebAiService.CLAUDE),
            ),
            restored.loadProviderLayout(),
        )
        assertEquals(ProviderIdentityMethod.GOOGLE, restored.loadPreferredIdentityMethod())
        assertEquals(true, restored.loadComfortableWidth(WebAiService.CLAUDE))
        assertEquals(true, restored.loadTrackerBlocking(WebAiService.CLAUDE))
        assertEquals(150, restored.loadTextZoom(WebAiService.CLAUDE))
        assertEquals(setOf(WebAiService.GEMINI), restored.loadDisabledTurnNavigationServices())
        assertEquals(false, restored.loadComfortableWidth(WebAiService.CHATGPT))
        assertNull(restored.loadTextZoom(WebAiService.CHATGPT))
    }

    @Test
    fun activityTrackingSwitchRoundTripsAndDefaultsOnForOlderArchives() {
        val store = WebChatPreferencesStore(RuntimeEnvironment.getApplication())
        store.saveDisabledActivityTrackingServices(setOf(WebAiService.CLAUDE))
        val archive = store.exportSettingsArchive()

        store.saveDisabledActivityTrackingServices(emptySet())
        store.importSettingsArchive(archive)
        assertEquals(setOf(WebAiService.CLAUDE), store.loadDisabledActivityTrackingServices())

        store.importSettingsArchive(
            """{"version":1,"favorites":[],"hidden":[],"order":[],"providers":[{"provider":"claude","comfortableWidth":false,"trackerBlocking":false,"turnNavigationDisabled":false}]}"""
        )
        assertTrue(store.loadDisabledActivityTrackingServices().isEmpty())
    }

    @Test
    fun rejectedArchivesNeverModifyStoredPreferences() {
        store.saveComfortableWidth(WebAiService.CLAUDE, true)
        val before = store.exportSettingsArchive()

        listOf(
            "not json",
            """{"version":2,"favorites":[],"hidden":[],"order":[],"providers":[]}""",
            """{"version":1,"favorites":["retired-provider"],"hidden":[],"order":[],"providers":[]}""",
            """{"version":1,"favorites":[],"hidden":[],"order":[],"providers":[{"provider":"claude","comfortableWidth":false,"trackerBlocking":false,"textZoom":111,"turnNavigationDisabled":false}]}""",
            """{"version":1,"favorites":[],"hidden":[],"order":[],"providers":[{"provider":"claude","comfortableWidth":false,"trackerBlocking":false,"turnNavigationDisabled":false},{"provider":"CLAUDE","comfortableWidth":false,"trackerBlocking":false,"turnNavigationDisabled":false}]}""",
            """{"version":1,"favorites":[],"hidden":[],"order":[],"preferredIdentityMethod":"retired-method","providers":[]}""",
            "{\"version\":1,\"favorites\":[],\"hidden\":[],\"order\":[],\"providers\":[]}".padEnd(MAX_SETTINGS_ARCHIVE_CHARS + 1, ' '),
        ).forEach { raw ->
            val result = store.importSettingsArchive(raw)
            assertTrue("expected rejection for: ${raw.take(60)}", result is WebChatSettingsImportResult.Rejected)
            assertEquals(before, store.exportSettingsArchive())
        }
    }

    @Test
    fun validationAcceptsOnlyBoundedWellFormedArchives() {
        assertNull(validateSettingsArchive(""))
        assertNull(validateSettingsArchive("{}"))
        val valid = WebChatSettingsArchive(
            version = 1,
            favorites = listOf("chatgpt"),
            hidden = emptyList(),
            order = listOf("chatgpt", "claude"),
            preferredIdentityMethod = null,
            providers = listOf(
                WebProviderSettingsArchive("claude", true, false, 200, true)
            ),
        )
        val encoded = kotlinx.serialization.json.Json.encodeToString(valid)
        assertEquals(valid, validateSettingsArchive(encoded))
    }

    @Test
    fun importResolvesProviderIdsCaseInsensitivelyAndReplacesMissingProviders() {
        store.saveComfortableWidth(WebAiService.GEMINI, true)
        val raw = """{"version":1,"favorites":[],"hidden":[],"order":[],
            "providers":[{"provider":"CLAUDE","comfortableWidth":true,"trackerBlocking":false,"textZoom":null,"turnNavigationDisabled":false}]}"""
        val result = store.importSettingsArchive(raw)
        assertEquals(WebChatSettingsImportResult.Imported(providers = 1), result)
        assertEquals(true, store.loadComfortableWidth(WebAiService.CLAUDE))
        assertEquals(false, store.loadComfortableWidth(WebAiService.GEMINI))
        assertNull(store.loadTextZoom(WebAiService.GEMINI))
    }
}
