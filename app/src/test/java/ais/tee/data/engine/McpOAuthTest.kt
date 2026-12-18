package ais.tee.data.engine

import ais.tee.data.model.McpAuthorizationServerMetadata
import ais.tee.data.model.McpProtectedResourceMetadata
import ais.tee.data.security.OAuthLoopback
import java.net.BindException
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

private const val MCP_RESOURCE = "https://tools.example.org/mcp"
private const val MCP_ISSUER = "https://identity.example.org/tenant"
private const val PUBLIC_CLIENT = "aistee-public"
private const val TOKEN = "example-access-token"
private const val TOKEN_RESPONSE = """{"access_token":"example-access-token","token_type":"Bearer","expires_in":120}"""
private val resourceMetadata = McpProtectedResourceMetadata(MCP_RESOURCE, listOf(MCP_ISSUER), listOf("tools:read"))
private val issuerMetadata = McpAuthorizationServerMetadata(MCP_ISSUER,
    "https://identity.example.org/authorize?tenant=one", "https://identity.example.org/token?tenant=one",
    true, false, false, true)

class McpOAuthTest {
    private fun pending(server: McpAuthorizationServerMetadata = issuerMetadata) =
        requireNotNull(McpOAuthPending.prepare(MCP_RESOURCE, resourceMetadata, server, PUBLIC_CLIENT, 12345))

    private fun callback(pending: McpOAuthPending, suffix: String = "code=authorization-code"): String {
        val auth = pending.authorizationUrl.toHttpUrl()
        return pending.redirectUri.toHttpUrl().newBuilder()
            .addQueryParameter("state", auth.queryParameter("state"))
            .addQueryParameter("iss", MCP_ISSUER).build().toString() + "&" + suffix
    }

