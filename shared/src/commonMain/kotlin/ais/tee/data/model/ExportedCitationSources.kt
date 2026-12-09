package ais.tee.data.model

private const val SOURCES_PREFIX = "Sources: "
private const val SOURCES_SEPARATOR = " · "
private const val SOURCES_END = "\n\n"
private const val SOURCE_URL_LIMIT = 4096 * 5

internal fun exportedCitationPrefix(urls: List<String>): String =
    if (urls.isEmpty()) "" else urls.mapIndexed { index, url ->
        "[Source ${index + 1}](<${url.replace("&", "&amp;")}>)"
    }.joinToString(SOURCES_SEPARATOR, prefix = SOURCES_PREFIX, postfix = SOURCES_END)

data class ExportedCitationSources(val urls: List<String>, val bodyStart: Int)

/** Recognize only the bounded source header emitted by the exporter. All destinations untrusted. */
fun readExportedCitationSources(text: String): ExportedCitationSources? {
    if (!text.startsWith(SOURCES_PREFIX)) return null
    val urls = mutableListOf<String>()
    var offset = SOURCES_PREFIX.length
    for (number in 1..MAX_OPENAI_CITATIONS) {
        val label = "[Source $number](<"
        if (!text.startsWith(label, offset)) return null
        offset += label.length
        val end = text.indexOf(">)", offset)
        if (end < offset || end - offset > SOURCE_URL_LIMIT) return null
        val url = safeOpenAiCitationUrl(text.substring(offset, end).replace("&amp;", "&")) ?: return null
        urls += url
        offset = end + 2
        if (text.startsWith(SOURCES_END, offset)) {
            return ExportedCitationSources(urls.toList(), offset + SOURCES_END.length)
        }
        if (!text.startsWith(SOURCES_SEPARATOR, offset)) return null
        offset += SOURCES_SEPARATOR.length
    }
    return null
}
