package ais.tee.data.engine

import ais.tee.data.model.McpToolCatalog
import ais.tee.data.model.parseMcpToolResult
import java.util.Base64
import ais.tee.data.model.MAX_MCP_ENDPOINT_LENGTH
import ais.tee.data.streambench.StreambenchPublicDns
import java.io.ByteArrayOutputStream
import java.io.BufferedReader
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.net.Proxy
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.Authenticator
import okhttp3.Call
import okhttp3.Callback
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

private class McpDispatchBlockedException : Exception()

private const val JSON_RPC_FIELD = "jsonrpc"
private const val JSON_RPC_ID_FIELD = "id"
private const val JSON_RPC_RESULT_FIELD = "result"
private const val JSON_RPC_METHOD_FIELD = "method"
private const val MCP_VERSION = "2026-07-28"
private const val MAX_RESPONSE_BYTES = 256_000
private const val MAX_REMOTE_JSON_DEPTH = 64
private const val MAX_CATALOG_PAGES = 16
private const val TOTAL_DISCOVERY_MILLIS = 40_000L
private const val MAX_CURSOR_LENGTH = 2_048
internal val MCP_SERVER_ID = Regex("^[A-Za-z0-9_-]{1,20}$")
private val JSON_CONTENT_TYPE = "application/json; charset=utf-8".toMediaType()

/** Coarse metadata-only failure reasons for a future user-reviewed connection diagnostic. */
internal enum class McpDiscoveryFailure {
    INVALID_ENDPOINT, INVALID_RESPONSE, NETWORK_FAILURE, TIMEOUT,
}

internal sealed interface McpDiscoveryOutcome {
    data class Success(val catalog: McpToolCatalog) : McpDiscoveryOutcome
    data class Failure(val reason: McpDiscoveryFailure) : McpDiscoveryOutcome
    data class AuthorizationRequired(val challenge: McpAuthorizationChallenge, val requestSent: Boolean = true) : McpDiscoveryOutcome
}

/**
 * On-demand Streamable HTTP tools/list discovery for MCP 2026-07-28.
 *
 * Not a background connection, saved server registry, authentication flow, or tool executor.
 * The caller must be an explicit user "test/discover" action. Only metadata and schemas are
 * returned through the existing McpToolCatalog. No model or WebView may invoke this directly.
 *
 * Earlier, initialize-based MCP versions need a separate, negotiated session transport.
 */
/**
 * Production calls use a fresh isolated client. A Call.Factory may be injected for JVM
 * tests only, not reused from provider transports with authentication or logging hooks.
 */
internal fun secureMcpHttpClient(dns: Dns = Dns.SYSTEM): OkHttpClient =
    OkHttpClient.Builder()
        .dns(StreambenchPublicDns(dns))
        .cookieJar(CookieJar.NO_COOKIES)
        .authenticator(Authenticator.NONE)
        .proxyAuthenticator(Authenticator.NONE)
        .proxy(Proxy.NO_PROXY)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .callTimeout(20, TimeUnit.SECONDS)
        .build()

