package ais.tee.data.preferences

import android.content.Context

/**
 * The user's own dot email address. Device-local: this file is intentionally not part of the explicit
 * backup/device-transfer allowlist.
 */
internal class AssistantHandoffPreferencesStore(context: Context) {
    private val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    fun loadDotAddress(): String = preferences.getString(DOT_ADDRESS_KEY, null).orEmpty()

    fun saveDotAddress(address: String) {
        preferences.edit().putString(DOT_ADDRESS_KEY, address).apply()
    }

    private companion object {
        const val PREFERENCES_NAME = "assistant_handoff_preferences"
        const val DOT_ADDRESS_KEY = "dot_address"
    }
}
