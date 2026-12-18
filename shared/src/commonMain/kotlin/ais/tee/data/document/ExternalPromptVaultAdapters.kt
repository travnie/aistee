package ais.tee.data.document

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// Cheap pre-parse guard in UTF-16 code units; the per-entry UTF-8 byte cap below and the
// file-level byte cap enforced at document read keep the real limits in bytes.
private const val MAX_EXTERNAL_VAULT_CHARS = 8 * 1024 * 1024
private const val MAX_EXTERNAL_VAULT_DEPTH = 64
private const val MAX_EXTERNAL_PROMPT_TEXT_UTF8_BYTES = 8 * 1024 * 1024
private const val MAX_EXTERNAL_VAULT_UTF8_BYTES = 8 * 1024 * 1024
private val EXTERNAL_TITLE_KEYS = listOf("title", "name")
private val EXTERNAL_TEXT_KEYS = listOf("content", "text", "prompt")
private val EXTERNAL_FOLDER_KEYS = listOf("folder", "category")
private const val MAX_EXTERNAL_FOLDER_CHARS = 80
private const val MAX_EXTERNAL_TAGS = 32
private const val MAX_EXTERNAL_TAG_CHARS = 40
private const val VOYAGER_FORMAT = "gemini-voyager.prompts.v1"

/**
 * One portable prompt plus the external vault metadata Aistee can map: the folder/category
 * becomes a Project Library project on import, while tags have no local store and are only
 * counted as dropped. Never any id, timestamp, URL or provider metadata.
 */
class ExternalVaultPrompt(
    val prompt: PortablePrompt,
    val folder: String?,
    val tagCount: Int,
) {
    val title: String get() = prompt.title
    val text: String get() = prompt.text
}

/** One recognized external vault: portable prompts to merge plus how many entries were dropped. */
class ExternalPromptVaultImport private constructor(
    val adapterId: String,
    val adapterLabel: String,
    val prompts: List<ExternalVaultPrompt>,
    val skipped: Int,
) {
    init {
        require(skipped >= 0) { "Skipped count must not be negative" }
    }

    override fun toString(): String =
        "ExternalPromptVaultImport(adapter=$adapterId, prompts=${prompts.size}, skipped=$skipped)"

    companion object {
        internal fun create(
            adapterId: String,
            adapterLabel: String,
            prompts: List<ExternalVaultPrompt>,
            skipped: Int,
        ): ExternalPromptVaultImport =
            ExternalPromptVaultImport(adapterId, adapterLabel, prompts, skipped)
    }
}

/**
 * Adapter for an external prompt-vault file shape. External files are untrusted data:
 * only bounded title/text pairs become Library prompts, everything else is dropped and counted.
 * Importing never executes code, connects anywhere or grants provider/session access.
 */
interface ExternalPromptVaultAdapter {
    val id: String
    val label: String

    /** Null when the parsed document is not this shape or yields no portable prompt. */
    fun decode(root: JsonElement): ExternalPromptVaultImport?

    /** Title/content only; no local IDs, folders or provider metadata. */
    fun encode(prompts: List<PortablePrompt>): JsonElement? = null
}

/**
 * Registry of external prompt-vault adapters. Aistee's own single-prompt and
 * [PortablePromptBackup] formats are decoded before these adapters run; a file carrying the
 * Aistee backup kind is never reinterpreted as an external vault. The file is parsed once here
 * and each adapter only inspects the tree.
 */
object ExternalPromptVaultAdapters {
    val adapters: List<ExternalPromptVaultAdapter> = listOf(
        PromptListEnvelopeAdapter,
        BarePromptArrayAdapter,
        VoyagerPromptAdapter,
    )