internal class McpHttpDiscovery(
    private val calls: Call.Factory = secureMcpHttpClient(),
    private val random: SecureRandom = SecureRandom(),
    private val authorization: McpOAuthGrant? = null,
) {

    fun withAuthorization(grant: McpOAuthGrant?) = McpHttpDiscovery(calls, random, grant)

    suspend fun discover(endpoint: String, serverId: String): McpToolCatalog? =
        (discoverChecked(endpoint, serverId) as? McpDiscoveryOutcome.Success)?.catalog

    suspend fun discoverChecked(
        endpoint: String, serverId: String, requestScope: NativeToolRequestScope? = null,
    ): McpDiscoveryOutcome =
        withTimeoutOrNull(TOTAL_DISCOVERY_MILLIS) {
            withContext(Dispatchers.IO) {
            if (!MCP_SERVER_ID.matches(serverId)) {
                return@withContext McpDiscoveryOutcome.Failure(McpDiscoveryFailure.INVALID_ENDPOINT)
            }
            val url: HttpUrl = validatedMcpEndpoint(endpoint)
                ?: return@withContext McpDiscoveryOutcome.Failure(McpDiscoveryFailure.INVALID_ENDPOINT)
            try {
                val generation = ByteArray(16).also(random::nextBytes)
                    .joinToString("") { "%02x".format(it.toInt() and 0xff) }
                val pages = mutableListOf<String>()
                val seenCursors = mutableSetOf<String>()
                var cursor: String? = null
                do {
                    currentCoroutineContext().ensureActive()
                    val id = pages.size + 1
                    val requestJson = toolsListRequest(id, cursor)
                    val request = Request.Builder()
                        .url(url)
                        .post(oneShotMcpBody(requestJson))
                        .header("Accept", "application/json, text/event-stream")
                        .header("MCP-Protocol-Version", MCP_VERSION)
                        .header("Mcp-Method", "tools/list")
                        .build()
                    val responseJson = requestPage(request, id, requestScope?.let { it::tryEnqueue })
                        ?: return@withContext McpDiscoveryOutcome.Failure(
                            McpDiscoveryFailure.INVALID_RESPONSE
                        )
                    pages += responseJson
                    val result = Json.parseToJsonElement(responseJson).jsonObject[JSON_RPC_RESULT_FIELD]
                        as? JsonObject ?: return@withContext McpDiscoveryOutcome.Failure(
                            McpDiscoveryFailure.INVALID_RESPONSE
                        )
                    val next = result["nextCursor"]
                    cursor = if (next == null) null else {
                        (next as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
                            ?: return@withContext McpDiscoveryOutcome.Failure(
                                McpDiscoveryFailure.INVALID_RESPONSE
                            )
                    }
                    val nextCursor = cursor
                    if (nextCursor != null && (nextCursor.isBlank() ||
                            nextCursor.length > MAX_CURSOR_LENGTH ||
                            !seenCursors.add(nextCursor))) {
                        return@withContext McpDiscoveryOutcome.Failure(McpDiscoveryFailure.INVALID_RESPONSE)
                    }
                    if (cursor != null && pages.size >= MAX_CATALOG_PAGES) {
                        return@withContext McpDiscoveryOutcome.Failure(McpDiscoveryFailure.INVALID_RESPONSE)
                    }
                } while (cursor != null)
                val catalog = McpToolCatalog.fromToolsListResponses(serverId, generation, pages, url.toString())
                if (catalog == null) McpDiscoveryOutcome.Failure(McpDiscoveryFailure.INVALID_RESPONSE)
                else McpDiscoveryOutcome.Success(catalog)
            } catch (_: McpDispatchBlockedException) {
                McpDiscoveryOutcome.Failure(McpDiscoveryFailure.INVALID_RESPONSE)
            } catch (required: McpAuthorizationRequiredException) { // skipcq: KT-W1064
                // HTTP callbacks propagate 401 challenges through suspension.
                McpDiscoveryOutcome.AuthorizationRequired(required.challenge, required.requestSent)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: IOException) { // skipcq: KT-W1064
                // requestPage resumes asynchronous OkHttp IO failures through suspension.
                McpDiscoveryOutcome.Failure(McpDiscoveryFailure.NETWORK_FAILURE)
            } catch (_: Exception) { // skipcq: KT-W1064
                // Injected Call.Factory implementations can also throw runtime exceptions.
                // No provider-owned identifiers or response bodies enter diagnostics.
                McpDiscoveryOutcome.Failure(McpDiscoveryFailure.INVALID_RESPONSE)
            }
            }
        } ?: McpDiscoveryOutcome.Failure(McpDiscoveryFailure.TIMEOUT)

    /** Approved manual call only. Single POST; failure/cancellation never retries a side effect. */
    suspend fun callToolChecked(review: McpToolCallReview): McpToolCallOutcome =
        withTimeoutOrNull(TOTAL_DISCOVERY_MILLIS) {
            withContext(Dispatchers.IO) {
                currentCoroutineContext().ensureActive()
                if (!review.takeForExecution()) return@withContext McpToolCallOutcome.Failure(McpToolCallFailure.BLOCKED)
                val url = validatedMcpEndpoint(review.endpoint)
                    ?: return@withContext McpToolCallOutcome.Failure(McpToolCallFailure.BLOCKED)
                try {
                    val body = buildJsonObject {
                        put(JSON_RPC_FIELD, "2.0")
                        put(JSON_RPC_ID_FIELD, 1)
                        put(JSON_RPC_METHOD_FIELD, "tools/call")
                        putJsonObject("params") {
                            put("name", review.target.remoteName)
                            put("arguments", review.call.arguments)
                            put("_meta", requestMetadata())
                        }
                    }.toString()
                    val request = Request.Builder().url(url)
                        .post(oneShotMcpBody(body))
                        .header("Accept", "application/json, text/event-stream")
                        .header("MCP-Protocol-Version", MCP_VERSION)
                        .header("Mcp-Method", "tools/call")
                        .header("Mcp-Name", mcpNameHeader(review.target.remoteName))
                        .apply {
                            review.parameterHeaders.forEach { (name, value) ->
                                header(name, mcpNameHeader(value))
                            }
                        }
                        .build()
                    val raw = requestPage(request, 1, review::enqueueIfAllowed)
                    val result = raw?.let { Json.parseToJsonElement(it).jsonObject[JSON_RPC_RESULT_FIELD] as? JsonObject }
                    val parsed = result?.let { parseMcpToolResult(review.call, it) }
                    if (parsed == null) McpToolCallOutcome.Failure(McpToolCallFailure.INVALID_RESPONSE)
                    else McpToolCallOutcome.Completed(parsed)
                } catch (_: McpDispatchBlockedException) { // skipcq: KT-W1064
                    McpToolCallOutcome.Failure(McpToolCallFailure.BLOCKED)
                } catch (required: McpAuthorizationRequiredException) { // skipcq: KT-W1064
                    McpToolCallOutcome.AuthorizationRequired(required.challenge, required.requestSent)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: IOException) { // skipcq: KT-W1064
                    // Async Call.Factory failures resume through requestPage.
                    McpToolCallOutcome.Failure(McpToolCallFailure.NETWORK_FAILURE)
                } catch (_: Exception) { // skipcq: KT-W1064
                    // Runtime factory failures; no remote diagnostics exposed.
                    McpToolCallOutcome.Failure(McpToolCallFailure.INVALID_RESPONSE)
                }
            }
        } ?: McpToolCallOutcome.Failure(McpToolCallFailure.TIMEOUT)

    private fun toolsListRequest(id: Int, cursor: String?): String = buildJsonObject {
        put(JSON_RPC_FIELD, "2.0")
        put(JSON_RPC_ID_FIELD, id)
        put(JSON_RPC_METHOD_FIELD, "tools/list")
        putJsonObject("params") {
            if (cursor != null) put("cursor", cursor)
            put("_meta", requestMetadata())
        }
    }.toString()

    private fun requestMetadata(): JsonObject = buildJsonObject {
        put("io.modelcontextprotocol/protocolVersion", MCP_VERSION)
        putJsonObject("io.modelcontextprotocol/clientInfo") {
            put("name", "aistee")
            put("version", "1.0")
        }
        put("io.modelcontextprotocol/clientCapabilities", buildJsonObject {})
    }

    /** Asynchronous OkHttp call: coroutine cancellation immediately closes the active request. */
    private suspend fun requestPage(
        request: Request,
        expectedId: Int,
        dispatch: ((() -> Unit) -> Boolean)? = null,
    ): String? =
        suspendCancellableCoroutine { continuation ->
            val header = authorization?.let { grant ->
                grant.authorizationFor(request.url) ?: throw McpAuthorizationRequiredException(
                    McpAuthorizationChallenge(request.url.toString()), requestSent = false)
            }
            val outgoing = if (header == null) request else request.newBuilder()
                .header("Authorization", header).build()
            val call = calls.newCall(outgoing)
            continuation.invokeOnCancellation { call.cancel() }
            val callback = object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = runCatching {
                        response.use {
                            McpAuthorizationChallenge.fromResponse(request.url, it)?.let { challenge ->
                                throw McpAuthorizationRequiredException(challenge)
                            }
                            if (it.code != 200) return@use null
                            val body = it.body ?: return@use null
                            val mime = body.contentType()?.let { type ->
                                type.type + "/" + type.subtype
                            } ?: return@use null
                            when (mime) {
                                "application/json" ->
                                    verifiedResponse(readBoundedUtf8(body.byteStream()), expectedId)
                                "text/event-stream" ->
                                    readStreamedSse(body.byteStream(), expectedId)
                                else -> null
                            }
                        }
                    }
                    if (continuation.isActive) result.fold(
                        onSuccess = { continuation.resume(it) },
                        onFailure = { continuation.resumeWithException(it) },
                    )
                }
            }
            // Serialize the final enqueue with native-chat revocation. Already-sent calls cannot be recalled.
            val enqueue: () -> Unit = { if (continuation.isActive) call.enqueue(callback) }
            if (dispatch == null) enqueue()
            else if (!dispatch(enqueue)) {
                call.cancel()
                if (continuation.isActive) continuation.resumeWithException(McpDispatchBlockedException())
            }
        }

    /** Reads SSE incrementally; an open stream may be closed after the final correlated event. */
    private fun readStreamedSse(input: InputStream, expectedId: Int): String? {
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return BufferedReader(InputStreamReader(boundedSseStream(input), decoder)).use { reader ->
            var completed: String? = null
            val event = StringBuilder()
            fun dispatch(): Boolean {
                if (event.isEmpty()) return true
                val data = event.toString().removeSuffix("\n")
                event.clear()
                if (!hasSafeMcpJsonDepth(data)) return false
                val envelope = runCatching { Json.parseToJsonElement(data) as? JsonObject }
                    .getOrNull() ?: return false
                if (envelope.containsKey(JSON_RPC_ID_FIELD)) {
                    val response = verifiedResponse(data, expectedId) ?: return false
                    if (completed != null) return false
                    completed = response
                    return true
                }
                val method = (envelope[JSON_RPC_METHOD_FIELD] as? JsonPrimitive)?.takeIf { it.isString }
                    ?.contentOrNull
                return envelope[JSON_RPC_FIELD]?.toString() == "\"2.0\"" &&
                    method?.startsWith("notifications/") == true
            }
            var firstLine = true
            while (true) {
                val original = reader.readLine()
                if (original == null) return@use if (dispatch()) completed else null
                val line = if (firstLine) original.removePrefix("\uFEFF") else original
                firstLine = false
                when {
                    line.isEmpty() -> {
                        if (!dispatch()) return@use null
                        if (completed != null) return@use completed
                    }
                    line.startsWith("data:") ->
                        event.append(line.substringAfter("data:").removePrefix(" ")).append('\n')
                    // Comments and unknown SSE extension fields are ignored by the spec.
                    else -> Unit
                }
            }
            @Suppress("UNREACHABLE_CODE")
            null
        }
    }

    private fun boundedSseStream(input: InputStream): InputStream = object : FilterInputStream(input) {
        var bytes = 0
        override fun read(): Int {
            val value = super.read()
            if (value >= 0 && ++bytes > MAX_RESPONSE_BYTES) error("MCP SSE limit exceeded")
            return value
        }
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val count = super.read(buffer, offset, length)
            if (count > 0) {
                bytes += count
                if (bytes > MAX_RESPONSE_BYTES) error("MCP SSE limit exceeded")
            }
            return count
        }
    }

    private fun verifiedResponse(raw: String, expectedId: Int): String? {
        if (!hasSafeMcpJsonDepth(raw)) return null
        val obj: JsonObject = runCatching { Json.parseToJsonElement(raw) as? JsonObject }
            .getOrNull() ?: return null
        val id = obj[JSON_RPC_ID_FIELD] as? JsonPrimitive
        if (obj[JSON_RPC_FIELD]?.toString() != "\"2.0\"" ||
            id == null || id.isString || id.intOrNull != expectedId ||
            obj["error"] != null) return null
        val result = obj[JSON_RPC_RESULT_FIELD] as? JsonObject ?: return null
        val type = result["resultType"]
        if (type != null && (type as? JsonPrimitive)?.contentOrNull != "complete") return null
        return obj.toString()
    }

    private fun readBoundedUtf8(stream: java.io.InputStream): String {
        val bytes = ByteArrayOutputStream()
        val chunk = ByteArray(8_192)
        while (true) {
            val n = stream.read(chunk)
            if (n == -1) break
            if (bytes.size() + n > MAX_RESPONSE_BYTES) error("MCP response too large")
            bytes.write(chunk, 0, n)
        }
        return Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes.toByteArray())).toString()
    }
}

