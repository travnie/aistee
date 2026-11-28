package ais.tee.data.engine

import ais.tee.data.model.McpAuthorizationServerMetadata
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Request
import okhttp3.Response
import kotlin.coroutines.resume

private const val MAX_REGISTRATION_BYTES = 65_536

/** RFC 7591 compatibility only. One explicit public-client POST; no credential or management token storage. */
internal class McpOAuthRegistration(private val calls: Call.Factory = secureMcpHttpClient()) {
    suspend fun register(server: McpAuthorizationServerMetadata, port: Int): String? {
        currentCoroutineContext().ensureActive()
        if (!server.hasRegistrationEndpoint || !server.supportsS256 ||
            !server.authorizationResponseIssuerRequired || port !in 1..65535) return null
        val url = server.registrationEndpoint?.let(::validatedMetadataEndpoint) ?: return null
        val redirect = mcpOAuthRedirectUri(port)
        val payload = buildJsonObject {
            put("client_name", "Aistee")
            put("application_type", "native")
            put("token_endpoint_auth_method", "none")
            put("redirect_uris", JsonArray(listOf(JsonPrimitive(redirect))))
            put("grant_types", JsonArray(listOf(JsonPrimitive("authorization_code"))))
            put("response_types", JsonArray(listOf(JsonPrimitive("code"))))
        }.toString()
        val request = Request.Builder().url(url).header("Accept", "application/json")
            .post(oneShotMcpBody(payload)).build()
        return withTimeoutOrNull(25_000L) { requestClientId(request, redirect) }
    }

    private suspend fun requestClientId(request: Request, redirect: String): String? =
        suspendCancellableCoroutine { continuation ->
            try {
                val call = calls.newCall(request)
                continuation.invokeOnCancellation { call.cancel() }
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (continuation.isActive) continuation.resume(null)
                    }

                    override fun onResponse(call: Call, response: Response) {
                        val id = runCatching {
                            response.use {
                                if (it.code != 201) return@use null
                                val body = it.body ?: return@use null
                                val mime = body.contentType() ?: return@use null
                                if (mime.type != "application" || mime.subtype != "json") return@use null
                                val bytes = readMetadataBytes(body.byteStream())
                                if (bytes.size > MAX_REGISTRATION_BYTES) return@use null
                                val raw = Charsets.UTF_8.newDecoder()
                                    .onMalformedInput(CodingErrorAction.REPORT)
                                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                                    .decode(ByteBuffer.wrap(bytes)).toString()
                                parsePublicRegistration(raw, redirect)
                            }
                        }.getOrNull()
                        if (continuation.isActive) continuation.resume(id)
                    }
                })
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (continuation.isActive) continuation.resume(null)
            }
        }
}

/** Require the requested public-client binding, never trust server-selected credentials or redirect URIs. */
internal fun parsePublicRegistration(raw: String, redirect: String): String? {
    if (raw.length > MAX_REGISTRATION_BYTES || !hasSafeMcpJsonDepth(raw, 16)) return null
    val obj = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return null
    fun string(key: String) = (obj[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
    fun only(key: String, value: String) = obj[key] == JsonArray(listOf(JsonPrimitive(value)))
    if ("error" in obj || "client_secret" in obj || string("token_endpoint_auth_method") != "none" ||
        !only("redirect_uris", redirect) ||
        ("grant_types" in obj && !only("grant_types", "authorization_code")) ||
        ("response_types" in obj && !only("response_types", "code")) ||
        ("application_type" in obj && string("application_type") != "native")) return null
    return string("client_id")?.takeIf { it.length in 1..2_048 &&
        it.none { char -> char.isWhitespace() || char.isISOControl() } }
}
