package ais.tee.data.preferences

import ais.tee.data.model.WebAiService
import ais.tee.data.model.WebChatBookmark
import ais.tee.data.model.cleanWebBookmarkFolder
import ais.tee.data.model.cleanWebBookmarkTitle
import java.io.ByteArrayInputStream
import org.junit.Assert.*
import org.junit.Test

class WebChatBookmarkStoreTest {
    private val service = WebAiService.CHATGPT
    private val address = "https://chatgpt.com/c/bookmark-123"

    @Test
    fun explicitProviderBoundLinksOnlyAndNoQueryOrFragment() {
        assertEquals(address, safeWebChatBookmarkUrl(service, address))
        listOf(
            "https://chatgpt.com/",
            "https://chatgpt.com/c/id?share=token",
            "https://chatgpt.com/c/id#hidden",
            "https://chatgpt.com/login",
            "https://chatgpt.com/settings",
            "https://chatgpt.com:444/c/id",
            "https://user:secret@chatgpt.com/c/id",
            "http://chatgpt.com/c/id",
            "https://chatgpt.com.evil.test/c/id",
            "https://claude.ai/chat/id",
            "https://chatgpt.com/c/../settings",
            "https://chatgpt.com/c/..",
            "https://chatgpt.com/c/%2e%2e",
            "https://chatgpt.com/c/%2E",
            "https://chatgpt.com/c/id\n"
        ).forEach { assertNull(it, safeWebChatBookmarkUrl(service, it)) }
    }

    @Test
    fun supportsAllRegisteredProviderOriginsWithoutScrapingPages() {
        WebAiService.entries.forEach { provider ->
            val canonical = java.net.URI(provider.url)
            val url = "https://${canonical.host}/c/user-selected"
            assertEquals(provider.id, url, safeWebChatBookmarkUrl(provider, url))
        }
    }

    @Test
    fun foldersSupportBoundedNestingButRejectUnsafeOrAmbiguousNames() {
        assertEquals("", cleanWebBookmarkFolder(" "))
        assertEquals("Work/Research/AI", cleanWebBookmarkFolder(" Work/Research/AI "))
        listOf("a//b", "/a", "a/", "../b", "a/../b", "a/b/c/d",
            "x".repeat(33), "a\nb", "a /b").forEach {
            assertNull(it, cleanWebBookmarkFolder(it))
        }
        assertNull(cleanWebBookmarkTitle("   "))
        assertNull(cleanWebBookmarkTitle("x".repeat(81)))
    }

    @Test
    fun encryptedStoreSeamSupportsSaveRenameDedupAndRemove() {
        val persistence = FakePersistence()
        val store = WebChatBookmarkStore(persistence)
        assertEquals(emptyList<WebChatBookmark>(), store.load().bookmarks)
        val first = store.save(service, address, "Old title", "Work/AI") as WebChatBookmarkSaveResult.Saved
        assertEquals("Work/AI", first.bookmark.folder)
        val second = store.save(service, address, "New title", "Personal") as WebChatBookmarkSaveResult.Saved
        assertEquals(first.bookmark.id, second.bookmark.id)
        val snapshot = store.load()
        assertTrue(snapshot.readable)
        assertEquals(1, snapshot.bookmarks.size)
        assertEquals("New title", snapshot.bookmarks.single().title)
        assertEquals("Personal", snapshot.bookmarks.single().folder)
        assertTrue(store.remove(first.bookmark.id))
        assertEquals(emptyList<WebChatBookmark>(), store.load().bookmarks)
        assertFalse(store.remove(first.bookmark.id))
        assertFalse(persistence.value?.contains(address) == true)
    }

    @Test
    fun metadataEditPreservesIdentityUrlAndOtherProviders() {
        val persistence = FakePersistence()
        val store = WebChatBookmarkStore(persistence)
        val original = (store.save(service, address, "Original", "Work") as WebChatBookmarkSaveResult.Saved).bookmark
        val other = (store.save(WebAiService.CLAUDE, "https://claude.ai/chat/other", "Other", "") as WebChatBookmarkSaveResult.Saved).bookmark

        val changed = store.updateMetadata(service, original.id, "Renamed", "Work/AI")
        assertEquals(WebChatBookmarkSaveResult.Saved(original.copy(title = "Renamed", folder = "Work/AI")), changed)
        assertEquals(listOf(original.copy(title = "Renamed", folder = "Work/AI"), other), store.load().bookmarks)
        val previous = persistence.value
        assertTrue(store.updateMetadata(service, other.id, "Wrong provider", "") is WebChatBookmarkSaveResult.Rejected)
        assertTrue(store.updateMetadata(service, original.id, "", "") is WebChatBookmarkSaveResult.Rejected)
        assertTrue(store.updateMetadata(service, original.id, "Valid", "bad//folder") is WebChatBookmarkSaveResult.Rejected)
        assertEquals(previous, persistence.value)
        assertTrue(store.remove(original.id))
        assertTrue(store.updateMetadata(service, original.id, "Gone", "") is WebChatBookmarkSaveResult.Rejected)
        assertEquals(listOf(other), store.load().bookmarks)
    }

