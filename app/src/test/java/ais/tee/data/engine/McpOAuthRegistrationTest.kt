package ais.tee.data.engine

import ais.tee.data.model.McpAuthorizationServerMetadata
import ais.tee.data.model.McpProtectedResourceMetadata
import ais.tee.data.model.parsePublicMcpRegistration
import ais.tee.ui.screens.McpPreviewState
import ais.tee.ui.screens.startMcpOAuth
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonArray
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

private const val ENDPOINT = "https://tools.example.org/mcp"
private const val ISSUER = "https://identity.example.org/tenant"
private const val REGISTER = "https://identity.example.org/register?tenant=one"
private const val CLIENT = "registered-public"
private val resource = McpProtectedResourceMetadata(ENDPOINT, listOf(ISSUER), listOf("tools:read"))
private val server = McpAuthorizationServerMetadata(ISSUER,
    "https://identity.example.org/authorize", "https://identity.example.org/token",
    true, false, true, true, REGISTER)

class McpOAuthRegistrationTest {
    private fun response(request: Request, body: String, code: Int = 201) = Response.Builder()
        .request(request).protocol(Protocol.HTTP_1_1).code(code).message("Test")
        .body(body.toResponseBody("application/json".toMediaType())).build()

    private fun metadata(redirect: String) =
        """{"client_id":"$CLIENT","token_endpoint_auth_method":"none","redirect_uris":["$redirect"],"application_type":"native","grant_types":["authorization_code"],"response_types":["code"],"registration_access_token":"discard-this"}"""

    private fun inspect(request: Request, expectedScopes: String? = null): String {
        assertEquals(REGISTER, request.url.toString())
        assertEquals("POST", request.method)
        assertNull(request.header("Authorization"))
        assertNull(request.header("Cookie"))
        val body = requireNotNull(request.body)
        assertTrue(body.isOneShot())
        val buf = Buffer()
        body.writeTo(buf)
        val json = Json.parseToJsonElement(buf.readUtf8()) as JsonObject
        assertEquals(JsonPrimitive("native"), json["application_type"])
        assertEquals(JsonPrimitive("none"), json["token_endpoint_auth_method"])
        assertEquals(JsonArray(listOf(JsonPrimitive("authorization_code"))), json["grant_types"])
        assertEquals(JsonArray(listOf(JsonPrimitive("code"))), json["response_types"])
        assertFalse("client_secret" in json)
        assertEquals(expectedScopes?.let(::JsonPrimitive), json["scope"])
        return ((json["redirect_uris"] as JsonArray).single() as JsonPrimitive).content
    }

    @Test fun onlyPublicRegistrationAndExactRedirectAreAccepted() {
        val redirect = mcpOAuthRedirectUri(12345)
        val valid = metadata(redirect)
        assertEquals(CLIENT, parsePublicMcpRegistration(valid, redirect))
        for (body in listOf(valid.replace("none", "client_secret_basic"),
            valid.replace(redirect, mcpOAuthRedirectUri(12346)),
            valid.replace("\"$redirect\"", "\"$redirect\",\"https://attacker.example.org/callback\""),
            valid.replace(CLIENT, "bad client"),
            valid.replace("\"application_type\":\"native\"", "\"application_type\":\"web\""),
            valid.replace("\"authorization_code\"", "\"client_credentials\""),
            valid.dropLast(1) + ",\"client_secret\":\"private\"}",
            valid.dropLast(1) + ",\"error\":\"invalid_client\"}",
            " ".repeat(65_537) + valid)) {
            assertNull(parsePublicMcpRegistration(body, redirect))
        }
    }

