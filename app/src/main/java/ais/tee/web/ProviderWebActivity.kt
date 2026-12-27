package ais.tee.web

import android.webkit.WebView
import ais.tee.data.model.WebAiService
import ais.tee.data.model.WebChatGenerationObservation
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private const val GENERATION_TRACKER_KEY = "__llmbenchGenerationTracker"

private val generationControlPredicate = """
    (activeControls, inactiveControls) => activeControls.some(activeControl => {
        const activeSubmit = activeControl.closest('button[type="submit"]');
        if (!activeSubmit) return true;
        return !inactiveControls.some(idleControl =>
            idleControl.closest('button[type="submit"]') === activeSubmit
        );
    })
""".trimIndent()

internal fun generationControlPredicateScript(): String = generationControlPredicate

private fun generationActivityScript(
    selectors: List<String>,
    idleSelectors: List<String>,
    consumeCompletion: Boolean,
    selected: Boolean? = null
): String {
    val encodedSelectors = Json.encodeToString(selectors)
    val encodedIdleSelectors = Json.encodeToString(idleSelectors)
    val selectedState = selected?.toString() ?: "null"
    return """
        (() => {
            const selectors = $encodedSelectors;
            const idleSelectors = $encodedIdleSelectors;
            const activeSelector = selectors.join(',');
            const idleSelector = idleSelectors.join(',');
            const trackedSelector = selectors.concat(idleSelectors).join(',');
            const trackerKey = "$GENERATION_TRACKER_KEY";
            const signature = JSON.stringify({ selectors, idleSelectors });
            const selectedState = $selectedState;
            const isVisible = element => {
                const style = getComputedStyle(element);
                return !element.disabled &&
                    style.display !== 'none' &&
                    style.visibility !== 'hidden' &&
                    element.getClientRects().length > 0;
            };
            const hasActiveGenerationControl = $generationControlPredicate;
            // One DOM query and visibility check per unique control, not per selector/role.
            const readActivity = () => {
                const controls = [];
                const activeControls = [];
                const inactiveControls = [];
                document.querySelectorAll(trackedSelector).forEach(control => {
                    if (!isVisible(control)) return;
                    controls.push(control);
                    if (control.matches(activeSelector)) activeControls.push(control);
                    if (idleSelector && control.matches(idleSelector)) inactiveControls.push(control);
                });
                return { controls, active: hasActiveGenerationControl(activeControls, inactiveControls) };
            };

            let tracker = window[trackerKey];
            if (!tracker || tracker.signature !== signature) {
                if (tracker && tracker.observer) tracker.observer.disconnect();
                tracker = {
                    signature,
                    active: false,
                    completed: false,
                    completedWhileSelected: false,
                    selected: selectedState === null ? false : selectedState,
                    controls: [],
                    observer: null
                };
                window[trackerKey] = tracker;
            }
            if (selectedState !== null) tracker.selected = selectedState;

            const refreshActivity = () => {
                const activity = readActivity();
                const nextActive = activity.active;
                if (tracker.active && !nextActive) {
                    tracker.completedWhileSelected = tracker.completed
                        ? tracker.completedWhileSelected && tracker.selected
                        : tracker.selected;
                    tracker.completed = true;
                    tracker.completionSeq = (tracker.completionSeq || 0) + 1;
                }
                tracker.active = nextActive;
                tracker.controls = activity.controls;
            };

            if (!tracker.observer && document.documentElement) {
                const nodeTouchesGenerationControl = node => {
                    if (!(node instanceof Element)) return false;
                    return node.matches(trackedSelector) ||
                        node.querySelector(trackedSelector) !== null ||
                        node.closest(trackedSelector) !== null;
                };
                const nodeContainsTrackedControl = node =>
                    node instanceof Element && tracker.controls.some(control =>
                        node === control || node.contains(control)
                    );
                const mutationTouchesGenerationControl = mutation =>
                    (mutation.type === 'attributes' && tracker.controls.includes(mutation.target)) ||
                    nodeTouchesGenerationControl(mutation.target) ||
                    Array.from(mutation.addedNodes).some(nodeTouchesGenerationControl) ||
                    Array.from(mutation.removedNodes).some(node =>
                        nodeTouchesGenerationControl(node) || nodeContainsTrackedControl(node)
                    );
                const update = mutations => {
                    if (!mutations.some(mutationTouchesGenerationControl)) return;
                    refreshActivity();
                };
                tracker.observer = new MutationObserver(update);
                tracker.observer.observe(document.documentElement, {
                    subtree: true,
                    childList: true,
                    attributes: true,
                    attributeFilter: [
                        'class', 'disabled', 'aria-disabled', 'aria-label',
                        'data-testid', 'data-test-id', 'hidden', 'style', 'd'
                    ]
                });
            }

            refreshActivity();
            if (tracker.active) return 1;
            if (tracker.completed) {
                const completionResult = tracker.completedWhileSelected ? 3 : 2;
                if ($consumeCompletion) {
                    tracker.completed = false;
                    tracker.completedWhileSelected = false;
                }
                return (tracker.completionSeq || 1) * 10 + completionResult;
            }
            return 0;
        })();
    """.trimIndent()
}


internal fun providerGenerationActivityScript(
    service: WebAiService,
    consumeCompletion: Boolean,
    selected: Boolean? = null
): String? {
    val selectors = ProviderWebRegistry.generationSelectors(service)
    if (selectors.isEmpty()) return null
    return generationActivityScript(
        selectors = selectors,
        idleSelectors = ProviderWebRegistry.generationIdleSelectors(service),
        consumeCompletion = consumeCompletion,
        selected = selected
    )
}

