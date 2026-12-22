package ais.tee.data.skills

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class StudioPackageBuilderTest {
    private fun skill(name: String): String =
        AgentSkillDraftFactory.create(name, "When asked to help", "# Run\nExplain steps.")

    @Test
    fun pluginWithSeveralSkillsUsesOnePortableRootManifest() {
        val pack = StudioPackageBuilder.createPlugin(
            "demo-kit", "A small pack", listOf(skill("first"), skill("second"))
        )
        assertEquals(
            listOf("plugin.json", "skills/first/SKILL.md", "skills/second/SKILL.md"),
            pack.files.keys.toList()
        )
        val metadata = Json.parseToJsonElement(pack.files.getValue("plugin.json")).jsonObject
        assertEquals("demo-kit", metadata.getValue("name").jsonPrimitive.content)
        assertEquals("0.1.0", metadata.getValue("version").jsonPrimitive.content)
        assertEquals(
            "https://agent-plugins.org/schemas/1.0.0/plugin.schema.json",
            metadata.getValue("\$schema").jsonPrimitive.content
        )
        assertFalse(metadata.containsKey("skills"))
        assertFalse(metadata.containsKey("mcpServers"))
        assertEquals(skill("first"), pack.files.getValue("skills/first/SKILL.md"))
    }

    @Test
    fun rejectsDuplicateNamesUnsafePathsAndMalformedSkills() {
        assertFailsWith<IllegalArgumentException> {
            StudioPackageBuilder.createPlugin("example", "Description", listOf(skill("first"), skill("first")))
        }
        for (bad in listOf("../hidden", "Uppercase", "double--hyphen", "test/path")) {
            assertFailsWith<IllegalArgumentException> {
                StudioPackageBuilder.createPlugin(bad, "Description", listOf(skill("first")))
            }
        }
        assertFailsWith<IllegalArgumentException> {
            StudioPackageBuilder.createPlugin("example", "Description", listOf("not frontmatter"))
        }
        assertFailsWith<IllegalArgumentException> {
            StudioPackageBuilder.createPlugin("example", "Description", emptyList())
        }
    }

    @Test
    fun namesAndDescriptionsAreJsonEscapedNotInterpolated() {
        val pack = StudioPackageBuilder.createPlugin(
            "example", "With quotes \" and a newline\nand braces { }", listOf(skill("first"))
        )
        val metadata = Json.parseToJsonElement(pack.files.getValue("plugin.json")).jsonObject
        assertEquals(
            "With quotes \" and a newline\nand braces { }",
            metadata.getValue("description").jsonPrimitive.content
        )
        assertTrue(pack.toString().contains("files=2"))
        assertFalse(pack.toString().contains("quotes"))
    }


    @Test
    fun supportsMcpOnlyAndCombinedPackagesWithoutDuplicatedEndpoints() {
        val mcp = StudioMcpServer("docsApi", "https://docs.example.org:443/mcp")
        val only = StudioPackageBuilder.createPlugin(
            name = "docs-only", description = "Read documentation",
            skillSources = emptyList(), mcpServers = listOf(mcp)
        )
        assertEquals(setOf("plugin.json", "mcp.json"), only.files.keys)
        val server = Json.parseToJsonElement(only.files.getValue("mcp.json"))
            .jsonObject.getValue("mcpServers").jsonObject.getValue("docsApi").jsonObject
        assertEquals("streamable-http", server.getValue("type").jsonPrimitive.content)
        assertEquals(mcp.url, server.getValue("url").jsonPrimitive.content)
        assertFalse(mcp.toString().contains(mcp.url))
        val combined = StudioPackageBuilder.createPlugin(
            "doc-suite", "Docs + skill", listOf(skill("reader")), listOf(mcp)
        )
        assertEquals(3, combined.files.size)
        assertFalse(combined.files.getValue("plugin.json").contains("mcpServers"))
    }

    @Test
    fun rejectsUnsupportedMcpMappingsAndKeepsCredentialsOut() {
        val invalid = listOf(
            "http://docs.example.org/mcp",
            "https://alice:secret@docs.example.org/mcp",
            "https://docs.example.org/mcp?token=SECRET",
            "https://docs.example.org/mcp#fragment",
            "https://127.0.0.1/mcp",
            "https://localhost/mcp",
            "https://docs.example.org:99999/mcp",
            "https://docs.example.org/mcp\ninjection",
            "https://docs.example.org@127.0.0.1/mcp"
        )
        invalid.forEach { url ->
            assertFailsWith<IllegalArgumentException>(url) {
                StudioPackageBuilder.createPlugin(
                    "docs", "Description", emptyList(), listOf(StudioMcpServer("docs", url))
                )
            }
        }
        assertFailsWith<IllegalArgumentException> {
            StudioPackageBuilder.createPlugin(
                "docs", "Description", emptyList(),
                listOf(StudioMcpServer("same", "https://one.example.org/mcp"),
                    StudioMcpServer("same", "https://two.example.org/mcp"))
            )
        }
    }

    @Test
    fun rejectsLargeOrEmptySkillContents() {
        assertFailsWith<IllegalArgumentException> {
            StudioPackageBuilder.createPlugin(
                "example", "Description", listOf(AgentSkillDraftFactory.create("first", "Trigger", " "))
            )
        }
        assertFailsWith<IllegalArgumentException> {
            StudioPackageBuilder.createPlugin(
                "example", "Description", List(17) { skill("item" + it) }
            )
        }
    }
    @Test
    fun preservesMetadataAndSupportFiles() {
        val reference = byteArrayOf(1, 2, 3)
        val pack = StudioPackageBuilder.createPlugin(
            "example", "Description", listOf(skill("first"), skill("second")),
            metadata = StudioPackageMetadata("1.2.3-beta.1", "Example Kit", "Team", "MIT", "https://example.org/"),
            attachments = mapOf("skills/first/references/guide.md" to reference,
                "skills/second/scripts/run.sh" to byteArrayOf(42), "assets/data.bin" to byteArrayOf(0, -1))
        )
        val root = Json.parseToJsonElement(pack.files.getValue("plugin.json")).jsonObject
        assertEquals("1.2.3-beta.1", root.getValue("version").jsonPrimitive.content)
        assertEquals("Team", root.getValue("author").jsonObject.getValue("name").jsonPrimitive.content)
        assertEquals("MIT", root.getValue("license").jsonPrimitive.content)
        assertEquals("https://example.org/", root.getValue("homepage").jsonPrimitive.content)
        assertEquals("Example Kit", root.getValue("extensions").jsonObject
            .getValue("com.openai").jsonObject.getValue("interface").jsonObject
            .getValue("displayName").jsonPrimitive.content)
        assertEquals(6, pack.paths.size)
        reference[0] = 9
        assertTrue(byteArrayOf(1, 2, 3).contentEquals(pack.attachments.getValue("skills/first/references/guide.md")))
    }

    @Test
    fun rejectsUnsafeOrOrphanFilesAndInvalidMetadata() {
        val bytes = byteArrayOf(1)
        for (path in listOf("assets/../escape", ".mcp.json", "skills/first/SKILL.md",
            "skills/absent/references/guide.md", "assets/.env", "assets/icon.png")) {
            assertFailsWith<IllegalArgumentException>(path) {
                StudioPackageBuilder.createPlugin("example", "Description", listOf(skill("first")),
                    attachments = mapOf(path to bytes))
            }
        }
        for (paths in listOf(listOf("assets/Guide.md", "assets/guide.md"),
            listOf("assets/guide", "assets/GUIDE/file.md"))) {
            assertFailsWith<IllegalArgumentException> {
                StudioPackageBuilder.createPlugin("example", "Description", listOf(skill("first")),
                    attachments = paths.associateWith { bytes })
            }
        }
        assertFailsWith<IllegalArgumentException> {
            StudioPackageBuilder.createPlugin("example", "Description", listOf(skill("first")),
                metadata = StudioPackageMetadata(version = "1.0"))
        }
        assertFailsWith<IllegalArgumentException> {
            StudioPackageBuilder.createPlugin("example", "Description", listOf(skill("first")),
                attachments = mapOf("assets/big.bin" to ByteArray(STUDIO_ATTACHMENT_MAX_BYTES + 1)))
        }
    }
    @Test
    fun rejectsInvalidSemverPrereleaseAndHomepagePort() {
        for (version in listOf("1.0.0-01", "1.0.0-beta.01")) {
            assertFailsWith<IllegalArgumentException>(version) {
                StudioPackageBuilder.createPlugin("example", "Description", listOf(skill("first")),
                    metadata = StudioPackageMetadata(version = version))
            }
        }
        for (version in listOf("1.0.0-0", "1.0.0-beta.1", "1.0.0+01")) {
            val pack = StudioPackageBuilder.createPlugin("example", "Description", listOf(skill("first")),
                metadata = StudioPackageMetadata(version = version))
            assertEquals(version, Json.parseToJsonElement(pack.files.getValue("plugin.json")).jsonObject
                .getValue("version").jsonPrimitive.content)
        }
        for (homepage in listOf("https://example.org:0/", "https://example.org:99999/")) {
            assertFailsWith<IllegalArgumentException>(homepage) {
                StudioPackageBuilder.createPlugin("example", "Description", listOf(skill("first")),
                    metadata = StudioPackageMetadata(homepage = homepage))
            }
        }
    }

    @Test
    fun pngIconRequiresCompleteChunksAndTheirIntegrity() {
        // 128x128 grayscale PNG.
        val icon = kotlin.io.encoding.Base64.decode("iVBORw0KGgoAAAANSUhEUgAAAIAAAACACAAAAADmVT4XAAAAJklEQVR4nO3BAQEAAACCIP+vbkhAAQAAAAAAAAAAAAAAAAAAAO8GQIAAAfnHrWYAAAAASUVORK5CYII=")
        assertTrue(studioIconStructureValid(icon))
        assertFalse(studioIconStructureValid(icon.copyOf(33)))
        val corrupted = icon.copyOf().apply { this[45] = (this[45].toInt() xor 1).toByte() }
        assertFalse(studioIconStructureValid(corrupted))
        val pack = StudioPackageBuilder.createPlugin("example", "Description", listOf(skill("first")),
            attachments = mapOf(STUDIO_ICON_PATH to icon))
        assertTrue(icon.contentEquals(pack.attachments.getValue(STUDIO_ICON_PATH)))
        val presentation = Json.parseToJsonElement(pack.files.getValue("plugin.json")).jsonObject
            .getValue("extensions").jsonObject.getValue("com.openai").jsonObject.getValue("interface").jsonObject
        assertEquals("./assets/icon.png", presentation.getValue("logo").jsonPrimitive.content)
        assertFailsWith<IllegalArgumentException> {
            StudioPackageBuilder.createPlugin("example", "Description", listOf(skill("first")),
                attachments = mapOf(STUDIO_ICON_PATH to icon.copyOf(33)))
        }
    }

}
