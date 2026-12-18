package ais.tee.data.model

// Browser exports often include large inline icons. Bound the file before parsing any rows.
const val BROWSER_BOOKMARK_MAX_CHARS = 4 * 1024 * 1024
private const val MAX_LINKS = 4_096
private const val MAX_DEPTH = 16
private val otherHref = Regex("""\sHREF\s*=""", RegexOption.IGNORE_CASE)

/** Untrusted data only. The caller must validate the provider, origin and conversation route. */
class BrowserBookmarkLink internal constructor(
    val url: String,
    val title: String,
    private val folders: List<String>,
    private val aisteeExport: Boolean,
) {
    fun folderFor(service: WebAiService): String? {
        val local = if (aisteeExport && folders.firstOrNull() == service.shortName) folders.drop(1) else folders
        if (local.any { it.isBlank() || '/' in it }) return null
        return cleanWebBookmarkFolder(local.joinToString("/"))
    }
}

class BrowserBookmarkFile internal constructor(val links: List<BrowserBookmarkLink>, val skipped: Int)

/**
 * Read the line-oriented Netscape format emitted by browsers and encodeBrowserBookmarks.
 * Never render HTML or resolve icons. Only accept HREF as the first, quoted attribute and
 * literal text labels. Ambiguous folder structure or a truncated file rejects the entire file.
 */
fun decodeBrowserBookmarks(raw: String): BrowserBookmarkFile? {
    if (raw.length > BROWSER_BOOKMARK_MAX_CHARS) return null
    val lines = raw.removePrefix("\uFEFF").lineSequence().map(String::trim).filter(String::isNotEmpty).iterator()
    if (!lines.hasNext() || !lines.next().equals("<!DOCTYPE NETSCAPE-Bookmark-file-1>", true)) return null
    val links = mutableListOf<BrowserBookmarkLink>()
    val folders = mutableListOf<String>()
    var pending: String? = null
    var started = false
    var finished = false
    var aisteeExport = false
    var comment = false
    var skipped = 0
    for (line in lines) {
        if (finished) return null
        if (!started && (comment || line.startsWith("<!--"))) {
            comment = !line.endsWith("-->")
            continue
        }
        val open = line.equals("<DL><p>", true) || line.equals("<DL>", true)
        if (pending != null && !open) return null
        when {
            open -> {
                if (started) {
                    if (folders.size == MAX_DEPTH) return null
                    folders.add(pending ?: return null)
                    pending = null
                }
                started = true
            }
            !started -> {
                if (line.equals("<H1>Aistee Bookmarks</H1>", true)) aisteeExport = true
                if (!line.startsWith("<META ", true) && !line.startsWith("<TITLE>", true) &&
                    !line.startsWith("<H1>", true) && !line.startsWith("<H1 ", true)) return null
            }
            line.equals("</DL><p>", true) || line.equals("</DL>", true) -> {
                if (folders.isEmpty()) finished = true else folders.removeAt(folders.lastIndex)
            }
            line.startsWith("<DT><H3>", true) || line.startsWith("<DT><H3 ", true) -> {
                pending = line.bookmarkLabel("H3")?.takeIf { it.length <= 96 }.orEmpty()
            }
            line.startsWith("<DT><A ", true) -> {
                if (links.size + skipped == MAX_LINKS) return null
                val title = line.bookmarkLabel("A")?.let(::cleanWebBookmarkTitle)
                val url = line.bookmarkHref()
                if (url == null || title == null) skipped++
                else links += BrowserBookmarkLink(url, title, folders.toList(), aisteeExport)
            }
            // Firefox separators and plain descriptions carry no link or folder information.
            !line.startsWith("<DD>", true) && !line.equals("<HR>", true) -> return null
        }
    }
    return if (finished) BrowserBookmarkFile(links, skipped) else null
}

private fun String.bookmarkHref(): String? {
    val prefix = "<DT><A HREF=\""
    if (!startsWith(prefix, true)) return null
    val end = indexOf('"', prefix.length)
    if (end - prefix.length !in 1..2048 || getOrNull(end + 1) !in listOf(' ', '>')) return null
    val close = indexOf('>', end + 1)
    if (close < 0 || otherHref.containsMatchIn(substring(end + 1, close))) return null
    return substring(prefix.length, end)
}

private fun String.bookmarkLabel(tag: String): String? {
    val closing = "</$tag>"
    if (!endsWith(closing, true)) return null
    val start = indexOf('>', startIndex = 5)
    if (start < 0 || start >= length - closing.length) return null
    val label = substring(start + 1, length - closing.length)
    if (label.length > 576 || '<' in label) return null
    // Decode once, in particular preserving an escaped literal entity like &amp;lt;.
    return label.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
        .replace("&#39;", "'").replace("&#x27;", "'").replace("&apos;", "'").replace("&amp;", "&")
}
