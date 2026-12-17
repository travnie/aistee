package ais.tee.web

import ais.tee.data.model.WebAiService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderDiagnosticLogTest {
    private fun log(enabled: Boolean = true, maxEntries: Int = ProviderDiagnosticLog.DEFAULT_MAX_ENTRIES) =
        ProviderDiagnosticLog(maxEntries = maxEntries, clock = { 1_700_000_000_000L }).apply {
            this.enabled = enabled
        }

    @Test
    fun recordingIsOffByDefault() {
        val log = ProviderDiagnosticLog(clock = { 0L })
        assertFalse(log.enabled)
        log.record(WebAiService.CHATGPT, ProviderDiagnosticEvent.PAGE_STARTED, "https://chatgpt.com/")
        assertTrue(log.snapshot().isEmpty())
    }

    @Test
    fun detailsKeepOnlyTheHostAndStayOnOneLine() {
        val log = log()
        log.record(
            WebAiService.CHATGPT,
            ProviderDiagnosticEvent.PAGE_STARTED,
            "https://chatgpt.com/c/secret-conversation?token=secret#msg\nsecond line"
        )
        val entry = log.snapshot().single()
        assertEquals("host=chatgpt.com second line", entry.detail)
        assertFalse(entry.detail.contains("token"))
        assertFalse(entry.detail.contains('\n'))
    }

    @Test
    fun quotedUrlsLeaveNoPathRemnantInTheLog() {
        val log = log()
        log.record(
            WebAiService.CLAUDE,
            ProviderDiagnosticEvent.PAGE_STARTED,
            "see 'https://claude.ai/chat/secret-path' now"
        )
        val detail = log.snapshot().single().detail
        assertEquals("see host=claude.ai now", detail)
        assertFalse(detail.contains("secret-path"))
    }

    @Test
    fun quotePairsAroundUrlsLeaveNoRemnantInTheLog() {
        val log = log()
        log.record(
            WebAiService.CLAUDE,
            ProviderDiagnosticEvent.PAGE_STARTED,
            "see \"https://claude.ai/chat/secret-path'\" now"
        )
        val detail = log.snapshot().single().detail
        assertEquals("see host=claude.ai now", detail)
        assertFalse(detail.contains("secret-path"))
    }

    @Test
    fun doubledQuotesAroundUrlsAreFullyStripped() {
        val log = log()
        log.record(
            WebAiService.CLAUDE,
            ProviderDiagnosticEvent.PAGE_STARTED,
            "see ''https://claude.ai/chat/secret-path'' now"
        )
        val detail = log.snapshot().single().detail
        assertEquals("see host=claude.ai now", detail)
        assertFalse(detail.contains("secret-path"))
    }

    @Test
    fun detailsAreTruncatedToTheBoundedLength() {
        val log = log()
        log.record(WebAiService.CLAUDE, ProviderDiagnosticEvent.LOAD_FAILED, "x".repeat(500))
        assertEquals(120, log.snapshot().single().detail.length)
    }

    @Test
    fun ringBufferDropsOldestEntriesBeyondTheCap() {
        val log = log(maxEntries = 3)
        repeat(5) { index ->
            log.record(WebAiService.GEMINI, ProviderDiagnosticEvent.PAGE_FINISHED, "n=$index")
        }
        val details = log.snapshot().map { it.detail }
        assertEquals(listOf("n=2", "n=3", "n=4"), details)
    }

    @Test
    fun renderListsSanitizedEntriesAndClearEmptiesTheLog() {
        val log = log()
        log.record(WebAiService.KIMI, ProviderDiagnosticEvent.WEBVIEW_CREATED, "desktop=false")
        log.record(WebAiService.KIMI, ProviderDiagnosticEvent.RENDERER_GONE, "crashed=true")
        val rendered = log.render()
        assertTrue(rendered.startsWith("Aistee provider diagnostic log"))
        assertTrue(rendered.contains("kimi webview_created desktop=false"))
        assertTrue(rendered.contains("kimi renderer_gone crashed=true"))
        assertTrue(rendered.contains("2023-11-14T22:13:20Z"))
        log.clear()
        assertTrue(log.snapshot().isEmpty())
        assertEquals("Aistee provider diagnostic log (opt-in, bounded)\nNo events recorded.", log.render())
    }

    @Test
    fun maxEntriesIsBounded() {
        assertTrue(runCatching { ProviderDiagnosticLog(maxEntries = 0) }.isFailure)
        assertTrue(runCatching { ProviderDiagnosticLog(maxEntries = ProviderDiagnosticLog.MAX_MAX_ENTRIES + 1) }.isFailure)
        assertTrue(runCatching { ProviderDiagnosticLog(maxEntries = 1) }.isSuccess)
    }
}
