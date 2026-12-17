package ais.tee.data.engine

import ais.tee.data.model.McpAuthorizationServerMetadata
import ais.tee.data.model.McpProtectedResourceMetadata
import ais.tee.data.security.OAuthLoopback
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.atomic.AtomicBoolean
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink

private val oauthRandom = SecureRandom()
private val reservedQuery = setOf("client_id", "client_secret", "redirect_uri", "response_type",
    "response_mode", "scope", "state", "resource", "code_challenge", "code_challenge_method",
    "request", "request_uri", "nonce", "grant_type", "code", "code_verifier", "refresh_token")
internal const val MCP_OAUTH_CALLBACK_PATH = "/mcp/oauth/callback"
internal fun mcpOAuthRedirectUri(port: Int) = "http://127.0.0.1:$port$MCP_OAUTH_CALLBACK_PATH"

/** One explicitly chosen public client. No client credentials. */
internal class McpOAuthPending private constructor(
    val authorizationUrl: String,
    val redirectUri: String,
    internal val resource: HttpUrl,
    private val resourceIdentifier: String,
    private val issuer: String,
    /** Public token endpoint and public client id; needed to redeem a refresh grant later. */
    internal val tokenEndpoint: HttpUrl,
    internal val clientId: String,
    private val state: String,
    private val verifier: String,
) {
    private val consumed = AtomicBoolean(false)

    private class Callback(val disposition: OAuthLoopback.Disposition, val code: String? = null) {
        override fun toString() = "McpOAuthCallback(redacted)"
    }

    /** Ignore forged/ambiguous redirects. Only valid errors consume without token exchange. */
    fun inspectCallback(url: String): OAuthLoopback.Disposition? {
        if (consumed.get()) return null
        val callback = evaluate(url) ?: return null
        return if (callback.disposition == OAuthLoopback.Disposition.CODE) callback.disposition
        else callback.disposition.takeIf { consumed.compareAndSet(false, true) }
    }

    /** Consume the code exactly once. Never put the verifier, code or token in a URL. */
    fun takeExchangeRequest(callbackUrl: String): Request? {
        if (consumed.get()) return null
        val callback = evaluate(callbackUrl) ?: return null
        val code = callback.code ?: return null
        if (!consumed.compareAndSet(false, true)) return null
        val form = FormBody.Builder()
            .add("grant_type", "authorization_code")
            .add("client_id", clientId)
            .add("redirect_uri", redirectUri)
            .add("code", code)
            .add("code_verifier", verifier)
            .add("resource", resourceIdentifier)
            .build()
        val oneShot = object : RequestBody() {
            override fun contentType() = form.contentType()
            override fun contentLength() = form.contentLength()
            override fun writeTo(sink: BufferedSink) = form.writeTo(sink)
            override fun isOneShot() = true
        }
        return Request.Builder().url(tokenEndpoint)
            .header("Accept", "application/json")
            .post(oneShot).build()
    }

    private fun evaluate(raw: String): Callback? {
        if (raw.length > 8_192 || raw.any { it.isISOControl() }) return null
        val callback = runCatching { URI(raw) }.getOrNull() ?: return null
        val expected = URI(redirectUri)
        if (callback.scheme != expected.scheme || callback.host != expected.host ||
            callback.port != expected.port || callback.rawPath != expected.rawPath ||
            callback.rawFragment != null || callback.rawUserInfo != null) return null
        val params = decodeOAuthQuery(callback.rawQuery) ?: return null
        val returnedState = params["state"] ?: return null
        if (!MessageDigest.isEqual(returnedState.toByteArray(StandardCharsets.UTF_8),
                state.toByteArray(StandardCharsets.US_ASCII))) return null
        // RFC 9207: prevent issuer mix-up before disclosing the code/verifier.
        if (params["iss"] != issuer) return null
        if (params["client_id"]?.let { it != clientId } == true) return null
        val error = params["error"]
        if (error != null) {
            if (params.containsKey("code") || error.isBlank()) return null
            return Callback(if (error == "access_denied") OAuthLoopback.Disposition.DENIED
                else OAuthLoopback.Disposition.FAILED)
        }
        val code = params["code"]?.takeIf { it.isNotBlank() && it.length <= 4_096 &&
            it.all { char -> char.code in 0x20..0x7e } } ?: return null
        return Callback(OAuthLoopback.Disposition.CODE, code)
    }

    override fun toString() = "McpOAuthPending(redacted)"

    companion object {
        /** Caller opens a fresh loopback listener before exposing the browser URL. */
        fun prepare(
            endpoint: String,
            resource: McpProtectedResourceMetadata,
            server: McpAuthorizationServerMetadata,
            clientId: String,
            port: Int,
        ): McpOAuthPending? {
            val target = validatedMcpEndpoint(endpoint) ?: return null
            if (validatedMcpEndpoint(resource.resource) != target ||
                server.issuer !in resource.authorizationServers ||
                validatedMcpEndpoint(server.issuer) == null || !server.supportsS256 ||
                !server.authorizationResponseIssuerRequired ||
                port !in 1..65535 || clientId.length !in 1..2_048 ||
                clientId.any { it.isWhitespace() || it.isISOControl() } ||
                resource.scopes.size > 64 || resource.scopes.any { !validScope(it) }) return null
            val authorization = checkedOAuthEndpoint(server.authorizationEndpoint) ?: return null
            val token = checkedOAuthEndpoint(server.tokenEndpoint) ?: return null
            val redirect = mcpOAuthRedirectUri(port)
            val state = randomUrlSafe(32)
            val verifier = randomUrlSafe(64)
            val challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(StandardCharsets.US_ASCII)))
            val url = authorization.newBuilder()
                .addQueryParameter("response_type", "code")
                .addQueryParameter("client_id", clientId)
                .addQueryParameter("redirect_uri", redirect)
                .addQueryParameter("resource", resource.resource)
                .addQueryParameter("state", state)
                .addQueryParameter("code_challenge", challenge)
                .addQueryParameter("code_challenge_method", "S256")
                .apply {
                    if (resource.scopes.isNotEmpty()) addQueryParameter("scope", resource.scopes.distinct().joinToString(" "))
                }.build()
            return McpOAuthPending(url.toString(), redirect, target, resource.resource, server.issuer, token,
                clientId, state, verifier)
        }

        private fun checkedOAuthEndpoint(raw: String): HttpUrl? =
            validatedMetadataEndpoint(raw)?.takeUnless { url ->
                url.queryParameterNames.any { it.lowercase() in reservedQuery }
            }

        private fun randomUrlSafe(size: Int): String =
            Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(size).also(oauthRandom::nextBytes))
    }
}

private fun decodeOAuthQuery(raw: String?): Map<String, String>? {
    if (raw == null) return null
    val result = mutableMapOf<String, String>()
    for (entry in raw.split('&')) {
        val divider = entry.indexOf('=')
        if (divider < 1) return null
        val key = runCatching { URLDecoder.decode(entry.substring(0, divider), "UTF-8") }.getOrNull() ?: return null
        val value = runCatching { URLDecoder.decode(entry.substring(divider + 1), "UTF-8") }.getOrNull() ?: return null
        if (key.any { it.isISOControl() } || value.any { it.isISOControl() } ||
            result.put(key, value) != null) return null
    }
    return result
}
