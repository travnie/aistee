package ais.tee.data.model

import kotlin.test.Test
import kotlin.test.assertFailsWith

class WebChatBookmarkTest {
    @Test
    fun browserExportRejectsExecutableLinksAndInvalidFolderPaths() {
        val bookmark = WebChatBookmark("id", "chatgpt", "https://chatgpt.com/c/one", "Saved", "Work")
        for (invalid in listOf(
            bookmark.copy(url = "javascript:alert(1)"),
            bookmark.copy(folder = "a/b/c/d"),
            bookmark.copy(providerId = "unknown"),
        )) {
            assertFailsWith<IllegalArgumentException> { encodeBrowserBookmarks(listOf(invalid)) }
        }
    }
}