internal fun validatedMcpEndpoint(raw: String): HttpUrl? {
    if (raw.length > MAX_MCP_ENDPOINT_LENGTH || raw.any { it.isISOControl() }) return null
    val url = raw.toHttpUrlOrNull() ?: return null
    if (url.scheme != "https" || url.username.isNotEmpty() || url.password.isNotEmpty() ||
        url.query != null || url.fragment != null) return null
    // IP literals and local-only hostnames are not accepted. DNS resolution is independently
    // filtered against public addresses for every connection.
    if (url.host.contains(':') || url.host.matches(Regex("^[0-9.]+$")) ||
        !url.host.contains('.') || url.host.endsWith(".local")) return null
    return url.takeIf { it.toString().length <= MAX_MCP_ENDPOINT_LENGTH }
}

// MCP 2026-07-28 sentinel encoding, including literal sentinel-shaped names.
internal fun mcpNameHeader(name: String): String =
    if (name.isNotEmpty() && name == name.trim() && name.all { it.code in 0x20..0x7e } &&
        !(name.startsWith("=?base64?") && name.endsWith("?="))) name
    else "=?base64?" + Base64.getEncoder().encodeToString(name.toByteArray(Charsets.UTF_8)) + "?="

// isOneShot also blocks status-driven follow-ups (for example 503 + Retry-After: 0).
internal fun oneShotMcpBody(json: String): RequestBody = oneShotMcpBody(json.toRequestBody(JSON_CONTENT_TYPE))

internal fun oneShotMcpBody(delegate: RequestBody): RequestBody {
    return object : RequestBody() {
        override fun contentType() = delegate.contentType()
        override fun contentLength() = delegate.contentLength()
        override fun writeTo(sink: BufferedSink) = delegate.writeTo(sink)
        override fun isOneShot() = true
    }
}

/**
 * Reject oversized nesting before invoking kotlinx.serialization's recursive JSON parser.
 * Count object/array nesting outside of strings, respecting backslash escapes.
 * The normal JSON decoder still validates syntax and schema after this bound.
 */
internal fun hasSafeMcpJsonDepth(raw: String, maxDepth: Int = MAX_REMOTE_JSON_DEPTH): Boolean =
    ais.tee.data.model.hasBoundedMcpJsonDepth(raw, maxDepth)
