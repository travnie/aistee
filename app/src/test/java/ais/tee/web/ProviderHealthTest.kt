package ais.tee.web

import android.app.Application
import android.content.Context
import ais.tee.data.model.WebAiService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ProviderHealthTest {
    private val webView = "com.google.android.webview 150.0"
    private val signals = ProviderHealthSignals(
        activityTrackingConfigured = true,
        fileChooserRequests = 1,
        probe = null,
    )

    private fun items(
        service: WebAiService = WebAiService.CHATGPT,
        records: Map<ProviderHealthCheck, ProviderHealthRecord> = emptyMap(),
        currentWebView: String = webView,
        current: ProviderHealthSignals = signals,
    ) = providerHealthItems(service, records, currentWebView, current).associateBy { it.check }

    @Test
    fun detectionAloneNeverVerifiesAProvider() {
        assertTrue(items().values.all { it.status == ProviderHealthStatus.UNVERIFIED && it.manualAllowed })
    }

    @Test
    fun manualResultsDecideStatusUntilWebViewChanges() {
        val records = mapOf(
            ProviderHealthCheck.SIGN_IN to ProviderHealthRecord(true, 1, webView),
            ProviderHealthCheck.UPLOAD to ProviderHealthRecord(false, 1, webView),
        )

        val same = items(records = records)
        assertEquals(ProviderHealthStatus.SUPPORTED, same.getValue(ProviderHealthCheck.SIGN_IN).status)
        assertEquals(ProviderHealthStatus.LIMITED, same.getValue(ProviderHealthCheck.UPLOAD).status)

        val updated = items(records = records, currentWebView = "com.google.android.webview 151.0")
        val signIn = updated.getValue(ProviderHealthCheck.SIGN_IN)
        assertEquals(ProviderHealthStatus.UNVERIFIED, signIn.status)
        assertTrue(signIn.outdated)
    }

    @Test
    fun missingSupportIsLimitedWithoutManualActions() {
        val noTracking = items(current = signals.copy(activityTrackingConfigured = false))
            .getValue(ProviderHealthCheck.ACTIVITY)
        assertEquals(ProviderHealthStatus.LIMITED, noTracking.status)
        assertEquals(false, noTracking.manualAllowed)

        val turnedOff = items(current = signals.copy(activityTrackingEnabled = false))
            .getValue(ProviderHealthCheck.ACTIVITY)
        assertEquals(ProviderHealthStatus.LIMITED, turnedOff.status)
        assertTrue(turnedOff.automated.startsWith("Turned off"))

        val browserOnly = items(service = WebAiService.AI_STUDIO)
        assertTrue(browserOnly.values.all { it.status == ProviderHealthStatus.LIMITED && !it.manualAllowed })
    }

    @Test
    fun failedProbeIsNotReportedAsPending() {
        fun upload(probe: ProviderDiagnosticsProbeResult?) =
            items(current = signals.copy(probe = probe)).getValue(ProviderHealthCheck.UPLOAD).automated

        assertTrue(upload(null).startsWith("No probe result yet"))
        assertTrue(upload(ProviderDiagnosticsProbeResult.Failed).startsWith("Page probe failed"))
        assertTrue(upload(ProviderDiagnosticsProbeResult.OffProvider).startsWith("Not on a provider page"))
    }

    @Test
    fun longOrBlankWebViewIdentityStillMatchesAfterStorage() {
        val store = ProviderHealthStore(RuntimeEnvironment.getApplication())
        listOf("w".repeat(200), " ").forEach { identity ->
            val record = ProviderHealthRecord(true, 1, identity)
            store.record(WebAiService.KIMI, ProviderHealthCheck.SIGN_IN, false, record)

            val item = items(WebAiService.KIMI, store.load(WebAiService.KIMI, false), identity)
                .getValue(ProviderHealthCheck.SIGN_IN)

            assertEquals(ProviderHealthStatus.SUPPORTED, item.status)
        }
    }

    @Test
    fun corruptStoredValuesAreIgnored() {
        listOf(
            null,
            "",
            "works",
            "works|abc|$webView",
            "works|-1|$webView",
            "maybe|1|$webView",
            "works|1| ",
            "works|1|" + "x".repeat(161),
        ).forEach { assertNull(it, parseProviderHealthRecord(it)) }
    }

    @Test
    fun storeRoundTripsAndClearsOneCheck() {
        val context = RuntimeEnvironment.getApplication()
        val store = ProviderHealthStore(context)
        val record = ProviderHealthRecord(true, 42, webView)

        store.record(WebAiService.CLAUDE, ProviderHealthCheck.UPLOAD, false, record)
        assertEquals(
            mapOf(ProviderHealthCheck.UPLOAD to record),
            ProviderHealthStore(context).load(WebAiService.CLAUDE, false),
        )
        assertTrue(store.load(WebAiService.CLAUDE, true).isEmpty())
        assertTrue(store.load(WebAiService.CHATGPT, false).isEmpty())

        context.getSharedPreferences("provider_health", Context.MODE_PRIVATE)
            .edit().putInt("claude/sign-in/mobile", 7).apply()
        assertEquals(setOf(ProviderHealthCheck.UPLOAD), store.load(WebAiService.CLAUDE, false).keys)

        store.clear(WebAiService.CLAUDE, ProviderHealthCheck.UPLOAD, false)
        assertTrue(store.load(WebAiService.CLAUDE, false).isEmpty())
    }
}
