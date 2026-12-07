package ais.tee.data.engine

import ais.tee.data.model.AiProvider
import ais.tee.data.model.BenchToolInvocationMode
import ais.tee.data.model.CapabilityDecision
import ais.tee.data.model.MAX_NATIVE_TOOL_CALLS_PER_ROUND
import ais.tee.data.model.MAX_NATIVE_TOOL_ROUNDS
import ais.tee.data.model.McpChatToolSelection
import ais.tee.data.model.McpToolCatalog
import ais.tee.data.model.NativeToolCall
import ais.tee.data.model.NativeToolReceipt
import ais.tee.data.model.NativeToolResult
import ais.tee.data.model.callDecision
import ais.tee.data.model.encodeMcpArguments
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private const val MCP_RESULT_SHARE_PENDING = "Result share approved; delivery unconfirmed"
private const val MCP_ERROR_SHARE_PENDING = "Error share approved; delivery unconfirmed"

internal fun NativeToolReceipt.confirmMcpDelivery(): NativeToolReceipt = when (outcome) {
    MCP_RESULT_SHARE_PENDING -> copy(outcome = "Result shared")
    MCP_ERROR_SHARE_PENDING -> copy(outcome = "Error shared")
    else -> this
}

/**
 * Per-send adapter for a foreground, explicitly selected MCP catalog subset.
 * One foreground provider stream. The host supplies live scope checks and separate UI handoffs.
 * Result approval only returns a decision; it must never send content to a provider.
 * The future host must cancel the provider stream on scope revocation, including during I/O.
 * Only the explicit Run action may approve and dispatch the existing manual review.
 * This adapter never connects, approves, retries or persists a grant.
 */
