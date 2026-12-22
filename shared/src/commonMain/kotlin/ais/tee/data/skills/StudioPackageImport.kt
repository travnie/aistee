package ais.tee.data.skills

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/** Editable, inert package data. No provider session, approval or installation state. */
data class StudioImportedPackage(
    val name: String,
    val description: String,
    val metadata: StudioPackageMetadata,
    val skills: Map<String, String>,
    val servers: List<StudioMcpServer>,
    val attachments: Map<String, ByteArray>,
    val host: StudioPackageHost,
) {
    override fun toString(): String = "StudioImportedPackage(skills=${skills.size}, files=${attachments.size})"
}

class StudioPackageImportException(message: String) : IllegalArgumentException(message)

/**
 * Inverse of the existing builder/adapters. Accept only the Studio-supported subset;
 * compare regenerated JSON semantically so unknown fields, conflicting overlays and
 * unsupported components are never silently discarded. Skill/support bytes are unchanged.
 */
object StudioPackageImport {
    fun parse(entries: Map<String, ByteArray>): StudioImportedPackage {
        try {
            return parseChecked(entries)
        } catch (error: StudioPackageImportException) {
            throw error
        } catch (_: Exception) {
            // JSON parsers can include input snippets (including credentials) in errors.
            throw StudioPackageImportException("Invalid or unsupported plugin data. Check the manifest, skills and MCP endpoints.")
        }
    }

    private fun parseChecked(entries: Map<String, ByteArray>): StudioImportedPackage {
        expect(entries.size in 1..128 && entries.values.sumOf { it.size.toLong() } <= 8_388_608L,
            "Plugin archive exceeds the file or size limit.")
        expect(entries.keys.all { it.length in 1..STUDIO_PACKAGE_MAX_PATH_CHARS },
            "Plugin package path exceeds the $STUDIO_PACKAGE_MAX_PATH_CHARS-character limit.")
        val hasPortable = StudioPackageAdapters.manifestPath(StudioPackageHost.PORTABLE) in entries
        val nativeHosts = StudioPackageHost.entries.filter {
            it != StudioPackageHost.PORTABLE && it != StudioPackageHost.GROK_BUILD &&
                StudioPackageAdapters.manifestPath(it) in entries
        }
        expect(nativeHosts.size <= 1 && (hasPortable || nativeHosts.isNotEmpty()),
            "Expected one supported plugin manifest or a portable manifest with one host overlay.")
        val nativeHost = nativeHosts.singleOrNull()
        val primary = if (hasPortable) StudioPackageHost.PORTABLE else requireNotNull(nativeHost)
        val manifestPath = StudioPackageAdapters.manifestPath(primary)
        val manifest = readObject(entries.getValue(manifestPath))
        val name = manifest.requiredString("name")
        val version = manifest.requiredString("version")
        val description = manifest.requiredString("description")
        // Claude and Grok share the same layout. Grok additionally accepts the reserved Claude prefix.
        val host = if (nativeHost == StudioPackageHost.CLAUDE_CODE && name.startsWith("claude-"))
            StudioPackageHost.GROK_BUILD else nativeHost ?: StudioPackageHost.PORTABLE
        val presentation = when (primary) {
            StudioPackageHost.PORTABLE -> manifest["extensions"]?.jsonObject
                ?.get("com.openai")?.jsonObject?.get("interface")?.jsonObject
            StudioPackageHost.CODEX -> manifest["interface"]?.jsonObject
            StudioPackageHost.CURSOR, StudioPackageHost.ANTIGRAVITY -> manifest
            else -> null
        }
        val metadata = StudioPackageMetadata(
            version = version,
            displayName = presentation?.optionalString("displayName").orEmpty(),
            author = manifest["author"]?.jsonObject?.optionalString("name").orEmpty(),
            license = manifest.optionalString("license"),
            homepage = manifest.optionalString("homepage")
        )
        val config = StudioPackageAdapters.mcpPath(primary)?.let { path ->
            entries[path]?.let { bytes ->
                readObject(bytes).also {
                    expect(it["mcpServers"] is JsonObject, "MCP configuration must contain an mcpServers object.")
                }
            }
        } ?: if (primary == StudioPackageHost.GEMINI_CLI) manifest else null
        val servers = config?.get("mcpServers")?.jsonObject?.map { (alias, value) ->
            StudioMcpServer(alias, value.jsonObject.requiredString(StudioPackageAdapters.endpointKey(primary)))
        }.orEmpty()
        val skills = linkedMapOf<String, String>()
        var skillChars = 0
        val attachments = linkedMapOf<String, ByteArray>()
        val skillPath = Regex("^skills/([a-z0-9]+(?:-[a-z0-9]+)*)/SKILL\\.md$")
        val configPaths = buildSet {
            add(manifestPath)
            StudioPackageAdapters.mcpPath(primary)?.let { add(it) }
            if (nativeHost != null) {
                add(StudioPackageAdapters.manifestPath(nativeHost))
                StudioPackageAdapters.mcpPath(nativeHost)?.let { add(it) }
            }
        }
        entries.forEach { (path, bytes) ->
            val skill = skillPath.matchEntire(path)
            when {
                path in configPaths -> Unit
                skill != null -> {
                    expect(skills.size < StudioPackageBuilder.MAX_SKILLS &&
                        bytes.size <= StudioPackageBuilder.MAX_SKILL_CHARS * 4,
                        "Plugin contains too many or oversized skills.")
                    val source = bytes.decodeToString(throwOnInvalidSequence = true)
                    skillChars += source.length
                    expect(source.length <= StudioPackageBuilder.MAX_SKILL_CHARS &&
                        skillChars <= StudioPackageBuilder.MAX_TOTAL_CHARS,
                        "Plugin skill content exceeds the editing limit.")
                    val parsed = AgentSkillManifestParser.parse(source)
                    expect(parsed.isValid && parsed.manifest?.name == skill.groupValues[1],
                        "A skill folder does not match its SKILL.md name.")
                    skills[skill.groupValues[1]] = source
                }
                studioAttachmentPathAllowed(path) -> attachments[path] = bytes
                else -> throw StudioPackageImportException(
                    "Unsupported package file. Studio can import skills, references, scripts, assets and package documentation; no hooks or other executable configuration.")
            }
        }
        attachments[STUDIO_ICON_PATH]?.let { bytes ->
            expect(studioIconStructureValid(bytes), "Plugin icon must be an intact square PNG, 128–2048 pixels.")
        }
        val canonical = StudioPackageBuilder.createPlugin(name, description, skills.values.toList(),
            servers, metadata, attachments)
        val derived = StudioPackageAdapters.forHost(canonical, host)
        val expectedText = if (hasPortable) derived.files else derived.files.filterKeys {
            it != "plugin.json" &&
                (it != "mcp.json" || primary == StudioPackageHost.CURSOR)
        }
        expect(entries.keys == expectedText.keys + derived.attachments.keys,
            "Unsupported or missing plugin components. Import would lose files.")
        expectedText.forEach { (path, expected) ->
            val original = entries.getValue(path)
            val equal = if (path.endsWith(".json")) {
                readObject(original) == Json.parseToJsonElement(expected).jsonObject
            } else original.contentEquals(expected.encodeToByteArray())
            expect(equal, "Manifest or connector settings cannot be represented without loss. Only Studio-compatible metadata and HTTPS MCP mappings are supported.")
        }
        return StudioImportedPackage(canonical.name, description, metadata, skills, servers,
            canonical.attachments, host)
    }