    @Test fun registrationIsOneShotAndFailuresDoNotRetry() = runBlocking {
        val requests = AtomicInteger()
        var status = 201
        val registration = McpOAuthRegistration(OkHttpClient.Builder().addInterceptor { chain ->
            requests.incrementAndGet()
            val request = chain.request()
            val redirect = inspect(request)
            assertEquals(mcpOAuthRedirectUri(12345), redirect)
            response(request, metadata(redirect), status)
        }.build())
        assertEquals(CLIENT, registration.register(server, 12345))
        for (code in listOf(200, 302, 400, 401, 503)) {
            status = code
            assertNull(registration.register(server, 12345))
        }
        assertEquals(6, requests.get())
        assertNull(registration.register(server, 12345, listOf("invalid scope")))
        for (invalid in listOf(server.copy(registrationEndpoint = "http://identity.example.org/register"),
            server.copy(registrationEndpoint = "https://127.0.0.1/register"),
            server.copy(hasRegistrationEndpoint = false), server.copy(supportsS256 = false),
            server.copy(authorizationResponseIssuerRequired = false))) {
            assertNull(registration.register(invalid, 12345))
        }
        assertEquals(6, requests.get())
    }

    @Test fun registrationUsesDeduplicatedRequestedScopesAndRejectsMissingReturnedScopes() = runBlocking {
        val redirect = mcpOAuthRedirectUri(12345)
        var returned = "tools:read tools:write"
        val registration = McpOAuthRegistration(OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals(redirect, inspect(request, "tools:read tools:write"))
            response(request, metadata(redirect).dropLast(1) + ",\"scope\":\"$returned\"}")
        }.build())
        val scopes = listOf("tools:read", "tools:write", "tools:read")
        assertEquals(CLIENT, registration.register(server, 12345, scopes))
        returned = "tools:read"
        assertNull(registration.register(server, 12345, scopes))
    }

    @Test(timeout = 10_000) fun realHttpRetryAfterZeroDoesNotReplayRegistration() = runBlocking {
        val requests = AtomicInteger()
        ServerSocket(0, 2, InetAddress.getByName("127.0.0.1")).use { socket ->
            socket.soTimeout = 1_500
            val worker = Thread {
                repeat(2) {
                    val accepted = try { socket.accept() } catch (_: SocketTimeoutException) { return@Thread }
                    accepted.use {
                        requests.incrementAndGet()
                        val reader = it.getInputStream().bufferedReader()
                        var length = 0
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                            if (line.startsWith("Content-Length:", ignoreCase = true)) {
                                length = line.substringAfter(':').trim().toInt()
                            }
                        }
                        repeat(length) { reader.read() }
                        it.getOutputStream().write(("HTTP/1.1 503 Unavailable\r\n" +
                            "Retry-After: 0\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").toByteArray())
                    }
                }
            }.apply { start() }
            val client = secureMcpHttpClient().newBuilder().dns(Dns.SYSTEM).build()
            val factory = Call.Factory { request ->
                client.newCall(request.newBuilder().url("http://127.0.0.1:${socket.localPort}/register").build())
            }
            assertNull(McpOAuthRegistration(factory).register(server, 12345))
            worker.join(3_000)
            assertFalse(worker.isAlive)
            assertEquals(1, requests.get())
        }
    }

    @Test fun failedBrowserLaunchRetainsPublicIdForManualRetryWithoutRegisteringAgain() = runBlocking {
        val registrations = AtomicInteger()
        val registrar = McpOAuthRegistration(OkHttpClient.Builder().addInterceptor { chain ->
            registrations.incrementAndGet()
            val request = chain.request()
            response(request, metadata(inspect(request, "tools:read")))
        }.build())
        val signIn = McpOAuthSignIn(registration = registrar)
        val challenge = McpAuthorizationChallenge(ENDPOINT)
        val state = McpPreviewState().apply {
            endpoint = ENDPOINT
            outcome = McpDiscoveryOutcome.AuthorizationRequired(challenge)
            resourceInspection = McpAuthorizationInspection.Found(resource)
            authorizationInspection = McpAuthorizationInspection.Found(server)
        }
        state.startMcpOAuth(challenge, this, signIn, dynamicRegistration = true) { false }
        requireNotNull(state.job).join()
        assertEquals(CLIENT, state.oauthClientId)
        assertFalse(state.busy)
        state.startMcpOAuth(challenge, this, signIn) { url ->
            assertEquals(CLIENT, url.toHttpUrl().queryParameter("client_id"))
            false
        }
        requireNotNull(state.job).join()
        assertEquals(1, registrations.get())
        assertEquals(CLIENT, state.oauthClientId)
        state.newServer()
        assertEquals("", state.oauthClientId)
    }

    @Test(timeout = 15_000) fun registeredAttemptUsesSameLiveLoopbackAndClientIdForExchange() = runBlocking {
        var registeredRedirect: String? = null
        val registrations = AtomicInteger()
        val exchanges = AtomicInteger()
        val registrar = McpOAuthRegistration(OkHttpClient.Builder().addInterceptor { chain ->
            registrations.incrementAndGet()
            val request = chain.request()
            val redirect = inspect(request, "tools:read")
            registeredRedirect = redirect
            response(request, metadata(redirect))
        }.build())
        val exchange = McpOAuthTokenExchange(OkHttpClient.Builder().addInterceptor { chain ->
            exchanges.incrementAndGet()
            val request = chain.request()
            val buffer = Buffer()
            requireNotNull(request.body).writeTo(buffer)
            val form = ("https://example.org/?" + buffer.readUtf8()).toHttpUrl()
            assertEquals(CLIENT, form.queryParameter("client_id"))
            assertEquals(registeredRedirect, form.queryParameter("redirect_uri"))
            assertEquals(ENDPOINT, form.queryParameter("resource"))
            assertNull(form.queryParameter("client_secret"))
            response(request, """{"access_token":"test-token","token_type":"Bearer","expires_in":120}""", 200)
        }.build(), clock = System::nanoTime)
        val signIn = McpOAuthSignIn(exchange, registrar)
        assertNull(signIn.startRegistered("https://tools.example.org/other", resource, server))
        assertEquals(0, registrations.get())
        requireNotNull(signIn.startRegistered(ENDPOINT, resource, server)).use { attempt ->
            val url = attempt.authorizationUrl.toHttpUrl()
            assertEquals(CLIENT, url.queryParameter("client_id"))
            assertEquals(registeredRedirect, url.queryParameter("redirect_uri"))
            assertEquals("S256", url.queryParameter("code_challenge_method"))
            val redirect = requireNotNull(registeredRedirect).toHttpUrl()
            val callback = redirect.newBuilder().addQueryParameter("state", url.queryParameter("state"))
                .addQueryParameter("iss", ISSUER).addQueryParameter("code", "test-code").build()
            val result = async { attempt.finish() }
            withContext(Dispatchers.IO) {
                Socket("127.0.0.1", redirect.port).use { socket ->
                    socket.soTimeout = 5_000
                    socket.getOutputStream().apply {
                        write(("GET " + callback.encodedPath + "?" + callback.encodedQuery +
                            " HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n").toByteArray())
                        flush()
                    }
                    assertTrue(socket.getInputStream().bufferedReader().readText().startsWith("HTTP/1.1 200"))
                }
            }
            assertTrue(result.await() is McpOAuthResult.Connected)
        }
        assertEquals(1, registrations.get())
        assertEquals(1, exchanges.get())
    }

    @Test fun cancellingRegistrationCancelsRequestAndDoesNotStartExchange() = runBlocking {
        val enqueued = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val unused = OkHttpClient()
        val registration = McpOAuthRegistration(Call.Factory { request ->
            val delegate = unused.newCall(request)
            object : Call by delegate {
                override fun enqueue(responseCallback: Callback) { enqueued.complete(Unit) }
                override fun cancel() { delegate.cancel(); cancelled.complete(Unit) }
            }
        })
        val signIn = McpOAuthSignIn(registration = registration)
        val pending = async { signIn.startRegistered(ENDPOINT, resource, server) }
        enqueued.await()
        pending.cancelAndJoin()
        assertTrue(cancelled.isCompleted)
        assertTrue(pending.isCancelled)
    }
}
