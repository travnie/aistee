package ais.tee.data.model

import kotlinx.serialization.Serializable

const val MAX_CLAUDE_CITED_DOCUMENT_BYTES = 64 * 1024
const val MAX_CLAUDE_CITED_QUESTION_CHARS = 8_000
const val MAX_CLAUDE_DOCUMENT_CITATIONS = 16
const val MAX_CLAUDE_CITATION_EXCERPT_CHARS = 1_000

// Active Claude models documented for Messages API citations.
private val claudeCitationModels = setOf(
    "claude-fable-5-2", "claude-mythos-5-2", "claude-fable-5-1", "claude-mythos-5-1",
    "claude-fable-5", "claude-mythos-5", "claude-mythos-preview", "claude-opus-5-5", "claude-opus-5",
    "claude-sonnet-5-5", "claude-sonnet-5", "claude-haiku-5-5", "claude-haiku-4-5-20251001",
    "claude-opus-4-8", "claude-opus-4-7", "claude-opus-4-6", "claude-sonnet-4-6", "claude-opus-4-5-20251101",
)

fun supportsClaudeDocumentCitations(model: String): Boolean = model in claudeCitationModels

fun ProjectLibraryAsset.canCiteInClaude(): Boolean =
    kind == ProjectLibraryAssetKind.DOCUMENT && canInsertIntoDraft() && sizeBytes in 1..MAX_CLAUDE_CITED_DOCUMENT_BYTES

/** One reviewed text snapshot. Request only. */
data class ClaudeCitedDocument(val title: String, val text: String) {
    init {
        require(title.isNotBlank())
        require(text.isNotBlank() && text.encodeToByteArray().size <= MAX_CLAUDE_CITED_DOCUMENT_BYTES)
    }

    override fun toString(): String = "ClaudeCitedDocument(<redacted>)"
}

/** Display snapshot. Never included in provider replay. */
@Serializable
data class ClaudeDocumentAnswer(val title: String, val citations: List<ClaudeDocumentCitation>) {
    override fun toString(): String = "ClaudeDocumentAnswer(count=${citations.size})"
}

@Serializable
data class ClaudeDocumentCitation(val firstLine: Int, val lastLine: Int, val excerpt: String) {
    override fun toString(): String = "ClaudeDocumentCitation(lines=$firstLine-$lastLine, excerpt=<redacted>)"
}
