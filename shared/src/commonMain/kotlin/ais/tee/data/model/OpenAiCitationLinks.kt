package ais.tee.data.model

const val MAX_OPENAI_CITATIONS = 64
private val WEB_HOST = Regex("[A-Za-z0-9_](?:[A-Za-z0-9_-]{0,61}[A-Za-z0-9_])?")
private val IPV6_GROUP = Regex("[0-9A-Fa-f]{1,4}")
private val BAD_PERCENT_ESCAPE = Regex("%(?![0-9A-Fa-f]{2})")

/** Absolute web URL without ambiguous authority or credentials. IDN normalization belongs to the provider adapter. */
fun openAiCitationAuthority(raw: String): String? {
    if (raw.length !in 1..4096 || raw.any { it.isWhitespace() || it.isISOControl() || it in "\\<>\"" }) return null
    val schemeLength = when {
        raw.startsWith("https://", ignoreCase = true) -> 8
        raw.startsWith("http://", ignoreCase = true) -> 7
        else -> return null
    }
    return raw.drop(schemeLength).takeWhile { it !in "/?#" }
        .takeIf { it.isNotEmpty() && '@' !in it && '%' !in it }
}

/** Stored provider URLs have already been normalized. Validate again before display/export. */
fun safeOpenAiCitationUrl(raw: String): String? {
    val authority = openAiCitationAuthority(raw) ?: return null
    if (BAD_PERCENT_ESCAPE.containsMatchIn(raw)) return null
    if (!validCitationAuthority(authority)) return null
    // Android intent scheme matching is case-sensitive.
    return raw.substringBefore(":").lowercase() + raw.substring(raw.indexOf(':'))
}

private fun validCitationAuthority(authority: String): Boolean {
    if (authority.startsWith("[")) {
        val end = authority.indexOf(']')
        if (end < 0 || !validIpv6(authority.substring(1, end))) return false
        return validCitationPort(authority.substring(end + 1))
    }
    val rawHost = authority.substringBefore(':')
    val host = rawHost.removeSuffix(".")
    if (host.length !in 1..253 || !host.split('.').all(WEB_HOST::matches)) return false
    return validCitationPort(authority.drop(rawHost.length))
}

private fun validCitationPort(suffix: String): Boolean =
    suffix.isEmpty() || (suffix.startsWith(":") && suffix.length > 1 &&
        suffix.drop(1).all { it in '0'..'9' } && (suffix.drop(1).toIntOrNull() ?: 0) in 1..65535)

/** Canonical IPv6 uses hex groups, with at most one compressed run. */
private fun validIpv6(host: String): Boolean {
    val halves = host.split("::")
    if (halves.size > 2) return false
    val groups = halves.flatMap { if (it.isEmpty()) emptyList() else it.split(':') }
    if (!groups.all(IPV6_GROUP::matches)) return false
    return if (halves.size == 2) groups.size < 8 else groups.size == 8
}

fun validCitationEnd(text: String, end: Int): Boolean =
    end in 1..text.length && (end == text.length || text[end].code !in 0xDC00..0xDFFF)

/** Valid UTF-16 boundaries in the original visible text, sorted for display. */
fun openAiCitationLinks(text: String, citations: List<OpenAiCitation>): List<Pair<Int, String>> =
    citations.asSequence().mapNotNull { citation ->
        val end = citation.absoluteEndIndex
        if (!validCitationEnd(text, end)) return@mapNotNull null
        val url = safeOpenAiCitationUrl(citation.url) ?: return@mapNotNull null
        end to url
    }.distinct().take(MAX_OPENAI_CITATIONS).sortedBy { it.first }.toList()

/** Validate persisted imported sources again at every display/export boundary. */
fun validatedImportedSourceUrls(urls: List<String>): List<String> =
    urls.asSequence().mapNotNull(::safeOpenAiCitationUrl).distinct().take(MAX_OPENAI_CITATIONS).toList()
