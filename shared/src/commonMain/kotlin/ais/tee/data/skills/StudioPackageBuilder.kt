package ais.tee.data.skills

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.putJsonObject
import kotlinx.serialization.json.put

/** Files ready for explicit preview/export. This is not an installed or trusted plugin. */
data class StudioPackageFiles(
    val name: String,
    val files: Map<String, String>,
    val attachments: Map<String, ByteArray> = emptyMap(),
) {
    val paths: Set<String> get() = files.keys + attachments.keys
    override fun toString(): String = "StudioPackageFiles(files=" + paths.size + ")"
}

data class StudioPackageMetadata(
    val version: String = "0.1.0",
    val displayName: String = "",
    val author: String = "",
    val license: String = "",
    val homepage: String = "",
)

const val STUDIO_ICON_PATH = "assets/icon.png"
const val STUDIO_ATTACHMENT_MAX_BYTES = 2 * 1024 * 1024
const val STUDIO_ATTACHMENTS_MAX_BYTES = 6 * 1024 * 1024
const val STUDIO_ATTACHMENT_MAX_COUNT = 64
const val STUDIO_PACKAGE_MAX_PATH_CHARS = 240

/** Only explicit skill support files, package assets or standard root docs; never generated manifests or credential configuration. */
fun studioAttachmentPathAllowed(path: String): Boolean {
    val parts = path.split('/')
    if (path.length !in 1..STUDIO_PACKAGE_MAX_PATH_CHARS || parts.size > 12 ||
        parts.any { it.length !in 1..100 || it.startsWith('.') ||
            !it.all { ch -> ch.isLetterOrDigit() || ch in "._- " } ||
            it.endsWith('.') || it.endsWith(' ') }) return false
    return (parts.size == 1 && path in setOf("README.md", "LICENSE", "LICENSE.md", "LICENSE.txt", "NOTICE", "NOTICE.md", "CHANGELOG.md")) ||
        (parts.size >= 2 && parts[0] == "assets") ||
        (parts.size >= 4 && parts[0] == "skills" &&
            parts[2] in setOf("references", "scripts", "assets"))
}

private val pngCrcTable = IntArray(256) { value ->
    var crc = value
    repeat(8) { crc = if ((crc and 1) != 0) (crc ushr 1) xor 0xEDB88320.toInt() else crc ushr 1 }
    crc
}

/** Bounded PNG structure and chunk-integrity check; Android also decodes the chosen image. */
fun studioIconStructureValid(bytes: ByteArray): Boolean {
    if (bytes.size !in 45..STUDIO_ATTACHMENT_MAX_BYTES ||
        bytes.take(8).map { it.toInt() and 255 } != listOf(137, 80, 78, 71, 13, 10, 26, 10)) return false
    fun uint(offset: Int): Long = (offset..offset + 3).fold(0L) { acc, i ->
        (acc shl 8) or (bytes[i].toLong() and 255L)
    }
    var offset = 8
    var imageData = false
    while (offset <= bytes.size - 12) {
        val length = uint(offset)
        if (length > bytes.size - offset - 12L) return false
        val dataStart = offset + 8
        val dataEnd = dataStart + length.toInt()
        val type = bytes.decodeToString(offset + 4, dataStart)
        var crc = -1
        for (i in offset + 4 until dataEnd) {
            crc = (crc ushr 8) xor pngCrcTable[(crc xor bytes[i].toInt()) and 255]
        }
        if ((crc.inv().toLong() and 0xFFFFFFFFL) != uint(dataEnd)) return false
        if (offset == 8) {
            if (type != "IHDR" || length != 13L) return false
            val width = uint(dataStart)
            if (width !in 128L..2048L || uint(dataStart + 4) != width) return false
        } else if (type == "IHDR") return false
        if (type == "IDAT" && length > 0) imageData = true
        if (type == "IEND") return length == 0L && imageData && dataEnd + 4 == bytes.size
        offset = dataEnd + 4
    }
    return false
}

/** Only an exported MCP mapping: no connection, credentials or execution. */
data class StudioMcpServer(val name: String, val url: String) {
    override fun toString(): String = "StudioMcpServer([redacted])"
}

/**
 * Portable Agent Plugins 1.0 package builder for the existing Studio.
 * Standalone SKILL.md creation continues through AgentSkillDraftFactory and the local library.
 * Compose selected skill sources and support files without installing or enabling them.
 */
