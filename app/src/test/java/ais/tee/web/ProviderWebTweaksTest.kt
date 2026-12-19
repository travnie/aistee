package ais.tee.web

import ais.tee.data.model.WebAiService
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI

class ProviderWebTweaksTest {
    @Test
    fun acceptsOnlyProviderOwnedHosts() {
        WebAiService.entries.forEach { service ->
            val canonicalHost = URI(service.url).host
            assertTrue(providerHostMatches(service, canonicalHost))
            assertTrue(providerHostMatches(service, canonicalHost.uppercase()))
            assertTrue(providerHostMatches(service, "$canonicalHost."))
            assertTrue(providerHostMatches(service, "mobile.$canonicalHost"))
            assertFalse(providerHostMatches(service, "accounts.google.com"))
            assertFalse(providerHostMatches(service, "not-$canonicalHost.example"))
            assertFalse(providerHostMatches(service, "$canonicalHost.evil.example"))
        }
    }

    @Test
    fun claudeIncludesScopedSmoothPerformanceProfile() {
        val smooth = ProviderWebTweakRegistry.forProvider(WebAiService.CLAUDE)
            .firstOrNull { it.id == "claude-smooth" }
            ?: error("Claude smooth tweak missing")

        assertTrue(smooth.css.contains("content-visibility: auto"))
        assertTrue(smooth.css.contains("animate-spin"))
        assertTrue(smooth.script.contains("const TAIL = 2"))
        assertTrue(smooth.script.contains("MutationObserver"))
        assertTrue(smooth.script.contains("image.loading = 'lazy'"))
        assertTrue(smooth.script.contains("window.setTimeout(callback, 100)"))
        assertTrue(smooth.script.contains("if (turnBoundaryMayHaveChanged) scheduleTurns()"))
        assertTrue(smooth.script.contains("window.addEventListener('resize', scheduleSide"))
        val turnScheduler = smooth.script.substringAfter("const scheduleTurns = () => {").substringBefore("let sideQueued")
        val sideScheduler = smooth.script.substringAfter("const scheduleSide = () => {").substringBefore("const processNode")
        assertTrue(turnScheduler.contains("tagTurns();"))
        assertFalse(turnScheduler.contains("tag();"))
        assertTrue(sideScheduler.contains("tagSide();"))
        assertFalse(sideScheduler.contains("tag();"))
        assertTrue(smooth.script.contains(".llmbench-cv-side"))
        assertTrue(smooth.script.contains("isSide || candidate.classList.contains('llmbench-cv-side')"))
        assertTrue(smooth.css.contains("animation-iteration-count: 1"))
        assertFalse(
            ProviderWebTweakRegistry.forProvider(WebAiService.CHATGPT)
                .any { it.id == "claude-smooth" }
        )
    }

    @Test
    fun acceptsVerifiedKimiAliasWithoutAcceptingSuffixSpoofs() {
        assertTrue(providerHostMatches(WebAiService.KIMI, "kimi.com"))
        assertTrue(providerHostMatches(WebAiService.KIMI, "www.kimi.com"))
        assertFalse(providerHostMatches(WebAiService.KIMI, "notkimi.com"))
        assertFalse(providerHostMatches(WebAiService.KIMI, "kimi.com.evil.example"))
    }

    @Test
    fun acceptsVerifiedQwenAliasWithoutAcceptingSuffixSpoofs() {
        assertTrue(providerHostMatches(WebAiService.QWEN, "qwen.ai"))
        assertTrue(providerHostMatches(WebAiService.QWEN, "www.qwen.ai"))
        assertTrue(providerHostMatches(WebAiService.QWEN, "chat.qwen.ai"))
        assertFalse(providerHostMatches(WebAiService.QWEN, "notqwen.ai"))
        assertFalse(providerHostMatches(WebAiService.QWEN, "qwen.ai.evil.example"))
    }

    @Test
    fun qwenTopLevelNavigationUsesVerifiedBoundaryAndAuthHosts() {
        assertTrue(shouldLoadHttpsInProviderWebView(WebAiService.QWEN, "https://chat.qwen.ai/"))
        assertTrue(shouldLoadHttpsInProviderWebView(WebAiService.QWEN, "https://www.qwen.ai/"))
        assertTrue(shouldLoadHttpsInProviderWebView(WebAiService.QWEN, "https://accounts.google.com/o/oauth2/v2/auth"))
        assertTrue(shouldLoadHttpsInProviderWebView(WebAiService.QWEN, "https://github.com/login/oauth/authorize"))
        assertFalse(shouldLoadHttpsInProviderWebView(WebAiService.QWEN, "https://example.com/"))
        assertFalse(shouldLoadHttpsInProviderWebView(WebAiService.QWEN, "https://github.com.evil.example/"))
        assertFalse(shouldLoadHttpsInProviderWebView(WebAiService.QWEN, "http://github.com/login/oauth/authorize"))

        // Roll the stricter boundary out provider-by-provider after auth redirects are verified.
        assertTrue(shouldLoadHttpsInProviderWebView(WebAiService.CHATGPT, "https://accounts.google.com/"))
    }

