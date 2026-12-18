package ais.tee.ui.screens

import ais.tee.data.engine.*
import ais.tee.data.model.McpServerSaveResult
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class McpSavedServersStateTest {
    private val persistence = FakeMcpServerPersistence()
    private val store = McpServerStore(persistence)
    private val endpoint = "https://tools.example.org/mcp"
    private val issuer = "https://issuer.example.org/token"

    private suspend fun savedState() = McpPreviewState().apply {
        val saved = (store.save(null, "Work", endpoint = this@McpSavedServersStateTest.endpoint) as McpServerSaveResult.Saved).server
        assertTrue(store.saveOAuthGrant(saved, "old-refresh", issuer, "client"))
        savedServers.load(store)
        selectServer(store.load().servers.single())
    }

    private fun grant(refresh: Boolean = true): McpOAuthGrant {
        val optional = if (refresh) ""","refresh_token":"rotated"""" else ""
        return requireNotNull(McpOAuthGrant.fromResponse(
            requireNotNull(validatedMcpEndpoint(endpoint)),
            """{"access_token":"temporary","token_type":"Bearer"$optional}""", 0L, clock = { 0L },
        ))
    }

    @Test fun explicitRefreshRotatesOnceAndInvalidatesPreviousDiscovery() = runBlocking {
        val state = savedState()
        val saved = state.savedServers
        val old = grant()
        state.oauthGrant = old
        state.discoveredEndpoint = endpoint
        state.draftArguments = """{"private":"old account"}"""
        val next = grant()
        val pending = CompletableDeferred<Unit>()
        saved.refresh(this, store, state) {
            pending.await()
            McpOAuthResult.Connected(next)
        }
        saved.refresh(this, store, state) { error("must not double-submit") }
        assertTrue(state.busy)
        pending.complete(Unit)
        state.job?.join()
        assertFalse(saved.busy || state.busy)
        assertSame(next, state.oauthGrant)
        assertFalse(old.isUsableFor(requireNotNull(validatedMcpEndpoint(endpoint))))
        assertNull(state.discoveredEndpoint)
        assertEquals("{}", state.draftArguments)
        assertEquals("rotated", store.load().servers.single().refreshToken)
        assertFalse(persistence.value!!.contains("temporary"))
        val noRotation = grant(refresh = false)
        saved.refresh(this, store, state) { McpOAuthResult.Connected(noRotation) }
        state.job?.join()
        assertSame(noRotation, state.oauthGrant)
        assertEquals("rotated", saved.selected(state)?.refreshToken)
        saved.forgetSignIn(this, store, state)
        withTimeout(5_000) { while (saved.busy) yield() }
        assertNull(state.oauthGrant)
        assertEquals("", store.load().servers.single().refreshToken)
    }

    @Test fun failedOrTimedOutRefreshKeepsTheGrantOnlyDefinitiveInvalidGrantClearsIt() = runBlocking {
        val state = savedState()
        val saved = state.savedServers
        for (outcome in listOf(McpOAuthResult.TimedOut, McpOAuthResult.Failed, McpOAuthResult.InvalidGrant)) {
            saved.refresh(this, store, state) { outcome }
            state.job?.join()
            assertNull(state.oauthGrant)
            assertFalse(saved.busy || state.busy)
            val expected = if (outcome == McpOAuthResult.InvalidGrant) "" else "old-refresh"
            assertEquals(expected, store.load().servers.single().refreshToken)
        }
    }

    @Test fun lateRefreshCannotReplaceANewerSignInOrFollowAnEditedEndpoint() = runBlocking {
        val state = savedState()
        val saved = state.savedServers
        val first = requireNotNull(saved.selected(state))
        state.endpoint = "https://another.example.org/mcp"
        assertNull(saved.selected(state))
        saved.refresh(this, store, state) { error("edited endpoints must never refresh") }
        assertNull(state.job)
        state.selectServer(first)
        val late = grant()
        saved.refresh(this, store, state) { server ->
            assertTrue(store.saveOAuthGrant(server, "newer", issuer, "client"))
            McpOAuthResult.Connected(late)
        }
        state.job?.join()
        assertEquals("newer", store.load().servers.single().refreshToken)
        assertFalse(late.isUsableFor(requireNotNull(validatedMcpEndpoint(endpoint))))
        assertNull(state.oauthGrant)
    }

    @Test fun cancellationDuringRotationFinishesDiskCommitWithoutReconnecting() = runBlocking {
        val state = savedState()
        val started = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val blockedStore = McpServerStore(object : McpServerPersistence by persistence {
            override fun write(value: String): Boolean {
                started.complete(Unit)
                check(release.await(5, TimeUnit.SECONDS))
                return persistence.write(value)
            }
        })
        val late = grant()
        state.savedServers.refresh(this, blockedStore, state) { McpOAuthResult.Connected(late) }
        val job = requireNotNull(state.job)
        withTimeout(5_000) { started.await() }
        state.reset()
        release.countDown()
        job.join()
        assertFalse(state.busy || state.savedServers.busy)
        assertNull(state.oauthGrant)
        assertNull(state.oauthNotice)
        assertFalse(late.isUsableFor(requireNotNull(validatedMcpEndpoint(endpoint))))
        assertEquals("rotated", store.load().servers.single().refreshToken)
    }

    @Test fun newLoginWithoutRefreshReplacesOnlyTheExplicitlySelectedSavedSignIn() = runBlocking {
        val state = savedState()
        val saved = state.savedServers
        val server = requireNotNull(saved.selected(state))
        state.newServer()
        state.endpoint = server.endpoint
        saved.rememberSignIn(this, store, state, grant(refresh = false))
        assertEquals(server, store.load().servers.single())
        state.selectServer(server)
        saved.rememberSignIn(this, store, state, grant(refresh = false))
        withTimeout(5_000) { while (saved.busy) yield() }
        assertEquals("", store.load().servers.single().refreshToken)
    }

    @Test fun committedSaveAndRemovalReconcileStateAfterTheTabScopeIsCancelled() = runBlocking {
        val backing = FakeMcpServerPersistence()
        var started = CountDownLatch(1)
        var release = CountDownLatch(1)
        val store = McpServerStore(object : McpServerPersistence by backing {
            override fun write(value: String): Boolean {
                started.countDown()
                check(release.await(5, TimeUnit.SECONDS))
                return backing.write(value)
            }
        })
        val state = McpPreviewState().apply {
            serverLabel = "Work"
            endpoint = "https://tools.example.org/mcp"
        }
        val saveScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        state.savedServers.save(saveScope, store, state)
        assertTrue(started.await(5, TimeUnit.SECONDS))
        saveScope.cancel() // Simulate removing the MCP composable while its disk commit is pending.
        release.countDown()
        withTimeout(5_000) { while (state.savedServers.busy) delay(10) }
        val saved = store.load().servers.single()
        assertEquals(saved.id, state.serverId)
        assertEquals(listOf(saved), state.savedServers.snapshot?.servers)

        started = CountDownLatch(1)
        release = CountDownLatch(1)
        val removeScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        state.savedServers.remove(removeScope, store, state)
        assertTrue(started.await(5, TimeUnit.SECONDS))
        removeScope.cancel()
        release.countDown()
        withTimeout(5_000) { while (state.savedServers.busy) delay(10) }
        assertNull(state.serverId)
        assertEquals("", state.endpoint)
        assertTrue(state.savedServers.snapshot?.servers.orEmpty().isEmpty())
    }
}
