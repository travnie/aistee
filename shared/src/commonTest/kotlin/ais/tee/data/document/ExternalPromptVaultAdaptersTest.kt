package ais.tee.data.document

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExternalPromptVaultAdaptersTest {
    @Test
    fun envelopeAdapterMapsTitleAndContentVariantsInOrder() {
        val raw = """
            {"version": 1, "exportedAt": "2026-11-25T00:00:00.000Z", "prompts": [
              {"id": "a", "title": "Review", "content": "Review this diff", "tags": ["code"], "createdAt": 1},
              {"name": "Summary", "text": "Summarize", "category": "Work"},
              {"title": "Prompt field", "prompt": "Explain"}
            ]}
        """.trimIndent()
        val import = requireNotNull(ExternalPromptVaultAdapters.decode(raw))
        assertEquals("prompt-list-envelope", import.adapterId)
        assertEquals(0, import.skipped)
        assertEquals(listOf("Review", "Summary", "Prompt field"), import.prompts.map { it.title })
        assertEquals(listOf("Review this diff", "Summarize", "Explain"), import.prompts.map { it.text })
        assertTrue(import.prompts.all { it.prompt.version == 1 })
        assertEquals(listOf(null, "Work", null), import.prompts.map { it.folder })
        assertEquals(listOf(1, 0, 0), import.prompts.map { it.tagCount })
    }

    @Test
    fun folderAndTagMetadataIsBoundedAndSanitized() {
        val raw = """{"prompts": [
          {"title": "A", "content": "a", "folder": "  Work\n/Research  ", "tags": ["x", "y", 3, "${"z".repeat(50)}"]},
          {"title": "B", "content": "b", "category": "${"c".repeat(200)}", "tag": "solo"}
        ]}"""
        val import = requireNotNull(ExternalPromptVaultAdapters.decode(raw))
        assertEquals(listOf("Work /Research", "c".repeat(80)), import.prompts.map { it.folder })
        assertEquals(listOf(2, 1), import.prompts.map { it.tagCount })
    }

    @Test
    fun folderTruncationNeverSplitsASurrogatePair() {
        val raw = """{"prompts": [
          {"title": "A", "content": "a", "folder": "${"😀".repeat(41)}"}
        ]}"""
        val import = requireNotNull(ExternalPromptVaultAdapters.decode(raw))
        val folder = import.prompts.single().folder
        assertNotNull(folder)
        assertEquals("😀".repeat(40), folder)
    }

    @Test
    fun importPlanMapsFoldersAndCountsTagsWithACap() {
        val prompts = List(60) { index ->
            ExternalVaultPrompt(
                PortablePrompt.fromLibrary("P$index", "t$index"),
                folder = if (index % 2 == 0) "folder-${index / 2}" else null,
                tagCount = 1,
            )
        }
        val plan = ExternalImportPlan.plan(prompts)
        assertEquals(30, plan.foldersMapped)
        assertEquals(60, plan.tagsDropped)
        assertEquals(30, plan.toDefault.size)
        assertEquals(30, plan.byFolder.sumOf { it.second.size })
        assertEquals(60, plan.byFolder.sumOf { it.second.size } + plan.toDefault.size)

        val allFolders = List(60) { index ->
            ExternalVaultPrompt(PortablePrompt.fromLibrary("P$index", "t$index"), folder = "f$index", tagCount = 0)
        }
        val capped = ExternalImportPlan.plan(allFolders)
        assertEquals(ExternalImportPlan.MAX_FOLDERS, capped.foldersMapped)
        assertEquals(10, capped.toDefault.size)
    }

    @Test
    fun bareArrayAdapterImportsPromptObjects() {
        val raw = """[{"title": "One", "content": "first"}, {"name": "Two", "prompt": "second"}]"""
        val import = requireNotNull(ExternalPromptVaultAdapters.decode(raw))
        assertEquals("bare-prompt-array", import.adapterId)
        assertEquals(listOf("One" to "first", "Two" to "second"), import.prompts.map { it.title to it.text })
    }

    @Test
    fun invalidEntriesAreDroppedAndCounted() {
        val raw = """{"prompts": [
          {"title": "Good", "content": "text"},
          {"title": "", "content": "text"},
          {"title": "tab\there", "content": "text"},
          {"title": "No text"},
          {"content": "no title"},
          "not an object",
          {"title": 7, "content": "non-string title"}
        ]}"""
        val import = requireNotNull(ExternalPromptVaultAdapters.decode(raw))
        assertEquals(listOf("Good"), import.prompts.map { it.title })
        assertEquals(6, import.skipped)
    }

    @Test
    fun paddedExternalTitlesAreTrimmedBeforeValidation() {
        val raw = """{"prompts": [{"title": "  padded  ", "content": "text"}]}"""
        val import = requireNotNull(ExternalPromptVaultAdapters.decode(raw))
        assertEquals(listOf("padded"), import.prompts.map { it.title })
        assertEquals(0, import.skipped)
    }

    @Test
    fun recognizedShapeWithOnlyInvalidEntriesStillReportsTheRejectedCount() {
        val raw = """[{"title": " ", "content": " "}, {"content": "no title"}]"""
        val import = requireNotNull(ExternalPromptVaultAdapters.decode(raw))
        assertTrue(import.prompts.isEmpty())
        assertEquals(2, import.skipped)
    }

    @Test
    fun anOversizedEntryIsDroppedWithoutAbortingLaterValidEntries() {
        // 3 MiB of 3-byte characters: under the file code-unit cap, over the 8 MiB UTF-8 entry cap.
        val big = "€".repeat(3 * 1024 * 1024)
        val raw = """{"prompts": [{"title": "Huge", "content": "$big"}, {"title": "Small", "content": "ok"}]}"""
        val import = requireNotNull(ExternalPromptVaultAdapters.decode(raw))
        assertEquals(listOf("Small"), import.prompts.map { it.title })
        assertEquals(1, import.skipped)
    }

    @Test
    fun entriesBeyondTheBackupLimitAreSkippedNotImported() {
        val entries = List(PortablePromptBackup.MAX_PROMPTS + 3) { index ->
            """{"title": "P$index", "content": "t"}"""
        }
        val raw = """{"prompts": [${entries.joinToString(",")}]}"""
        val import = requireNotNull(ExternalPromptVaultAdapters.decode(raw))
        assertEquals(PortablePromptBackup.MAX_PROMPTS, import.prompts.size)
        assertEquals(3, import.skipped)
        assertEquals("P0", import.prompts.first().title)
        assertEquals("P${PortablePromptBackup.MAX_PROMPTS - 1}", import.prompts.last().title)
    }

    @Test
    fun aisteeFormatsAndUnrelatedJsonAreNeverReinterpreted() {
        val single = requireNotNull(PortablePrompt.fromLibrary("One", "1").toDocument(4_096)).text
        assertNull(ExternalPromptVaultAdapters.decode(single))
        val backup = requireNotNull(
            PortablePromptBackup.of(listOf(PortablePrompt.fromLibrary("One", "1"))).toDocument(4_096)
        ).text
        assertNull(ExternalPromptVaultAdapters.decode(backup))
        val wrongVersion = backup.replace("\"version\":1", "\"version\":2")
        assertNull(ExternalPromptVaultAdapters.decode(wrongVersion))
        assertNull(ExternalPromptVaultAdapters.decode("""{"kind": "${PortablePromptBackup.KIND}", "prompts": [{"title": "T", "text": "x"}]}"""))
        assertNull(ExternalPromptVaultAdapters.decode("""{"messages": [{"role": "user", "text": "hi"}]}"""))
        assertNull(ExternalPromptVaultAdapters.decode("""{"prompts": "nope"}"""))
        assertNull(ExternalPromptVaultAdapters.decode("""{"prompts": []}"""))
        assertNull(ExternalPromptVaultAdapters.decode("not json"))
        val stringsOnly = assertNotNull(ExternalPromptVaultAdapters.decode("""["just strings"]"""))
        assertTrue(stringsOnly.prompts.isEmpty())
        assertEquals(1, stringsOnly.skipped)
    }

    @Test
    fun unquotedWordsRejectTheWholeFile() {
        val kind = PortablePromptBackup.KIND
        assertNull(ExternalPromptVaultAdapters.decode("""{"kind": $kind, "prompts": [{"title": "T", "text": "x"}]}"""))
        assertNull(ExternalPromptVaultAdapters.decode("""{"junk": foo, "prompts": [{"title": "T", "text": "x"}]}"""))
        assertNull(ExternalPromptVaultAdapters.decode("""[{"title": "T", "text": "x", "meta": {"n": [NaN]}}]"""))
    }

    @Test
    fun jsonLiteralsInIgnoredMetadataStayAccepted() {
        val raw = """{"count": -1.5e+3, "zero": 0, "flags": [true, false, null], "prompts": [{"title": "T", "text": "x"}]}"""
        val import = requireNotNull(ExternalPromptVaultAdapters.decode(raw))
        assertEquals(listOf("T"), import.prompts.map { it.title })
    }

    @Test
    fun blankValuesDoNotShadowFallbackKeys() {
        val raw = """[{"title": " ", "name": "Named", "content": "", "text": "body"}]"""
        val import = requireNotNull(ExternalPromptVaultAdapters.decode(raw))
        assertEquals(listOf("Named" to "body"), import.prompts.map { it.title to it.text })
        assertEquals(0, import.skipped)
    }

    @Test
    fun oversizedFilesAreRejected() {
        val raw = "[{\"title\": \"Big\", \"content\": \"" + "x".repeat(8 * 1024 * 1024) + "\"}]"
        assertNull(ExternalPromptVaultAdapters.decode(raw))
    }

    @Test
    fun deeplyNestedIgnoredMetadataIsRejectedBeforeParsing() {
        fun vault(nesting: Int): String =
            """{"prompts":[{"title":"T","content":"ok"}],"metadata":""" +
                "[".repeat(nesting) + "null" + "]".repeat(nesting) + "}"
        assertNotNull(ExternalPromptVaultAdapters.decode(vault(63)))
        assertNull(ExternalPromptVaultAdapters.decode(vault(64)))
        assertNull(ExternalPromptVaultAdapters.decode(vault(50_000)))
    }

    @Test
    fun bracketsAndEscapedQuotesInsidePromptDoNotCountAsNesting() {
        val body = "[".repeat(100) + "\"\\\"{}" + "]".repeat(100)
        val prompt = PortablePrompt.fromLibrary("T", body)
        val raw = assertNotNull(ExternalPromptVaultAdapters.encode(listOf(prompt), "bare-prompt-array", 4096)).text
        assertEquals(body, assertNotNull(ExternalPromptVaultAdapters.decode(raw)).prompts.single().text)
        assertNull(ExternalPromptVaultAdapters.decode("""{"prompts":[{"title":"T","content":"ok"}]}]"""))
    }

    @Test
    fun unicodeAndEscapesSurviveTheMapping() {
        val raw = """{"prompts": [{"title": "Żółć", "content": "line1\nline2 \"quoted\""}]}"""
        val import = assertNotNull(ExternalPromptVaultAdapters.decode(raw))
        assertEquals("Żółć" to "line1\nline2 \"quoted\"", import.prompts.single().let { it.title to it.text })
    }

    @Test
    fun unpairedSurrogatesAreRejectedButValidSupplementaryCharsSurvive() {
        val raw = """{"prompts": [
          {"title": "Bad body", "content": "\uD800"},
          {"title": "Bad \uDFFF title", "content": "ok"},
          {"title": "Emoji", "content": "🙂 works"}
        ]}"""
        val import = requireNotNull(ExternalPromptVaultAdapters.decode(raw))
        assertEquals(listOf("Emoji"), import.prompts.map { it.title })
        assertEquals("🙂 works", import.prompts.single().text)
        assertEquals(2, import.skipped)
    }

    @Test
    fun externalExportRoundTripsAllShapesWithoutMetadata() {
        val prompts = listOf(
            PortablePrompt.fromLibrary("Żółć", "line 1\n\"quoted\" 🙂"),
            PortablePrompt.fromLibrary("Other", "  keep whitespace  "),
        )
        for (adapter in ExternalPromptVaultAdapters.adapters) {
            val document = assertNotNull(ExternalPromptVaultAdapters.encode(prompts, adapter.id, 4_096))
            val imported = assertNotNull(ExternalPromptVaultAdapters.decode(document.text))
            assertEquals(adapter.id, imported.adapterId)
            assertEquals(0, imported.skipped)
            assertEquals(prompts.map { it.title to it.text }, imported.prompts.map { it.title to it.text })
            assertNull(PortablePromptBackup.decode(document.text))
            assertEquals(document.text, ExternalPromptVaultAdapters.encode(prompts, adapter.id, 4_096)?.text)
            val root = Json.parseToJsonElement(document.text)
            if (adapter.id == "gemini-voyager.prompts.v1") {
                assertEquals(Json.parseToJsonElement("""
                    {"format":"gemini-voyager.prompts.v1","items":[
                        {"name":"Żółć","text":"line 1\n\"quoted\" 🙂"},
                        {"name":"Other","text":"  keep whitespace  "}
                    ]}
                """), root)
            } else {
                val entries = if (adapter.id == "prompt-list-envelope") {
                    val envelope = root as JsonObject
                    assertEquals(setOf("prompts"), envelope.keys)
                    envelope["prompts"] as JsonArray
                } else root as JsonArray
                entries.forEach { assertEquals(setOf("title", "content"), (it as JsonObject).keys) }
            }
        }
    }

    @Test
    fun voyagerAndClaudeNexusUseNamesOrFirstNonBlankLineAndNeverImportSyncFields() {
        val longLine = "a".repeat(59) + "🙂"
        val raw = """
            {"format":"gemini-voyager.prompts.v1","exportedAt":"2026-03-10T00:00:00Z","items":[
                {"name":"  Review  ","text":"Topic\nDetails","tags":["code"],"createdAt":42,"id":"private","folder":"ignored"},
                {"text":"\n  $longLine\nBody","tags":[],"id":"id","createdAt":1},
                {"text":"  First line\r\nrest  ","name":" "},
                {"text":" "},{"content":"unsupported","title":"wrong key"},{"text":3},{"text":"\uD800"}
            ]}
        """.trimIndent()
        val result = assertNotNull(ExternalPromptVaultAdapters.decode(raw))
        assertEquals("gemini-voyager.prompts.v1", result.adapterId)
        assertEquals(4, result.skipped)
        assertEquals(listOf("Review", "a".repeat(59), "First line"), result.prompts.map { it.title })
        assertEquals(listOf("Topic\nDetails", "\n  $longLine\nBody", "  First line\r\nrest  "),
            result.prompts.map { it.text })
        assertTrue(result.prompts.all { it.folder == null })
        assertEquals(1, result.prompts.sumOf { it.tagCount })
    }

    @Test
    fun voyagerRequiresExactFormatAndCannotMasqueradeAsAisteeOrAGenericList() {
        val items = """"items":[{"text":"Example"}]"""
        val format = """"format":"gemini-voyager.prompts.v1""""
        val other = """"prompts":[{"title":"T","content":"Body"}]"""
        assertNull(ExternalPromptVaultAdapters.decode("{$items}"))
        assertNull(ExternalPromptVaultAdapters.decode("{$format,$other}"))
        assertNull(ExternalPromptVaultAdapters.decode("""{"format":"gemini-voyager.prompts.v2",$items,$other}"""))
        assertNull(ExternalPromptVaultAdapters.decode("""{"kind":"aistee-prompt-vault",$format,$items}"""))
    }

    @Test
    fun externalExportRejectsInvalidAndOversizedInputs() {
        val id = "bare-prompt-array"
        val prompts = listOf(PortablePrompt.fromLibrary("T", "€\n"))
        val raw = assertNotNull(ExternalPromptVaultAdapters.encode(prompts, id, 4_096)).text
        val bytes = raw.encodeToByteArray().size
        assertNotNull(ExternalPromptVaultAdapters.encode(prompts, id, bytes))
        assertNull(ExternalPromptVaultAdapters.encode(prompts, id, bytes - 1))
        assertNull(ExternalPromptVaultAdapters.encode(prompts, "unknown", 4_096))
        assertNull(ExternalPromptVaultAdapters.encode(emptyList(), id, 4_096))
        assertNull(ExternalPromptVaultAdapters.encode(List(501) { prompts.single() }, id, 1_000_000))
        assertNull(ExternalPromptVaultAdapters.encode(listOf(PortablePrompt.fromLibrary("", "body")), id, 4_096))
        assertNull(ExternalPromptVaultAdapters.encode(listOf(PortablePrompt.fromLibrary("T", "\uD800")), id, 4_096))
    }

    @Test
    fun escapedBytesAndEnvelopeOverheadAreBounded() {
        val prompts = listOf(
            PortablePrompt.fromLibrary("T", "\u0000\n\t\"\\€🙂"),
            PortablePrompt.fromLibrary("X", "text"),
        )
        for (adapter in ExternalPromptVaultAdapters.adapters) {
            val raw = assertNotNull(ExternalPromptVaultAdapters.encode(prompts, adapter.id, 4096)).text
            val size = raw.encodeToByteArray().size
            assertNotNull(ExternalPromptVaultAdapters.encode(prompts, adapter.id, size))
            assertNull(ExternalPromptVaultAdapters.encode(prompts, adapter.id, size - 1))
        }
        val huge = PortablePrompt.fromLibrary("T", "\u0000".repeat(2 * 1024 * 1024))
        assertNull(ExternalPromptVaultAdapters.encode(listOf(huge), "bare-prompt-array", 8 * 1024 * 1024))
    }

    @Test
    fun adapterRegistryIsOrderedAndLabeled() {
        assertEquals(listOf("prompt-list-envelope", "bare-prompt-array", "gemini-voyager.prompts.v1"),
            ExternalPromptVaultAdapters.adapters.map { it.id })
        assertTrue(ExternalPromptVaultAdapters.adapters.all { it.label.isNotBlank() })
    }
}
