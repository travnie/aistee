package ais.tee.data.preferences

import ais.tee.data.model.WebAiService
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal const val MAX_SETTINGS_ARCHIVE_CHARS = 64 * 1024

/**
 * Versioned portable snapshot of Aistee-owned Web chat metadata: provider layout,
 * per-provider reading controls, tracker blocking, turn-navigation and activity-tracking
 * opt-outs and the preferred identity method. Provider IDs and UI flags only; no URLs, page data,
 * account identifiers, cookies or credentials.
 */
@Serializable
internal data class WebChatSettingsArchive(
    val version: Int,
    val favorites: List<String>,
    val hidden: List<String>,
    val order: List<String>,
    val preferredIdentityMethod: String? = null,
    val providers: List<WebProviderSettingsArchive>,
)

@Serializable
internal data class WebProviderSettingsArchive(
    val provider: String,
    val comfortableWidth: Boolean,
    val trackerBlocking: Boolean,
    val textZoom: Int? = null,
    val turnNavigationDisabled: Boolean,
    /** Absent in archives written before the switch existed. */
    val activityTrackingDisabled: Boolean = false,
)

internal sealed interface WebChatSettingsImportResult {
    data class Imported(val providers: Int) : WebChatSettingsImportResult
    data class Rejected(val reason: String) : WebChatSettingsImportResult
}

private fun resolveWebServiceOrNull(id: String): WebAiService? =
    WebAiService.entries.firstOrNull { it.id.equals(id, ignoreCase = true) }

/**
 * Strict validation before any write. A rejected archive never modifies stored
 * preferences, so failed migrations keep the recoverable previous data.
 */
internal fun validateSettingsArchive(raw: String): WebChatSettingsArchive? {
    if (raw.length > MAX_SETTINGS_ARCHIVE_CHARS) return null
    val archive = runCatching { Json.decodeFromString<WebChatSettingsArchive>(raw) }.getOrNull()
        ?: return null
    if (archive.version != 1) return null
    val providerCount = WebAiService.entries.size
    if (archive.providers.size > providerCount ||
        archive.favorites.size > providerCount ||
        archive.hidden.size > providerCount ||
        archive.order.size > providerCount
    ) return null
    if (archive.favorites.any { resolveWebServiceOrNull(it) == null } ||
        archive.hidden.any { resolveWebServiceOrNull(it) == null } ||
        archive.order.any { resolveWebServiceOrNull(it) == null }
    ) return null
    if (archive.favorites.toSet().size != archive.favorites.size ||
        archive.hidden.toSet().size != archive.hidden.size ||
        archive.order.toSet().size != archive.order.size
    ) return null
    if (archive.preferredIdentityMethod != null &&
        resolvePreferredIdentityMethod(archive.preferredIdentityMethod) == null
    ) return null
    val seen = mutableSetOf<String>()
    for (provider in archive.providers) {
        val service = resolveWebServiceOrNull(provider.provider) ?: return null
        if (!seen.add(service.id)) return null
        if (provider.textZoom != null && provider.textZoom !in webTextZoomOptions) return null
    }
    return archive
}
