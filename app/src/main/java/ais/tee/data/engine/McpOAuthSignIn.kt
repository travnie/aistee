package ais.tee.data.engine

import ais.tee.data.model.McpAuthorizationServerMetadata
import ais.tee.data.model.McpProtectedResourceMetadata
import ais.tee.data.security.OAuthLoopback
import android.os.SystemClock
import java.io.Closeable
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.Request
import okhttp3.Response
import kotlin.coroutines.resume

// Public client metadata: https://bartek.lol/.well-known/aistee-oauth-client.json
internal const val MCP_HOSTED_CLIENT_ID = "https://bartek.lol/.well-known/aistee-oauth-client.json"
internal const val MCP_HOSTED_CALLBACK_PORT = 47836

private const val TOKEN_BYTES = 65_536
private const val MAX_SESSION_SECONDS = 3_600L
private const val DEFAULT_SESSION_SECONDS = 900L
private val bearerTokenPattern = Regex("^[A-Za-z0-9._~+/-]+={0,}$")
// RFC 6749 refresh tokens allow every printable ASCII char except space, quote and backslash.
private val refreshTokenPattern = Regex("^[\\x21\\x23-\\x5B\\x5D-\\x7E]+$")

/** Volatile, exact-resource bearer grant. Never persisted, exported, or shared with providers. */
internal class McpOAuthGrant private constructor(
    private val resource: HttpUrl,
    private val token: String,
    private val expiresAtNanos: Long,
    private val clock: () -> Long,
    /** Present only when the authorization server issued one; persisted encrypted per server. */
    val refreshToken: String? = null,
    /** Public token endpoint / client id captured with the grant, for explicit refresh only. */
    internal var tokenEndpoint: String = "",
    internal var clientId: String = "",
) {
    private val discarded = AtomicBoolean(false)

    fun isUsableFor(endpoint: HttpUrl, nowNanos: Long = clock()): Boolean =
        !discarded.get() && endpoint == resource && expiresAtNanos - nowNanos > 0

    fun authorizationFor(endpoint: HttpUrl, nowNanos: Long = clock()): String? =
        if (isUsableFor(endpoint, nowNanos)) "Bearer $token" else null

    fun remainingMillis(): Long {
        val remaining = expiresAtNanos - clock()
        return if (discarded.get() || remaining <= 0) 0 else (remaining + 999_999L) / 1_000_000L
    }

    fun discard() { discarded.set(true) }

    override fun toString() = "McpOAuthGrant(redacted)"

    companion object {
        fun fromResponse(resource: HttpUrl, raw: String, startedAtNanos: Long,
                         clock: () -> Long = SystemClock::elapsedRealtimeNanos): McpOAuthGrant? {
            if (raw.length > TOKEN_BYTES || !hasSafeMcpJsonDepth(raw, 16)) return null
            val obj = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return null
            if ("error" in obj) return null
            val token = (obj["access_token"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                ?.takeIf { it.length in 1..8_192 && bearerTokenPattern.matches(it) } ?: return null
            val type = (obj["token_type"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
            if (!type.equals("Bearer", ignoreCase = true)) return null
            val seconds = obj["expires_in"]?.let {
                (it as? JsonPrimitive)?.takeUnless { value -> value.isString }?.longOrNull
                    ?.takeIf { value -> value > 0 } ?: return null
            } ?: DEFAULT_SESSION_SECONDS
            // Optional per MCP 2026-07-28: refresh tokens are not guaranteed. When present,
            // capture it for explicit, user-initiated refresh only; never replay automatically.
            val refreshElement = obj["refresh_token"]
            val refresh = when {
                refreshElement == null -> null
                refreshElement is JsonPrimitive && refreshElement.isString ->
                    refreshElement.content.takeIf { it.length in 1..8_192 && refreshTokenPattern.matches(it) }
                        ?: return null
                else -> return null
            }
            // Local cap even if the server offers a longer/unspecified lifetime.
            return McpOAuthGrant(resource, token, startedAtNanos + seconds.coerceAtMost(MAX_SESSION_SECONDS) * 1_000_000_000L, clock, refresh)
        }
    }
}

internal sealed interface McpOAuthResult {
    class Connected(val grant: McpOAuthGrant) : McpOAuthResult {
        override fun toString() = "McpOAuthResult.Connected(redacted)"
    }
    data object Denied : McpOAuthResult
    data object Failed : McpOAuthResult
    data object TimedOut : McpOAuthResult
    /** Server rejected the refresh grant (HTTP 400 invalid_grant); the stored grant must be cleared. */
    data object InvalidGrant : McpOAuthResult
}

/** Internal signal: token endpoint answered 400 with an invalid_grant error body. */
private class InvalidGrantException : Exception()

/** Isolated public-HTTPS token exchange. No redirect, retry, cookies, or persisted refresh token. */
internal class McpOAuthTokenExchange(private val calls: Call.Factory = secureMcpHttpClient(),
                                    private val clock: () -> Long = SystemClock::elapsedRealtimeNanos) {
    suspend fun complete(pending: McpOAuthPending, callbackUrl: String): McpOAuthResult {
        currentCoroutineContext().ensureActive()
        val request = pending.takeExchangeRequest(callbackUrl) ?: return McpOAuthResult.Failed
        val started = clock()
        return try {
            withTimeoutOrNull(25_000L) {
                val grant = requestGrant(request, pending.resource, started)
                if (grant == null || grant.authorizationFor(pending.resource) == null) McpOAuthResult.Failed
                else {
                    grant?.tokenEndpoint = pending.tokenEndpoint.toString()
                    grant?.clientId = pending.clientId
                    McpOAuthResult.Connected(grant)
                }
            } ?: McpOAuthResult.TimedOut
        } catch (_: InvalidGrantException) {
            McpOAuthResult.Failed
        }
    }

    /**
     * Explicit, user-initiated refresh using a stored refresh_token. Never called
     * automatically; a failed or invalid_grant response yields [McpOAuthResult.Failed]
     * so the caller can clear the stored grant instead of retrying.
     */
    suspend fun refreshGrant(
        tokenEndpoint: HttpUrl,
        clientId: String,
        refreshToken: String,
        resource: HttpUrl,
    ): McpOAuthResult {
        currentCoroutineContext().ensureActive()
        val request = buildRefreshRequest(tokenEndpoint, clientId, refreshToken, resource)
        val started = clock()
        return try {
            withTimeoutOrNull(25_000L) {
                val grant = requestGrant(request, resource, started)
                if (grant == null || grant.authorizationFor(resource) == null) McpOAuthResult.Failed
                else {
                    grant.tokenEndpoint = tokenEndpoint.toString()
                    grant.clientId = clientId
                    McpOAuthResult.Connected(grant)
                }
            } ?: McpOAuthResult.TimedOut
        } catch (_: InvalidGrantException) {
            // Only a definitive invalid_grant clears the stored grant; transient
            // network/parse failures stay McpOAuthResult.Failed and keep it.
            McpOAuthResult.InvalidGrant
        }
    }

    companion object {
        /** grant_type=refresh_token form; secrets stay in the POST body, never in a URL. */
        internal fun buildRefreshRequest(
            tokenEndpoint: HttpUrl,
            clientId: String,
            refreshToken: String,
            resource: HttpUrl,
        ): Request {
            val form = FormBody.Builder()
                .add("grant_type", "refresh_token")
                .add("client_id", clientId)
                .add("refresh_token", refreshToken)
                .add("resource", resource.toString())
                .build()
            return Request.Builder().url(tokenEndpoint)
                .header("Accept", "application/json")
                .post(form)
                .build()
        }
    }

    private suspend fun requestGrant(request: Request, resource: HttpUrl, started: Long): McpOAuthGrant? =
        suspendCancellableCoroutine { continuation ->
            try {
                val call = calls.newCall(request)
                continuation.invokeOnCancellation { call.cancel() }
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (continuation.isActive) continuation.resume(null)
                    }

                    override fun onResponse(call: Call, response: Response) {
                        var invalidGrant = false
                        val grant = runCatching {
                            response.use {
                                if (it.code != 200) {
                                    if (it.code == 400) {
                                        val errorBody = it.body
                                        if (errorBody != null) {
                                            val stream = errorBody.byteStream()
                                            val bytes = ByteArray(TOKEN_BYTES + 1)
                                            var size = 0
                                            while (size < bytes.size) {
                                                val n = stream.read(bytes, size, bytes.size - size)
                                                if (n == -1) break
                                                size += n
                                            }
                                            val text = Charsets.UTF_8.newDecoder()
                                                .onMalformedInput(CodingErrorAction.REPLACE)
                                                .onUnmappableCharacter(CodingErrorAction.REPLACE)
                                                .decode(ByteBuffer.wrap(bytes, 0, size)).toString()
                                            if (text.contains("invalid_grant")) invalidGrant = true
                                        }
                                    }
                                    return@use null
                                }
                                val body = it.body ?: return@use null
                                val mime = body.contentType() ?: return@use null
                                if (mime.type != "application" || mime.subtype != "json") return@use null
                                val stream = body.byteStream()
                                val bytes = ByteArray(TOKEN_BYTES + 1)
                                var size = 0
                                while (size < bytes.size) {
                                    val n = stream.read(bytes, size, bytes.size - size)
                                    if (n == -1) break
                                    size += n
                                }
                                if (size > TOKEN_BYTES) return@use null
                                val text = Charsets.UTF_8.newDecoder()
                                    .onMalformedInput(CodingErrorAction.REPORT)
                                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                                    .decode(ByteBuffer.wrap(bytes, 0, size)).toString()
                                McpOAuthGrant.fromResponse(resource, text, started, clock)
                            }
                        }.getOrNull()
                        if (continuation.isActive) {
                            if (invalidGrant) continuation.resumeWith(Result.failure(InvalidGrantException()))
                            else continuation.resume(grant)
                        }
                    }
                })
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (continuation.isActive) continuation.resume(null)
            }
        }
}

/** Browser attempt, scoped to one caller. Cancellation closes the listener and discards late grants. */
internal class McpOAuthSignIn(
    private val exchange: McpOAuthTokenExchange = McpOAuthTokenExchange(),
    private val registration: McpOAuthRegistration = McpOAuthRegistration(),
) {
    /** Explicit DCR action; keep the registered callback bound to the same live listener. */
    suspend fun startRegistered(
        endpoint: String,
        resource: McpProtectedResourceMetadata,
        server: McpAuthorizationServerMetadata,
    ): Attempt? {
        val listener = OAuthLoopback.open()
        var transferred = false
        try {
            // Validate the complete OAuth binding before a side-effecting registration POST.
            if (McpOAuthPending.prepare(endpoint, resource, server, "registration-preflight", listener.port) == null) return null
            val clientId = registration.register(server, listener.port, resource.scopes) ?: return null
            currentCoroutineContext().ensureActive()
            val pending = McpOAuthPending.prepare(endpoint, resource, server, clientId, listener.port) ?: return null
            return Attempt(listener, pending, exchange, registeredClientId = clientId).also { transferred = true }
        } finally {
            if (!transferred) listener.close()
        }
    }

    /** CIMD only when the inspected issuer advertises it. No DCR or implicit fallback. */
    fun startHosted(
        endpoint: String,
        resource: McpProtectedResourceMetadata,
        server: McpAuthorizationServerMetadata,
    ): Attempt? {
        if (!server.supportsClientMetadata) return null
        return startOnPort(endpoint, resource, server, MCP_HOSTED_CLIENT_ID, MCP_HOSTED_CALLBACK_PORT)
    }

    fun start(
        endpoint: String,
        resource: McpProtectedResourceMetadata,
        server: McpAuthorizationServerMetadata,
        clientId: String,
    ): Attempt? = startOnPort(endpoint, resource, server, clientId, 0)

    private fun startOnPort(
        endpoint: String,
        resource: McpProtectedResourceMetadata,
        server: McpAuthorizationServerMetadata,
        clientId: String,
        port: Int,
    ): Attempt? {
        val listener = OAuthLoopback.open(port)
        return try {
            val pending = McpOAuthPending.prepare(endpoint, resource, server, clientId, listener.port)
            if (pending == null) {
                listener.close()
                null
            } else Attempt(listener, pending, exchange)
        } catch (error: Exception) {
            listener.close()
            throw error
        }
    }

    internal class Attempt(
        private val listener: OAuthLoopback,
        private val pending: McpOAuthPending,
        private val exchange: McpOAuthTokenExchange,
        val registeredClientId: String? = null,
    ) : Closeable {
        val authorizationUrl: String get() = pending.authorizationUrl
        private val closed = AtomicBoolean(false)
        private val started = AtomicBoolean(false)

        suspend fun finish(): McpOAuthResult {
            if (closed.get() || !started.compareAndSet(false, true)) return McpOAuthResult.Failed
            val callback = await()
            if (closed.get()) return McpOAuthResult.Failed
            val result = when (callback) {
                is OAuthLoopback.Outcome.Received -> exchange.complete(pending, callback.callbackUrl)
                OAuthLoopback.Outcome.Denied -> McpOAuthResult.Denied
                OAuthLoopback.Outcome.TimedOut -> McpOAuthResult.TimedOut
                else -> McpOAuthResult.Failed
            }
            if (closed.get()) {
                (result as? McpOAuthResult.Connected)?.grant?.discard()
                return McpOAuthResult.Failed
            }
            return result
        }

        private suspend fun await(): OAuthLoopback.Outcome? = suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { close() }
            Dispatchers.IO.dispatch(continuation.context, Runnable {
                val outcome = runCatching {
                    listener.await(MCP_OAUTH_CALLBACK_PATH, 300_000L, pending::inspectCallback)
                }.getOrNull()
                if (continuation.isActive) continuation.resume(outcome)
            })
        }

        override fun close() {
            closed.set(true)
            listener.close()
        }

        override fun toString() = "McpOAuthSignIn.Attempt(redacted)"
    }
}