    @Test fun authorizationAndExchangeAreBoundToResourceWithPkceAndOneUse() = runBlocking {
        val pending = pending()
        val auth = pending.authorizationUrl.toHttpUrl()
        assertEquals(MCP_RESOURCE, auth.queryParameter("resource"))
        assertEquals(PUBLIC_CLIENT, auth.queryParameter("client_id"))
        assertEquals("code", auth.queryParameter("response_type"))
        assertEquals("S256", auth.queryParameter("code_challenge_method"))
        assertEquals("tools:read", auth.queryParameter("scope"))
        assertEquals("one", auth.queryParameter("tenant"))
        val cb = callback(pending)
        assertEquals(OAuthLoopback.Disposition.CODE, pending.inspectCallback(cb))
        val requests = AtomicInteger()
        val transport = McpOAuthTokenExchange(OkHttpClient.Builder().addInterceptor { chain ->
            requests.incrementAndGet()
            val request = chain.request()
            assertEquals(issuerMetadata.tokenEndpoint, request.url.toString())
            assertNull(request.header("Authorization"))
            assertNull(request.header("Cookie"))
            val body = requireNotNull(request.body)
            assertTrue(body.isOneShot())
            val buffer = okio.Buffer()
            body.writeTo(buffer)
            val values = ("https://example.org/?" + buffer.readUtf8()).toHttpUrl()
            assertEquals("authorization_code", values.queryParameter("grant_type"))
            assertEquals("authorization-code", values.queryParameter("code"))
            assertEquals(MCP_RESOURCE, values.queryParameter("resource"))
            assertEquals(PUBLIC_CLIENT, values.queryParameter("client_id"))
            assertEquals(pending.redirectUri, values.queryParameter("redirect_uri"))
            assertNull(values.queryParameter("client_secret"))
            val verifier = requireNotNull(values.queryParameter("code_verifier"))
            val challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(StandardCharsets.US_ASCII)))
            assertEquals(auth.queryParameter("code_challenge"), challenge)
            response(request, TOKEN_RESPONSE)
        }.build(), clock = System::nanoTime)
        val outcome = transport.complete(pending, cb) as McpOAuthResult.Connected
        val grant = outcome.grant
        assertEquals("Bearer $TOKEN", grant.authorizationFor(MCP_RESOURCE.toHttpUrl()))
        assertNull(grant.authorizationFor("https://tools.example.org/other".toHttpUrl()))
        assertNull(grant.authorizationFor("https://other.example.org/mcp".toHttpUrl()))
        assertFalse(pending.toString().contains("authorization-code"))
        assertFalse(outcome.toString().contains(TOKEN))
        assertEquals(McpOAuthResult.Failed, transport.complete(pending, cb))
        assertEquals(1, requests.get())
        grant.discard()
        assertNull(grant.authorizationFor(MCP_RESOURCE.toHttpUrl()))
    }

    @Test fun forgedCallbackAndUntrustedMetadataFailWithoutConsumingLegitimateAttempt() {
        val pending = pending()
        val valid = callback(pending)
        val state = requireNotNull(pending.authorizationUrl.toHttpUrl().queryParameter("state"))
        for (bad in listOf(valid.replace(state, "wrong"),
            valid.replace("127.0.0.1", "localhost"), valid.replace(":12345", ":12346"),
            valid.replace("/mcp/oauth/callback", "/auth/callback"),
            valid + "&state=duplicate", valid + "&code=duplicate",
            valid + "&error=access_denied", valid.replace("identity.example.org", "other.example.org"),
            pending.redirectUri + "?state=$state&code=missing-issuer")) {
            assertNull(pending.inspectCallback(bad))
            assertNull(pending.takeExchangeRequest(bad))
        }
        assertEquals(OAuthLoopback.Disposition.CODE, pending.inspectCallback(valid))
        assertNotNull(pending.takeExchangeRequest(valid))
        assertNull(pending.takeExchangeRequest(valid))
        for (server in listOf(issuerMetadata.copy(supportsS256 = false),
            issuerMetadata.copy(authorizationResponseIssuerRequired = false),
            issuerMetadata.copy(issuer = "https://unlisted.example.org"),
            issuerMetadata.copy(authorizationEndpoint = "http://identity.example.org/authorize"),
            issuerMetadata.copy(authorizationEndpoint = "https://identity.example.org/authorize?state=injected"),
            issuerMetadata.copy(tokenEndpoint = "https://identity.example.org/token?client_secret=private"))) {
            assertNull(McpOAuthPending.prepare(MCP_RESOURCE, resourceMetadata, server, PUBLIC_CLIENT, 12345))
        }
        assertNull(McpOAuthPending.prepare("https://tools.example.org/other", resourceMetadata, issuerMetadata,
            PUBLIC_CLIENT, 12345))
        val denied = pending()
        assertEquals(OAuthLoopback.Disposition.DENIED, denied.inspectCallback(callback(denied, "error=access_denied")))
        assertNull(denied.takeExchangeRequest(callback(denied)))
    }

    @Test fun advertisedRootResourceIdentifierIsNotRewritten() {
        val root = "https://tools.example.org"
        val attempt = requireNotNull(McpOAuthPending.prepare("$root/", resourceMetadata.copy(resource = root),
            issuerMetadata, PUBLIC_CLIENT, 12345))
        assertEquals(root, attempt.authorizationUrl.toHttpUrl().queryParameter("resource"))
        assertEquals("$root/", attempt.resource.toString())
        val buffer = okio.Buffer()
        requireNotNull(attempt.takeExchangeRequest(callback(attempt))?.body).writeTo(buffer)
        assertEquals(root, ("https://example.org/?" + buffer.readUtf8()).toHttpUrl().queryParameter("resource"))
    }

    @Test fun hostedClientRequiresAdvertisedSupportAndExactRedirect() {
        assertNull(McpOAuthSignIn().startHosted(MCP_RESOURCE, resourceMetadata, issuerMetadata))
        val server = issuerMetadata.copy(supportsClientMetadata = true)
        val pending = requireNotNull(McpOAuthPending.prepare(
            MCP_RESOURCE, resourceMetadata, server, MCP_HOSTED_CLIENT_ID, MCP_HOSTED_CALLBACK_PORT))
        val auth = pending.authorizationUrl.toHttpUrl()
        assertEquals("https://bartek.lol/.well-known/aistee-oauth-client.json", auth.queryParameter("client_id"))
        assertEquals("http://127.0.0.1:47836/mcp/oauth/callback", pending.redirectUri)
        assertEquals(pending.redirectUri, auth.queryParameter("redirect_uri"))
        assertNull(pending.inspectCallback(callback(pending).replace(":47836", ":47837")))
        assertEquals(OAuthLoopback.Disposition.CODE, pending.inspectCallback(callback(pending)))
    }

    @Test fun hostedClientBindsPublishedLoopbackPort() {
        val server = issuerMetadata.copy(supportsClientMetadata = true)
        val hosted = try {
            McpOAuthSignIn().startHosted(MCP_RESOURCE, resourceMetadata, server)
        } catch (busy: BindException) {
            org.junit.Assume.assumeNoException("Published loopback port is already occupied", busy)
            return
        }
        requireNotNull(hosted).use { attempt ->
            val launched = attempt.authorizationUrl.toHttpUrl()
            assertEquals(MCP_HOSTED_CLIENT_ID, launched.queryParameter("client_id"))
            assertEquals("http://127.0.0.1:47836/mcp/oauth/callback", launched.queryParameter("redirect_uri"))
            Socket("127.0.0.1", MCP_HOSTED_CALLBACK_PORT).use { socket ->
                assertTrue(socket.isConnected)
            }
        }
    }

    @Test fun expiryUsesInjectedElapsedClockIncludingSleep() {
        var elapsed = 1000L
        val endpoint = MCP_RESOURCE.toHttpUrl()
        val grant = requireNotNull(McpOAuthGrant.fromResponse(endpoint, TOKEN_RESPONSE, elapsed) { elapsed })
        assertTrue(grant.isUsableFor(endpoint))
        elapsed += 180_000_000_000L
        assertFalse(grant.isUsableFor(endpoint))
    }

    @Test fun protectedCallsPreserveChallengesAndOnlyBearerScope403TriggersAuthorization() = runBlocking {
        val catalog = toolCallCatalog()
        val name = catalog.browse().single().nativeName
        var code = 401
        var header = "Bearer resource_metadata=\"https://tools.example.org/meta\", scope=\"tools:write\""
        val transport = McpHttpDiscovery(OkHttpClient.Builder().addInterceptor { chain ->
            response(chain.request(), "{}").newBuilder().code(code)
                .header("WWW-Authenticate", header).build()
        }.build())
        fun review() = requireNotNull(McpToolCallReview.prepare(MCP_RESOURCE, catalog, name, "{}", 1))
            .also { assertTrue(it.approveOnce()) }
        val unauthorized = transport.callToolChecked(review()) as McpToolCallOutcome.AuthorizationRequired
        assertTrue(unauthorized.requestSent)
        assertEquals("https://tools.example.org/meta", unauthorized.challenge.resourceMetadata)
        assertEquals(listOf("tools:write"), unauthorized.challenge.scopes)
        code = 403
        header = "Bearer error=\"insufficient_scope\", scope=\"tools:write\""
        val insufficient = transport.callToolChecked(review()) as McpToolCallOutcome.AuthorizationRequired
        assertTrue(insufficient.challenge.insufficientScope)
        assertTrue((transport.discoverChecked(MCP_RESOURCE, "demo") as McpDiscoveryOutcome.AuthorizationRequired).challenge.insufficientScope)
        header = "Bearer error=\"access_denied\""
        assertEquals(McpToolCallOutcome.Failure(McpToolCallFailure.INVALID_RESPONSE), transport.callToolChecked(review()))
    }

    @Test fun tokenParsingRejectsUnsafeValuesAndEnforcesBoundedLifetime() {
        val endpoint = MCP_RESOURCE.toHttpUrl()
        val start = 1000L
        val grant = requireNotNull(McpOAuthGrant.fromResponse(endpoint, TOKEN_RESPONSE, start))
        assertNotNull(grant.authorizationFor(endpoint, start))
        assertNull(grant.authorizationFor(endpoint, start + 120_000_000_000L))
        val capped = requireNotNull(McpOAuthGrant.fromResponse(endpoint,
            TOKEN_RESPONSE.replace("120", "999999"), start))
        assertNull(capped.authorizationFor(endpoint, start + 3_600_000_000_000L))
        for (raw in listOf(TOKEN_RESPONSE.replace(TOKEN, "x\\r\\nCookie: private"),
            TOKEN_RESPONSE.replace("Bearer", "Basic"), TOKEN_RESPONSE.replace("120", "0"),
            TOKEN_RESPONSE.replace("120", "\"120\""), TOKEN_RESPONSE.replace("120", "-1"),
            """{"error":"invalid_grant"}""", " ".repeat(65_537) + TOKEN_RESPONSE)) {
            assertNull(McpOAuthGrant.fromResponse(endpoint, raw, start))
        }
    }

    @Test(timeout = 15_000) fun realLoopbackSignInAndCancellation() = runBlocking {
        val requests = AtomicInteger()
        val signIn = McpOAuthSignIn(McpOAuthTokenExchange(OkHttpClient.Builder().addInterceptor { chain ->
            requests.incrementAndGet()
            response(chain.request(), TOKEN_RESPONSE)
        }.build(), clock = System::nanoTime))
        val attempt = requireNotNull(signIn.start(MCP_RESOURCE, resourceMetadata, issuerMetadata, PUBLIC_CLIENT))
        attempt.use {
            val auth = it.authorizationUrl.toHttpUrl()
            val redirect = requireNotNull(auth.queryParameter("redirect_uri")).toHttpUrl()
            val target = redirect.newBuilder().addQueryParameter("state", auth.queryParameter("state"))
                .addQueryParameter("iss", MCP_ISSUER).addQueryParameter("code", "authorization-code").build()
            val result = async { it.finish() }
            withContext(Dispatchers.IO) {
                Socket("127.0.0.1", redirect.port).use { socket ->
                    socket.soTimeout = 5_000
                    val line = "GET " + target.encodedPath + "?" + target.encodedQuery + " HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n"
                    socket.getOutputStream().apply { write(line.toByteArray(StandardCharsets.US_ASCII)); flush() }
                    val response = socket.getInputStream().bufferedReader().readText()
                    assertTrue(response.startsWith("HTTP/1.1 200"))
                    assertFalse(response.contains("authorization-code"))
                }
            }
            assertTrue(result.await() is McpOAuthResult.Connected)
        }
        assertEquals(1, requests.get())
        val cancelled = requireNotNull(signIn.start(MCP_RESOURCE, resourceMetadata, issuerMetadata, PUBLIC_CLIENT))
        cancelled.use {
            val waiting = async(start = CoroutineStart.UNDISPATCHED) { it.finish() }
            waiting.cancelAndJoin()
            assertTrue(waiting.isCancelled)
        }
        assertEquals(1, requests.get())
    }

    @Test fun authorizedDiscoveryAndCallsAttachGrantToEveryRequestAndNeverFallBack() = runBlocking {
        val endpoint = MCP_RESOURCE.toHttpUrl()
        val grant = requireNotNull(McpOAuthGrant.fromResponse(endpoint, TOKEN_RESPONSE, System.nanoTime(), System::nanoTime))
        val requests = AtomicInteger()
        val transport = McpHttpDiscovery(OkHttpClient.Builder().addInterceptor { chain ->
            val id = requests.incrementAndGet()
            val request = chain.request()
            assertEquals(MCP_RESOURCE, request.url.toString())
            assertEquals("Bearer $TOKEN", request.header("Authorization"))
            assertNull(request.header("Cookie"))
            when (id) {
                1 -> response(request, """{"jsonrpc":"2.0","id":1,"result":{"tools":[{"name":"echo","inputSchema":{"type":"object"}}],"nextCursor":"two"}}""")
                2 -> response(request, """{"jsonrpc":"2.0","id":2,"result":{"tools":[{"name":"status","inputSchema":{"type":"object"}}]}}""")
                else -> response(request, """{"jsonrpc":"2.0","id":1,"result":{"resultType":"complete","content":[{"type":"text","text":"ok"}]}}""")
            }
        }.build(), authorization = grant)
        val catalog = (transport.discoverChecked(MCP_RESOURCE, "demo") as McpDiscoveryOutcome.Success).catalog
        assertEquals(2, catalog.count)
        val name = catalog.browse().first().nativeName
        fun review(url: String) = requireNotNull(McpToolCallReview.prepare(url, catalog, name, "{}", 1))
            .also { assertTrue(it.approveOnce()) }
        assertTrue(transport.callToolChecked(review(MCP_RESOURCE)) is McpToolCallOutcome.Completed)
        assertTrue(transport.discoverChecked("https://other.example.org/mcp", "demo") is McpDiscoveryOutcome.AuthorizationRequired)
        assertNull(McpToolCallReview.prepare("https://tools.example.org/other", catalog, name, "{}", 1))
        assertEquals(3, requests.get())
        grant.discard()
        assertTrue(transport.discoverChecked(MCP_RESOURCE, "demo") is McpDiscoveryOutcome.AuthorizationRequired)
        val expired = transport.callToolChecked(review(MCP_RESOURCE)) as McpToolCallOutcome.AuthorizationRequired
        assertFalse(expired.requestSent)
        assertEquals(3, requests.get())
    }

    @Test fun tokenResponseCapturesOptionalRefreshTokenAndRejectsUnsafeOnes() {
        val endpoint = MCP_RESOURCE.toHttpUrl()
        val withRefresh = requireNotNull(McpOAuthGrant.fromResponse(endpoint,
            """{"access_token":"example-access-token","token_type":"Bearer","expires_in":120,"refresh_token":"refresh-value-123"}""", 0L))
        assertEquals("refresh-value-123", withRefresh.refreshToken)
        assertNull(requireNotNull(McpOAuthGrant.fromResponse(endpoint, TOKEN_RESPONSE, 0L)).refreshToken)
        assertNull(McpOAuthGrant.fromResponse(endpoint,
            """{"access_token":"example-access-token","token_type":"Bearer","expires_in":120,"refresh_token":"bad\nvalue"}""", 0L))
    }

    @Test fun refreshDistinguishesInvalidGrantFromTransientFailure() = runBlocking {
        val tokenEndpoint = "https://auth.example.org/token".toHttpUrl()
        val resource = MCP_RESOURCE.toHttpUrl()
        val invalidGrant = McpOAuthTokenExchange(OkHttpClient.Builder().addInterceptor { chain ->
            response(chain.request(), 400, """{"error":"invalid_grant"}""")
        }.build(), clock = System::nanoTime)
        assertEquals(McpOAuthResult.InvalidGrant,
            invalidGrant.refreshGrant(tokenEndpoint, "client-1", "refresh-secret", resource))
        val serverError = McpOAuthTokenExchange(OkHttpClient.Builder().addInterceptor { chain ->
            response(chain.request(), 500, "oops")
        }.build(), clock = System::nanoTime)
        assertEquals(McpOAuthResult.Failed,
            serverError.refreshGrant(tokenEndpoint, "client-1", "refresh-secret", resource))
    }

    @Test fun ambiguousErrorsAndUnsafeStoredEndpointsCannotClearOrSendARefreshGrant() = runBlocking {
        val endpoint = "https://auth.example.org/token".toHttpUrl()
        val requests = AtomicInteger()
        val resource = MCP_RESOURCE.toHttpUrl()
        val bodies = listOf(
            """{"error":"server_error","error_description":"invalid_grant"}""",
            """{"error":["invalid_grant"]}""",
            "invalid_grant",
            """{"error":"invalid_grant"}""" + " ".repeat(65_536),
        )
        val exchange = McpOAuthTokenExchange(OkHttpClient.Builder().addInterceptor { chain ->
            response(chain.request(), 400, bodies[requests.getAndIncrement()])
        }.build(), clock = System::nanoTime)
        suspend fun refresh(url: okhttp3.HttpUrl) = exchange.refreshGrant(url, "client", "refresh", resource)
        assertEquals(McpOAuthResult.Failed, refresh("http://auth.example.org/token".toHttpUrl()))
        assertEquals(McpOAuthResult.Failed, refresh("https://auth.example.org/token?code=unused".toHttpUrl()))
        assertEquals(0, requests.get())
        repeat(bodies.size) { assertEquals(McpOAuthResult.Failed, refresh(endpoint)) }
        assertEquals(bodies.size, requests.get())
    }

    @Test fun refreshRequestUsesRefreshGrantTypeAndKeepsSecretsInTheBody() {
        val tokenEndpoint = "https://auth.example.org/token".toHttpUrl()
        val resource = MCP_RESOURCE.toHttpUrl()
        val request = McpOAuthTokenExchange.buildRefreshRequest(tokenEndpoint, "client-1", "refresh-secret", resource)
        assertEquals(tokenEndpoint, request.url)
        assertEquals("POST", request.method)
        assertTrue(request.body!!.isOneShot())
        assertFalse(request.url.toString().contains("refresh-secret"))
        val body = okio.Buffer().also { request.body!!.writeTo(it) }.readUtf8()
        assertTrue(body.contains("grant_type=refresh_token"))
        assertTrue(body.contains("client_id=client-1"))
        assertTrue(body.contains("refresh_token=refresh-secret"))
        assertTrue(body.contains("resource=" + java.net.URLEncoder.encode(resource.toString(), "UTF-8")))
    }

    private fun response(request: Request, json: String) = response(request, 200, json)

    private fun response(request: Request, code: Int, json: String) = Response.Builder().request(request)
        .protocol(Protocol.HTTP_1_1).code(code).message("OK")
        .body(json.toResponseBody("application/json".toMediaType())).build()
}
