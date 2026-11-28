package ais.tee.data.engine

import ais.tee.data.model.McpAuthorizationServerMetadata
import ais.tee.data.model.parsePublicMcpRegistration
import ais.tee.data.model.MAX_MCP_REGISTRATION_BYTES
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Request
import okhttp3.Response
import kotlin.coroutines.resume

/** RFC 7591 compatibility only. One explicit public-client POST; no credential or management token storage. */
internal class McpOAuthRegistration(private val calls: Call.Factory = secureMcpHttpClient()) {
    suspend fun register(server: McpAuthorizationServerMetadata, port: Int, scopes: List<String> = emptyList()): String? {
        currentCoroutineContext().ensureActive()
        if (!server.hasRegistrationEndpoint || !server.supportsS256 ||
            !server.authorizationResponseIssuerRequired || port !in 1..65535 ||
            scopes.size > 64 || scopes.any { !validScope(it) }) return null
        val url = server.registrationEndpoint?.let(::validatedMetadataEndpoint) ?: return null
        val redirect = mcpOAuthRedirectUri(port)
        val payload = buildJsonObject {
            put("client_name", "Aistee")
            put("application_type", "native")
            put("token_endpoint_auth_method", "none")
            put("redirect_uris", JsonArray(listOf(JsonPrimitive(redirect))))
            put("grant_types", JsonArray(listOf(JsonPrimitive("authorization_code"))))
            put("response_types", JsonArray(listOf(JsonPrimitive("code"))))
            if (scopes.isNotEmpty()) put("scope", scopes.distinct().joinToString(" "))
        }.toString()
        val request = Request.Builder().url(url).header("Accept", "application/json")
            .post(oneShotMcpBody(payload)).build()
        return withTimeoutOrNull(25_000L) { requestClientId(request, redirect, scopes) }
    }

    private suspend fun requestClientId(request: Request, redirect: String, scopes: List<String>): String? =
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
                                if (bytes.size > MAX_MCP_REGISTRATION_BYTES) return@use null
                                val raw = Charsets.UTF_8.newDecoder()
                                    .onMalformedInput(CodingErrorAction.REPORT)
                                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                                    .decode(ByteBuffer.wrap(bytes)).toString()
                                parsePublicMcpRegistration(raw, redirect, scopes)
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
