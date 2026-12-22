package ais.tee.data.skills

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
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
}
