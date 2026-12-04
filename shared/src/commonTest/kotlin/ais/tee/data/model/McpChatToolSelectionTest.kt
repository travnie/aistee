package ais.tee.data.model

import kotlinx.serialization.json.*
import kotlin.test.*

class McpChatToolSelectionTest {
    private companion object {
        const val NAME_KEY = "name"
        const val DESCRIPTION_KEY = "description"
        const val SCHEMA_KEY = "inputSchema"
        const val VALUE_KEY = "value"
    }
    private val refreshedGeneration = "b".repeat(32)

    private fun catalog(count: Int = 3, padding: Int = 0, generation: String = "a".repeat(32)): McpToolCatalog {
        val raw = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", 1)
            putJsonObject("result") {
                putJsonArray("tools") {
                    repeat(count) { index ->
                        add(buildJsonObject {
                            put(NAME_KEY, "tool_$index")
                            put(DESCRIPTION_KEY, "Tool $index")
                            putJsonObject(SCHEMA_KEY) {
                                put("type", "object")
                                put(DESCRIPTION_KEY, "x".repeat(padding))
                            }
                        })
                    }
                }
            }
        }
        return assertNotNull(McpToolCatalog.fromToolsListResponse("demo", generation, raw.toString()))
    }

    @Test
    fun onlyExplicitlySelectedSchemasEnterTheSend() {
        val catalog = catalog()
        val names = catalog.browse().map { it.nativeName }
        val selected = assertNotNull(McpChatToolSelection.prepare(catalog, listOf(names[2], names[0])))
        assertEquals(listOf(names[2], names[0]), selected.definitions.map { it.name })
        assertTrue(selected.contains(names[0]))
        assertFalse(selected.contains(names[1]))
        assertTrue(selected.isCurrent(catalog))
        val encoded = buildJsonArray {
            selected.definitions.forEach { definition ->
                add(buildJsonObject {
                    put(NAME_KEY, definition.name)
                    put(DESCRIPTION_KEY, definition.description)
                    put(SCHEMA_KEY, definition.inputSchema)
                })
            }
        }.toString()
        assertEquals(encoded.length, selected.definitionChars)
        assertFalse(selected.isCurrent(catalog(generation = refreshedGeneration)))
    }

    @Test
    fun staleUnknownDuplicateAndOversizedSelectionsFailClosed() {
        val catalog = catalog(count = MAX_MCP_CHAT_TOOLS + 1)
        val names = catalog.browse().map { it.nativeName }
        assertNull(McpChatToolSelection.prepare(catalog, emptyList()))
        assertNull(McpChatToolSelection.prepare(catalog, names))
        assertNull(McpChatToolSelection.prepare(catalog, listOf(names.first(), names.first())))
        assertNull(McpChatToolSelection.prepare(catalog, listOf(names.first(), "missing")))
        val refreshed = catalog(generation = refreshedGeneration)
        assertNull(McpChatToolSelection.prepare(refreshed, listOf(names.first())))
        val large = catalog(count = 2, padding = 17_000)
        val largeNames = large.browse().map { it.nativeName }
        assertNotNull(McpChatToolSelection.prepare(large, listOf(largeNames.first())))
        assertNull(McpChatToolSelection.prepare(large, largeNames))
    }

    @Test
    fun providerArgumentsAreBoundedBeforeSerialization() {
        val empty = buildJsonObject {}
        assertEquals("{}", encodeMcpArguments(empty))
        val nested = (1..10_000).fold(JsonPrimitive(0) as JsonElement) { child, _ ->
            JsonArray(listOf(child))
        }
        assertNull(encodeMcpArguments(JsonObject(mapOf("nested" to nested))))
        assertNull(encodeMcpArguments(buildJsonObject { put(VALUE_KEY, "x".repeat(MAX_MCP_ARGUMENT_CHARS)) }))
        assertNull(encodeMcpArguments(buildJsonObject { put(VALUE_KEY, "\n".repeat(5_000)) }))
        val valid = buildJsonObject { put(VALUE_KEY, "a\n\"b") }
        assertEquals(valid, parseMcpArguments(assertNotNull(encodeMcpArguments(valid))))
    }
}
