package ais.tee.data.skills

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** Host packaging variants are generated from the same portable source and never persisted. */
enum class StudioPackageHost { PORTABLE, CLAUDE_CODE, CODEX, GEMINI_CLI, ANTIGRAVITY, GROK_BUILD, CURSOR }

object StudioPackageAdapters {
    private val pluginName = Regex("^[a-z0-9]+(?:-[a-z0-9]+)*$")

    fun manifestPath(host: StudioPackageHost): String = when (host) {
        StudioPackageHost.PORTABLE -> "plugin.json"
        StudioPackageHost.CLAUDE_CODE, StudioPackageHost.GROK_BUILD -> ".claude-plugin/plugin.json"
        StudioPackageHost.CODEX -> ".codex-plugin/plugin.json"
        StudioPackageHost.GEMINI_CLI -> "gemini-extension.json"
        StudioPackageHost.ANTIGRAVITY -> ".antigravity-plugin/plugin.json"
        StudioPackageHost.CURSOR -> ".cursor-plugin/plugin.json"
    }

    /** Gemini declares servers inline, all other hosts use a separate config. */
    fun mcpPath(host: StudioPackageHost): String? = when (host) {
        StudioPackageHost.PORTABLE, StudioPackageHost.CURSOR -> "mcp.json"
        StudioPackageHost.ANTIGRAVITY -> "mcp_config.json"
        StudioPackageHost.GEMINI_CLI -> null
        else -> ".mcp.json"
    }

    fun endpointKey(host: StudioPackageHost): String = when (host) {
        StudioPackageHost.ANTIGRAVITY -> "serverUrl"
        StudioPackageHost.GEMINI_CLI -> "httpUrl"
        else -> "url"
    }

    fun forHost(source: StudioPackageFiles, host: StudioPackageHost): StudioPackageFiles {
        if (host == StudioPackageHost.PORTABLE) return source
        val root = Json.parseToJsonElement(source.files.getValue("plugin.json")).jsonObject
        val name = root.getValue("name").jsonPrimitive.content
        val version = root.getValue("version").jsonPrimitive.content
        val description = root.getValue("description").jsonPrimitive.content
        require(name.length in 1..64 && pluginName.matches(name)) {
            "Invalid canonical plugin name."
        }
        // Claude Code reserves the claude-* prefix. Do not silently invent a second identity.
        if (host == StudioPackageHost.CLAUDE_CODE) {
            require(!name.startsWith("claude-")) {
                "Claude Code reserves names starting with claude-. Rename the plugin before export."
            }
        }

        val files = LinkedHashMap(source.files)
        val interfaceMetadata = root["extensions"]?.jsonObject?.get("com.openai")
            ?.jsonObject?.get("interface")?.jsonObject
        val displayName = interfaceMetadata?.get("displayName")?.jsonPrimitive?.content
        val hasIcon = STUDIO_ICON_PATH in source.attachments
        val manifestPath = manifestPath(host)
        val servers = source.files["mcp.json"]?.let { canonical ->
            try {
                Json.parseToJsonElement(canonical).jsonObject
                    .getValue("mcpServers").jsonObject
                    .mapValues { (_, config) ->
                        val remote = config as? JsonObject
                            ?: throw IllegalArgumentException("Invalid MCP configuration.")
                        require(remote.getValue("type").jsonPrimitive.content == "streamable-http")
                        remote.getValue("url").jsonPrimitive.content
                    }
            } catch (_: Exception) {
                throw IllegalArgumentException("Host adapter requires valid remote Streamable HTTP MCP mappings.")
            }
        }
        // Native-only targets use their own root MCP format; do not ship a conflicting portable manifest.
        if (host == StudioPackageHost.ANTIGRAVITY || host == StudioPackageHost.CURSOR) {
            files.remove("plugin.json")
            files.remove("mcp.json")
        }
        files[manifestPath] = buildJsonObject {
            if (host == StudioPackageHost.ANTIGRAVITY) {
                put("\$schema", "https://antigravity.google/schemas/v1/plugin.json")
            }
            put("name", name)
            put("version", version)
            put("description", description)
            if (host != StudioPackageHost.GEMINI_CLI) {
                listOf("author", "license", "homepage").forEach { key -> root[key]?.let { put(key, it) } }
            }
            if (host == StudioPackageHost.CURSOR || host == StudioPackageHost.ANTIGRAVITY) {
                displayName?.let { put("displayName", it) }
                if (hasIcon) put("logo", STUDIO_ICON_PATH)
            }
            if (host == StudioPackageHost.CODEX) {
                interfaceMetadata?.let { put("interface", it) }
                if (source.files.keys.any { it.startsWith("skills/") && it.endsWith("/SKILL.md") }) {
                    put("skills", "./skills/")
                }
                if ("mcp.json" in source.files) put("mcpServers", "./.mcp.json")
            }
            // Gemini CLI declares MCP servers inline in gemini-extension.json and locates
            // skills by convention at <extensionPath>/skills; remote servers use httpUrl.
            if (host == StudioPackageHost.GEMINI_CLI && !servers.isNullOrEmpty()) {
                putJsonObject("mcpServers") {
                    servers.forEach { (alias, endpoint) ->
                        // No credentials, headers, login grants or app IDs are emitted.
                        putJsonObject(alias) { put("httpUrl", endpoint) }
                    }
                }
            }
        }.toString()

        // Target-specific mapping from the single portable server list.
        if (host != StudioPackageHost.GEMINI_CLI) {
            servers?.let { parsed ->
                val mcpPath = requireNotNull(mcpPath(host))
                files[mcpPath] = buildJsonObject {
                    putJsonObject("mcpServers") {
                        parsed.forEach { (alias, endpoint) ->
                            putJsonObject(alias) {
                                if (host == StudioPackageHost.CLAUDE_CODE || host == StudioPackageHost.GROK_BUILD) {
                                    put("type", "http")
                                }
                                put(endpointKey(host), endpoint)
                            }
                        }
                    }
                }.toString()
            }
        }
        return StudioPackageFiles(source.name, files, source.attachments)
    }
}
