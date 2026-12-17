package ais.tee.data.model

import kotlin.test.*

class McpServerConfigurationsTest {
    private val first = McpServerConfiguration(FIRST_ID, "Work", "https://tools.example.org/mcp")

    @Test fun unicodeNameComparisonIsIdenticalDuringSaveAndReload() {
        val dottedCapital = first.copy(label = "\u0130")
        val result = McpServerConfigurations.upsert(listOf(dottedCapital), null,
            "i\u0307", OTHER_ENDPOINT) { SECOND_ID } as McpServerSaveResult.Saved
        assertTrue(McpServerConfigurations.validArchive(listOf(dottedCapital, result.server)))
        assertEquals(McpServerSaveResult.Failure(McpServerSaveFailure.DUPLICATE_NAME),
            McpServerConfigurations.upsert(listOf(dottedCapital), null,
                "i", OTHER_ENDPOINT) { SECOND_ID })
    }

    @Test fun generatedIdentityRetriesCollisionsAndFailsWithoutChangingTheList() {
        val existing = listOf(first)
        var calls = 0
        val result = McpServerConfigurations.upsert(existing, null, PERSONAL_LABEL, OTHER_ENDPOINT) {
            if (calls++ == 0) FIRST_ID else SECOND_ID
        } as McpServerSaveResult.Saved
        assertEquals(SECOND_ID, result.server.id)
        assertEquals(2, calls)
        assertEquals(McpServerSaveResult.Failure(McpServerSaveFailure.STORAGE),
            McpServerConfigurations.upsert(existing, null, PERSONAL_LABEL, OTHER_ENDPOINT) { FIRST_ID })
        assertEquals(listOf(first), existing)
    }

    @Test fun namesAreDistinctIgnoringCaseAndUpdatesPreserveOrder() {
        assertEquals(McpServerSaveResult.Failure(McpServerSaveFailure.DUPLICATE_NAME),
            McpServerConfigurations.upsert(listOf(first), null, " work ", OTHER_ENDPOINT) { SECOND_ID })
        val second = first.copy(id = SECOND_ID, label = PERSONAL_LABEL, endpoint = OTHER_ENDPOINT)
        val changed = first.copy(label = "Renamed")
        assertEquals(listOf(changed, second), McpServerConfigurations.replace(listOf(first, second), changed))
        assertFalse(McpServerConfigurations.validArchive(listOf(first, second.copy(label = "work"))))
    }

    @Test
    fun oauthGrantFieldsAreBoundedAndPreservedOnUpdate() {
        val base = McpServerConfiguration("id-1", "Work", "https://tools.example.org/mcp")
        assertTrue(McpServerConfigurations.validArchive(listOf(base)))
        val granted = base.copy(
            refreshToken = "r".repeat(100), tokenEndpoint = "https://auth.example.org/token", clientId = "client-1"
        )
        assertTrue(McpServerConfigurations.validArchive(listOf(granted)))
        assertFalse(McpServerConfigurations.validArchive(listOf(granted.copy(refreshToken = "x\ny"))))
        assertFalse(McpServerConfigurations.validArchive(listOf(granted.copy(tokenEndpoint = "http://insecure.example.org"))))
        assertFalse(McpServerConfigurations.validArchive(listOf(granted.copy(clientId = "a b"))))
        assertFalse(McpServerConfigurations.validArchive(listOf(granted.copy(refreshToken = "r".repeat(8_193)))))

        val updated = McpServerConfigurations.upsert(
            listOf(granted), granted.id, "Renamed", granted.endpoint, createId = { "new" }
        ) as McpServerSaveResult.Saved
        assertEquals(granted.refreshToken, updated.server.refreshToken)
        assertEquals(granted.tokenEndpoint, updated.server.tokenEndpoint)
        assertEquals(granted.clientId, updated.server.clientId)

        // Changing the endpoint drops the OAuth binding; it belongs to the old endpoint.
        val moved = McpServerConfigurations.upsert(
            listOf(granted), granted.id, "Renamed", OTHER_ENDPOINT, createId = { "new" }
        ) as McpServerSaveResult.Saved
        assertEquals("", moved.server.refreshToken)
        assertEquals("", moved.server.tokenEndpoint)
        assertEquals("", moved.server.clientId)
    }
}

private const val FIRST_ID = "first"
private const val SECOND_ID = "second"
private const val PERSONAL_LABEL = "Personal"
private const val OTHER_ENDPOINT = "https://other.example.org/mcp"