object StudioPackageBuilder {
    private val packageName = Regex("^[a-z0-9]+(?:-[a-z0-9]+)*$")
    const val MAX_SKILLS = 16
    const val MAX_SKILL_CHARS = 128_000
    const val MAX_TOTAL_CHARS = 512_000
    private const val MAX_MCP_SERVERS = 8
    private val mcpName = Regex("^[A-Za-z][A-Za-z0-9_-]{0,63}$")
    private val mcpUrl = Regex("^https://([A-Za-z0-9.-]+)(?::([0-9]{1,5}))?(/[^?#]*)?$")

    fun createPlugin(
        name: String,
        description: String,
        skillSources: List<String>,
        mcpServers: List<StudioMcpServer> = emptyList(),
        metadata: StudioPackageMetadata = StudioPackageMetadata(),
        attachments: Map<String, ByteArray> = emptyMap(),
    ): StudioPackageFiles {
        val id = name.trim()
        require(id.length in 1..64 && packageName.matches(id)) {
            "Use a lowercase package name with single hyphens, up to 64 characters."
        }
        require(description.isNotBlank() && description.length <= 4_000) {
            "A package description of up to 4000 characters is required."
        }
        require(skillSources.size <= MAX_SKILLS && mcpServers.size <= MAX_MCP_SERVERS &&
            (skillSources.isNotEmpty() || mcpServers.isNotEmpty())) {
            "A plugin must contain at least one skill or MCP server (limits: 16 skills, 8 servers)."
        }
        require(skillSources.sumOf { it.length.toLong() } <= MAX_TOTAL_CHARS) {
            "The selected skill sources are too large for this preview."
        }
        val sourcesByName = linkedMapOf<String, String>()
        skillSources.forEach { source ->
            require(source.length <= MAX_SKILL_CHARS) { "A skill source is too large." }
            val parse = AgentSkillManifestParser.parse(source)
            val manifest = parse.manifest
            require(parse.isValid && manifest != null && manifest.instructions.isNotBlank()) {
                "Every included SKILL.md must have valid frontmatter and instructions."
            }
            // Keep paths ASCII and portable across host filesystems; the source remains untouched.
            require(packageName.matches(manifest.name) && manifest.name.length <= 64) {
                "Plugin skill folder names must use lowercase ASCII letters, digits and single hyphens."
            }
            require(manifest.name !in sourcesByName) {
                "Duplicate skill names are not allowed in one plugin."
            }
            sourcesByName[manifest.name] = source
        }
        val validatedServers = linkedMapOf<String, String>()
        mcpServers.forEach { server ->
            require(mcpName.matches(server.name)) {
                "MCP server names must start with a letter and contain letters, digits, _ or -."
            }
            require(server.name !in validatedServers) { "Duplicate MCP server alias." }
            val endpoint = server.url.trim()
            require(endpoint.none { it.isWhitespace() || it.code < 0x20 || it.code == 0x7F }) {
                "MCP endpoint may not contain whitespace or control characters."
            }
            val match = mcpUrl.matchEntire(endpoint)
            require(endpoint.length <= 2_048 && match != null) {
                "MCP endpoint must be an HTTPS domain URL without credentials, query or fragment."
            }
            val host = match.groupValues[1]
            val labels = host.split('.')
            require(labels.size >= 2 &&
                labels.all { label ->
                    label.length in 1..63 &&
                    label.first().isLetterOrDigit() && label.last().isLetterOrDigit()
                } &&
                labels.last().any(Char::isLetter) &&
                !host.endsWith(".local", ignoreCase = true) &&
                !host.equals("localhost", ignoreCase = true)) {
                "MCP endpoint must use a public-looking DNS hostname."
            }
            val port = match.groupValues[2]
            require(port.isEmpty() || port.toIntOrNull() in 1..65535) {
                "MCP port must be between 1 and 65535."
            }
            validatedServers[server.name] = endpoint
        }
        val version = metadata.version.trim()
        val prerelease = version.substringBefore('+').substringAfter('-', "")
        require(prerelease.split('.').none { part ->
            part.length > 1 && part.startsWith('0') && part.all { it in '0'..'9' }
        } && version.length <= 64 &&
            Regex("^(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)(?:-[0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*)?(?:\\+[0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*)?$").matches(version)) {
            "Enter a semantic version such as 1.0.0."
        }
        require(metadata.displayName.length <= 80 && metadata.author.length <= 120 &&
            metadata.license.length <= 80 && metadata.homepage.length <= 2048 &&
            listOf(metadata.displayName, metadata.author, metadata.license, metadata.homepage)
                .all { value -> value.none { it.code < 32 || it.code == 127 } }) {
            "Plugin metadata is too long or contains control characters."
        }
        val homepage = metadata.homepage.trim()
        val homepageMatch = mcpUrl.matchEntire(homepage)
        require(homepage.isEmpty() || (homepageMatch != null && homepage.none(Char::isWhitespace) &&
            homepageMatch.groupValues[2].let { it.isEmpty() || it.toIntOrNull() in 1..65535 })) {
            "Homepage must be an HTTPS URL without credentials, query or fragment."
        }
        require(attachments.size <= STUDIO_ATTACHMENT_MAX_COUNT &&
            attachments.values.sumOf { it.size.toLong() } <= STUDIO_ATTACHMENTS_MAX_BYTES) {
            "Too many or oversized support files (64 files, 6 MiB total)."
        }
        val attachmentPaths = attachments.keys
        require(attachmentPaths.size == attachmentPaths.map { it.lowercase() }.distinct().size) {
            "Duplicate support file paths."
        }
        val foldedPaths = attachmentPaths.map { it.lowercase() }.toSet()
        require(foldedPaths.none { path ->
            path.split('/').dropLast(1).runningReduce { parent, part -> "$parent/$part" }.any { it in foldedPaths }
        }) { "Support file path conflicts with a directory." }
        attachments.forEach { (path, bytes) ->
            require(studioAttachmentPathAllowed(path) && bytes.size in 1..STUDIO_ATTACHMENT_MAX_BYTES) {
                "Invalid or oversized support file. Use package docs, assets/ or skills/<name>/references, scripts, assets."
            }
            if (path.startsWith("skills/")) require(path.split('/')[1] in sourcesByName) {
                "Support files must belong to an included skill."
            }
            if (path.equals(STUDIO_ICON_PATH, ignoreCase = true)) {
                require(path == STUDIO_ICON_PATH) { "Plugin icon path must be exactly $STUDIO_ICON_PATH." }
                require(studioIconStructureValid(bytes)) { "Plugin icon must be an intact square PNG, 128–2048 pixels." }
            }
        }
        val manifest = buildJsonObject {
            put("\$schema", "https://agent-plugins.org/schemas/1.0.0/plugin.schema.json")
            put("name", id)
            put("version", version)
            put("description", description.trim())
            metadata.author.trim().takeIf(String::isNotEmpty)?.let { author ->
                putJsonObject("author") { put("name", author) }
            }
            metadata.license.trim().takeIf(String::isNotEmpty)?.let { put("license", it) }
            homepage.takeIf(String::isNotEmpty)?.let { put("homepage", it) }
            if (metadata.displayName.isNotBlank() || STUDIO_ICON_PATH in attachments) {
                putJsonObject("extensions") {
                    putJsonObject("com.openai") {
                        putJsonObject("interface") {
                            metadata.displayName.trim().takeIf(String::isNotEmpty)?.let { put("displayName", it) }
                            if (STUDIO_ICON_PATH in attachments) {
                                put("logo", "./$STUDIO_ICON_PATH")
                                put("composerIcon", "./$STUDIO_ICON_PATH")
                            }
                        }
                    }
                }
            }
        }.toString()
        val files = linkedMapOf("plugin.json" to manifest)
        sourcesByName.forEach { (skillName, source) ->
            files["skills/" + skillName + "/SKILL.md"] = source
        }
        if (validatedServers.isNotEmpty()) {
            files["mcp.json"] = buildJsonObject {
                put("\$schema", "https://agent-plugins.org/schemas/1.0.0/mcp.schema.json")
                putJsonObject("mcpServers") {
                    validatedServers.forEach { (alias, url) ->
                        putJsonObject(alias) {
                            put("type", "streamable-http")
                            put("url", url)
                        }
                    }
                }
            }.toString()
        }
        return StudioPackageFiles(id, files, attachments.mapValues { it.value.copyOf() })
    }
}
