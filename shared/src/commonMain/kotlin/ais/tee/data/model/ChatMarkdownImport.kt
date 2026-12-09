package ais.tee.data.model

/** One user-visible turn recovered from a canonical Aistee chat Markdown export. */
data class ImportedChatMarkdownTurn(
    val role: String,
    val displayHeading: String,
    val text: String,
    val sourceUrls: List<String> = emptyList(),
) {
    /** Imported chat text is user content and must not leak through incidental stringification. */
    override fun toString(): String =
        "ImportedChatMarkdownTurn(role=$role, displayHeading=<redacted>, text=<redacted>)"
}

/** Parsed canonical chat export. Provider/model heading text remains display metadata, not trusted identity. */
class ImportedChatMarkdown internal constructor(
    val version: Int,
    turns: List<ImportedChatMarkdownTurn>
) {
    private val turnSnapshot = turns.toList()

    val turns: List<ImportedChatMarkdownTurn>
        get() = turnSnapshot.toList()
}

data class ChatMarkdownImportResult(
    val chat: ImportedChatMarkdown?,
    val error: String?
) {
    val isValid: Boolean
        get() = chat != null && error == null
}

/**
 * Parses only the versioned, byte-framed Markdown emitted by [renderChatMarkdown].
 *
 * Legacy/unframed Markdown is deliberately not guessed into turns because raw message bodies may
 * themselves contain headings that look exactly like exported chat boundaries. The declared UTF-8
 * body length is consumed before the parser looks for the fixed end marker, so marker-like text
 * inside a body is preserved as content instead of being interpreted structurally.
 */
fun parseChatMarkdown(source: String): ChatMarkdownImportResult {
    val v1 = "# $CHAT_MARKDOWN_TITLE\n\n$CHAT_MARKDOWN_VERSION_MARKER\n\n"
    val v2 = "# $CHAT_MARKDOWN_TITLE\n\n$CHAT_MARKDOWN_CITED_MARKER\n\n"
    return when {
        source.startsWith(v1) -> ChatMarkdownParser(source, v1.length, CHAT_MARKDOWN_VERSION).parse()
        source.startsWith(v2) -> ChatMarkdownParser(source, v2.length, CHAT_MARKDOWN_CITED_VERSION).parse()
        else -> invalidChatMarkdown("Not a canonical Aistee chat export.")
    }
}