    /** Lossy external export, bounded by the same portable prompt and UTF-8 limits. */
    fun encode(prompts: List<PortablePrompt>, adapterId: String, maxUtf8Bytes: Int): TextDocument? {
        val adapter = adapters.firstOrNull { it.id == adapterId } ?: return null
        if (maxUtf8Bytes <= 0 || prompts.size !in 1..PortablePromptBackup.MAX_PROMPTS) return null
        val limit = minOf(maxUtf8Bytes, MAX_EXTERNAL_VAULT_UTF8_BYTES)
        // Measure the ASCII structure separately so an oversized escaped body isn't allocated.
        val (envelope, entry) = when (adapter) {
            VoyagerPromptAdapter -> """{"format":"$VOYAGER_FORMAT","items":[]}""" to """{"name":"","text":""}"""
            PromptListEnvelopeAdapter -> """{"prompts":[]}""" to """{"title":"","content":""}"""
            else -> "[]" to """{"title":"","content":""}"""
        }
        var remaining = limit - envelope.length - (prompts.size - 1)
        for (prompt in prompts) {
            if (!prompt.isValid() || hasUnpairedSurrogate(prompt.title) ||
                hasUnpairedSurrogate(prompt.text)) return null
            remaining -= entry.length
            remaining = consumeJsonStringBytes(prompt.title, remaining) ?: return null
            remaining = consumeJsonStringBytes(prompt.text, remaining) ?: return null
        }
        val raw = adapter.encode(prompts)?.toString() ?: return null
        if (raw.length > MAX_EXTERNAL_VAULT_CHARS || raw.encodeToByteArray().size > limit) return null
        return TextDocument(raw, hadUtf8Bom = false, lineEndings = TextDocumentCodec.detectLineEndings(raw))
    }

    /** First matching adapter wins. Strict JSON only; oversized files are rejected up front. */
    fun decode(raw: String): ExternalPromptVaultImport? {
        if (raw.length > MAX_EXTERNAL_VAULT_CHARS || !raw.hasBoundedJsonNesting()) return null
        val root = runCatching { Json.parseToJsonElement(raw) }.getOrNull() ?: return null
        if (!root.hasOnlyJsonLiterals()) return null
        return adapters.firstNotNullOfOrNull { adapter -> adapter.decode(root) }
    }
}

// Bound nesting before allocating a JSON tree, including ignored external metadata.
private fun String.hasBoundedJsonNesting(): Boolean {
    val closing = CharArray(MAX_EXTERNAL_VAULT_DEPTH)
    var depth = 0
    var quoted = false
    var escaped = false
    for (c in this) {
        if (quoted) {
            when {
                escaped -> escaped = false
                c == '\\' -> escaped = true
                c == '"' -> quoted = false
            }
        } else {
            when (c) {
                '"' -> quoted = true
                '{', '[' -> {
                    if (depth == closing.size) return false
                    closing[depth++] = if (c == '{') '}' else ']'
                }
                '}', ']' -> {
                    if (depth == 0 || closing[--depth] != c) return false
                }
            }
        }
    }
    return depth == 0 && !quoted
}

private val JSON_NUMBER = Regex("-?(0|[1-9][0-9]*)([.][0-9]+)?([eE][+-]?[0-9]+)?")

/**
 * `parseToJsonElement` keeps unquoted words as primitive values even with `isLenient = false`, so
 * `"kind": aistee-prompt-vault` would slip past the string-only kind check. Iterative on purpose:
 * nesting depth is controlled by the imported file.
 */
private fun JsonElement.hasOnlyJsonLiterals(): Boolean {
    val pending = ArrayDeque(listOf(this))
    while (pending.isNotEmpty()) {
        when (val element = pending.removeLast()) {
            is JsonObject -> pending.addAll(element.values)
            is JsonArray -> pending.addAll(element)
            is JsonNull -> Unit
            is JsonPrimitive -> {
                val content = element.content
                if (!element.isString && content != "true" && content != "false" &&
                    !JSON_NUMBER.matches(content)
                ) return false
            }
        }
    }
    return true
}

/** `{"prompts": [{...}, ...], ...}` envelope used by common browser-extension vault exports. */
private object PromptListEnvelopeAdapter : ExternalPromptVaultAdapter {
    override val id: String = "prompt-list-envelope"
    override val label: String = "external prompt list"

    override fun encode(prompts: List<PortablePrompt>): JsonElement =
        JsonObject(mapOf("prompts" to encodeEntries(prompts)))

    override fun decode(root: JsonElement): ExternalPromptVaultImport? {
        val obj = root as? JsonObject ?: return null
        // A malformed or newer Voyager archive must not fall through to a generic shape.
        if (obj["kind"].stringContent() == PortablePromptBackup.KIND ||
            obj["format"].stringContent()?.startsWith("gemini-voyager.") == true) return null
        val entries = obj["prompts"] as? JsonArray ?: return null
        return buildImport(this, entries)
    }
}

/** Bare top-level `[{"title": ..., "content": ...}, ...]` array. */
private object BarePromptArrayAdapter : ExternalPromptVaultAdapter {
    override val id: String = "bare-prompt-array"
    override val label: String = "prompt array"

    override fun encode(prompts: List<PortablePrompt>): JsonElement = encodeEntries(prompts)

    override fun decode(root: JsonElement): ExternalPromptVaultImport? {
        val entries = root as? JsonArray ?: return null
        return buildImport(this, entries)
    }
}

