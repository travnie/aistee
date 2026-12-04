package ais.tee.data.engine

import ais.tee.data.model.*
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/** Immutable review; approval and dispatch each consumed once. No persisted grant. */
internal class McpToolCallReview private constructor(
    val endpoint: String,
    val catalog: McpToolCatalog,
    val target: McpToolTarget,
    val call: NativeToolCall,
    val rawArguments: String,
    val parameterHeaders: Map<String, String>,
    val epoch: Int,
    private val dispatchAllowed: () -> Boolean,
) {
    private val approved = AtomicBoolean(false)
    private val dispatched = AtomicBoolean(false)

    val wasDispatched: Boolean get() = dispatched.get()

    fun isDispatchAllowed(): Boolean = dispatchAllowed() && catalog.isCurrent(target)

    fun approveOnce(): Boolean = isDispatchAllowed() && approved.compareAndSet(false, true)

    fun takeForExecution(): Boolean =
        isDispatchAllowed() && catalog.callDecision(call.name, rawArguments,
            BenchToolInvocationMode.EXPLICIT_USER_ACTION, approved.get()) == CapabilityDecision.ALLOW &&
            dispatched.compareAndSet(false, true)

    override fun toString() = "McpToolCallReview([redacted])"

    companion object {
        fun prepare(endpoint: String, catalog: McpToolCatalog, nativeName: String,
                    arguments: String, epoch: Int): McpToolCallReview? =
            prepareGuarded(endpoint, catalog, nativeName, arguments, epoch) { true }

        /** Native calls require a live scope check and transport-bound discovery. */
        fun prepareForChat(endpoint: String, catalog: McpToolCatalog, nativeName: String,
                           arguments: String, dispatchAllowed: () -> Boolean): McpToolCallReview? {
            if (catalog.discoveryEndpoint == null) return null
            return prepareGuarded(endpoint, catalog, nativeName, arguments, 0, dispatchAllowed)
        }

        private fun prepareGuarded(endpoint: String, catalog: McpToolCatalog, nativeName: String,
                                   arguments: String, epoch: Int,
                                   dispatchAllowed: () -> Boolean): McpToolCallReview? {
            val url = validatedMcpEndpoint(endpoint)?.toString() ?: return null
            if (catalog.discoveryEndpoint != null && catalog.discoveryEndpoint != url) return null
            if (catalog.callDecision(nativeName, arguments, BenchToolInvocationMode.EXPLICIT_USER_ACTION,
                    approved = false) != CapabilityDecision.ASK) return null
            val target = catalog.resolveTarget(nativeName) ?: return null
            val args = parseMcpArguments(arguments) ?: return null
            val headers = catalog.parameterHeaders(nativeName, args) ?: return null
            return McpToolCallReview(url, catalog, target,
                NativeToolCall(UUID.randomUUID().toString(), nativeName, args), arguments, headers, epoch, dispatchAllowed)
        }
    }
}

internal enum class McpToolCallFailure { BLOCKED, AUTHORIZATION_REQUIRED, INVALID_RESPONSE, NETWORK_FAILURE, TIMEOUT, CANCELLED, DENIED }

internal sealed interface McpToolCallOutcome {
    data class Completed(val result: NativeToolResult) : McpToolCallOutcome
    data class Failure(val reason: McpToolCallFailure) : McpToolCallOutcome
    data class AuthorizationRequired(val challenge: McpAuthorizationChallenge, val requestSent: Boolean) : McpToolCallOutcome
}