    @Test
    fun acceptsVerifiedCopilotAliasesWithoutAcceptingSuffixSpoofs() {
        listOf(
            "copilot.com",
            "copilot.ai",
            "copilot.cloud.microsoft",
            "m365.cloud.microsoft",
            "m365copilot.com"
        ).forEach { host ->
            assertTrue(providerHostMatches(WebAiService.COPILOT, host))
            assertTrue(providerHostMatches(WebAiService.COPILOT, "www.$host"))
            assertFalse(providerHostMatches(WebAiService.COPILOT, "not-$host"))
            assertFalse(providerHostMatches(WebAiService.COPILOT, "$host.evil.example"))
        }
    }

    @Test
    fun copilotTopLevelNavigationUsesVerifiedBoundaryAndAuthHosts() {
        assertTrue(shouldLoadHttpsInProviderWebView(WebAiService.COPILOT, "https://copilot.microsoft.com/"))
        assertTrue(shouldLoadHttpsInProviderWebView(WebAiService.COPILOT, "https://m365.cloud.microsoft/chat"))
        assertTrue(shouldLoadHttpsInProviderWebView(WebAiService.COPILOT, "https://login.live.com/"))
        assertTrue(shouldLoadHttpsInProviderWebView(WebAiService.COPILOT, "https://login.microsoftonline.com/common/oauth2/v2.0/authorize"))
        assertFalse(shouldLoadHttpsInProviderWebView(WebAiService.COPILOT, "https://example.com/"))
        assertFalse(shouldLoadHttpsInProviderWebView(WebAiService.COPILOT, "https://login.live.com.evil.example/"))
        assertFalse(shouldLoadHttpsInProviderWebView(WebAiService.COPILOT, "http://login.live.com/"))
    }

    @Test
    fun zaiTopLevelNavigationUsesVerifiedBoundaryAndAuthHosts() {
        assertTrue(shouldLoadHttpsInProviderWebView(WebAiService.ZAI, "https://chat.z.ai/"))
        assertTrue(shouldLoadHttpsInProviderWebView(WebAiService.ZAI, "https://accounts.google.com/o/oauth2/v2/auth"))
        assertTrue(shouldLoadHttpsInProviderWebView(WebAiService.ZAI, "https://github.com/login/oauth/authorize"))
        assertFalse(shouldLoadHttpsInProviderWebView(WebAiService.ZAI, "https://example.com/"))
        assertFalse(shouldLoadHttpsInProviderWebView(WebAiService.ZAI, "https://github.com.evil.example/"))
        assertFalse(shouldLoadHttpsInProviderWebView(WebAiService.ZAI, "http://accounts.google.com/"))
    }

    @Test
    fun acceptsVerifiedMetaLoginAliasWithoutAcceptingSuffixSpoofs() {
        assertTrue(providerHostMatches(WebAiService.META_AI, "alpha.meta.ai"))
        assertTrue(providerHostMatches(WebAiService.META_AI, "www.alpha.meta.ai"))
        assertFalse(providerHostMatches(WebAiService.META_AI, "notalpha.meta.ai"))
        assertFalse(providerHostMatches(WebAiService.META_AI, "alpha.meta.ai.evil.example"))
    }

    @Test
    fun requiresHttpsForProviderPages() {
        assertTrue(providerUrlMatches(WebAiService.CHATGPT, "https://chatgpt.com/"))
        assertFalse(providerUrlMatches(WebAiService.CHATGPT, "http://chatgpt.com/"))
        assertFalse(providerUrlMatches(WebAiService.CHATGPT, "https://chatgpt.com.evil.example/"))
        assertFalse(providerUrlMatches(WebAiService.CHATGPT, "not a url"))
    }

    @Test
    fun museProviderPageChecksStayOnItsOwnHttpsDomain() {
        assertTrue(providerUrlMatches(WebAiService.MUSE, "https://muse.ai/"))
        assertFalse(providerUrlMatches(WebAiService.MUSE, "http://muse.ai/"))
        assertFalse(providerUrlMatches(WebAiService.MUSE, "https://muse.ai.example.test/"))
        assertFalse(providerUrlMatches(WebAiService.MUSE, "https://www.meta.ai/"))
        assertFalse(providerUrlMatches(WebAiService.META_AI, "https://muse.ai/"))
    }

    @Test
    fun everyProviderHasAuditableTweaksAndOwnedHosts() {
        WebAiService.entries.forEach { service ->
            assertTrue(ProviderWebRegistry.ownedHosts(service).isNotEmpty())
            assertTrue(ProviderWebTweakRegistry.forProvider(service).isNotEmpty())
        }
    }
}
