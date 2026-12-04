package ais.tee.data.engine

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

/**
 * Per-send adapter for a foreground, explicitly selected MCP catalog subset.
 * The host supplies live route/privacy/catalog checks and two separate UI handoffs.
 * Only the explicit Run action may approve and dispatch the existing manual review.
 * This adapter never connects, approves, retries or persists a grant.
 */
internal class NativeMcpChatTools private constructor(
    private val endpoint: String,
    private val catalog: McpToolCatalog,
    private val selection: McpChatToolSelection,
    private val currentCatalog: () -> McpToolCatalog?,
    private val isAllowed: () -> Boolean,
    private val runExplicitly: suspend (McpToolCallReview) -> McpToolCallOutcome?,
    private val shareResult: suspend (NativeToolResult) -> Boolean,
) {
    private val usedCallIds = mutableSetOf<String>()

    fun definitions() = if (isCurrent()) selection.definitions else emptyList()

    fun handles(name: String): Boolean = selection.contains(name)

    private fun isCurrent(): Boolean = isAllowed() && selection.isCurrent(currentCatalog())

    suspend fun executeWithReceipt(call: NativeToolCall): NativeToolExecution {
        if (!handles(call.name) || !isCurrent()) return blocked(call)
        val raw = encodeMcpArguments(call.arguments) ?: return blocked(call)
        if (catalog.callDecision(call.name, raw, BenchToolInvocationMode.MODEL_TOOL_CALL,
                approved = false) != CapabilityDecision.REQUIRES_USER_INTERACTION) return blocked(call)
        if (!synchronized(usedCallIds) {
                usedCallIds.size < MAX_NATIVE_TOOL_ROUNDS * MAX_NATIVE_TOOL_CALLS_PER_ROUND &&
                    usedCallIds.add(call.callId)
            }) return blocked(call)
        val review = McpToolCallReview.prepare(endpoint, catalog, call.name, raw, epoch = 0,
            dispatchAllowed = ::isCurrent) ?: return blocked(call)
        currentCoroutineContext().ensureActive()
        val outcome = try {
            runExplicitly(review)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return failed(call, review.wasDispatched)
        }
        currentCoroutineContext().ensureActive()
        if (!review.wasDispatched) {
            return execution(call, "The user did not run this MCP tool.", "No destination", "Not run")
        }
        val completed = outcome as? McpToolCallOutcome.Completed
            ?: return failed(call, dispatched = true)
        val result = completed.result
        if (result.callId != review.call.callId || result.name != review.call.name) {
            return failed(call, dispatched = true)
        }
        if (!isCurrent()) return notShared(call)
        val shared = try {
            shareResult(result)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
        currentCoroutineContext().ensureActive()
        if (!shared || !isCurrent()) return notShared(call)
        return execution(call, result.output, "MCP server; current model turn",
            if (result.isError) "Error shared" else "Result shared", result.isError)
    }

    private fun blocked(call: NativeToolCall) =
        execution(call, "MCP tool is not available in this send.", "No destination", "Blocked",
            decision = CapabilityDecision.DENY)

    private fun failed(call: NativeToolCall, dispatched: Boolean): NativeToolExecution =
        if (dispatched) execution(call,
            "MCP call outcome unknown. Check the server before trying again.", "MCP server", "Outcome unknown")
        else blocked(call)

    private fun notShared(call: NativeToolCall) =
        execution(call, "MCP result was not shared with the model.", "MCP server", "Result not shared")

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
            endpoint: String,
            catalog: McpToolCatalog,
            selectedNames: List<String>,
            currentCatalog: () -> McpToolCatalog?,
            isAllowed: () -> Boolean,
            runExplicitly: suspend (McpToolCallReview) -> McpToolCallOutcome?,
            shareResult: suspend (NativeToolResult) -> Boolean,
        ): NativeMcpChatTools? {
            val url = validatedMcpEndpoint(endpoint)?.toString() ?: return null
            if (!isAllowed() || currentCatalog() !== catalog) return null
            val selection = McpChatToolSelection.prepare(catalog, selectedNames) ?: return null
            return NativeMcpChatTools(url, catalog, selection, currentCatalog, isAllowed, runExplicitly, shareResult)
        }
    }
}