internal class NativeMcpChatTools private constructor(
    private val provider: AiProvider,
    private val endpoint: String,
    private val catalog: McpToolCatalog,
    private val selection: McpChatToolSelection,
    private val currentCatalog: () -> McpToolCatalog?,
    private val isAllowed: () -> Boolean,
    private val runExplicitly: suspend (McpToolCallReview) -> McpToolCallOutcome?,
    private val approveResult: suspend (NativeToolResult) -> Boolean,
    private val onAuthorizationRequired: (McpToolCallOutcome.AuthorizationRequired) -> Unit,
    private val dispatchGate: Any,
) {
    private val usedCallIds = mutableSetOf<String>()
    private val serverDestination = "MCP server"
    private val noDestination = "No destination"

    fun definitions(provider: AiProvider) =
        if (provider == this.provider && isCurrent()) selection.definitions else emptyList()

    fun handles(name: String): Boolean = selection.contains(name)

    private fun isCurrent(): Boolean = isAllowed() && selection.isCurrent(currentCatalog())

    suspend fun executeWithReceipt(provider: AiProvider, call: NativeToolCall): NativeToolExecution {
        if (provider != this.provider) return blocked(call)
        val review = prepareReview(call) ?: return blocked(call)
        currentCoroutineContext().ensureActive()
        val outcome = try {
            runExplicitly(review)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) { // skipcq: KT-W1064
            return failed(call, review.wasDispatched)
        }
        currentCoroutineContext().ensureActive()
        return complete(call, review, outcome)
    }

    private fun prepareReview(call: NativeToolCall): McpToolCallReview? {
        if (!handles(call.name) || !isCurrent()) return null
        val raw = encodeMcpArguments(call.arguments) ?: return null
        if (catalog.callDecision(call.name, raw, BenchToolInvocationMode.MODEL_TOOL_CALL,
                approved = false) != CapabilityDecision.REQUIRES_USER_INTERACTION) return null
        if (!synchronized(usedCallIds) {
                usedCallIds.size < MAX_NATIVE_TOOL_ROUNDS * MAX_NATIVE_TOOL_CALLS_PER_ROUND &&
                    usedCallIds.add(call.callId)
            }) return null
        return McpToolCallReview.prepareForChat(endpoint, catalog, call.name, raw, ::isCurrent, dispatchGate)
    }

    private suspend fun complete(
        call: NativeToolCall, review: McpToolCallReview, outcome: McpToolCallOutcome?,
    ): NativeToolExecution {
        if (!review.wasDispatched) {
            return execution(call, "The user did not run this MCP tool.", noDestination, "Not run")
        }
        return when (outcome) {
            is McpToolCallOutcome.Completed -> {
                val result = outcome.result
                if (result.callId != review.call.callId || result.name != review.call.name) {
                    failed(call, dispatched = true)
                } else reviewResult(call, result)
            }
            is McpToolCallOutcome.AuthorizationRequired -> authorizationOutcome(call, outcome)
            is McpToolCallOutcome.Failure -> when (outcome.reason) {
                McpToolCallFailure.BLOCKED, McpToolCallFailure.DENIED -> blocked(call)
                else -> failed(call, dispatched = true)
            }
            null -> failed(call, dispatched = true)
        }
    }

    private enum class AuthorizationHandoff { NOTIFIED, REVOKED, UNAVAILABLE }

    private fun authorizationOutcome(
        call: NativeToolCall, outcome: McpToolCallOutcome.AuthorizationRequired,
    ): NativeToolExecution {
        val handoff = notifyAuthorizationRequired(outcome)
        if (outcome.requestSent) return failed(call, dispatched = true)
        return when (handoff) {
            AuthorizationHandoff.REVOKED -> blocked(call)
            AuthorizationHandoff.UNAVAILABLE -> execution(call,
                "MCP authorization required; open the server settings to sign in.",
                noDestination, "Sign-in handoff unavailable")
            AuthorizationHandoff.NOTIFIED -> execution(call,
                "MCP authorization required.", noDestination, "Sign-in required")
        }
    }

    private fun notifyAuthorizationRequired(outcome: McpToolCallOutcome.AuthorizationRequired): AuthorizationHandoff {
        if (!isCurrent()) return AuthorizationHandoff.REVOKED
        return try {
            onAuthorizationRequired(outcome)
            if (isCurrent()) AuthorizationHandoff.NOTIFIED else AuthorizationHandoff.REVOKED
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) { // skipcq: KT-W1064
            AuthorizationHandoff.UNAVAILABLE
        }
    }

    private suspend fun reviewResult(call: NativeToolCall, result: NativeToolResult): NativeToolExecution {
        if (!isCurrent()) return notShared(call)
        val approved = try {
            approveResult(result)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) { // skipcq: KT-W1064
            false
        }
        currentCoroutineContext().ensureActive()
        if (!approved || !isCurrent()) return notShared(call)
        return execution(call, result.output, "MCP server; current model turn",
            if (result.isError) MCP_ERROR_SHARE_PENDING else MCP_RESULT_SHARE_PENDING, result.isError)
    }

    private fun blocked(call: NativeToolCall) =
        execution(call, "MCP tool is not available in this send.", noDestination, "Blocked",
            decision = CapabilityDecision.DENY)

    private fun failed(call: NativeToolCall, dispatched: Boolean): NativeToolExecution =
        if (dispatched) execution(call,
            "MCP call outcome unknown. Check the server before trying again.", serverDestination, "Outcome unknown")
        else blocked(call)

    private fun notShared(call: NativeToolCall) =
        execution(call, "MCP result was not shared with the model.", serverDestination, "Result not shared")

    private fun execution(
        call: NativeToolCall, output: String, destination: String, outcome: String,
        isError: Boolean = true,
        decision: CapabilityDecision = CapabilityDecision.REQUIRES_USER_INTERACTION,
    ) = NativeToolExecution(
        NativeToolResult(call.callId, call.name, output, isError),
        NativeToolReceipt(call.name, "Model-supplied MCP arguments", decision, destination, outcome),
    )

    companion object {
        fun prepare(
            provider: AiProvider,
            endpoint: String,
            catalog: McpToolCatalog,
            selectedNames: List<String>,
            currentCatalog: () -> McpToolCatalog?,
            isAllowed: () -> Boolean,
            runExplicitly: suspend (McpToolCallReview) -> McpToolCallOutcome?,
            approveResult: suspend (NativeToolResult) -> Boolean,
            onAuthorizationRequired: (McpToolCallOutcome.AuthorizationRequired) -> Unit,
            dispatchGate: Any,
        ): NativeMcpChatTools? {
            val url = validatedMcpEndpoint(endpoint)?.toString() ?: return null
            if (provider == AiProvider.ALL || catalog.discoveryEndpoint != url) return null
            if (!isAllowed() || currentCatalog() !== catalog) return null
            val selection = McpChatToolSelection.prepare(catalog, selectedNames) ?: return null
            return NativeMcpChatTools(provider, url, catalog, selection, currentCatalog, isAllowed,
                runExplicitly, approveResult, onAuthorizationRequired, dispatchGate)
        }
    }
}
