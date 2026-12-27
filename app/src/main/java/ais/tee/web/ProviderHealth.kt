package ais.tee.web

import android.content.Context
import ais.tee.data.model.WebAiService

internal enum class ProviderHealthCheck(val id: String, val label: String) {
    SIGN_IN("sign-in", "Sign-in"),
    UPLOAD("upload", "Upload picker"),
    ACTIVITY("activity", "Activity and unread tracking"),
}

internal enum class ProviderHealthStatus(val label: String) {
    SUPPORTED("Supported"),
    LIMITED("Limited"),
    UNVERIFIED("Unverified"),
}

/** A result the user recorded by hand. Never derived from a probe. */
internal data class ProviderHealthRecord(
    val works: Boolean,
    val checkedAtEpochMs: Long,
    val webViewPackage: String,
)

/** Metadata the app can see by itself. It informs a row but never verifies it. */
internal data class ProviderHealthSignals(
    val activityTrackingConfigured: Boolean,
    val activityTrackingEnabled: Boolean = true,
    val fileChooserRequests: Int,
    /** Null until a probe result arrives; a page route change can drop one. */
    val probe: ProviderDiagnosticsProbeResult?,
)

internal data class ProviderHealthItem(
    val check: ProviderHealthCheck,
    val status: ProviderHealthStatus,
    val automated: String,
    /** False where the app has nothing embedded to test by hand. */
    val manualAllowed: Boolean,
    val record: ProviderHealthRecord?,
    /** The record was made on another WebView version and no longer counts. */
    val outdated: Boolean,
)

internal fun providerHealthItems(
    service: WebAiService,
    records: Map<ProviderHealthCheck, ProviderHealthRecord>,
    webViewPackage: String,
    signals: ProviderHealthSignals,
): List<ProviderHealthItem> = ProviderHealthCheck.entries.map { check ->
    val unavailable = when {
        service.browserOnly -> "Opens in your browser; nothing embedded to check"
        check == ProviderHealthCheck.ACTIVITY && !signals.activityTrackingConfigured ->
            "Not configured for this provider"
        check == ProviderHealthCheck.ACTIVITY && !signals.activityTrackingEnabled ->
            "Turned off; a running reply is not protected from eviction"
        else -> null
    }
    if (unavailable != null) {
        return@map ProviderHealthItem(check, ProviderHealthStatus.LIMITED, unavailable, false, null, false)
    }
    val record = records[check]
    val outdated = record != null && record.webViewPackage != storedWebViewPackage(webViewPackage)
    val status = when {
        record == null || outdated -> ProviderHealthStatus.UNVERIFIED
        record.works -> ProviderHealthStatus.SUPPORTED
        else -> ProviderHealthStatus.LIMITED
    }
    ProviderHealthItem(check, status, automatedSignal(service, check, signals), true, record, outdated)
}

private fun automatedSignal(
    service: WebAiService,
    check: ProviderHealthCheck,
    signals: ProviderHealthSignals,
): String = when (check) {
    ProviderHealthCheck.SIGN_IN ->
        if (ProviderWebRegistry.hasVerifiedTopLevelNavigationPolicy(service)) {
            "Embedded view with a provider-scoped sign-in redirect policy"
        } else {
            "Embedded view; no sign-in redirect policy"
        }
    ProviderHealthCheck.UPLOAD -> {
        val page = when (val probe = signals.probe) {
            null -> "No probe result yet; try Refresh"
            ProviderDiagnosticsProbeResult.OffProvider -> "Not on a provider page"
            ProviderDiagnosticsProbeResult.Failed -> "Page probe failed"
            is ProviderDiagnosticsProbeResult.Ready -> "File inputs detected: ${probe.capabilities.fileInputs}"
        }
        "$page; ${signals.fileChooserRequests} picker requests this session"
    }
    ProviderHealthCheck.ACTIVITY -> "Generation selectors configured"
}

private const val HEALTH_PREFERENCES_NAME = "provider_health"
private const val MAX_WEBVIEW_PACKAGE_CHARS = 160
private const val WORKS = "works"
private const val PROBLEM = "problem"

/** The form that is stored and compared: bounded and never blank. */
private fun storedWebViewPackage(raw: String): String =
    raw.take(MAX_WEBVIEW_PACKAGE_CHARS).ifBlank { "unknown" }

/**
 * Manual check results: provider id, check id, site mode, outcome, time and WebView version only.
 * Mobile and desktop sites differ, so each keeps its own results. Device-specific, so kept outside the backed-up Web chat preferences.
 */
internal class ProviderHealthStore(context: Context) {
    private val preferences =
        context.applicationContext.getSharedPreferences(HEALTH_PREFERENCES_NAME, Context.MODE_PRIVATE)

    fun load(service: WebAiService, desktopSite: Boolean): Map<ProviderHealthCheck, ProviderHealthRecord> =
        ProviderHealthCheck.entries.mapNotNull { check ->
            val stored = runCatching { preferences.getString(key(service, check, desktopSite), null) }.getOrNull()
            parseProviderHealthRecord(stored)?.let { check to it }
        }.toMap()

    fun record(
        service: WebAiService,
        check: ProviderHealthCheck,
        desktopSite: Boolean,
        record: ProviderHealthRecord,
    ) {
        val outcome = if (record.works) WORKS else PROBLEM
        val webView = storedWebViewPackage(record.webViewPackage)
        preferences.edit()
            .putString(key(service, check, desktopSite), "$outcome|${record.checkedAtEpochMs}|$webView")
            .apply()
    }

    fun clear(service: WebAiService, check: ProviderHealthCheck, desktopSite: Boolean) {
        preferences.edit().remove(key(service, check, desktopSite)).apply()
    }

    private fun key(service: WebAiService, check: ProviderHealthCheck, desktopSite: Boolean) =
        "${service.id}/${check.id}/${if (desktopSite) "desktop" else "mobile"}"
}

internal fun parseProviderHealthRecord(stored: String?): ProviderHealthRecord? {
    val parts = stored?.split('|', limit = 3)?.takeIf { it.size == 3 } ?: return null
    val works = when (parts[0]) {
        WORKS -> true
        PROBLEM -> false
        else -> return null
    }
    val checkedAt = parts[1].toLongOrNull()?.takeIf { it > 0 } ?: return null
    val webView = parts[2].takeIf { it.isNotBlank() && it.length <= MAX_WEBVIEW_PACKAGE_CHARS } ?: return null
    return ProviderHealthRecord(works, checkedAt, webView)
}

internal fun providerHealthReport(items: List<ProviderHealthItem>): String =
    items.joinToString("\n") { item ->
        val source = when {
            item.outdated -> "manual result outdated"
            item.record != null -> "checked by hand"
            else -> item.automated
        }
        "${item.check.label}: ${item.status.label.lowercase()} ($source)"
    }
