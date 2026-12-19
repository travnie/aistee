package ais.tee.data.engine

import ais.tee.data.model.AiProvider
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
    private val provider = AiProvider.GEMINI
    private val privateResult = "private result"
    private val catalog = requireNotNull(McpToolCatalog.fromToolsListResponse("demo", "a".repeat(32),
        """{"jsonrpc":"2.0","id":1,"result":{"tools":[{"name":"read","inputSchema":{"type":"object"}},{"name":"write","inputSchema":{"type":"object"}}]}}""", discoveryEndpoint = endpoint))
    private val selected = catalog.browse().first().nativeName
    private val other = catalog.browse().last().nativeName
    private val call = NativeToolCall("model-call", selected, buildJsonObject { put("query", "test") })
    private var allowed = true
    private var current: McpToolCatalog? = catalog

    private fun adapter(
        run: suspend (McpToolCallReview) -> McpToolCallOutcome?,
        share: suspend (NativeToolResult) -> Boolean = { throw AssertionError("Unexpected result review") },
        authorization: (McpToolCallOutcome.AuthorizationRequired) -> Unit = { throw AssertionError("Unexpected auth challenge") },
    ) = requireNotNull(NativeMcpChatTools.prepare(provider, endpoint, catalog, listOf(selected),
        currentCatalog = { current }, isAllowed = { allowed }, runExplicitly = run, approveResult = share, onAuthorizationRequired = authorization, dispatchGate = Any()))

    private fun dispatch(review: McpToolCallReview): McpToolCallOutcome.Completed {
        assertTrue(review.approveOnce())
        assertTrue(review.takeForExecution())
        assertFalse(review.takeForExecution())
        return McpToolCallOutcome.Completed(NativeToolResult(review.call.callId, review.call.name, privateResult))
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
            assertEquals(privateResult, result.output)
            true
        })
        assertEquals(listOf(selected), tools.definitions(provider).map { it.name })
        assertFalse(tools.handles(other))
        assertTrue(tools.executeWithReceipt(provider, call.copy(name = other)).result.isError)
        assertEquals(0, reviews)
        val execution = tools.executeWithReceipt(provider, call)
        assertEquals(call.callId, execution.result.callId)
        assertEquals(selected, execution.result.name)
        assertEquals(privateResult, execution.result.output)
        assertFalse(execution.result.isError)
        assertEquals(CapabilityDecision.REQUIRES_USER_INTERACTION, execution.receipt.decision)
        assertTrue(tools.executeWithReceipt(provider, call).result.isError)
        assertEquals(1, reviews)
        assertEquals(1, shares)
    }

    @Test
    fun declinedAndUnapprovedResultsCannotReachModel() = runBlocking {
        val declined = adapter(run = { null }).executeWithReceipt(provider, call)
        assertTrue(declined.result.isError)
        assertEquals("Not run", declined.receipt.outcome)
        val fabricated = adapter(run = { review ->
            McpToolCallOutcome.Completed(NativeToolResult(review.call.callId, review.call.name, privateResult))
        }).executeWithReceipt(provider, call)
        assertTrue(fabricated.result.isError)
        assertFalse(fabricated.result.output.contains(privateResult))
        val withheld = adapter(run = { dispatch(it) }, share = { false }).executeWithReceipt(provider, call)
        assertTrue(withheld.result.isError)
        assertEquals("Result not shared", withheld.receipt.outcome)
        assertFalse(withheld.result.output.contains(privateResult))
    }

    @Test
    fun scopeChangeBlocksApprovalDispatchAndSharing() = runBlocking {
        val stale = adapter(run = { throw AssertionError("No handoff allowed") })
        current = null
        assertTrue(stale.definitions(provider).isEmpty())
        assertTrue(stale.executeWithReceipt(provider, call).result.isError)
        current = catalog

        val deniedBeforeApproval = adapter(run = { review ->
            allowed = false
            assertFalse(review.approveOnce())
            assertFalse(review.takeForExecution())
            null
        }).executeWithReceipt(provider, call)
        assertTrue(deniedBeforeApproval.result.isError)
        allowed = true

        val revoked = adapter(run = { review ->
            assertTrue(review.approveOnce())
            allowed = false
            assertFalse(review.takeForExecution())
            null
        }).executeWithReceipt(provider, call)
        assertTrue(revoked.result.isError)
        allowed = true

        var shares = 0
        val completed = adapter(run = { review ->
            dispatch(review).also { current = null }
        }, share = { shares++; true }).executeWithReceipt(provider, call)
        assertEquals(0, shares)
        assertTrue(completed.result.isError)
        assertEquals("Result not shared", completed.receipt.outcome)
    }

    @Test
    fun endpointAndProviderAreBoundToOneStream() = runBlocking {
        assertNull(NativeMcpChatTools.prepare(provider, "https://other.example.com/mcp", catalog,
            listOf(selected), { current }, { allowed }, { null }, { false }, {}, Any()))
        assertNull(NativeMcpChatTools.prepare(AiProvider.ALL, endpoint, catalog,
            listOf(selected), { current }, { allowed }, { null }, { false }, {}, Any()))
        val tools = adapter(run = { throw AssertionError("Wrong provider must not run") })
        assertTrue(tools.definitions(AiProvider.ALL).isEmpty())
        assertTrue(tools.executeWithReceipt(AiProvider.ALL, call).result.isError)
    }

    @Test
    fun revocationDuringResultApprovalWithholdsContent() = runBlocking {
        val result = adapter(run = { dispatch(it) }, share = { allowed = false; true })
            .executeWithReceipt(provider, call)
        assertTrue(result.result.isError)
        assertFalse(result.result.output.contains(privateResult))
    }

    @Test
    fun authorizationChallengeStaysWithHostAndUnsentCallIsNotUnknown() = runBlocking {
        var challenges = 0
        val tools = adapter(run = { review ->
            assertTrue(review.approveOnce())
            assertTrue(review.takeForExecution())
            McpToolCallOutcome.AuthorizationRequired(McpAuthorizationChallenge(endpoint), requestSent = false)
        }, authorization = { required ->
            assertFalse(required.requestSent)
            challenges++
        })
        val result = tools.executeWithReceipt(provider, call)
        assertTrue(result.result.isError)
        assertEquals("Sign-in required", result.receipt.outcome)
        assertEquals(1, challenges)
    }

    @Test
    fun authorizationNotificationFailureKeepsDefiniteOutcome() = runBlocking {
        val tools = adapter(run = { review ->
            assertTrue(review.approveOnce())
            assertTrue(review.takeForExecution())
            McpToolCallOutcome.AuthorizationRequired(McpAuthorizationChallenge(endpoint), requestSent = false)
        }, authorization = { throw IllegalStateException("Host unavailable") })
        val result = tools.executeWithReceipt(provider, call)
        assertTrue(result.result.isError)
        assertEquals("Sign-in handoff unavailable", result.receipt.outcome)
    }

    @Test
    fun revokedScopeDoesNotPromptForAuthorization() = runBlocking {
        val tools = adapter(run = { review ->
            assertTrue(review.approveOnce())
            assertTrue(review.takeForExecution())
            allowed = false
            McpToolCallOutcome.AuthorizationRequired(McpAuthorizationChallenge(endpoint), requestSent = false)
        })
        val result = tools.executeWithReceipt(provider, call)
        assertTrue(result.result.isError)
        assertEquals(CapabilityDecision.DENY, result.receipt.decision)
        assertEquals("Blocked", result.receipt.outcome)
    }

    @Test
    fun scopeRevokedByAuthorizationHostReturnsBlocked() = runBlocking {
        val tools = adapter(run = { review ->
            assertTrue(review.approveOnce())
            assertTrue(review.takeForExecution())
            McpToolCallOutcome.AuthorizationRequired(McpAuthorizationChallenge(endpoint), requestSent = false)
        }, authorization = { allowed = false })
        val result = tools.executeWithReceipt(provider, call)
        assertTrue(result.result.isError)
        assertEquals(CapabilityDecision.DENY, result.receipt.decision)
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
        val result = tools.executeWithReceipt(provider, call)
        assertTrue(result.result.isError)
        assertEquals("Outcome unknown", result.receipt.outcome)
        assertTrue(tools.executeWithReceipt(provider, call).result.isError)
        assertEquals(1, runs)
    }
}
