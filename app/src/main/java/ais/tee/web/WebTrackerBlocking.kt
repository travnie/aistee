package ais.tee.web

import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import ais.tee.data.model.WebAiService
import java.io.ByteArrayInputStream
import java.net.URI

// Dedicated analytics and ad measurement endpoints. Exact hosts only.
private val trackerHosts = setOf(
    "bat.bing.com",
    "region1.google-analytics.com",
    "stats.g.doubleclick.net",
    "www.google-analytics.com",
)

/** Main-frame state from UI callbacks. Resource interception runs off the UI thread. */
internal class WebTrackerBlocking(private val service: WebAiService, enabled: Boolean) {
    @Volatile var enabled: Boolean = enabled
    @Volatile private var providerPage = false
    private val providerHosts by lazy { ProviderWebRegistry.ownedHosts(service) }

    fun updateMainFrame(url: String?) {
        val uri = url?.let { runCatching { URI(it) }.getOrNull() }
        val host = uri?.host?.trimEnd('.')?.lowercase()
        providerPage = uri != null && uri.scheme.equals("https", ignoreCase = true) &&
            (uri.port == -1 || uri.port == 443) && uri.rawUserInfo == null &&
            host != null && host in providerHosts
    }

    fun intercept(request: WebResourceRequest?): WebResourceResponse? {
        if (!enabled || !providerPage || request == null || request.isForMainFrame) return null
        val url = request.url
        if (!url.scheme.equals("https", ignoreCase = true) || (url.port != -1 && url.port != 443)) return null
        val host = url.host?.trimEnd('.')?.lowercase() ?: return null
        if (host !in trackerHosts) return null

        return WebResourceResponse(
            "text/plain", "UTF-8", 204, "No Content",
            mapOf("Cache-Control" to "no-store"), ByteArrayInputStream(ByteArray(0)),
        )
    }
}