    @Test
    fun relinkPreservesIdentityAndRejectsStaleDuplicateOrUnsafeTargets() {
        val persistence = FakePersistence()
        val store = WebChatBookmarkStore(persistence)
        val original = (store.save(service, address, "Saved", "Work") as WebChatBookmarkSaveResult.Saved).bookmark
        val moved = "https://chatgpt.com/c/moved"
        val duplicate = "https://chatgpt.com/c/duplicate"
        store.save(service, duplicate, "Other", "")
        val before = persistence.value
        listOf(address to duplicate, address to "$moved?token=x", address to "https://claude.ai/chat/id",
            moved to duplicate).forEach {
            assertTrue(store.updateMetadata(service, original.id, "Saved", "Work", it) is WebChatBookmarkSaveResult.Rejected)
            assertEquals(before, persistence.value)
        }
        assertEquals(WebChatBookmarkSaveResult.Saved(original.copy(url = moved)),
            store.updateMetadata(service, original.id, "Saved", "Work", address to moved))
        val after = persistence.value
        assertTrue(store.updateMetadata(service, original.id, "Saved", "Work", address to "https://chatgpt.com/c/another") is WebChatBookmarkSaveResult.Rejected)
        assertEquals(after, persistence.value)
        assertEquals(listOf(moved, duplicate), store.load().bookmarks.map { it.url })
    }

    @Test
    fun olderBackupCannotResurrectRelinkedBookmarkWithSamePortableId() {
        val source = WebChatBookmarkStore(FakePersistence())
        val original = (source.save(service, address, "Saved", "Work") as WebChatBookmarkSaveResult.Saved).bookmark
        val old = requireNotNull(source.exportPortableArchive())
        val local = WebChatBookmarkStore(FakePersistence())
        assertEquals(WebChatBookmarkImportResult.Imported(1, 0), local.importPortableArchive(old))
        assertEquals(original, local.load().bookmarks.single())
        val moved = "https://chatgpt.com/c/moved"
        assertTrue(local.updateMetadata(service, original.id, "Saved", "Work", address to moved) is WebChatBookmarkSaveResult.Saved)
        assertEquals(WebChatBookmarkImportResult.Imported(0, 1), local.importPortableArchive(old))
        assertEquals(original.copy(url = moved), local.load().bookmarks.single())
    }

    @Test
    fun oldBackupAliasesCannotResurrectRelinkedAddressInEitherOrder() {
        val source = WebChatBookmarkStore(FakePersistence())
        val original = (source.save(service, address, "Saved", "Work") as WebChatBookmarkSaveResult.Saved).bookmark
        val local = WebChatBookmarkStore(FakePersistence())
        val old = requireNotNull(source.exportPortableArchive())
        assertEquals(WebChatBookmarkImportResult.Imported(1, 0), local.importPortableArchive(old))
        val moved = "https://chatgpt.com/c/moved"
        assertTrue(local.updateMetadata(service, original.id, "Saved", "Work", address to moved) is WebChatBookmarkSaveResult.Saved)
        val entry = old.substringAfter('[').substringBeforeLast(']')
        val alias = entry.replace(original.id, "legacy-alias")
            .replace(address, "https://CHATGPT.COM.:443/c/bookmark-123")
        assertTrue(alias != entry)
        for (entries in listOf("$entry,$alias", "$alias,$entry")) {
            val archive = old.substringBefore('[') + "[" + entries + "]" + old.substringAfterLast(']')
            assertEquals(WebChatBookmarkImportResult.Imported(0, 2), local.importPortableArchive(archive))
            assertEquals(original.copy(url = moved), local.load().bookmarks.single())
        }
    }

