package ais.tee.data.skills

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StudioPackageImportTest {
    private val source = AgentSkillDraftFactory.create("helper", "Helps when asked", "# Instructions\nHelp.")
    private val files = mapOf(
        "skills/helper/references/guide.md" to byteArrayOf(1, 2, 3),
        "assets/example.bin" to byteArrayOf(0, -1, 5),
        "README.md" to "# Example".encodeToByteArray(),
        "LICENSE" to "Example license".encodeToByteArray(),
    )
    private val server = StudioMcpServer("docs", "https://docs.example.org/mcp")
    private val draft = StudioPackageBuilder.createPlugin(
        "helper-kit", "Description", listOf(source), listOf(server),
        StudioPackageMetadata("1.2.3", "Helper Kit", "Team", "MIT", "https://example.org/"),
        files
    )

    private fun entries(packageFiles: StudioPackageFiles): Map<String, ByteArray> =
        packageFiles.files.mapValues { it.value.encodeToByteArray() } + packageFiles.attachments

    @Test
    fun roundTripsEveryExportFormatAndPreservesBytes() {
        for (host in StudioPackageHost.entries) {
            val exported = StudioPackageAdapters.forHost(draft, host)
            val imported = StudioPackageImport.parse(entries(exported))
            assertEquals("helper-kit", imported.name)
            assertEquals("Description", imported.description)
            assertEquals("1.2.3", imported.metadata.version)
            assertEquals("Helper Kit", imported.metadata.displayName)
            assertEquals("Team", imported.metadata.author)
            assertEquals("MIT", imported.metadata.license)
            assertEquals("https://example.org/", imported.metadata.homepage)
            assertEquals(mapOf("helper" to source), imported.skills)
            assertEquals(listOf(server), imported.servers)
            assertEquals(files.keys, imported.attachments.keys)
            files.forEach { (path, data) -> assertContentEquals(data, imported.attachments.getValue(path)) }
            val rebuilt = StudioPackageBuilder.createPlugin(imported.name, imported.description,
                imported.skills.values.toList(), imported.servers, imported.metadata, imported.attachments)
            assertEquals(exported.files, StudioPackageAdapters.forHost(rebuilt, host).files)
        }
    }

    @Test
    fun roundTripsSkillOnlyAndMcpOnlyAcrossHosts() {
        val skillOnly = StudioPackageBuilder.createPlugin("helper", "Help", listOf(source))
        val mcpOnly = StudioPackageBuilder.createPlugin("docs", "Docs", emptyList(), listOf(server))
        for (host in StudioPackageHost.entries) {
            assertEquals(listOf(source), StudioPackageImport.parse(entries(
                StudioPackageAdapters.forHost(skillOnly, host))).skills.values.toList())
            assertEquals(listOf(server), StudioPackageImport.parse(entries(
                StudioPackageAdapters.forHost(mcpOnly, host))).servers)
        }
        // Native Gemini MCP-only extension is a single inline manifest.
        val gemini = StudioPackageAdapters.forHost(mcpOnly, StudioPackageHost.GEMINI_CLI)
        assertEquals(listOf(server), StudioPackageImport.parse(entries(gemini) - setOf("plugin.json", "mcp.json")).servers)
    }

    @Test
    fun acceptsCompatibleNativeOnlyLayoutsAndRejectsCredentialFields() {
        val native = StudioPackageAdapters.forHost(draft, StudioPackageHost.CLAUDE_CODE)
        val nativeEntries = entries(native) - setOf("plugin.json", "mcp.json")
        val imported = StudioPackageImport.parse(nativeEntries)
        assertEquals(StudioPackageHost.CLAUDE_CODE, imported.host)
        assertEquals(listOf(server), imported.servers)
        assertEquals("", imported.metadata.displayName)
        val credentialConfig = """{"mcpServers":{"docs":{"type":"http","url":"https://docs.example.org/mcp","headers":{"Authorization":"Bearer secret"}}}}"""
        val error = assertFailsWith<StudioPackageImportException> {
            StudioPackageImport.parse(nativeEntries + (".mcp.json" to credentialConfig.encodeToByteArray()))
        }
        assertFalse(error.message.orEmpty().contains("secret"))
    }

    @Test
    fun rejectsUnknownFilesUnknownFieldsAndConflictingOverlays() {
        val original = entries(draft)
        assertFailsWith<StudioPackageImportException> {
            StudioPackageImport.parse(original + ("hooks.json" to "{}".encodeToByteArray()))
        }
        val duplicate = draft.files.getValue("plugin.json").dropLast(1) + ",\"name\":\"helper-kit\"}"
        assertFailsWith<StudioPackageImportException> {
            StudioPackageImport.parse(original + ("plugin.json" to duplicate.encodeToByteArray()))
        }
        val manifest = draft.files.getValue("plugin.json").dropLast(1) + ",\"unrepresentable\":true}"
        assertFailsWith<StudioPackageImportException> {
            StudioPackageImport.parse(original + ("plugin.json" to manifest.encodeToByteArray()))
        }
        val overlay = StudioPackageAdapters.forHost(draft, StudioPackageHost.CODEX)
        val altered = overlay.files.getValue(".mcp.json").replace("docs.example.org", "different.example.org")
        assertFailsWith<StudioPackageImportException> {
            StudioPackageImport.parse(entries(overlay) + (".mcp.json" to altered.encodeToByteArray()))
        }
        assertFailsWith<StudioPackageImportException> {
            StudioPackageImport.parse(original - "skills/helper/SKILL.md" +
                ("skills/other/SKILL.md" to source.encodeToByteArray()))
        }
    }

    @Test
    fun rejectsMissingOrInvalidMcpServerObjectAndIconWithSpecificErrors() {
        val original = entries(draft)
        for (config in listOf("{}", """{"mcpServers":null}""", """{"mcpServers":[]}""")) {
            val error = assertFailsWith<StudioPackageImportException> {
                StudioPackageImport.parse(original + ("mcp.json" to config.encodeToByteArray()))
            }
            assertEquals("MCP configuration must contain an mcpServers object.", error.message)
        }
        val iconError = assertFailsWith<StudioPackageImportException> {
            StudioPackageImport.parse(original + (STUDIO_ICON_PATH to byteArrayOf(1, 2, 3)))
        }
        assertEquals("Plugin icon must be an intact square PNG, 128–2048 pixels.", iconError.message)
    }

    @Test
    fun importNeverDropsIncompatibleMetadataOrSecrets() {
        val native = StudioPackageAdapters.forHost(draft, StudioPackageHost.CURSOR)
        val text = native.files.getValue("mcp.json")
        val malformed = text.replace("https://docs.example.org/mcp", "https://docs.example.org/mcp?token=secret")
        val error = assertFailsWith<StudioPackageImportException> {
            StudioPackageImport.parse(entries(native) + ("mcp.json" to malformed.encodeToByteArray()))
        }
        assertFalse(error.toString().contains("secret"))
        assertTrue(error.message!!.isNotBlank())
    }
}
