package ais.tee.data.preferences

import android.content.Context
import ais.tee.data.model.ProviderIdentityMethod
import ais.tee.data.model.WebAiService
import ais.tee.data.model.WebProviderLayout
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal fun resolveWebService(id: String?): WebAiService =
    WebAiService.entries.firstOrNull { service ->
        id?.equals(service.id, ignoreCase = true) == true
    } ?: WebAiService.CLAUDE

internal fun resolveWebServices(ids: Set<String>): Set<WebAiService> =
    WebAiService.entries.filterTo(linkedSetOf()) { service ->
        ids.any { id -> id.equals(service.id, ignoreCase = true) }
    }

internal fun resolveFavoriteWebServices(ids: Set<String>): Set<WebAiService> =
    resolveWebServices(ids)

internal fun resolveDisabledTurnNavigationServices(ids: Set<String>): Set<WebAiService> =
    resolveWebServices(ids)

private const val MAX_RECENT_WEB_SERVICES = 4

internal fun resolveRecentWebServices(ids: String?): List<WebAiService> =
    ids?.take(256)?.split(',')?.mapNotNull { id ->
        WebAiService.entries.firstOrNull { it.id.equals(id, ignoreCase = true) }
    }?.distinct()?.take(MAX_RECENT_WEB_SERVICES).orEmpty()

internal fun recentWebServicesAfterSelection(
    previous: List<WebAiService>,
    selected: WebAiService,
): List<WebAiService> = (listOf(selected) + previous).distinct().take(MAX_RECENT_WEB_SERVICES)

internal fun resolvePreferredIdentityMethod(id: String?): ProviderIdentityMethod? =
    ProviderIdentityMethod.entries.firstOrNull { method ->
        id?.equals(method.name, ignoreCase = true) == true
    }

internal val webTextZoomOptions = listOf(100, 110, 125, 150, 175, 200)

internal fun resolveWebTextZoom(value: String?): Int? =
    value?.toIntOrNull()?.takeIf { it in webTextZoomOptions }

internal class WebChatPreferencesStore(context: Context) {
    private val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    fun loadSelectedService(): WebAiService = resolveWebService(
        preferences.getString(SELECTED_SERVICE_KEY, null)
    )

    // Provider IDs only. No conversation URLs, page data or account identifiers.
    fun loadRecentWebServices(): List<WebAiService> = resolveRecentWebServices(
        preferences.getString(RECENT_SERVICES_KEY, null)
    )

    fun saveSelectedService(service: WebAiService) {
        // First run and upgrades: retain the previous selection, including default Claude.
        val previous = loadRecentWebServices().ifEmpty { listOf(loadSelectedService()) }
        val recent = recentWebServicesAfterSelection(previous, service)
        preferences.edit()
            .putString(SELECTED_SERVICE_KEY, service.id)
            .putString(RECENT_SERVICES_KEY, recent.joinToString(",") { it.id })
            .apply()
    }

    fun loadProviderLayout(): WebProviderLayout = WebProviderLayout(
        favorites = resolveFavoriteWebServices(preferences.getStringSet(FAVORITE_SERVICES_KEY, emptySet()).orEmpty()),
        hidden = resolveWebServices(preferences.getStringSet(HIDDEN_SERVICES_KEY, emptySet()).orEmpty()),
        order = preferences.getString(PROVIDER_ORDER_KEY, null).orEmpty().split(',').mapNotNull { id ->
            WebAiService.entries.firstOrNull { it.id.equals(id, ignoreCase = true) }
        }.distinct(),
    )

    fun saveProviderLayout(layout: WebProviderLayout) {
        preferences.edit()
            .putStringSet(FAVORITE_SERVICES_KEY, layout.favorites.mapTo(linkedSetOf()) { it.id })
            .putStringSet(HIDDEN_SERVICES_KEY, layout.hidden.mapTo(linkedSetOf()) { it.id })
            .putString(PROVIDER_ORDER_KEY, layout.order.distinct().joinToString(",") { it.id })
            .apply()
    }

