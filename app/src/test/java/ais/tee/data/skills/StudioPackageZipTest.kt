package ais.tee.data.skills

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class StudioPackageZipTest {
    @Test
    fun createsZipWithPortablePackageAndOriginalSkill() {
        val source = ais.tee.data.skills.AgentSkillDraftFactory.create(
            "helper", "When asked", "# Instructions\nExplain.")
        val draft = StudioPackageBuilder.createPlugin("sample-plugin", "Description", listOf(source))
        val output = ByteArrayOutputStream()
        StudioPackageZip.write(output, draft)
        val entries = linkedMapOf<String, String>()
        ZipInputStream(ByteArrayInputStream(output.toByteArray())).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                entries[entry.name] = zip.readBytes().decodeToString()
            }
        }
        assertEquals(setOf("plugin.json", "skills/helper/SKILL.md"), entries.keys)
        assertEquals(source, entries.getValue("skills/helper/SKILL.md"))
    }

    @Test
    fun codexZipContainsBothLayoutsWithRootRelativePaths() {
        val draft = StudioPackageBuilder.createPlugin(
            "docs", "Docs", emptyList(), listOf(StudioMcpServer("docs", "https://docs.example.org/mcp"))
        )
        val converted = StudioPackageAdapters.forHost(draft, StudioPackageHost.CODEX)
        val output = ByteArrayOutputStream()
        StudioPackageZip.write(output, converted)
        val entries = linkedMapOf<String, String>()
        ZipInputStream(ByteArrayInputStream(output.toByteArray())).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                entries[entry.name] = zip.readBytes().decodeToString()
            }
        }
        assertEquals(setOf("plugin.json", "mcp.json", ".codex-plugin/plugin.json", ".mcp.json"), entries.keys)
        assertEquals(converted.files, entries)
    }

    @Test
    fun refusesTraversalInExportSource() {
        assertThrows(IllegalArgumentException::class.java) {
            StudioPackageZip.write(
                ByteArrayOutputStream(),
                StudioPackageFiles("bad", mapOf("plugin.json" to "{}", "../outside" to "bad"))
            )
        }
    }
    @Test
    fun writesBinaryAttachmentsWithoutTextConversion() {
        val source = AgentSkillDraftFactory.create("helper", "When asked", "# Instructions\nExplain.")
        val path = "skills/helper/assets/data.bin"
        val bytes = byteArrayOf(0, -1, 127, 32)
        val draft = StudioPackageBuilder.createPlugin("sample", "Description", listOf(source),
            attachments = mapOf(path to bytes))
        val output = ByteArrayOutputStream()
        StudioPackageZip.write(output, StudioPackageAdapters.forHost(draft, StudioPackageHost.CURSOR))
        val entries = linkedMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(output.toByteArray())).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                entries[entry.name] = zip.readBytes()
            }
        }
        assertEquals(setOf(".cursor-plugin/plugin.json", "skills/helper/SKILL.md", path), entries.keys)
        org.junit.Assert.assertArrayEquals(bytes, entries.getValue(path))
    }

    @Test
    fun rejectsFileDirectoryConflicts() {
        assertThrows(IllegalArgumentException::class.java) {
            StudioPackageZip.write(ByteArrayOutputStream(), StudioPackageFiles("bad",
                mapOf("plugin.json" to "{}", "assets/dir" to "bad"),
                mapOf("assets/DIR/file" to byteArrayOf(1))))
        }
    }
    @Test
    fun importsExportedZipAcrossFormatsAndWrappedRepositoryFolder() {
        val source = AgentSkillDraftFactory.create("helper", "When asked", "# Instructions\nExplain.")
        val path = "skills/helper/references/data.bin"
        val bytes = byteArrayOf(0, -1, 127, 32)
        val draft = StudioPackageBuilder.createPlugin("sample", "Description", listOf(source),
            listOf(StudioMcpServer("docs", "https://docs.example.org/mcp")),
            attachments = mapOf(path to bytes))
        for (host in StudioPackageHost.entries) {
            val exported = StudioPackageAdapters.forHost(draft, host)
            val out = ByteArrayOutputStream()
            StudioPackageZip.write(out, exported)
            val imported = StudioPackageZip.read(ByteArrayInputStream(out.toByteArray()))
            assertEquals(source, imported.skills.getValue("helper"))
            org.junit.Assert.assertArrayEquals(bytes, imported.attachments.getValue(path))
            val wrapped = archive((exported.files.mapValues { it.value.encodeToByteArray() } + exported.attachments)
                .mapKeys { "sample-main/" + it.key })
            assertEquals(source, StudioPackageZip.read(ByteArrayInputStream(wrapped)).skills.getValue("helper"))
        }
    }

    @Test
    fun rejectsUnsafeDuplicateConflictingAndOversizedArchives() {
        val source = AgentSkillDraftFactory.create("helper", "When asked", "# Instructions\nExplain.")
        val draft = StudioPackageBuilder.createPlugin("sample", "Description", listOf(source))
        val files = draft.files.mapValues { it.value.encodeToByteArray() }
        for (extra in listOf(
            mapOf("../outside" to byteArrayOf(1)),
            mapOf("assets/File.bin" to byteArrayOf(1), "assets/file.bin" to byteArrayOf(2)),
            mapOf("assets/dir" to byteArrayOf(1), "assets/DIR/file" to byteArrayOf(2)),
            mapOf("assets/too-big.bin" to ByteArray(8_388_609))
        )) {
            assertThrows(StudioPackageImportException::class.java) {
                StudioPackageZip.read(ByteArrayInputStream(archive(files + extra)))
            }
        }
    }

    @Test
    fun enforcesRelativePathLimitAfterUnwrapping() {
        val source = AgentSkillDraftFactory.create("helper", "When asked", "# Instructions\nExplain.")
        val draft = StudioPackageBuilder.createPlugin("sample", "Description", listOf(source))
        val files = draft.files.mapValues { it.value.encodeToByteArray() }
        val path = "assets/" + "a".repeat(100) + "/" + "b".repeat(100) + "/" + "c".repeat(31)
        assertEquals(STUDIO_PACKAGE_MAX_PATH_CHARS, path.length)
        val root = "r".repeat(120)
        val wrapped = (files + (path to byteArrayOf(1))).mapKeys { "$root/" + it.key }
        assertEquals(1, StudioPackageZip.read(ByteArrayInputStream(archive(wrapped))).attachments.getValue(path).size)
        val oversized = (files + ((path + "d") to byteArrayOf(1))).mapKeys { "$root/" + it.key }
        val error = assertThrows(StudioPackageImportException::class.java) {
            StudioPackageZip.read(ByteArrayInputStream(archive(oversized)))
        }
        assertEquals("Plugin package path exceeds the $STUDIO_PACKAGE_MAX_PATH_CHARS-character limit.", error.message)
    }

    @Test
    fun rejectsTruncatedLocalHeaderAndMissingCentralDirectory() {
        val source = AgentSkillDraftFactory.create("helper", "When asked", "# Instructions\nExplain.")
        val draft = StudioPackageBuilder.createPlugin("sample", "Description", listOf(source))
        val files = draft.files.mapValues { it.value.encodeToByteArray() } +
            ("assets/example.bin" to byteArrayOf(1, 2, 3))
        val full = archive(files)
        assertEquals(3, StudioPackageZip.read(ByteArrayInputStream(full)).attachments.getValue("assets/example.bin").size)
        val headers = (0..full.size - 4).filter { i ->
            full[i] == 0x50.toByte() && full[i + 1] == 0x4b.toByte() &&
                full[i + 2] == 3.toByte() && full[i + 3] == 4.toByte()
        }
        assertEquals(3, headers.size)
        val central = (0..full.size - 4).first { i ->
            full[i] == 0x50.toByte() && full[i + 1] == 0x4b.toByte() &&
                full[i + 2] == 1.toByte() && full[i + 3] == 2.toByte()
        }
        for (invalid in listOf(full.copyOf(headers.last() + 10), full.copyOf(central), full.copyOf(full.size - 1))) {
            assertThrows(StudioPackageImportException::class.java) {
                StudioPackageZip.read(ByteArrayInputStream(invalid))
            }
        }
    }

    private fun archive(files: Map<String, ByteArray>): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            files.forEach { (path, data) ->
                zip.putNextEntry(ZipEntry(path))
                zip.write(data)
                zip.closeEntry()
            }
        }
        return output.toByteArray()
    }

}
