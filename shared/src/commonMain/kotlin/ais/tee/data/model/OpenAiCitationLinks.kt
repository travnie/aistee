package ais.tee.data.model

const val MAX_OPENAI_CITATIONS = 64
private val WEB_HOST = Regex("[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?")
private val BAD_PERCENT_ESCAPE = Regex("%(?![0-9A-Fa-f]{2})")

/** Stored links are untrusted after import. Only unambiguous web destinations, never credentials. */
fun safeOpenAiCitationUrl(raw: String): String? {
    if (raw.length !in 1..4096 || raw.any { it.isWhitespace() || it.isISOControl() || it in "\\<>\"" }) return null
    val schemeLength = when {
        raw.startsWith("https://", ignoreCase = true) -> 8
        raw.startsWith("http://", ignoreCase = true) -> 7
        else -> return null
    }
    val authority = raw.drop(schemeLength).takeWhile { it !in "/?#" }
    // Provider URLs are normalized by HttpUrl before storage. Imported links must also
    // have an unambiguous ASCII host and valid optional port; reject unsupported host syntax.
    val host = authority.substringBefore(':').removeSuffix(".")
    val port = authority.substringAfter(':', "")
    if (host.length !in 1..253 || !host.split('.').all(WEB_HOST::matches)) return null
    if (':' in authority && (port.isEmpty() || !port.all { it in '0'..'9' } ||
            (port.toIntOrNull() ?: 0) !in 1..65535)) return null
    if (BAD_PERCENT_ESCAPE.containsMatchIn(raw)) return null
    return raw
}

/** Valid UTF-16 boundaries in the original visible text, sorted for display. */
fun openAiCitationLinks(text: String, citations: List<OpenAiCitation>): List<Pair<Int, String>> =
    citations.asSequence().mapNotNull { citation ->
        val end = citation.absoluteEndIndex
        if (end !in 1..text.length || (end < text.length && text[end].code in 0xDC00..0xDFFF)) {
            return@mapNotNull null
        }
        val url = safeOpenAiCitationUrl(citation.url) ?: return@mapNotNull null
        end to url
    }.distinct().take(MAX_OPENAI_CITATIONS).sortedBy { it.first }.toList()
