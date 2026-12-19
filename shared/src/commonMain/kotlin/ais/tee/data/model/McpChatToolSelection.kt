package ais.tee.data.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

const val MAX_MCP_CHAT_TOOLS = 8
const val MAX_MCP_CHAT_DEFINITION_CHARS = 32_000

/** Only for the already scoped direct OpenAI API-key route. */
fun canDeferMcpTools(model: String, selectedCount: Int): Boolean =
    selectedCount in 2..MAX_MCP_CHAT_TOOLS && supportsOpenAiToolSearch(model)

/** Counts for one completed send. No catalog, arguments, URLs, call IDs or provider replay data. */
@Serializable
data class McpToolLoadingReceipt(
    val deferred: Boolean,
    val selectedTools: Int,
    val providerRequests: Int,
    val providerMillis: Long,
    val completedSearches: Int,
    val requestedCalls: Int,
    val successfulShares: Int,
)

/** Explicit per-send subset of one discovery. Not a permission, grant or persisted registry. */
class McpChatToolSelection private constructor(
    private val catalog: McpToolCatalog,
    private val selected: List<NativeToolDefinition>,
    val definitionChars: Int,
) {
    val definitions: List<NativeToolDefinition> get() = selected.toList()

    fun contains(name: String): Boolean = selected.any { it.name == name }

    fun isCurrent(current: McpToolCatalog?): Boolean = catalog === current

    override fun toString(): String = "McpChatToolSelection(count=${selected.size})"

    companion object {
        /**
         * Reject the entire selection on unknown/stale aliases, duplicates or budget overflow.
         * Load only selected schemas. Size is neutral JSON UTF-16 units, not provider tokens.
         */
        fun prepare(catalog: McpToolCatalog, names: List<String>): McpChatToolSelection? {
            if (names.size !in 1..MAX_MCP_CHAT_TOOLS || names.distinct().size != names.size) return null
            val definitions = mutableListOf<NativeToolDefinition>()
            var chars = 2 // JSON array delimiters
            for (name in names) {
                val definition = catalog.loadDefinition(name) ?: return null
                val encoded = buildJsonObject {
                    put("name", definition.name)
                    put("description", definition.description)
                    put("inputSchema", definition.inputSchema)
                }.toString()
                chars += encoded.length + if (definitions.isEmpty()) 0 else 1
                if (chars > MAX_MCP_CHAT_DEFINITION_CHARS) return null
                definitions += definition
            }
            return McpChatToolSelection(catalog, definitions.toList(), chars)
        }
    }
}
