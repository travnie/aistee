package ais.tee.web

import ais.tee.data.model.WebAiService
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** Bounded, opt-in event log for provider adapter lifecycle, page detection and fallback paths. */
enum class ProviderDiagnosticEvent {
    WEBVIEW_CREATED,
    PAGE_STARTED,
    PAGE_COMMITTED,
    PAGE_FINISHED,
    PROVIDER_PAGE,
    OFF_PROVIDER_PAGE,
    LOAD_FAILED,
    GET_RETRY_OFFERED,
    SSL_ERROR_BLOCKED,
    RENDERER_GONE,
    PROVIDER_TWEAKS_APPLIED,
}

internal data class ProviderDiagnosticEntry(
    val timestampUtc: Long,
    val providerId: String,
    val event: ProviderDiagnosticEvent,
    val detail: String,
) {
    fun render(): String = buildString {
        append(TIMESTAMP_FORMATTER.format(Instant.ofEpochMilli(timestampUtc)))
        append(' ').append(providerId)
        append(' ').append(event.name.lowercase())
        if (detail.isNotEmpty()) append(' ').append(detail)
    }
}

private val TIMESTAMP_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'").withZone(ZoneOffset.UTC)

private const val MAX_DETAIL_CHARS = 120

/**
 * Keeps URLs host-only: paths, query strings (tokens) and fragments never reach the log.
 * Newlines and control characters are collapsed so every entry renders on one line.
 */
internal fun sanitizeDiagnosticDetail(raw: String?): String {
    if (raw == null) return ""
    val withoutUrls = raw.replace(Regex("['\"]{0,2}https?://[^\\s\"']+['\"]{0,2}")) { match ->
        val url = match.value.removePrefix("\"").removePrefix("'").removeSuffix("\"").removeSuffix("'")
        val host = providerDiagnosticsHost(url)
        if (host != null) "host=$host" else "host=unavailable"
    }
    return withoutUrls
        .map { c -> if (c == '\n' || c == '\r' || c < ' ') ' ' else c }
        .joinToString("")
        .trim()
        .take(MAX_DETAIL_CHARS)
}

/**
 * Ring buffer of sanitized entries. Recording is a no-op while [enabled] is false;
 * the log is opt-in and off by default. No page text, full URLs, cookies, tokens,
 * form values or file names are stored.
 */
internal class ProviderDiagnosticLog(
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    init {
        require(maxEntries in 1..MAX_MAX_ENTRIES) { "maxEntries out of range" }
    }

    @Volatile
    var enabled: Boolean = false

    private val lock = Any()
    private val entries = ArrayDeque<ProviderDiagnosticEntry>(maxEntries)

    fun record(service: WebAiService, event: ProviderDiagnosticEvent, detail: String? = null) {
        if (!enabled) return
        val entry = ProviderDiagnosticEntry(
            timestampUtc = clock(),
            providerId = service.id,
            event = event,
            detail = sanitizeDiagnosticDetail(detail),
        )
        synchronized(lock) {
            if (entries.size == maxEntries) entries.removeFirst()
            entries.addLast(entry)
        }
    }

    fun snapshot(): List<ProviderDiagnosticEntry> = synchronized(lock) { entries.toList() }

    fun clear() = synchronized(lock) { entries.clear() }

    fun render(): String = buildString {
        appendLine("Aistee provider diagnostic log (opt-in, bounded)")
        val snapshot = snapshot()
        if (snapshot.isEmpty()) {
            append("No events recorded.")
        } else {
            snapshot.forEach { entry -> appendLine(entry.render()) }
        }
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES = 200
        const val MAX_MAX_ENTRIES = 1_000
    }
}

/** Process-wide log instance; [ProviderDiagnosticLog.enabled] mirrors the opt-in preference. */
internal object ProviderDiagnosticLogStore {
    val log = ProviderDiagnosticLog()

    fun syncEnabled(enabled: Boolean) {
        log.enabled = enabled
    }
}