    @Test
    fun rejectsInvalidSaveWithoutChangingStorage() {
        val persistence = FakePersistence()
        val store = WebChatBookmarkStore(persistence)
        assertTrue(store.save(service, address, "Ok", "") is WebChatBookmarkSaveResult.Saved)
        val previous = persistence.value
        assertTrue(store.save(service, address + "?auth=x", "Bad", "") is WebChatBookmarkSaveResult.Rejected)
        assertTrue(store.save(service, address, "", "") is WebChatBookmarkSaveResult.Rejected)
        assertTrue(store.save(service, address, "Ok", "folder//invalid") is WebChatBookmarkSaveResult.Rejected)
        assertEquals(previous, persistence.value)
    }

    @Test
    fun unreadableOrWriteFailedDataNeverSilentlyOverwritten() {
        val persistence = FakePersistence(value = "{bad")
        val store = WebChatBookmarkStore(persistence)
        assertFalse(store.load().readable)
        assertTrue(store.save(service, address, "New", "") is WebChatBookmarkSaveResult.Rejected)
        assertEquals("{bad", persistence.value)
        assertTrue(store.reset())
        assertTrue(store.load().readable)
        persistence.allowWrite = false
        assertTrue(store.save(service, address, "New", "") is WebChatBookmarkSaveResult.Rejected)
        assertEquals(null, persistence.value)
    }

    @Test
    fun portableBackupRoundTripsAndMergesWithoutOverwritingLocalNames() {
        val source = WebChatBookmarkStore(FakePersistence())
        assertTrue(source.save(service, address, "Exported", "Work/AI") is WebChatBookmarkSaveResult.Saved)
        val json = requireNotNull(source.exportPortableArchive())
        assertTrue(json.contains("\"version\":1"))
        assertTrue(json.contains("\"bookmarks\""))
        val local = WebChatBookmarkStore(FakePersistence())
        assertEquals(WebChatBookmarkImportResult.Imported(1, 0), local.importPortableArchive(json))
        assertEquals("Exported", local.load().bookmarks.single().title)
        assertEquals(WebChatBookmarkImportResult.Imported(0, 1), local.importPortableArchive(json))
        val sameAddress = json.replace("chatgpt.com/c/", "CHATGPT.COM.:443/c/")
        assertEquals(WebChatBookmarkImportResult.Imported(0, 1), local.importPortableArchive(sameAddress))
        assertEquals(1, local.load().bookmarks.size)
        assertTrue(local.save(service, address, "Local title", "Personal") is WebChatBookmarkSaveResult.Saved)
        assertEquals(WebChatBookmarkImportResult.Imported(0, 1), local.importPortableArchive(json))
        assertEquals("Local title", local.load().bookmarks.single().title)
    }

    @Test
    fun legacyArchiveWithEquivalentUrlsRestoresOtherBookmarks() {
        val old = FakePersistence(
            """{"version":1,"bookmarks":[
                {"id":"a","providerId":"chatgpt","url":"$address","title":"First","folder":""},
                {"id":"b","providerId":"chatgpt","url":"https://CHATGPT.COM.:443/c/bookmark-123","title":"Second","folder":"Legacy"},
                {"id":"c","providerId":"chatgpt","url":"https://chatgpt.com/c/other","title":"Other","folder":""}
            ]}"""
        )
        val backup = requireNotNull(WebChatBookmarkStore(old).exportPortableArchive())
        val restored = WebChatBookmarkStore(FakePersistence())
        assertEquals(WebChatBookmarkImportResult.Imported(2, 1), restored.importPortableArchive(backup))
        assertEquals(listOf("First", "Other"), restored.load().bookmarks.map { it.title })
    }

    @Test
    fun malformedOrUnsafeImportCannotReplaceEncryptedStorage() {
        val persistence = FakePersistence()
        val local = WebChatBookmarkStore(persistence)
        assertTrue(local.save(service, address, "Safe", "") is WebChatBookmarkSaveResult.Saved)
        val previous = persistence.value
        val backup = requireNotNull(local.exportPortableArchive())
        listOf(
            "{", backup.replace("\"version\":1", "\"version\":2"),
            backup.replace("chatgpt.com", "chatgpt.com.evil.test"),
            backup.replace("https://chatgpt.com/c/bookmark-123", "https://chatgpt.com/c/id?secret=x"),
            backup.replace("\"title\":\"Safe\"", "\"title\":\"\"")
        ).forEach { bad ->
            assertTrue(local.importPortableArchive(bad) is WebChatBookmarkImportResult.Rejected)
            assertEquals(previous, persistence.value)
        }
        val oversized = "x".repeat(WEB_BOOKMARK_BACKUP_MAX_CHARS + 1)
        assertNull(readWebChatBookmarkBackup(ByteArrayInputStream(oversized.toByteArray())))
        assertNull(readWebChatBookmarkBackup(ByteArrayInputStream(
            byteArrayOf('{'.code.toByte(), 0xC3.toByte(), '}'.code.toByte())
        )))
    }

