package ais.tee.data.engine

import ais.tee.data.model.ClaudeCitedDocument
import ais.tee.data.model.ClaudeDocumentAnswer
import ais.tee.data.model.ClaudeDocumentCitation
import ais.tee.data.model.MAX_CLAUDE_CITATION_EXCERPT_CHARS
import ais.tee.data.model.MAX_CLAUDE_DOCUMENT_CITATIONS
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

internal fun buildClaudeCitedDocumentMessages(question: String, document: ClaudeCitedDocument): JsonArray =
    buildJsonArray {
        addJsonObject {
            put("role", "user")
            putJsonArray("content") {
                addJsonObject {
                    put("type", "document")
                    put("title", document.title)
                    putJsonObject("source") {
                        put("type", "text")
                        put("media_type", "text/plain")
                        put("data", document.text)
                    }
                    putJsonObject("citations") { put("enabled", true) }
                }
                addJsonObject {
                    put("type", "text")
                    put("text", question)
                }
            }
        }
    }

internal fun parseClaudeDocumentAnswer(response: JsonObject, document: ClaudeCitedDocument): ClaudeDocumentAnswer {
    val citations = (response["content"] as? JsonArray).orEmpty().asSequence()
        .filterIsInstance<JsonObject>()
        .filter { it.string("type") == "text" }
        .flatMap { (it["citations"] as? JsonArray).orEmpty().asSequence() }
        .filterIsInstance<JsonObject>()
        .mapNotNull { it.toDocumentCitation(document.text) }
        .distinct()
        .take(MAX_CLAUDE_DOCUMENT_CITATIONS)
        .toList()
    return ClaudeDocumentAnswer(document.title, citations)
}

private fun JsonObject.toDocumentCitation(source: String): ClaudeDocumentCitation? {
    if (string("type") != "char_location" || number("document_index") != 0) return null
    val start = number("start_char_index") ?: return null
    val end = number("end_char_index") ?: return null
    val citedText = string("cited_text")?.takeIf { it.isNotBlank() } ?: return null
    if (start !in source.indices || end !in start + 1..source.length) return null

    // Match the source exactly before converting its range to display lines.
    val directMatch = source.regionMatches(start, citedText, 0, citedText.length) && end - start == citedText.length
    val startOffset = if (directMatch) start else codePointOffset(source, start) ?: return null
    val endOffset = if (directMatch) end else codePointOffset(source, end) ?: return null
    if (endOffset - startOffset != citedText.length || !source.regionMatches(startOffset, citedText, 0, citedText.length)) {
        return null
    }
    val firstLine = 1 + (0 until startOffset).count { source[it] == '\n' }
    val lastLine = firstLine + (startOffset until endOffset - 1).count { source[it] == '\n' }
    var excerptEnd = minOf(endOffset, startOffset + MAX_CLAUDE_CITATION_EXCERPT_CHARS)
    if (excerptEnd < endOffset && source[excerptEnd].isLowSurrogate()) excerptEnd--
    return ClaudeDocumentCitation(
        firstLine, lastLine, source.substring(startOffset, excerptEnd) + if (excerptEnd < endOffset) "…" else "",
    )
}

private fun codePointOffset(text: String, index: Int): Int? =
    try {
        Character.offsetByCodePoints(text, 0, index)
    } catch (_: IndexOutOfBoundsException) {
        null
    }

private fun JsonObject.string(key: String): String? =
    (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.number(key: String): Int? =
    (get(key) as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
