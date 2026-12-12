package ais.tee.data.preferences

import android.app.Application
import android.content.Context
import ais.tee.data.model.WebAiService
import ais.tee.data.model.WebProviderLayout
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class WebProviderLayoutStoreTest {
    @Test
    fun preservesLegacyFavoritesAndDefaultSections() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("web_chat_preferences", Context.MODE_PRIVATE).edit()
            .putStringSet("favorite_services", setOf("chatgpt", "retired"))
            .apply()

        assertEquals(
            WebProviderLayout(favorites = setOf(WebAiService.CHATGPT)),
            WebChatPreferencesStore(context).loadProviderLayout(),
        )
    }

    @Test
    fun layoutSurvivesReopeningAndIgnoresRetiredOrderEntries() {
        val context = RuntimeEnvironment.getApplication()
        val layout = WebProviderLayout(
            favorites = setOf(WebAiService.MUSE),
            hidden = setOf(WebAiService.MUSE, WebAiService.GROK),
            order = listOf(WebAiService.MUSE, WebAiService.CLAUDE),
        )
        val store = WebChatPreferencesStore(context)
        store.saveProviderLayout(layout)
        assertEquals(layout, WebChatPreferencesStore(context).loadProviderLayout())

        context.getSharedPreferences("web_chat_preferences", Context.MODE_PRIVATE).edit()
            .putString("provider_order", "muse,retired,muse,claude")
            .apply()
        assertEquals(layout, store.loadProviderLayout())
    }
}