    fun loadDisabledTurnNavigationServices(): Set<WebAiService> =
        resolveDisabledTurnNavigationServices(
            preferences.getStringSet(DISABLED_TURN_NAVIGATION_KEY, emptySet()).orEmpty()
        )

    fun saveDisabledTurnNavigationServices(disabled: Set<WebAiService>) {
        preferences.edit()
            .putStringSet(DISABLED_TURN_NAVIGATION_KEY, disabled.mapTo(linkedSetOf()) { it.id })
            .apply()
    }

    /** Providers whose generating/unread tracking the user turned off. On by default. */
    fun loadDisabledActivityTrackingServices(): Set<WebAiService> =
        resolveWebServices(preferences.getStringSet(DISABLED_ACTIVITY_TRACKING_KEY, emptySet()).orEmpty())

    fun saveDisabledActivityTrackingServices(disabled: Set<WebAiService>) {
        preferences.edit()
            .putStringSet(DISABLED_ACTIVITY_TRACKING_KEY, disabled.mapTo(linkedSetOf()) { it.id })
            .apply()
    }

    fun loadComfortableWidth(service: WebAiService): Boolean =
        preferences.getBoolean(COMFORTABLE_WIDTH_PREFIX + service.id, false)

    fun saveComfortableWidth(service: WebAiService, enabled: Boolean) {
        preferences.edit().putBoolean(COMFORTABLE_WIDTH_PREFIX + service.id, enabled).apply()
    }

    fun loadTrackerBlocking(service: WebAiService): Boolean =
        preferences.getBoolean(TRACKER_BLOCKING_PREFIX + service.id, false)

    fun saveTrackerBlocking(service: WebAiService, enabled: Boolean) {
        preferences.edit().putBoolean(TRACKER_BLOCKING_PREFIX + service.id, enabled).apply()
    }

    fun loadTextZoom(service: WebAiService): Int? =
        resolveWebTextZoom(preferences.getString(TEXT_ZOOM_PREFIX + service.id, null))

    fun saveTextZoom(service: WebAiService, percent: Int?) {
        require(percent == null || percent in webTextZoomOptions)
        val editor = preferences.edit()
        if (percent == null) editor.remove(TEXT_ZOOM_PREFIX + service.id)
        else editor.putString(TEXT_ZOOM_PREFIX + service.id, percent.toString())
        editor.apply()
    }

    /** Opt-in bounded provider diagnostic event log. Off by default; no page data is stored. */
    fun loadDiagnosticLogEnabled(): Boolean =
        preferences.getBoolean(DIAGNOSTIC_LOG_ENABLED_KEY, false)

    fun saveDiagnosticLogEnabled(enabled: Boolean) {
        preferences.edit().putBoolean(DIAGNOSTIC_LOG_ENABLED_KEY, enabled).apply()
    }

    /** Plaintext portable snapshot of Aistee-owned Web chat settings. Caller must disclose scope. */
    fun exportSettingsArchive(): String {
        val layout = loadProviderLayout()
        val disabledTurnNavigation = loadDisabledTurnNavigationServices()
        val disabledActivityTracking = loadDisabledActivityTrackingServices()
        return Json.encodeToString(
            WebChatSettingsArchive(
                version = 1,
                favorites = layout.favorites.map { it.id },
                hidden = layout.hidden.map { it.id },
                order = layout.order.map { it.id },
                preferredIdentityMethod = loadPreferredIdentityMethod()?.name,
                providers = WebAiService.entries.map { service ->
                    WebProviderSettingsArchive(
                        provider = service.id,
                        comfortableWidth = loadComfortableWidth(service),
                        trackerBlocking = loadTrackerBlocking(service),
                        textZoom = loadTextZoom(service),
                        turnNavigationDisabled = service in disabledTurnNavigation,
                        activityTrackingDisabled = service in disabledActivityTracking,
                    )
                },
            )
        )
    }

