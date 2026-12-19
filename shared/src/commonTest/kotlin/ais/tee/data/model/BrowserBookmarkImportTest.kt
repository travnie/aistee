package ais.tee.data.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class BrowserBookmarkImportTest {
    private val header = """
        <!DOCTYPE NETSCAPE-Bookmark-file-1>
        <!-- This is an automatically generated file.
             Do not edit! -->
        <META HTTP-EQUIV="Content-Type" CONTENT="text/html; charset=UTF-8">
        <TITLE>Bookmarks</TITLE>
        <H1>Bookmarks</H1>
        <DL><p>
    """.trimIndent()
    private val link = """<DT><A HREF="https://chatgpt.com/c/abc" ICON="data:image/png;base64,AAAA">Q &amp; A</A>"""

    @Test
    fun browserHeadersIconsAndFoldersAreParsedWithoutRendering() {
        val nested = """<DT><H3 PERSONAL_TOOLBAR_FOLDER="true">Bookmarks bar</H3>""" + "\n<DL><p>\n"
        val file = assertNotNull(decodeBrowserBookmarks("$header\n$nested$link\n</DL><p>\n</DL><p>"))
        val row = file.links.single()
        assertEquals("Bookmarks bar", row.folderFor(WebAiService.CHATGPT))
        assertEquals("Q & A", row.title)
        assertEquals("https://chatgpt.com/c/abc", row.url)
        assertEquals(0, file.skipped)
    }

    @Test
    fun firefoxSplitHeaderAndInlineSeparatorsKeepTheNextLinkAndFolderBoundary() {
        val firefox = header.replace("<TITLE>", """
            <meta http-equiv="Content-Security-Policy"
              content="default-src 'self'; script-src 'none'; img-src data: *; object-src 'none'"></meta>
            <TITLE>
        """.trimIndent())
        val html = """$firefox
            <DT><H3 UNFILED_BOOKMARKS_FOLDER="true">Other bookmarks</H3>
            <DL><p>
            <HR NAME="Earlier"><HR>    $link
            <HR>    </DL><p>
            </DL>"""
        val file = assertNotNull(decodeBrowserBookmarks(html))
        assertEquals("Other bookmarks", file.links.single().folderFor(WebAiService.CHATGPT))
        assertNull(decodeBrowserBookmarks(html.replace("content=\"default", "other=\"default")))
        assertNull(decodeBrowserBookmarks(html.replace("<HR>", "<HR HREF=\"bad\">")))
    }

    @Test
    fun hrefEntitiesAreDecodedLikeLabels() {
        val encoded = """<DT><A HREF="https://chatgpt.com/c/abc?x=1&amp;y=2">Q &amp; A</A>"""
        val file = assertNotNull(decodeBrowserBookmarks("$header\n$encoded\n</DL><p>"))
        assertEquals("https://chatgpt.com/c/abc?x=1&y=2", file.links.single().url)
        assertEquals("Q & A", file.links.single().title)
    }

    @Test
    fun badOrDeepFoldersAreNotSilentlyFlattenedAndAmbiguousLinksAreSkipped() {
        val nested = "<DT><H3>Folder</H3>\n<DL><p>\n"
        fun nestedFile(depth: Int) = header + "\n" + nested.repeat(depth) + link + "\n" + "</DL><p>\n".repeat(depth + 1)
        assertNull(decodeBrowserBookmarks(nestedFile(17)))
        assertNull(assertNotNull(decodeBrowserBookmarks(nestedFile(4))).links.single().folderFor(WebAiService.CHATGPT))
        val duplicate = link.replace("ICON=", "HREF=")
        val file = assertNotNull(decodeBrowserBookmarks("$header\n$duplicate\n$link\n</DL>"))
        assertEquals(1, file.links.size)
        assertEquals(1, file.skipped)
        assertNull(decodeBrowserBookmarks(header + "\n" + "$link\n".repeat(4097) + "</DL>"))
        assertNull(decodeBrowserBookmarks("x".repeat(BROWSER_BOOKMARK_MAX_CHARS + 1)))
    }
}