    @Test
    fun importedRecordsCannotOverwriteUnreadableStore() {
        val source = WebChatBookmarkStore(FakePersistence())
        source.save(service, address, "Saved", "")
        val backup = requireNotNull(source.exportPortableArchive())
        val damaged = FakePersistence("{bad")
        val local = WebChatBookmarkStore(damaged)
        assertTrue(local.importPortableArchive(backup) is WebChatBookmarkImportResult.Rejected)
        assertEquals("{bad", damaged.value)
        assertNull(local.exportPortableArchive())
        assertNull(local.exportBrowserBookmarks())
    }

    @Test
    fun browserExportGroupsProvidersAndPreservesEscapedFolderPaths() {
        val persistence = FakePersistence()
        val store = WebChatBookmarkStore(persistence)
        store.save(service, address, "Research", "Work & Notes/AI")
        store.save(service, "https://chatgpt.com/c/one&two", "Café \"<A>\" & 'B'", "Work & Notes/AI/Ideas")
        store.save(service, "https://chatgpt.com/c/unfiled", "Unfiled chat", "")
        store.save(WebAiService.CLAUDE, "https://claude.ai/chat/other", "Other provider", "")
        val before = persistence.value

        assertEquals(
            """
                <!DOCTYPE NETSCAPE-Bookmark-file-1>
                <META HTTP-EQUIV="Content-Type" CONTENT="text/html; charset=UTF-8">
                <TITLE>Aistee Bookmarks</TITLE>
                <H1>Aistee Bookmarks</H1>
                <DL><p>
                    <DT><H3>ChatGPT</H3>
                    <DL><p>
                        <DT><A HREF="https://chatgpt.com/c/unfiled">Unfiled chat</A>
                        <DT><H3>Work &amp; Notes</H3>
                        <DL><p>
                            <DT><H3>AI</H3>
                            <DL><p>
                                <DT><A HREF="https://chatgpt.com/c/bookmark-123">Research</A>
                                <DT><H3>Ideas</H3>
                                <DL><p>
                                    <DT><A HREF="https://chatgpt.com/c/one&amp;two">Café &quot;&lt;A&gt;&quot; &amp; &#39;B&#39;</A>
                                </DL><p>
                            </DL><p>
                        </DL><p>
                    </DL><p>
                    <DT><H3>Claude</H3>
                    <DL><p>
                        <DT><A HREF="https://claude.ai/chat/other">Other provider</A>
                    </DL><p>
                </DL><p>
            """.trimIndent() + "\n",
            store.exportBrowserBookmarks(),
        )
        assertEquals(before, persistence.value)
    }

    @Test
    fun htmlRoundTripNeedsReviewAndMergesOnlySelectedProviderLinks() {
        val source = WebChatBookmarkStore(FakePersistence())
        val title = "Źródło <&> \"🙂\" &amp; '"
        source.save(service, address, title, "Work/Tom & Jane/Review")
        source.save(WebAiService.CLAUDE, "https://claude.ai/chat/other", "Other", "")
        val html = requireNotNull(source.exportBrowserBookmarks())
        val persistence = FakePersistence()
        val dest = WebChatBookmarkStore(persistence)
        val preview = requireNotNull(dest.previewBrowserBookmarks("\uFEFF" + html.replace("\n", "\r\n")))
        assertEquals(2, preview.candidates.size)
        assertEquals(0, preview.skipped)
        assertNull(persistence.value)
        val selected = preview.candidates.single { it.providerId == service.id }
        assertEquals(title, selected.title)
        assertEquals("Work/Tom & Jane/Review", selected.folder)
        assertTrue(dest.importBrowserBookmarks(preview, setOf("unknown")) is WebChatBookmarkImportResult.Rejected)
        assertNull(persistence.value)
        assertEquals(WebChatBookmarkImportResult.Imported(1, 0), dest.importBrowserBookmarks(preview, setOf(selected.id)))
        assertEquals(listOf(selected), dest.load().bookmarks)
        val next = requireNotNull(dest.previewBrowserBookmarks(html))
        assertEquals(1, next.skipped)
        assertEquals("", next.candidates.single().folder)
        dest.save(WebAiService.CLAUDE, "https://claude.ai/chat/other", "Saved since review", "")
        assertEquals(WebChatBookmarkImportResult.Imported(0, 1),
            dest.importBrowserBookmarks(next, setOf(next.candidates.single().id)))
        assertEquals("Saved since review", dest.load().bookmarks.last().title)
    }

