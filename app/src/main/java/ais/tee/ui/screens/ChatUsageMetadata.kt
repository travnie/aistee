package ais.tee.ui.screens

import ais.tee.data.model.ModelChatMessage
import java.util.Locale

internal fun formatChatResponseDiagnostics(message: ModelChatMessage): String? = buildList {
    message.latencyMs?.let { add(if (message.mcpToolLoading == null) "${it}ms" else "${it}ms elapsed") }
    message.usage?.let { usage ->
        usage.inputTokens?.let { add("${formatTokenCount(it)} in") }
        usage.outputTokens?.let { add("${formatTokenCount(it)} out") }
        usage.totalTokens?.let { add("${formatTokenCount(it)} total") }
        usage.cachedInputTokens?.let { add("${formatTokenCount(it)} cached") }
        usage.reasoningTokens?.let { add("${formatTokenCount(it)} reasoning") }
        usage.costUsd?.let { add(formatReportedCost(it)) }
    }
    message.mcpToolLoading?.let { receipt ->
        val mode = if (receipt.deferred) "on demand" else "up front"
        add("MCP · ${receipt.selectedTools} selected · $mode")
        if (message.usage?.inputTokens == null) add("input unknown")
        val requests = if (receipt.providerRequests == 1) "1 request" else "${receipt.providerRequests} requests"
        add("${receipt.providerMillis}ms API · $requests")
        if (receipt.deferred) add(if (receipt.completedSearches == 1) "1 search" else "${receipt.completedSearches} searches")
        if (receipt.requestedCalls == 0) add("no MCP calls")
        else add("${receipt.successfulShares}/${receipt.requestedCalls} successful MCP results shared")
    }
}.joinToString(" • ").takeIf { it.isNotBlank() }

private fun formatTokenCount(tokens: Long): String = String.format(Locale.US, "%,d", tokens)

private fun formatReportedCost(costUsd: Double): String {
    if (costUsd > 0.0 && costUsd < 0.0000005) return "<\$0.000001"
    val fixed = String.format(Locale.US, "%.6f", costUsd).trimEnd('0').trimEnd('.')
    return "$$fixed"
}
