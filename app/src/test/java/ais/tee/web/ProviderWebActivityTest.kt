package ais.tee.web

import ais.tee.data.model.WebAiService
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mozilla.javascript.Context

class ProviderWebActivityTest {
    @Test
    fun everyProviderWithVerifiedStableMarkupHasAnAuditableGenerationProbe() {
        val verifiedProviders = setOf(
            WebAiService.CLAUDE,
            WebAiService.CHATGPT,
            WebAiService.GEMINI,
            WebAiService.DEEPSEEK,
            WebAiService.KIMI,
            WebAiService.VIBE
        )

        WebAiService.entries.forEach { service ->
            assertTrue(
                "Unexpected generation tracking state for ${service.id}",
                providerGenerationTrackingSupported(service) == (service in verifiedProviders)
            )
        }
    }

    @Test
    fun probesUsePortableExactGenerationControls() {
        WebAiService.entries
            .flatMap { service ->
                ProviderWebRegistry.generationSelectors(service) +
                    ProviderWebRegistry.generationIdleSelectors(service)
            }
            .forEach { selector ->
                assertFalse("Broad stop selector: $selector", selector.contains("*="))
                assertFalse("Unsupported :has selector: $selector", selector.contains(":has("))
            }
    }

    @Test
    fun chatGptUsesItsStableStopButtonTestId() {
        assertTrue(
            ProviderWebRegistry.generationSelectors(WebAiService.CHATGPT)
                .contains("[data-testid=\"stop-button\"]")
        )
    }

    @Test
    fun localeIndependentGenerationControlsArePreferredWhereVerified() {
        assertTrue(
            ProviderWebRegistry.generationSelectors(WebAiService.CLAUDE)
                .first().contains("data-testid")
        )
        assertTrue(
            ProviderWebRegistry.generationSelectors(WebAiService.GEMINI)
                .first().contains("data-test-id")
        )
        assertFalse(
            ProviderWebRegistry.generationSelectors(WebAiService.DEEPSEEK)
                .first().contains("aria-label")
        )
        assertFalse(
            ProviderWebRegistry.generationSelectors(WebAiService.KIMI)
                .first().contains("aria-label")
        )
    }

    @Test
    fun vibeTrackerRejectsIdleFingerprintOnTheSameSubmitControl() {
        val activeSubmitId = "active"
        val otherSubmitId = "other"

        assertTrue(evaluateGenerationControlPredicate(activeSubmitIds = listOf(activeSubmitId)))
        assertFalse(
            evaluateGenerationControlPredicate(
                activeSubmitIds = listOf(activeSubmitId),
                idleSubmitIds = listOf(activeSubmitId)
            )
        )
        assertTrue(
            evaluateGenerationControlPredicate(
                activeSubmitIds = listOf(activeSubmitId),
                idleSubmitIds = listOf(otherSubmitId)
            )
        )

        val script = requireNotNull(
            providerGenerationActivityScript(
                service = WebAiService.VIBE,
                consumeCompletion = false
            )
        )
        assertTrue(script.contains("const hasActiveGenerationControl ="))
        assertTrue(script.contains("hasActiveGenerationControl("))
    }

    @Test
    fun vibeUsesLocaleIndependentSubmitStopIcon() {
        val activeSelectors = ProviderWebRegistry.generationSelectors(WebAiService.VIBE)
        val idleSelectors = ProviderWebRegistry.generationIdleSelectors(WebAiService.VIBE)
        val activeSelector = activeSelectors.first()
        val idleSelector = idleSelectors.first()
        assertTrue(activeSelectors.contains("[data-testid=\"stop-generating\"]"))
        assertTrue(idleSelectors.contains("[data-testid=\"send-button\"]"))
        assertTrue(activeSelector.contains("button[type=\"submit\"]"))
        assertTrue(activeSelector.endsWith("svg rect"))
        assertTrue(idleSelector.contains("path[d^=\"M12 18v4h4v-4h-4ZM16 14v4h4v-4h-4\"]"))
        assertFalse(activeSelector.contains("aria-label"))
        assertFalse(idleSelector.contains("aria-label"))
    }

    @Test
    fun generationRefreshQueriesOnceAndChecksVisibilityOncePerControl() {
        withActivityFixture { evaluate ->
            assertEquals("1", evaluate("poll(false, true)"))
            assertEquals("1:3:2", evaluate("queryCount + ':' + styleCount + ':' + tracker().controls.length"))
            // Repeated native polls still inspect current visibility (including CSS-only changes).
            assertEquals("0", evaluate("active.visible = false; poll(false, true); poll(true, true); poll(true, true)"))
            assertEquals("4:12:1", evaluate("queryCount + ':' + styleCount + ':' + tracker().controls.length"))
        }
    }

    @Test
    fun activityObserverLatchesCompletionBetweenNativePolls() {
        withActivityFixture { evaluate ->
            assertEquals("0", evaluate("active.visible = false; poll(true, false)"))
            // Completion results carry the completion token: seq * 10 + (2|3).
            assertEquals("12", evaluate("active.visible = true; notify(active); active.visible = false; notify(active); poll(false, false)"))
            assertEquals("12", evaluate("poll(true, false)"))
            assertEquals("0", evaluate("poll(true, false)"))
            assertEquals("23", evaluate("poll(false, true); active.visible = true; notify(active); active.visible = false; notify(active); poll(true, true)"))
        }
    }

