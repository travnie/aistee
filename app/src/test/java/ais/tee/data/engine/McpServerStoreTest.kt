package ais.tee.data.engine

import ais.tee.data.model.*
import org.junit.Assert.*
import org.junit.Test

internal class FakeMcpServerPersistence : McpServerPersistence {
    var value: String? = null
    var present = false
    var failWrites = false
    override fun read() = value
    override fun hasStoredData() = present
    override fun write(value: String): Boolean {
        if (failWrites) return false
        this.value = value
        present = true
        return true
    }
    override fun clear(): Boolean {
        if (failWrites) return false
        value = null
        present = false
        return true
    }
}

class McpServerStoreTest {
    private val persistence = FakeMcpServerPersistence()
    private val store = McpServerStore(persistence)
    private val endpoint = "https://tools.example.org/mcp"

    private fun saved(label: String = "Tools", endpoint: String = this.endpoint, id: String? = null) =
        (store.save(id, label, endpoint) as McpServerSaveResult.Saved).server

    private fun fails(reason: McpServerSaveFailure, id: String? = null,
                      label: String = "Tools", endpoint: String = this.endpoint) {
        assertEquals(McpServerSaveResult.Failure(reason), store.save(id, label, endpoint))
    }

    @Test fun createReloadUpdateAndRemoveKeepStableIdentityWithoutCatalogs() {
        assertEquals(McpServerSnapshot(emptyList()), store.load())
        val first = saved("  Work  ", "HTTPS://TOOLS.EXAMPLE.ORG:443/mcp")
        assertEquals("Work", first.label)
        assertEquals(endpoint, first.endpoint)
        assertTrue(MCP_SERVER_ID.matches(first.id))
        assertEquals(listOf(first), McpServerStore(persistence).load().servers)
        val changed = saved("Renamed", "$endpoint/other", first.id)
        assertEquals(first.id, changed.id)
        assertEquals(listOf(changed), store.load().servers)
        val record = requireNotNull(persistence.value)
        assertFalse(record.contains("discoveryId"))
        assertFalse(record.contains("inputSchema"))
        assertTrue(store.remove(first.id))
        assertTrue(store.load().servers.isEmpty())
        assertFalse(store.remove(first.id))
    }

    @Test fun duplicateCanonicalEndpointsAndStaleIdsCannotReplaceRecords() {
        val first = saved()
        val original = persistence.value
        fails(McpServerSaveFailure.DUPLICATE_ENDPOINT, endpoint = "HTTPS://TOOLS.EXAMPLE.ORG:443/mcp")
        fails(McpServerSaveFailure.STORAGE, id = "missing")
        assertEquals(original, persistence.value)
        assertEquals(first, saved(id = first.id))
    }

    @Test fun boundsAllowUpdatingAFullListButRejectAdditionalServers() {
        val servers = (0 until MAX_MCP_SERVERS).map { saved("Server $it", "$endpoint/$it") }
        fails(McpServerSaveFailure.FULL)
        assertEquals(servers.first().id, saved("Changed", servers.first().endpoint, servers.first().id).id)
        assertEquals(MAX_MCP_SERVERS, store.load().servers.size)
    }

    @Test fun invalidLabelsAndUnsafeOrOversizedEndpointsDoNotWrite() {
        for (label in listOf(" ", "x".repeat(MAX_MCP_SERVER_LABEL + 1), "a\nb")) {
            fails(McpServerSaveFailure.INVALID_LABEL, label = label)
        }
        for (url in listOf("http://tools.example.org", "https://user:secret@tools.example.org",
            "$endpoint?token=secret", "$endpoint#secret", "https://127.0.0.1", "https://tools.local",
            "$endpoint/a\nb", "$endpoint/" + "a".repeat(MAX_MCP_ENDPOINT_LENGTH))) {
            fails(McpServerSaveFailure.INVALID_ENDPOINT, endpoint = url)
        }
        assertNull(persistence.value)
    }

    @Test fun unreadableCiphertextRequiresExplicitResetAndNeverGetsOverwritten() {
        persistence.present = true // Decryption failed, not an empty record.
        assertFalse(store.load().readable)
        fails(McpServerSaveFailure.STORAGE)
        assertFalse(store.remove("anything"))
        assertNull(persistence.value)
        assertTrue(store.clear())
        assertTrue(store.load().readable)
        saved()
    }

    @Test fun corruptUnknownAndInvalidArchivesFailClosed() {
        val valid = saved()
        val record = requireNotNull(persistence.value)
        val invalid = listOf("{", record.replace("\"version\":1", "\"version\":2"),
            record.replace(valid.id, "../bad"), record.replace("https://", "http://"),
            record.replace("\"servers\":[", "\"servers\":[" +
                "{\"id\":\"${valid.id}\",\"label\":\"Tools\",\"endpoint\":\"$endpoint\"},"),
            " ".repeat(32_001))
        for (raw in invalid) {
            persistence.value = raw
            assertFalse(store.load().readable)
            fails(McpServerSaveFailure.STORAGE)
            assertEquals(raw, persistence.value)
        }
    }

