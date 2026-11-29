package ais.tee.data.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

const val MAX_MCP_REGISTRATION_BYTES = 65_536

fun validMcpOAuthScope(scope: String): Boolean = scope.length in 1..128 &&
    scope.all { it.code == 0x21 || it.code in 0x23..0x5b || it.code in 0x5d..0x7e }

/** Require the requested public-client binding, never trust server-selected credentials or redirect URIs. */
fun parsePublicMcpRegistration(raw: String, redirect: String, requestedScopes: List<String> = emptyList()): String? {
    if (raw.length > MAX_MCP_REGISTRATION_BYTES || !hasBoundedMcpJsonDepth(raw, 16)) return null
    val obj = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return null
    fun string(key: String) = (obj[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
    fun only(key: String, value: String) = obj[key] == JsonArray(listOf(JsonPrimitive(value)))
    if ("error" in obj || "client_secret" in obj || string("token_endpoint_auth_method") != "none" ||
        !only("redirect_uris", redirect) ||
        ("grant_types" in obj && !only("grant_types", "authorization_code")) ||
        ("response_types" in obj && !only("response_types", "code")) ||
        ("application_type" in obj && string("application_type") != "native")) return null
    if ("scope" in obj) {
        val scopes = string("scope")?.takeIf { it.length <= 8_192 }?.split(' ') ?: return null
        if (scopes.size > 64 || scopes.any { !validMcpOAuthScope(it) } ||
            !scopes.containsAll(requestedScopes)) return null
    }
    return string("client_id")?.takeIf { it.length in 1..2_048 &&
        it.none { char -> char.isWhitespace() || char.isISOControl() } }
}