/** Voyager and Claude Nexus both import text. Voyager also honors name. Each creates its own IDs. */
private object VoyagerPromptAdapter : ExternalPromptVaultAdapter {
    override val id = VOYAGER_FORMAT
    override val label = "Voyager / Claude Nexus v1"

    override fun encode(prompts: List<PortablePrompt>): JsonElement =
        JsonObject(mapOf(
            "format" to JsonPrimitive(VOYAGER_FORMAT),
            "items" to JsonArray(prompts.map { prompt ->
                JsonObject(mapOf("name" to JsonPrimitive(prompt.title), "text" to JsonPrimitive(prompt.text)))
            }),
        ))

    override fun decode(root: JsonElement): ExternalPromptVaultImport? {
        val obj = root as? JsonObject ?: return null
        if (obj["format"].stringContent() != VOYAGER_FORMAT ||
            obj["kind"].stringContent() == PortablePromptBackup.KIND) return null
        val items = obj["items"] as? JsonArray ?: return null
        return buildImport(this, items) { item ->
            val fields = item as? JsonObject ?: return@buildImport null
            val text = fields["text"].stringContent() ?: return@buildImport null
            val name = fields["name"].stringContent()?.trim()?.takeIf(String::isNotEmpty)
                ?: text.lineSequence().map(String::trim).firstOrNull(String::isNotEmpty)
                    ?.take(60)?.dropLastWhile(Char::isHighSurrogate)?.replace('\t', ' ')?.trimEnd()
                ?: return@buildImport null
            // Only project the v1 fields. Generic aliases, folders, IDs and sync state are unrelated.
            validatedPrompt(name, text, folder = null, tagCount = countExternalTags(fields))
        }
    }
}

/** Count escaped UTF-8 bytes before allocating JSON; input has valid surrogate pairs. */
private fun consumeJsonStringBytes(value: String, budget: Int): Int? {
    var remaining = budget
    if (remaining < 0) return null
    var i = 0
    while (i < value.length) {
        val c = value[i++]
        remaining -= when {
            c == '"' || c == '\\' || c == '\b' || c == '\t' ||
                c == '\n' || c == '\r' || c == '\u000c' -> 2
            c.code < 0x20 -> 6
            c.code < 0x80 -> 1
            c.code < 0x800 -> 2
            c.isHighSurrogate() -> { i++; 4 }
            else -> 3
        }
        if (remaining < 0) return null
    }
    return remaining
}

private fun encodeEntries(prompts: List<PortablePrompt>): JsonArray =
    JsonArray(prompts.map { prompt ->
        JsonObject(mapOf("title" to JsonPrimitive(prompt.title), "content" to JsonPrimitive(prompt.text)))
    })

private fun buildImport(
    adapter: ExternalPromptVaultAdapter,
    entries: JsonArray,
    mapEntry: (JsonElement) -> ExternalVaultPrompt? = ::mapExternalEntry,
): ExternalPromptVaultImport? {
    // A recognized vault shape with zero entries is not a vault; a shape whose entries all fail
    // validation still returns a result so the caller can report the rejected count.
    if (entries.isEmpty()) return null
    var skipped = (entries.size - PortablePromptBackup.MAX_PROMPTS).coerceAtLeast(0)
    val prompts = mutableListOf<ExternalVaultPrompt>()
    for (entry in entries.take(PortablePromptBackup.MAX_PROMPTS)) {
        val mapped = mapEntry(entry)
        if (mapped == null) skipped++ else prompts += mapped
    }
    return ExternalPromptVaultImport.create(adapter.id, adapter.label, prompts, skipped)
}

/** Only bounded string title/text fields are read; ids, timestamps and URLs are ignored. */
private fun mapExternalEntry(entry: JsonElement): ExternalVaultPrompt? {
    val obj = entry as? JsonObject ?: return null
    // Real-world exports often pad names; trimming stays adapter-side, Library rules unchanged.
    // A blank value must not shadow a filled fallback key ({"title": "", "name": "X"}).
    val title = EXTERNAL_TITLE_KEYS.firstNotNullOfOrNull { key ->
        obj[key]?.stringContent()?.trim()?.takeIf { it.isNotEmpty() }
    }
    val text = EXTERNAL_TEXT_KEYS.firstNotNullOfOrNull { key ->
        obj[key]?.stringContent()?.takeIf { it.isNotBlank() }
    }
    return validatedPrompt(title, text, sanitizeExternalFolder(obj), countExternalTags(obj))
}