private class ChatMarkdownParser(
    private val source: String,
    startIndex: Int,
    private val version: Int,
) {
    private var index = startIndex
    private var error: String? = null

    fun parse(): ChatMarkdownImportResult {
        val turns = mutableListOf<ImportedChatMarkdownTurn>()
        while (index < source.length) {
            val turn = parseTurn() ?: return invalidChatMarkdown(requireNotNull(error))
            turns += turn
        }
        if (turns.isEmpty()) return invalidChatMarkdown("Chat export contains no messages.")
        if (turns.first().role != CHAT_ROLE_USER) {
            return invalidChatMarkdown("Chat export must start with a user turn.")
        }
        return ChatMarkdownImportResult(
            chat = ImportedChatMarkdown(version, turns),
            error = null
        )
    }

    private fun parseTurn(): ImportedChatMarkdownTurn? {
        val metadata = parseMetadata() ?: return null
        val heading = parseHeading() ?: return null
        val sources = parseSources(metadata) ?: return null
        val body = parseBody(metadata.bodyUtf8Bytes) ?: return null
        if (metadata.closeUtf8Bytes > 0) {
            val closer = parseBody(metadata.closeUtf8Bytes) ?: return null
            if (sources.isEmpty() || !validExportFenceCloser(closer)) return fail("Invalid exported fence repair.")
        }
        if (!consume("\n$CHAT_MARKDOWN_MESSAGE_END\n\n")) {
            return fail("Chat message framing does not match its declared body length.")
        }
        return ImportedChatMarkdownTurn(
            role = metadata.role,
            displayHeading = heading,
            text = body,
            sourceUrls = sources,
        )
    }

    private fun parseMetadata(): ChatFrameMetadata? {
        val prefix = if (version == CHAT_MARKDOWN_CITED_VERSION) CHAT_MARKDOWN_CITED_MESSAGE_PREFIX else CHAT_MARKDOWN_MESSAGE_PREFIX
        if (!consume(prefix)) {
            return fail("Expected a framed chat message.")
        }
        val role = readUntil(CHAT_MARKDOWN_MESSAGE_BYTES)
            ?: return fail("Malformed chat message metadata.")
        if (role != CHAT_ROLE_USER && role != CHAT_ROLE_ASSISTANT) {
            return fail("Unsupported chat message role.")
        }
        val cited = version == CHAT_MARKDOWN_CITED_VERSION
        val bodyDelimiter = if (cited) CHAT_MARKDOWN_SOURCE_BYTES else "$CHAT_MARKDOWN_MESSAGE_META_SUFFIX\n"
        val bodyUtf8Bytes = readUntil(bodyDelimiter)?.toIntOrNull()?.takeIf { it >= 0 }
            ?: return fail("Invalid chat message body length.")
        if (!cited) return ChatFrameMetadata(role, bodyUtf8Bytes)
        val sourceBytes = readUntil(CHAT_MARKDOWN_CLOSE_BYTES)?.toIntOrNull()?.takeIf { it in 0..MAX_EXPORT_SOURCE_BYTES }
            ?: return fail("Invalid chat source length.")
        val closeBytes = readUntil("$CHAT_MARKDOWN_MESSAGE_META_SUFFIX\n")?.toIntOrNull()?.takeIf { it in 0..MAX_EXPORT_CLOSE_BYTES }
            ?: return fail("Invalid chat fence repair length.")
        if (role != CHAT_ROLE_ASSISTANT && (sourceBytes != 0 || closeBytes != 0)) {
            return fail("Only assistant turns can contain exported sources.")
        }
        return ChatFrameMetadata(role, bodyUtf8Bytes, sourceBytes, closeBytes)
    }

    private fun parseSources(metadata: ChatFrameMetadata): List<String>? {
        if (metadata.sourceUtf8Bytes == 0) return emptyList()
        val header = parseBody(metadata.sourceUtf8Bytes) ?: return null
        return readExportedCitationSources(header) ?: fail("Invalid exported source section.")
    }

    private fun parseHeading(): String? {
        if (!consume("## ")) return fail("Expected the message display heading.")
        val heading = readUntil("\n")
            ?: return fail("Unterminated message display heading.")
        if (heading.isBlank()) return fail("Message display heading is blank.")
        if (!consume("\n")) return fail("Expected a blank line before the message body.")
        return heading
    }

    private fun parseBody(bodyUtf8Bytes: Int): String? {
        val bodyEnd = source.endIndexAfterUtf8Bytes(index, bodyUtf8Bytes)
            ?: return fail("Chat message body does not match its declared UTF-8 length.")
        return source.substring(index, bodyEnd).also { index = bodyEnd }
    }

    private fun consume(expected: String): Boolean {
        if (!source.startsWith(expected, index)) return false
        index += expected.length
        return true
    }

    private fun readUntil(delimiter: String): String? {
        val end = source.indexOf(delimiter, startIndex = index)
        if (end < index) return null
        return source.substring(index, end).also { index = end + delimiter.length }
    }

    private fun <T> fail(message: String): T? {
        error = message
        return null
    }
}

private data class ChatFrameMetadata(
    val role: String,
    val bodyUtf8Bytes: Int,
    val sourceUtf8Bytes: Int = 0,
    val closeUtf8Bytes: Int = 0,
)

private fun String.endIndexAfterUtf8Bytes(startIndex: Int, byteCount: Int): Int? {
    var index = startIndex
    var remaining = byteCount
    while (remaining > 0) {
        val span = packedUtf8SpanAt(index)
        if (span == 0) return null
        val utf8Bytes = packedUtf8SpanByteCount(span)
        if (utf8Bytes > remaining) return null
        remaining -= utf8Bytes
        index += packedUtf8SpanCodeUnitCount(span)
    }
    return index
}

private fun invalidChatMarkdown(message: String): ChatMarkdownImportResult = ChatMarkdownImportResult(
    chat = null,
    error = message
)

private fun validExportFenceCloser(value: String): Boolean =
    value.length >= 4 && value[0] == '\n' && value[1] in "`~" &&
        (1 until value.length).all { value[it] == value[1] }
