package ais.tee.data.engine

import ais.tee.data.model.CapabilityDecision
import ais.tee.data.model.McpToolCatalog
import ais.tee.data.model.NativeToolCall
import ais.tee.data.model.NativeToolResult
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.*
import org.junit.Test

class NativeMcpChatToolsTest {
    private val endpoint = "https://example.com/mcp"
    private val catalog = requireNotNull(McpToolCatalog.fromToolsListResponse("demo", "a".repeat(32),
        """{"jsonrpc":"2.0","id":1,"result":{"tools":[{"name":"read","inputSchema":{"type":"object"}},{"name":"write","inputSchema":{"type":"object"}}]}}"""))
    private val selected = catalog.browse().first().nativeName
    private val other = catalog.browse().last().nativeName
    private val call = NativeToolCall("model-call", selected, buildJsonObject { put("query", "test") })
    private var allowed = true
    private var current: McpToolCatalog? = catalog

    private fun adapter(
        run: suspend (McpToolCallReview) -> McpToolCallOutcome?,
        share: suspend (NativeToolResult) -> Boolean = { error("Unexpected result review") },
    ) = requireNotNull(NativeMcpChatTools.prepare(endpoint, catalog, listOf(selected),
        currentCatalog = { current }, isAllowed = { allowed }, runExplicitly = run, shareResult = share))

    private fun dispatch(review: McpToolCallReview): McpToolCallOutcome.Completed {
        assertTrue(review.approveOnce())
        assertTrue(review.takeForExecution())
        assertFalse(review.takeForExecution())
        return McpToolCallOutcome.Completed(NativeToolResult(review.call.callId, review.call.name, "private result"))
    }

    @Test
    fun selectedCallRequiresSeparateRunAndResultShare() = runBlocking {
        var reviews = 0
        var shares = 0
        val tools = adapter(run = { review ->
            reviews++
            assertEquals(endpoint, review.endpoint)
            assertEquals(call.arguments, review.call.arguments)
            assertFalse(review.takeForExecution())
            dispatch(review)
        }, share = { result ->
            shares++
            assertEquals("private result", result.output)
            true
        })
        assertEquals(listOf(selected), tools.definitions().map { it.name })
        assertFalse(tools.handles(other))
        assertTrue(tools.executeWithReceipt(call.copy(name = other)).result.isError)
        assertEquals(0, reviews)
        val execution = tools.executeWithReceipt(call)
        assertEquals(call.callId, execution.result.callId)
        assertEquals(selected, execution.result.name)
        assertEquals("private result", execution.result.output)
        assertFalse(execution.result.isError)
        assertEquals(CapabilityDecision.REQUIRES_USER_INTERACTION, execution.receipt.decision)
        assertTrue(tools.executeWithReceipt(call).result.isError)
        assertEquals(1, reviews)
        assertEquals(1, shares)
    }

    @Test
    fun declinedAndUnapprovedResultsCannotReachModel() = runBlocking {
        val declined = adapter(run = { null }).executeWithReceipt(call)
        assertTrue(declined.result.isError)
        assertEquals("Not run", declined.receipt.outcome)
        val fabricated = adapter(run = { review ->
            McpToolCallOutcome.Completed(NativeToolResult(review.call.callId, review.call.name, "private result"))
        }).executeWithReceipt(call)
        assertTrue(fabricated.result.isError)
        assertFalse(fabricated.result.output.contains("private result"))
        val withheld = adapter(run = { dispatch(it) }, share = { false }).executeWithReceipt(call)
        assertTrue(withheld.result.isError)
        assertEquals("Result not shared", withheld.receipt.outcome)
        assertFalse(withheld.result.output.contains("private result"))
    }

    @Test
    fun scopeChangeBlocksApprovalDispatchAndSharing() = runBlocking {
        val stale = adapter(run = { error("No handoff allowed") })
        current = null
        assertTrue(stale.definitions().isEmpty())
        assertTrue(stale.executeWithReceipt(call).result.isError)
        current = catalog

        val revoked = adapter(run = { review ->
            assertTrue(review.approveOnce())
            allowed = false
            assertFalse(review.takeForExecution())
            null
        }).executeWithReceipt(call)
        assertTrue(revoked.result.isError)
        allowed = true

        val completed = adapter(run = { review ->
            dispatch(review).also { current = null }
        }).executeWithReceipt(call)
        assertTrue(completed.result.isError)
        assertEquals("Result not shared", completed.receipt.outcome)
    }

    @Test
    fun unknownOutcomeNeverRetriesOrSharesRemoteContent() = runBlocking {
        var runs = 0
        val tools = adapter(run = { review ->
            runs++
            assertTrue(review.approveOnce())
            assertTrue(review.takeForExecution())
            McpToolCallOutcome.Failure(McpToolCallFailure.TIMEOUT)
        })
        val result = tools.executeWithReceipt(call)
        assertTrue(result.result.isError)
        assertEquals("Outcome unknown", result.receipt.outcome)
        assertTrue(tools.executeWithReceipt(call).result.isError)
        assertEquals(1, runs)
    }
}