private fun validatedPrompt(
    title: String?,
    text: String?,
    folder: String?,
    tagCount: Int,
): ExternalVaultPrompt? {
    // A lone surrogate would survive isValid but break strict UTF-8 asset encoding downstream,
    // and one over-limit body would abort the rest of the import; drop the entry instead.
    if (title == null || text == null ||
        hasUnpairedSurrogate(title) || hasUnpairedSurrogate(text) ||
        text.encodeToByteArray().size > MAX_EXTERNAL_PROMPT_TEXT_UTF8_BYTES
    ) return null
    val prompt = PortablePrompt.fromLibrary(title, text).takeIf { it.isValid() } ?: return null
    return ExternalVaultPrompt(prompt, folder, tagCount)
}

/** Folder/category becomes a project name; control characters and whitespace are collapsed. */
private fun sanitizeExternalFolder(obj: JsonObject): String? {
    val raw = EXTERNAL_FOLDER_KEYS.firstNotNullOfOrNull { key ->
        obj[key]?.stringContent()?.takeIf { it.isNotBlank() }
    } ?: return null
    val cleaned = raw
        .map { c -> if (c < ' ') ' ' else c }
        .joinToString("")
        .trim()
        .replace(Regex("\\s+"), " ")
    // Truncate without splitting a surrogate pair.
    val capped = if (cleaned.length <= MAX_EXTERNAL_FOLDER_CHARS) {
        cleaned
    } else {
        val cut = cleaned.take(MAX_EXTERNAL_FOLDER_CHARS)
        if (cut.last().isHighSurrogate()) cut.dropLast(1) else cut
    }
    return capped.ifEmpty { null }
}

/** Tags have no Aistee store; only a bounded count is kept so the import can report them. */
private fun countExternalTags(obj: JsonObject): Int {
    var count = 0
    val tags = obj["tags"] as? JsonArray
    if (tags != null) {
        for (tag in tags) {
            val value = tag.stringContent()
            if (value != null && value.length in 1..MAX_EXTERNAL_TAG_CHARS) count++
            if (count >= MAX_EXTERNAL_TAGS) return MAX_EXTERNAL_TAGS
        }
    }
    val single = obj["tag"]?.stringContent()
    if (single != null && single.length in 1..MAX_EXTERNAL_TAG_CHARS) count++
    return count.coerceAtMost(MAX_EXTERNAL_TAGS)
}

/**
 * Folder/tag mapping plan for an external import: entries with a folder map to a Project
 * Library project named after it (at most [maxFolders] distinct folders, encounter order);
 * everything else lands in the user-chosen default project. Pure: resolution and creation
 * happen in the store.
 */
class ExternalImportPlan private constructor(
    val byFolder: List<Pair<String, List<ExternalVaultPrompt>>>,
    val toDefault: List<ExternalVaultPrompt>,
) {
    val foldersMapped: Int get() = byFolder.size
    val tagsDropped: Int get() = byFolder.sumOf { (_, prompts) -> prompts.sumOf { it.tagCount } } +
        toDefault.sumOf { it.tagCount }

    companion object {
        const val MAX_FOLDERS = 50

        fun plan(
            prompts: List<ExternalVaultPrompt>,
            maxFolders: Int = MAX_FOLDERS,
        ): ExternalImportPlan {
            require(maxFolders in 1..MAX_FOLDERS) { "maxFolders out of range" }
            val byFolder = linkedMapOf<String, MutableList<ExternalVaultPrompt>>()
            val toDefault = mutableListOf<ExternalVaultPrompt>()
            for (prompt in prompts) {
                val folder = prompt.folder ?: run {
                    toDefault += prompt
                    continue
                }
                if (byFolder.size >= maxFolders && folder !in byFolder) {
                    toDefault += prompt
                } else {
                    byFolder.getOrPut(folder) { mutableListOf() }.add(prompt)
                }
            }
            return ExternalImportPlan(byFolder.map { it.key to it.value.toList() }, toDefault.toList())
        }
    }
}

private fun hasUnpairedSurrogate(value: String): Boolean {
    var i = 0
    while (i < value.length) {
        val c = value[i]
        when {
            c.isHighSurrogate() -> {
                if (i + 1 >= value.length || !value[i + 1].isLowSurrogate()) return true
                i += 2
            }
            c.isLowSurrogate() -> return true
            else -> i++
        }
    }
    return false
}

private fun JsonElement?.stringContent(): String? =
    (this as? JsonPrimitive)?.takeIf { it.isString }?.content
