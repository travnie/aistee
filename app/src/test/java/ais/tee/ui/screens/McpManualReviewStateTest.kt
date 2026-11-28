package ais.tee.ui.screens

import ais.tee.data.engine.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class McpManualReviewStateTest {
    private fun preview(): Pair<McpPreviewState, McpToolCallReview> {
        val catalog = toolCallCatalog()
        val name = catalog.browse().single().nativeName
        val state = McpPreviewState().apply {
            endpoint = CALL_ENDPOINT
            discoveredEndpoint = CALL_ENDPOINT
            outcome = McpDiscoveryOutcome.Success(catalog)
            selectedTool = name
            draftArguments = CALL_ARGUMENTS
        }
        val review = requireNotNull(McpToolCallReview.prepare(CALL_ENDPOINT, catalog, name, CALL_ARGUMENTS, state.epoch))
        state.callReview = review
        return state to review
    }

    @Test fun everyReviewedFieldAndTheDiscoverySnapshotMustStillMatch() {
        val mutations: List<(McpPreviewState) -> Unit> = listOf(
            { it.endpoint += "/changed" }, { it.discoveredEndpoint = null },
            { it.draftArguments = "{}" }, { it.selectedTool = null }, { it.epoch++ },
            { it.outcome = McpDiscoveryOutcome.Success(toolCallCatalog()) },
        )
        mutations.forEach { mutate ->
            val (state, review) = preview()
            assertTrue(state.isCurrentReview(review))
            mutate(state)
            assertFalse(state.isCurrentReview(review))
        }
    }

    @Test fun injectedCallerFailureAlwaysReleasesBusyStateWithoutRetry() {
        val (state, review) = preview()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var calls = 0
        try {
            state.executeCall(review, scope) { calls++; error("private callback diagnostics") }
            assertEquals(1, calls)
            assertFalse(state.busy)
            assertFalse(state.calling)
            assertNull(state.callReview)
            assertEquals(McpToolCallOutcome.Failure(McpToolCallFailure.INVALID_RESPONSE), state.callOutcome)
        } finally { scope.cancel() }
    }

    @Test fun authorizationChallengeInvalidatesCatalogAndRetainsScopeContextWithoutReplay() = runBlocking {
        val (state, review) = preview()
        state.lastOAuthChallenge = McpAuthorizationChallenge(CALL_ENDPOINT,
            "https://tools.example.org/meta", listOf("tools:read"))
        val grant = requireNotNull(McpOAuthGrant.fromResponse(
            requireNotNull(validatedMcpEndpoint(CALL_ENDPOINT)),
            """{"access_token":"token","token_type":"Bearer","expires_in":120}""",
            System.nanoTime(), System::nanoTime))
        state.oauthGrant = grant
        state.executeCall(review, this) {
            McpToolCallOutcome.AuthorizationRequired(
                McpAuthorizationChallenge(CALL_ENDPOINT, scopes = listOf("tools:write"), insufficientScope = true),
                requestSent = true)
        }
        requireNotNull(state.job).join()
        val challenge = (state.outcome as McpDiscoveryOutcome.AuthorizationRequired).challenge
        assertEquals(listOf("tools:read", "tools:write"), challenge.scopes)
        assertEquals("https://tools.example.org/meta", challenge.resourceMetadata)
        assertNull(state.oauthGrant)
        assertFalse(grant.isUsableFor(requireNotNull(validatedMcpEndpoint(CALL_ENDPOINT))))
        assertNull(state.discoveredEndpoint)
        assertTrue(state.callUncertain)
        assertFalse(state.isCurrentReview(review))
    }

    @Test fun scopelessChallengeWithoutPriorPermissionsKeepsMetadataFallback() {
        for (prior in listOf(null, McpAuthorizationChallenge(CALL_ENDPOINT, scopes = emptyList()))) {
            val (state, _) = preview()
            state.lastOAuthChallenge = prior
            state.requireAuthorization(McpAuthorizationChallenge(CALL_ENDPOINT, insufficientScope = true), true)
            assertNull((state.outcome as McpDiscoveryOutcome.AuthorizationRequired).challenge.scopes)
        }
    }

    @Test fun localExpiryReusesRealChallengeWithoutUncertainSideEffectNotice() = runBlocking {
        val (state, review) = preview()
        val prior = McpAuthorizationChallenge(CALL_ENDPOINT, "https://tools.example.org/meta", listOf("tools:read"))
        state.lastOAuthChallenge = prior
        state.executeCall(review, this) {
            McpToolCallOutcome.AuthorizationRequired(McpAuthorizationChallenge(CALL_ENDPOINT), requestSent = false)
        }
        requireNotNull(state.job).join()
        assertSame(prior, (state.outcome as McpDiscoveryOutcome.AuthorizationRequired).challenge)
        assertFalse(state.callUncertain)
        assertNull(state.discoveredEndpoint)
    }

    @Test fun editsAndServerChangesCannotEraseTheUnknownOutcomeNotice() {
        val (state, _) = preview()
        state.calling = true
        state.busy = true
        state.invalidateCall()
        assertTrue(state.callUncertain)
        assertNull(state.callOutcome)
        state.newServer()
        assertTrue(state.callUncertain)
        assertNull(state.callReview)
    }
}