    @Test fun failedWritesPreserveTheLastSavedRecord() {
        val first = saved()
        persistence.failWrites = true
        fails(McpServerSaveFailure.STORAGE, id = first.id, label = "Changed")
        assertFalse(store.remove(first.id))
        assertFalse(store.clear())
        assertEquals(listOf(first), store.load().servers)
    }

    @Test fun diagnosticsRedactUserNamesAndEndpointPaths() {
        val config = McpServerConfiguration("one", "private-name", "$endpoint/private-secret")
        assertEquals("McpServerConfiguration([redacted])", config.toString())
        assertFalse(McpServerSaveResult.Saved(config).toString().contains("secret"))
    }

    @Test fun signInSupersedesExistingGrantWithCurrentSnapshot() {
        val server = saved()
        assertTrue(store.saveOAuthGrant(server, "old-token", "https://auth.example.org/token", "client-1"))
        val withGrant = store.load().servers.single()

        // A fresh sign-in on the same server supersedes the old refresh token.
        assertTrue(store.saveOAuthGrantForSignIn(withGrant, "new-token", "https://auth.example.org/token", "client-1"))
        val afterSignIn = store.load().servers.single()
        assertEquals("new-token", afterSignIn.refreshToken)
    }

    @Test fun signInSucceedsWhenSnapshotHasStaleRefreshToken() {
        val server = saved()
        assertTrue(store.saveOAuthGrant(server, "old-token", "https://auth.example.org/token", "client-1"))
        val staleSnapshot = store.load().servers.single()

        // A concurrent refresh rotates the token on disk.
        assertTrue(store.saveOAuthGrant(staleSnapshot, "rotated-token", "https://auth.example.org/token", "client-1"))

        // The sign-in started from the stale snapshot must still succeed.
        assertTrue(store.saveOAuthGrantForSignIn(staleSnapshot, "sign-in-token", "https://auth.example.org/token", "client-1"))
        assertEquals("sign-in-token", store.load().servers.single().refreshToken)
    }

    @Test fun signInPreservesConcurrentLabelChange() {
        val server = saved()
        assertTrue(store.saveOAuthGrant(server, "old-token", "https://auth.example.org/token", "client-1"))
        val staleSnapshot = store.load().servers.single()

        // A concurrent rename changes the label on disk.
        store.save(server.id, "Renamed", endpoint)

        // Sign-in from the stale snapshot preserves the new label.
        assertTrue(store.saveOAuthGrantForSignIn(staleSnapshot, "new-token", "https://auth.example.org/token", "client-1"))
        val after = store.load().servers.single()
        assertEquals("Renamed", after.label)
        assertEquals("new-token", after.refreshToken)
    }

    @Test fun signInFailsWhenEndpointChanged() {
        val server = saved()
        val staleSnapshot = store.load().servers.single()

        // The endpoint was changed on disk meanwhile.
        store.save(server.id, "Tools", "$endpoint/other")

        assertFalse(store.saveOAuthGrantForSignIn(staleSnapshot, "new-token", "https://auth.example.org/token", "client-1"))
    }

    @Test fun oauthGrantRoundTripsEncryptedAndClearsOnInvalidGrant() {
        val server = saved()
        assertTrue(store.saveOAuthGrant(server, "refresh-token-value", "https://auth.example.org/token", "client-1"))
        val stored = store.load().servers.single()
        assertEquals("refresh-token-value", stored.refreshToken)
        assertEquals("https://auth.example.org/token", stored.tokenEndpoint)
        assertEquals("client-1", stored.clientId)

        // Update keeps the grant fields.
        val updated = (store.save(server.id, "Renamed", endpoint) as McpServerSaveResult.Saved).server
        assertEquals("refresh-token-value", updated.refreshToken)
        assertEquals("https://auth.example.org/token", updated.tokenEndpoint)

        assertTrue(store.clearOAuthGrant(updated))
        val cleared = store.load().servers.single()
        assertEquals("", cleared.refreshToken)
        assertEquals("", cleared.tokenEndpoint)
        assertEquals("", cleared.clientId)

        // Invalid values are rejected without touching the stored record.
        assertTrue(store.saveOAuthGrant(cleared, "ok-token", "https://auth.example.org/token", "client-1"))
        val latest = store.load().servers.single()
        assertFalse(store.clearOAuthGrant(updated))
        assertFalse(store.saveOAuthGrant(updated, "late", "https://auth.example.org/token", "client-1"))
        assertFalse(store.saveOAuthGrant(latest, "bad\ncontrol", "https://auth.example.org/token", "client-1"))
        assertFalse(store.saveOAuthGrant(latest, "ok", "http://insecure.example.org/token", "client-1"))
        assertEquals("ok-token", store.load().servers.single().refreshToken)
        assertFalse(store.saveOAuthGrant(latest.copy(id = "missing"), "t", "https://a.example.org", "c"))
        // A refreshed grant is never bound to a record whose endpoint changed meanwhile.
        assertFalse(store.saveOAuthGrant(latest.copy(endpoint = "https://changed.example.org/mcp"),
            "other", "https://auth.example.org/token", "c"))
        assertEquals("ok-token", store.load().servers.single().refreshToken)
    }
}
