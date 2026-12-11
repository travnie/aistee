package ais.tee.web

import android.app.Application
import android.net.Uri
import android.webkit.WebResourceRequest
import ais.tee.data.model.WebAiService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class WebTrackerBlockingTest {
    private val tracker = request("https://www.google-analytics.com/g/collect", method = "POST")

    @Test
    fun requiresOptInAndOwnedMainFrame() {
        val filter = WebTrackerBlocking(WebAiService.CHATGPT, enabled = false)
        filter.updateMainFrame("https://chatgpt.com/c/fixture")
        assertNull(filter.intercept(tracker))

        filter.enabled = true
        val blocked = checkNotNull(filter.intercept(tracker))
        assertEquals(204, blocked.statusCode)
        assertEquals("no-store", blocked.responseHeaders["Cache-Control"])

        for (page in listOf("https://accounts.google.com", "https://claude.ai", "https://chatgpt.com.evil.test", null)) {
            filter.updateMainFrame(page)
            assertNull(filter.intercept(tracker))
        }
        filter.updateMainFrame("https://chatgpt.com/c/fixture")
        filter.enabled = false
        assertNull(filter.intercept(tracker))
    }

    @Test
    fun interceptsOnlyExactHttpsTrackingSubresources() {
        val filter = WebTrackerBlocking(WebAiService.GEMINI, enabled = true)
        filter.updateMainFrame("https://gemini.google.com/app")
        assertEquals(204, filter.intercept(tracker)?.statusCode)
        assertNull(filter.intercept(request(tracker.url.toString(), mainFrame = true)))
        listOf(
            "https://www.google-analytics.com.example.test/",
            "https://www.google-analytics.com:444/",
            "http://www.google-analytics.com/",
            "https://accounts.google.com/oauth2/auth",
            "https://gemini.google.com/upload",
            "https://fonts.gstatic.com/font.woff2",
        ).forEach { url -> assertNull(url, filter.intercept(request(url))) }
    }

    private fun request(url: String, mainFrame: Boolean = false, method: String = "GET"): WebResourceRequest =
        object : WebResourceRequest {
            override fun getUrl(): Uri = Uri.parse(url)
            override fun isForMainFrame() = mainFrame
            override fun isRedirect() = false
            override fun hasGesture() = false
            override fun getMethod() = method
            override fun getRequestHeaders() = mutableMapOf<String, String>()
        }
}