    @Test
    fun sharedSubmitIdleControlStillOverridesActiveFingerprint() {
        withActivityFixture { evaluate ->
            assertEquals("0", evaluate("idle.submit = active.submit; poll(true, true)"))
            assertEquals("1", evaluate("idle.disabled = true; poll(true, true)"))
            assertEquals("1", evaluate("idle.disabled = false; idle.visible = false; poll(true, true)"))
        }
    }

    @Test
    fun stopScriptDisconnectsTheObserverAndForgetsTheTracker() {
        withActivityFixture { evaluate ->
            evaluate("poll(false, true)")
            evaluate("var disconnected = 0; tracker().observer.disconnect = function() { disconnected++; }")

            evaluate(providerGenerationTrackerStopScript)

            assertEquals("true", evaluate("disconnected === 1 && tracker() === undefined"))
            evaluate(providerGenerationTrackerStopScript)
        }
    }

    private fun withActivityFixture(test: ((String) -> String) -> Unit) {
        val context = Context.enter()
        try {
            context.optimizationLevel = -1
            context.languageVersion = Context.VERSION_ES6
            val scope = context.initStandardObjects()
            val activeSelectors = Json.encodeToString(ProviderWebRegistry.generationSelectors(WebAiService.VIBE))
            val idleSelectors = Json.encodeToString(ProviderWebRegistry.generationIdleSelectors(WebAiService.VIBE))
            val fixture = """
                var activeSelectors = $activeSelectors;
                var idleSelectors = $idleSelectors;
                var queryCount = 0, styleCount = 0;
                var window = {};
                function Element(selectors, submit) {
                    this.selectors = selectors;
                    this.submit = submit;
                    this.visible = true;
                    this.disabled = false;
                }
                Element.prototype.matches = function(selector) {
                    var group = selector === activeSelectors.join(',') ? activeSelectors :
                        selector === idleSelectors.join(',') ? idleSelectors :
                        selector === activeSelectors.concat(idleSelectors).join(',') ? activeSelectors.concat(idleSelectors) : [selector];
                    return this.selectors.some(function(s) { return group.indexOf(s) !== -1; });
                };
                Element.prototype.closest = function(selector) {
                    return selector === 'button[type="submit"]' ? this.submit : (this.matches(selector) ? this : null);
                };
                Element.prototype.querySelector = function() { return null; };
                Element.prototype.getClientRects = function() { return this.visible ? [1] : []; };
                var active = new Element(activeSelectors, {});
                var idle = new Element(idleSelectors, {});
                var hidden = new Element(activeSelectors, {});
                hidden.visible = false;
                var controls = [active, idle, hidden];
                var document = {
                    documentElement: {},
                    querySelectorAll: function(selector) {
                        queryCount++;
                        return controls.filter(function(control) { return control.matches(selector); });
                    }
                };
                function getComputedStyle(control) {
                    styleCount++;
                    return { display: 'block', visibility: 'visible' };
                }
                function MutationObserver(callback) {
                    this.callback = callback;
                    this.observe = function() {};
                    this.disconnect = function() {};
                }
                function tracker() { return window.__llmbenchGenerationTracker; }
                function notify(control) {
                    tracker().observer.callback([{ type: 'attributes', target: control, addedNodes: [], removedNodes: [] }]);
                }
            """.trimIndent()
            fun evaluate(source: String): String =
                Context.toString(context.evaluateString(scope, source, "generation-activity-test", 1, null))
            evaluate(fixture)
            for (consume in listOf(false, true)) {
                for (selected in listOf(false, true)) {
                    val script = requireNotNull(providerGenerationActivityScript(WebAiService.VIBE, consume, selected))
                    evaluate("function poll_${consume}_${selected}() { return ${script.removeSuffix(";")}; }")
                }
            }
            evaluate("function poll(consume, selected) { return this['poll_' + consume + '_' + selected](); }")
            test(::evaluate)
        } finally {
            Context.exit()
        }
    }

    private fun evaluateGenerationControlPredicate(
        activeSubmitIds: List<String?>,
        idleSubmitIds: List<String?> = emptyList()
    ): Boolean {
        val context = Context.enter()
        return try {
            context.optimizationLevel = -1
            context.languageVersion = Context.VERSION_ES6
            val scope = context.initStandardObjects()
            val activeIds = activeSubmitIds.joinToString(prefix = "[", postfix = "]") { id ->
                id?.let { "\"$it\"" } ?: "null"
            }
            val idleIds = idleSubmitIds.joinToString(prefix = "[", postfix = "]") { id ->
                id?.let { "\"$it\"" } ?: "null"
            }
            val source = """
                var predicate = ${generationControlPredicateScript()};
                function control(submitId) {
                    return {
                        closest: function(selector) {
                            return selector === 'button[type="submit"]' ? submitId : null;
                        }
                    };
                }
                var activeControls = $activeIds.map(control);
                var idleControls = $idleIds.map(control);
                predicate(activeControls, idleControls);
            """.trimIndent()
            Context.toBoolean(context.evaluateString(scope, source, "generation-control-test", 1, null))
        } finally {
            Context.exit()
        }
    }

}