/** Installs an in-page observer so short generation cycles cannot disappear between native polls. */
internal fun installProviderGenerationTracker(
    webView: WebView,
    service: WebAiService,
    isSelected: Boolean
) {
    val pageUrl = webView.url ?: return
    if (!providerUrlMatches(service, pageUrl)) return
    val script = providerGenerationActivityScript(
        service = service,
        consumeCompletion = false,
        selected = isSelected
    ) ?: return
    webView.evaluateJavascript(script, null)
}

internal val providerGenerationTrackerStopScript: String = """
    (() => {
        const tracker = window["$GENERATION_TRACKER_KEY"];
        if (tracker && tracker.observer) tracker.observer.disconnect();
        delete window["$GENERATION_TRACKER_KEY"];
    })();
""".trimIndent()

/** Disconnects the in-page observer of a provider whose tracking the user turned off. */
internal fun stopProviderGenerationTracker(webView: WebView, service: WebAiService) {
    val pageUrl = webView.url ?: return
    if (!providerUrlMatches(service, pageUrl)) return
    webView.evaluateJavascript(providerGenerationTrackerStopScript, null)
}

/** Keeps the in-page completion latch aligned with the native provider selection. */
internal fun setProviderGenerationTrackerSelected(
    webView: WebView,
    service: WebAiService,
    isSelected: Boolean
) {
    val pageUrl = webView.url ?: return
    if (!providerUrlMatches(service, pageUrl)) return
    webView.evaluateJavascript(
        """
            (() => {
                const tracker = window["$GENERATION_TRACKER_KEY"];
                if (tracker) {
                    tracker.selected = $isSelected;
                    if ($isSelected) {
                        tracker.completed = false;
                        tracker.completedWhileSelected = false;
                    }
                }
            })();
        """.trimIndent(),
        null
    )
}

/**
 * Reports provider activity without reading message text, prompts, credentials, or conversation content.
 * A provider-scoped MutationObserver remembers completed generation between native polling intervals.
 */
internal fun providerGenerationTrackingSupported(service: WebAiService): Boolean =
    ProviderWebRegistry.generationSelectors(service).isNotEmpty()

internal data class GenerationProbeResult(
    val observation: WebChatGenerationObservation,
    val completionSeq: Long?
)

/**
 * Parses a probe result: 0/1/2/3 are plain observations; values >= 10 encode a completion token
 * as `seq * 10 + (2|3)` so a stale ack cannot erase a newer completion.
 */
internal fun parseGenerationProbeResult(raw: String?): GenerationProbeResult {
    val value = raw?.trim()?.toLongOrNull()
        ?: return GenerationProbeResult(WebChatGenerationObservation.UNKNOWN, null)
    return when {
        value == 0L -> GenerationProbeResult(WebChatGenerationObservation.IDLE, null)
        value == 1L -> GenerationProbeResult(WebChatGenerationObservation.GENERATING, null)
        value == 2L -> GenerationProbeResult(WebChatGenerationObservation.COMPLETED, null)
        value == 3L -> GenerationProbeResult(WebChatGenerationObservation.COMPLETED_WHILE_SELECTED, null)
        value >= 10L -> when (value % 10) {
            2L -> GenerationProbeResult(WebChatGenerationObservation.COMPLETED, value / 10)
            3L -> GenerationProbeResult(WebChatGenerationObservation.COMPLETED_WHILE_SELECTED, value / 10)
            else -> GenerationProbeResult(WebChatGenerationObservation.UNKNOWN, null)
        }
        else -> GenerationProbeResult(WebChatGenerationObservation.UNKNOWN, null)
    }
}

internal fun probeProviderGenerationActivityWithToken(
    webView: WebView,
    service: WebAiService,
    consumeCompletion: Boolean = true,
    onResult: (GenerationProbeResult) -> Unit
) {
    val pageUrl = webView.url
    if (pageUrl == null || !providerUrlMatches(service, pageUrl)) {
        onResult(GenerationProbeResult(WebChatGenerationObservation.UNKNOWN, null))
        return
    }

    val script = providerGenerationActivityScript(service, consumeCompletion = consumeCompletion)
    if (script == null) {
        onResult(GenerationProbeResult(WebChatGenerationObservation.UNKNOWN, null))
        return
    }

    webView.evaluateJavascript(script) { rawResult ->
        onResult(parseGenerationProbeResult(rawResult))
    }
}

internal fun probeProviderGenerationActivity(
    webView: WebView,
    service: WebAiService,
    consumeCompletion: Boolean = true,
    onResult: (WebChatGenerationObservation) -> Unit
) {
    probeProviderGenerationActivityWithToken(webView, service, consumeCompletion) { result ->
        onResult(result.observation)
    }
}

internal fun acknowledgeGenerationCompletionScript(completionSeq: Long): String = """
    (() => {
        const tracker = window["$GENERATION_TRACKER_KEY"];
        if (tracker && tracker.completionSeq === $completionSeq) {
            tracker.completed = false;
            tracker.completedWhileSelected = false;
        }
    })();
""".trimIndent()

/** Clears the in-page completion latch once a native poll has accepted that exact completion. */
internal fun acknowledgeProviderGenerationCompletion(
    webView: WebView,
    service: WebAiService,
    completionSeq: Long
) {
    val pageUrl = webView.url ?: return
    if (!providerUrlMatches(service, pageUrl)) return
    webView.evaluateJavascript(acknowledgeGenerationCompletionScript(completionSeq), null)
}
