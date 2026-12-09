package ais.tee.data.model

const val MAX_OPENAI_CITATIONS = 64

/** Stored links are untrusted after import. Only unambiguous web destinations, never credentials. */
fun safeOpenAiCitationUrl(raw: String): String? {
    if (raw.length !in 1..4096 || raw.any { it.isWhitespace() || it.isISOControl() || it in "\\<>\"" }) return null
    val schemeLength = when {
        raw.startsWith("https://", ignoreCase = true) -> 8
        raw.startsWith("http://", ignoreCase = true) -> 7
        else -> return null
    }
    val authority = raw.drop(schemeLength).takeWhile { it !in "/?#" }
    if (authority.isBlank() || '@' in authority || '%' in authority) return null
    return raw
}

/** Valid UTF-16 boundaries in the original visible text, sorted for display. */
fun openAiCitationLinks(text: String, citations: List<OpenAiCitation>): List<Pair<Int, String>> =
    citations.asSequence().take(MAX_OPENAI_CITATIONS).mapNotNull { citation ->
        val end = citation.absoluteEndIndex
        if (end !in 1..text.length || (end < text.length && text[end].code in 0xDC00..0xDFFF)) {
            return@mapNotNull null
        }
        val url = safeOpenAiCitationUrl(citation.url) ?: return@mapNotNull null
        end to url
    }.distinct().sortedBy { it.first }.toList()