    @Test
    fun browserLinksRequireExactConversationRoutesAndNeverTrustLabelsOrAttributes() {
        val rows = listOf(
            "https://chatgpt.com/c/one", "https://CHATGPT.com:443/c/one",
            "https://claude.ai/chat/two", "https://gemini.google.com/app/three",
            "https://chat.deepseek.com/a/chat/s/four", "https://chatgpt.com/api/key",
            "https://test.chatgpt.com/c/subdomain", "https://claude.ai/chat/token?secret=1",
            "https://claude.ai/chat/path#private", "https://chatgpt.com/c/a%2Fb",
            "javascript:alert(1)", "file:///data", "https://user@chatgpt.com/c/one",
            "https://www.kimi.com/chat/unknown", "https://chatgpt.com/c/form/login",
            "http://chatgpt.com/c/no", "https://chatgpt.com/c/.", "https://chatgpt.com:8443/c/no",
        )
        val html = buildString {
            appendLine("<!DOCTYPE NETSCAPE-Bookmark-file-1>")
            appendLine("<H1>Bookmarks</H1>")
            appendLine("<DL><p>")
            appendLine("<DT><H3 ADD_DATE=\"123\">Claude</H3>")
            appendLine("<DL><p>")
            rows.forEach { appendLine("""<DT><A HREF="$it" ADD_DATE="0" ICON="data:image/x">Link</A>""") }
            appendLine("""<DT><A HREF="https://chatgpt.com/c/hostile"><img src="x"></A>""")
            appendLine("</DL><p>")
            appendLine("</DL><p>")
        }
        val store = WebChatBookmarkStore(FakePersistence())
        val preview = requireNotNull(store.previewBrowserBookmarks(html))
        assertEquals(listOf("chatgpt", "claude", "gemini", "deepseek"), preview.candidates.map { it.providerId })
        assertTrue(preview.candidates.all { it.folder == "Claude" })
        assertEquals(rows.size + 1 - 4, preview.skipped)
        assertEquals(0, store.load().bookmarks.size)
    }

    @Test
    fun brokenHtmlAndStorageChangesNeverPartiallyWrite() {
        val persistence = FakePersistence()
        val store = WebChatBookmarkStore(persistence)
        val html = """
            <!DOCTYPE NETSCAPE-Bookmark-file-1>
            <DL><p>
            <DT><A HREF="$address">Imported</A>
            </DL><p>
        """.trimIndent()
        assertNull(store.previewBrowserBookmarks(html.substringAfter('\n')))
        assertNull(store.previewBrowserBookmarks(html.substringBeforeLast('\n')))
        assertNull(store.previewBrowserBookmarks(html.replace("<DT>", "<script>\n<DT>")))
        assertNull(store.previewBrowserBookmarks(html + "\n</DL>"))
        assertNull(store.previewBrowserBookmarks(html.replace("<DT>", "<DT><H3>Broken</H3>\n<DT>")))
        val review = requireNotNull(store.previewBrowserBookmarks(html))
        val ids = setOf(review.candidates.single().id)
        persistence.allowWrite = false
        assertTrue(store.importBrowserBookmarks(review, ids) is WebChatBookmarkImportResult.Rejected)
        assertNull(persistence.value)
        persistence.value = "{bad"
        persistence.allowWrite = true
        assertNull(store.previewBrowserBookmarks(html))
        assertTrue(store.importBrowserBookmarks(review, ids) is WebChatBookmarkImportResult.Rejected)
        assertEquals("{bad", persistence.value)
    }

    private class FakePersistence(
        var value: String? = null,
        var allowWrite: Boolean = true,
    ) : WebChatBookmarkPersistence {
        override fun read(): String? = value
        override fun hasStoredData(): Boolean = value != null
        override fun write(value: String): Boolean {
            if (!allowWrite) return false
            this.value = value
            return true
        }
        override fun clear(): Boolean {
            value = null
            return true
        }
    }
}