    private fun readObject(bytes: ByteArray): JsonObject {
        expect(bytes.size <= 128 * 1024, "A plugin manifest or connector mapping is too large.")
        val source = bytes.decodeToString(throwOnInvalidSequence = true)
        // Reject duplicate object keys (including escaped spellings) before JSON normalization.
        // Bound nesting before handing untrusted input to the parser.
        val stack = mutableListOf<MutableSet<String>?>()
        var stringStart = -1
        var escaped = false
        for ((index, char) in source.withIndex()) {
            if (stringStart >= 0) {
                if (escaped) escaped = false
                else if (char == '\\') escaped = true
                else if (char == '"') {
                    val keys = stack.lastOrNull()
                    if (keys != null && source.nextNonWhitespace(index + 1) == ':') {
                        val key = (Json.parseToJsonElement(source.substring(stringStart, index + 1)) as JsonPrimitive).content
                        expect(keys.add(key), "Plugin JSON contains duplicate object keys.")
                    }
                    stringStart = -1
                }
            } else when (char) {
                '"' -> stringStart = index
                '{', '[' -> {
                    expect(stack.size < 32, "Plugin JSON is nested too deeply.")
                    stack.add(if (char == '{') hashSetOf() else null)
                }
                '}', ']' -> {
                    expect(stack.isNotEmpty(), "Invalid plugin JSON.")
                    stack.removeAt(stack.lastIndex)
                }
            }
        }
        return Json.parseToJsonElement(source).jsonObject
    }

    private fun String.nextNonWhitespace(start: Int): Char? {
        var index = start
        while (index < length && this[index].isWhitespace()) index++
        return getOrNull(index)
    }

    private fun JsonObject.requiredString(key: String): String =
        (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: throw StudioPackageImportException("Plugin manifest or MCP mapping is missing a required string.")

    private fun JsonObject.optionalString(key: String): String =
        if (key in this) requiredString(key) else ""

    private fun expect(condition: Boolean, message: String) {
        if (!condition) throw StudioPackageImportException(message)
    }
}