    /**
     * Validated atomic replace of the Web chat settings sections. An invalid archive
     * is rejected before any write, so existing preferences stay untouched on failure.
     */
    fun importSettingsArchive(raw: String): WebChatSettingsImportResult {
        val archive = validateSettingsArchive(raw)
            ?: return WebChatSettingsImportResult.Rejected("Invalid Web chat settings backup")
        val editor = preferences.edit()
        editor.putStringSet(FAVORITE_SERVICES_KEY, archive.favorites.toSet())
            .putStringSet(HIDDEN_SERVICES_KEY, archive.hidden.toSet())
            .putString(PROVIDER_ORDER_KEY, archive.order.joinToString(","))
        if (archive.preferredIdentityMethod == null) {
            editor.remove(PREFERRED_IDENTITY_METHOD_KEY)
        } else {
            editor.putString(PREFERRED_IDENTITY_METHOD_KEY, archive.preferredIdentityMethod)
        }
        val disabledTurnNavigation = mutableSetOf<String>()
        val disabledActivityTracking = mutableSetOf<String>()
        // True snapshot replace: clear every per-provider key first so providers missing
        // from the archive do not keep stale values.
        WebAiService.entries.forEach { service ->
            editor.remove(COMFORTABLE_WIDTH_PREFIX + service.id)
                .remove(TRACKER_BLOCKING_PREFIX + service.id)
                .remove(TEXT_ZOOM_PREFIX + service.id)
        }
        archive.providers.forEach { provider ->
            val id = WebAiService.entries.first { it.id.equals(provider.provider, ignoreCase = true) }.id
            editor.putBoolean(COMFORTABLE_WIDTH_PREFIX + id, provider.comfortableWidth)
                .putBoolean(TRACKER_BLOCKING_PREFIX + id, provider.trackerBlocking)
            if (provider.textZoom == null) {
                editor.remove(TEXT_ZOOM_PREFIX + id)
            } else {
                editor.putString(TEXT_ZOOM_PREFIX + id, provider.textZoom.toString())
            }
            if (provider.turnNavigationDisabled) disabledTurnNavigation.add(id)
            if (provider.activityTrackingDisabled) disabledActivityTracking.add(id)
        }
        editor.putStringSet(DISABLED_TURN_NAVIGATION_KEY, disabledTurnNavigation)
        editor.putStringSet(DISABLED_ACTIVITY_TRACKING_KEY, disabledActivityTracking)
        editor.apply()
        return WebChatSettingsImportResult.Imported(providers = archive.providers.size)
    }

    fun loadPreferredIdentityMethod(): ProviderIdentityMethod? = resolvePreferredIdentityMethod(
        preferences.getString(PREFERRED_IDENTITY_METHOD_KEY, null)
    )

    /** Stores only a local UI preference. No identity token, cookie or provider session is copied. */
    fun savePreferredIdentityMethod(method: ProviderIdentityMethod?) {
        val editor = preferences.edit()
        if (method == null) {
            editor.remove(PREFERRED_IDENTITY_METHOD_KEY)
        } else {
            editor.putString(PREFERRED_IDENTITY_METHOD_KEY, method.name)
        }
        editor.apply()
    }

    private companion object {
        const val PREFERENCES_NAME = "web_chat_preferences"
        const val SELECTED_SERVICE_KEY = "selected_service"
        const val RECENT_SERVICES_KEY = "recent_web_services"
        const val FAVORITE_SERVICES_KEY = "favorite_services"
        const val HIDDEN_SERVICES_KEY = "hidden_services"
        const val PROVIDER_ORDER_KEY = "provider_order"
        const val PREFERRED_IDENTITY_METHOD_KEY = "preferred_identity_method"
        const val DISABLED_TURN_NAVIGATION_KEY = "disabled_turn_navigation_services"
        const val DISABLED_ACTIVITY_TRACKING_KEY = "disabled_activity_tracking_services"
        const val COMFORTABLE_WIDTH_PREFIX = "comfortable_width_"
        const val TRACKER_BLOCKING_PREFIX = "tracker_blocking_"
        const val TEXT_ZOOM_PREFIX = "text_zoom_"
        const val DIAGNOSTIC_LOG_ENABLED_KEY = "diagnostic_log_enabled"
    }
}
