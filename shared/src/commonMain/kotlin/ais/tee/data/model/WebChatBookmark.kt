package ais.tee.data.model

import kotlinx.serialization.Serializable

/** Explicit user-created references only. No provider page text, cookies or history scraping. */
@Serializable
data class WebChatBookmark(
    val id: String,
    val providerId: String,
    val url: String,
    val title: String,
    val folder: String,
)

fun cleanWebBookmarkTitle(raw: String): String? =
    raw.trim().takeIf { it.length in 1..80 && it.none(Char::isISOControl) }

fun cleanWebBookmarkFolder(raw: String): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    val segments = trimmed.split('/')
    if (segments.size !in 1..3 || trimmed.length > 96) return null
    if (segments.any { it != it.trim() || it.length !in 1..32 ||
            it == "." || it == ".." || it.any(Char::isISOControl) }) return null
    return trimmed
}

private class BrowserBookmarkFolder {
    val folders = linkedMapOf<String, BrowserBookmarkFolder>()
    val bookmarks = mutableListOf<WebChatBookmark>()

    fun appendHtml(output: StringBuilder, depth: Int) {
        val indent = "    ".repeat(depth)
        output.appendLine("${indent}<DL><p>")
        for (bookmark in bookmarks) {
            output.append(indent).append("    <DT><A HREF=\"")
            output.appendBookmarkHtmlText(bookmark.url)
            output.append("\">")
            output.appendBookmarkHtmlText(bookmark.title)
            output.appendLine("</A>")
        }
        for ((name, folder) in folders) {
            output.append(indent).append("    <DT><H3>")
            output.appendBookmarkHtmlText(name)
            output.appendLine("</H3>")
            folder.appendHtml(output, depth + 1)
        }
        output.appendLine("${indent}</DL><p>")
    }
}

/** Render validated provider bookmarks. Storage adapters own provider-route validation. */
fun encodeBrowserBookmarks(bookmarks: List<WebChatBookmark>): String {
    val root = BrowserBookmarkFolder()
    for (bookmark in bookmarks) {
        require(bookmark.url.startsWith("https://", ignoreCase = true) && bookmark.url.none(Char::isISOControl))
        require(cleanWebBookmarkTitle(bookmark.title) == bookmark.title)
        require(cleanWebBookmarkFolder(bookmark.folder) == bookmark.folder)
        val provider = requireNotNull(WebAiService.entries.firstOrNull { it.id == bookmark.providerId })
        var folder = root.folders.getOrPut(provider.shortName, ::BrowserBookmarkFolder)
        if (bookmark.folder.isNotEmpty()) {
            for (segment in bookmark.folder.split('/')) {
                folder = folder.folders.getOrPut(segment, ::BrowserBookmarkFolder)
            }
        }
        folder.bookmarks += bookmark
    }
    return buildString {
        appendLine("<!DOCTYPE NETSCAPE-Bookmark-file-1>")
        appendLine("<META HTTP-EQUIV=\"Content-Type\" CONTENT=\"text/html; charset=UTF-8\">")
        appendLine("<TITLE>Aistee Bookmarks</TITLE>")
        appendLine("<H1>Aistee Bookmarks</H1>")
        root.appendHtml(this, depth = 0)
    }
}

private fun StringBuilder.appendBookmarkHtmlText(value: String) {
    for (character in value) {
        when (character) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&#39;")
            else -> append(character)
        }
    }
}
