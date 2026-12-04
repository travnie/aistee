package ais.tee.data.model

import kotlinx.serialization.json.*

private const val STRUCTURED_CONTENT_FIELD = "structuredContent"
const val MAX_MCP_ARGUMENT_CHARS = 8_192
private const val MAX_MCP_ARGUMENT_DEPTH = 24
private val jsonLiteral = Regex("^(true|false|null|-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?)$")

/** Existing catalog and capability contract; manual, per-call consent only. */
fun McpToolCatalog.callDecision(
    nativeName: String,
    argumentsJson: String,
    invocationMode: BenchToolInvocationMode,
    approved: Boolean,
): CapabilityDecision {
    val args = parseMcpArguments(argumentsJson) ?: return CapabilityDecision.DENY
    if (parameterHeaders(nativeName, args) == null) return CapabilityDecision.DENY
    if (invocationMode != BenchToolInvocationMode.EXPLICIT_USER_ACTION) {
        return CapabilityDecision.REQUIRES_USER_INTERACTION
    }
    return if (approved) CapabilityDecision.ALLOW else CapabilityDecision.ASK
}

/** Bounded strict JSON object. Never silently truncate an argument or accept bare literals. */
fun parseMcpArguments(raw: String): JsonObject? {
    if (raw.length > MAX_MCP_ARGUMENT_CHARS || !hasBoundedMcpJsonDepth(raw, MAX_MCP_ARGUMENT_DEPTH)) return null
    val parsed = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return null
    return parsed.takeIf { validJsonLiterals(it) }
}

/** Bound a provider-parsed tree before serializing it for the existing manual review parser. */
fun encodeMcpArguments(arguments: JsonObject): String? {
    var remaining = MAX_MCP_ARGUMENT_CHARS
    fun consume(chars: Int): Boolean {
        if (chars > remaining) return false
        remaining -= chars
        return true
    }
    fun fits(value: JsonElement, depth: Int): Boolean {
        if (value is JsonPrimitive) return consume(value.content.length + if (value.isString) 2 else 0)
        if (depth >= MAX_MCP_ARGUMENT_DEPTH || !consume(2)) return false
        return when (value) {
            is JsonObject -> value.entries.withIndex().all { (index, entry) ->
                consume(if (index == 0) 3 else 4) &&
                    consume(entry.key.length) && fits(entry.value, depth + 1)
            }
            is JsonArray -> value.withIndex().all { (index, element) ->
                consume(if (index == 0) 0 else 1) && fits(element, depth + 1)
            }
            else -> false
        }
    }
    if (!fits(arguments, 0)) return null
    // Escaping can expand the final encoding. Reuse the strict parser for the exact bound.
    return arguments.toString().takeIf { parseMcpArguments(it) != null }
}

private fun validJsonLiterals(value: JsonElement): Boolean = when (value) {
    is JsonObject -> value.values.all(::validJsonLiterals)
    is JsonArray -> value.all(::validJsonLiterals)
    is JsonPrimitive -> value.isString || jsonLiteral.matches(value.content)
}

/** Bound nesting before parsing untrusted JSON. */
fun hasBoundedMcpJsonDepth(raw: String, maxDepth: Int): Boolean {
    var depth = 0
    var quoted = false
    var escaped = false
    for (char in raw) {
        if (quoted) {
            when {
                escaped -> escaped = false
                char == '\\' -> escaped = true
                char == '"' -> quoted = false
            }
        } else when (char) {
            '"' -> quoted = true
            '{', '[' -> if (++depth > maxDepth) return false
            '}', ']' -> if (--depth < 0) return false
        }
    }
    return !quoted && depth == 0
}

/** Plain, bounded output only. No resource fetching, HTML, model instructions or opaque state. */
fun parseMcpToolResult(call: NativeToolCall, result: JsonObject): NativeToolResult? = runCatching {
    require((result["resultType"] as? JsonPrimitive)?.takeIf { it.isString }?.content == "complete")
    val content = if ("content" in result) result["content"] as? JsonArray ?: error("Invalid tool content")
        else if (STRUCTURED_CONTENT_FIELD in result) JsonArray(emptyList()) else error("Missing tool content")
    require(content.size <= 128)
    val error = result["isError"]?.let {
        (it as? JsonPrimitive)?.takeUnless { value -> value.isString }?.booleanOrNull
            ?: error("Invalid tool status")
    } ?: false
    val text = buildString {
        content.forEach { item ->
            val block = item as? JsonObject ?: error("Invalid tool content")
            if ((block["type"] as? JsonPrimitive)?.content == "text") {
                val value = (block["text"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                    ?: error("Invalid tool text")
                append(value.take(MAX_NATIVE_TOOL_RESULT_CHARS - length))
            } else append("[Non-text content omitted]".take(MAX_NATIVE_TOOL_RESULT_CHARS - length))
            if (length < MAX_NATIVE_TOOL_RESULT_CHARS) append('\n')
        }
        result[STRUCTURED_CONTENT_FIELD]?.let {
            append(it.toString().take(MAX_NATIVE_TOOL_RESULT_CHARS - length))
        }
    }.ifBlank { "[Empty tool result]" }
    NativeToolResult(call.callId, call.name, text, error)
}.getOrNull()
