package ais.tee.data.skills

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class StudioPackageAdaptersTest {
    private val skill = AgentSkillDraftFactory.create(
        "helper", "Help with requests", "# Instructions\nHelp the user."
    )

    @Test
    fun claudeAdapterKeepsOneCanonicalPluginAndOriginalSkill() {
        val portable = StudioPackageBuilder.createPlugin("helper-kit", "A useful helper", listOf(skill))
        val derived = StudioPackageAdapters.forHost(portable, StudioPackageHost.CLAUDE_CODE)
        assertEquals(
            setOf("plugin.json", "skills/helper/SKILL.md", ".claude-plugin/plugin.json"),
            derived.files.keys
        )
        assertEquals(skill, derived.files.getValue("skills/helper/SKILL.md"))
        val claude = Json.parseToJsonElement(
            derived.files.getValue(".claude-plugin/plugin.json")
        ).jsonObject
        assertEquals("helper-kit", claude.getValue("name").jsonPrimitive.content)
        assertEquals("A useful helper", claude.getValue("description").jsonPrimitive.content)
        assertEquals(2, portable.files.size)
        assertEquals(portable, StudioPackageAdapters.forHost(portable, StudioPackageHost.PORTABLE))
    }

    @Test
    fun transformsExistingMcpMetadataWithoutChangingPortableSource() {
        val portable = StudioPackageBuilder.createPlugin("docs", "Docs", listOf(skill))
         // Use real canonical metadata, but do not depend on the MCP editor's branch.
        val mcp = """{"mcpServers":{"readApi":{"type":"streamable-http","url":"https://docs.example.org/mcp"}}}"""
        val actual = StudioPackageFiles(portable.name, portable.files + ("mcp.json" to mcp))
        val converted = StudioPackageAdapters.forHost(actual, StudioPackageHost.CLAUDE_CODE)
        val server = Json.parseToJsonElement(converted.files.getValue(".mcp.json"))
            .jsonObject.getValue("mcpServers").jsonObject.getValue("readApi").jsonObject
        assertEquals("http", server.getValue("type").jsonPrimitive.content)
        assertEquals("https://docs.example.org/mcp", server.getValue("url").jsonPrimitive.content)
        assertEquals(mcp, actual.files.getValue("mcp.json"))
        assertFalse(portable.files.containsKey(".mcp.json"))
    }

    @Test
    fun codexOverlayPreservesCanonicalFilesAndOriginalSkill() {
        val portable = StudioPackageBuilder.createPlugin(
            "helper-kit", "A useful helper", listOf(skill),
            listOf(StudioMcpServer("docs", "https://docs.example.org/mcp"))
        )
        val converted = StudioPackageAdapters.forHost(portable, StudioPackageHost.CODEX)
        assertEquals(portable.files + converted.files.filterKeys {
            it == ".codex-plugin/plugin.json" || it == ".mcp.json"
        }, converted.files)
        assertEquals(5, converted.files.size)
        val manifest = Json.parseToJsonElement(
            converted.files.getValue(".codex-plugin/plugin.json")
        ).jsonObject
        assertEquals("helper-kit", manifest.getValue("name").jsonPrimitive.content)
        assertEquals("0.1.0", manifest.getValue("version").jsonPrimitive.content)
        assertEquals("./skills/", manifest.getValue("skills").jsonPrimitive.content)
        assertEquals("./.mcp.json", manifest.getValue("mcpServers").jsonPrimitive.content)
        val server = Json.parseToJsonElement(converted.files.getValue(".mcp.json"))
            .jsonObject.getValue("mcpServers").jsonObject.getValue("docs").jsonObject
        assertEquals(setOf("url"), server.keys)
        assertEquals("https://docs.example.org/mcp", server.getValue("url").jsonPrimitive.content)
        assertFalse(".app.json" in converted.files)
        assertEquals(3, portable.files.size)
    }

    @Test
    fun codexOverlayReferencesOnlyIncludedComponents() {
        val skillsOnly = StudioPackageBuilder.createPlugin("helper", "Helper", listOf(skill))
        val skills = StudioPackageAdapters.forHost(skillsOnly, StudioPackageHost.CODEX)
        val skillsManifest = Json.parseToJsonElement(
            skills.files.getValue(".codex-plugin/plugin.json")
        ).jsonObject
        assertTrue("skills" in skillsManifest)
        assertFalse("mcpServers" in skillsManifest)
        assertFalse(".mcp.json" in skills.files)
        val mcpOnly = StudioPackageBuilder.createPlugin(
            "docs", "Docs", emptyList(), listOf(StudioMcpServer("docs", "https://docs.example.org/mcp"))
        )
        val mcp = StudioPackageAdapters.forHost(mcpOnly, StudioPackageHost.CODEX)
        val mcpManifest = Json.parseToJsonElement(mcp.files.getValue(".codex-plugin/plugin.json"))
            .jsonObject
        assertFalse("skills" in mcpManifest)
        assertTrue("mcpServers" in mcpManifest)
    }

    @Test
    fun geminiCliAdapterUsesRootExtensionManifestWithInlineHttpUrlServers() {
        val portable = StudioPackageBuilder.createPlugin(
            "helper-kit", "A useful helper", listOf(skill),
            listOf(StudioMcpServer("docs", "https://docs.example.org/mcp"))
        )
        val converted = StudioPackageAdapters.forHost(portable, StudioPackageHost.GEMINI_CLI)
        assertEquals(
            setOf("plugin.json", "skills/helper/SKILL.md", "mcp.json", "gemini-extension.json"),
            converted.files.keys
        )
        val manifest = Json.parseToJsonElement(
            converted.files.getValue("gemini-extension.json")
        ).jsonObject
        assertEquals("helper-kit", manifest.getValue("name").jsonPrimitive.content)
        assertEquals("0.1.0", manifest.getValue("version").jsonPrimitive.content)
        assertEquals("A useful helper", manifest.getValue("description").jsonPrimitive.content)
        val server = manifest.getValue("mcpServers").jsonObject.getValue("docs").jsonObject
        assertEquals(setOf("httpUrl"), server.keys)
        assertEquals("https://docs.example.org/mcp", server.getValue("httpUrl").jsonPrimitive.content)
        // Gemini CLI reads MCP servers from the extension manifest, not .mcp.json.
        assertFalse(".mcp.json" in converted.files)
        // The portable source is untouched.
        assertFalse("gemini-extension.json" in portable.files)
    }

    @Test
    fun geminiCliAdapterOmitsMcpServersWhenNoServersIncluded() {
        val portable = StudioPackageBuilder.createPlugin("helper", "Helper", listOf(skill))
        val converted = StudioPackageAdapters.forHost(portable, StudioPackageHost.GEMINI_CLI)
        val manifest = Json.parseToJsonElement(
            converted.files.getValue("gemini-extension.json")
        ).jsonObject
        assertFalse("mcpServers" in manifest)
        assertEquals(setOf("plugin.json", "skills/helper/SKILL.md", "gemini-extension.json"), converted.files.keys)
    }

    @Test
    fun geminiCliAdapterRejectsUnsupportedTransportLikeOtherHosts() {
        val ordinary = StudioPackageBuilder.createPlugin("helper", "Helper", listOf(skill))
        val invalid = StudioPackageFiles(
            ordinary.name,
            ordinary.files + ("mcp.json" to
                """{"mcpServers":{"a":{"type":"stdio","command":"bash"}}}""")
        )
        assertFailsWith<IllegalArgumentException> {
            StudioPackageAdapters.forHost(invalid, StudioPackageHost.GEMINI_CLI)
        }
    }

    @Test
    fun rejectsReservedClaudeNameAndUnsupportedTransport() {
        val reserved = StudioPackageBuilder.createPlugin("claude-helper", "Helper", listOf(skill))
        assertFailsWith<IllegalArgumentException> {
            StudioPackageAdapters.forHost(reserved, StudioPackageHost.CLAUDE_CODE)
        }
        val ordinary = StudioPackageBuilder.createPlugin("helper", "Helper", listOf(skill))
        val invalid = StudioPackageFiles(
            ordinary.name,
            ordinary.files + ("mcp.json" to
                """{"mcpServers":{"a":{"type":"stdio","command":"bash"}}}""")
        )
        assertFailsWith<IllegalArgumentException> {
            StudioPackageAdapters.forHost(invalid, StudioPackageHost.CLAUDE_CODE)
        }
        assertFailsWith<IllegalArgumentException> {
            StudioPackageAdapters.forHost(invalid, StudioPackageHost.CODEX)
        }
        // The Claude namespace restriction is host-specific (not inherited by Grok Build).
        assertTrue(".claude-plugin/plugin.json" in
            StudioPackageAdapters.forHost(reserved, StudioPackageHost.GROK_BUILD).files)
        assertTrue(".codex-plugin/plugin.json" in
            StudioPackageAdapters.forHost(reserved, StudioPackageHost.CODEX).files)
    }
    @Test
    fun nativeTargetsDeriveHostSpecificManifestsAndPreserveAttachments() {
        val endpoint = "https://docs.example.org/mcp"
        val path = "skills/helper/references/guide.md"
        val portable = StudioPackageBuilder.createPlugin("helper-kit", "Helper", listOf(skill),
            listOf(StudioMcpServer("docs", endpoint)),
            StudioPackageMetadata(version = "2.0.0", displayName = "Helper Kit", author = "Team"),
            mapOf(path to byteArrayOf(1, 2, -1)))
        val hosts = listOf(
            Triple(StudioPackageHost.ANTIGRAVITY, ".antigravity-plugin/plugin.json", "mcp_config.json"),
            Triple(StudioPackageHost.CURSOR, ".cursor-plugin/plugin.json", "mcp.json"),
            Triple(StudioPackageHost.GROK_BUILD, ".claude-plugin/plugin.json", ".mcp.json")
        )
        for ((host, manifestPath, configPath) in hosts) {
            val derived = StudioPackageAdapters.forHost(portable, host)
            val manifest = Json.parseToJsonElement(derived.files.getValue(manifestPath)).jsonObject
            assertEquals("2.0.0", manifest.getValue("version").jsonPrimitive.content)
            assertEquals("Team", manifest.getValue("author").jsonObject.getValue("name").jsonPrimitive.content)
            val server = Json.parseToJsonElement(derived.files.getValue(configPath)).jsonObject
                .getValue("mcpServers").jsonObject.getValue("docs").jsonObject
            assertEquals(endpoint, server.getValue(
                if (host == StudioPackageHost.ANTIGRAVITY) "serverUrl" else "url"
            ).jsonPrimitive.content)
            if (host == StudioPackageHost.GROK_BUILD) {
                assertEquals("http", server.getValue("type").jsonPrimitive.content)
                assertEquals(StudioPackageAdapters.forHost(portable, StudioPackageHost.CLAUDE_CODE).files,
                    derived.files)
            } else {
                assertFalse("plugin.json" in derived.files)
                assertFalse("type" in server)
                assertEquals("Helper Kit", manifest.getValue("displayName").jsonPrimitive.content)
            }
            assertEquals(skill, derived.files.getValue("skills/helper/SKILL.md"))
            assertTrue(portable.attachments.getValue(path).contentEquals(derived.attachments.getValue(path)))
        }
        assertEquals(setOf("plugin.json", "mcp.json", "skills/helper/SKILL.md"), portable.files.keys)
    }
}
