package ais.tee.data.engine

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

/**
 * Explicit public preflight only. No account, loopback listener, redirects, registration or token
 * exchange. Normal builds stay offline. The test transport uses the host's configured HTTPS proxy
 * and an exact list of public endpoints. The application's DNS and transport policy is unchanged.
 */
class McpHostedCimdTest {
    @Test
    fun publicIssuerPreflight() = runBlocking {
        assumeTrue(System.getenv("AISTEE_VERIFY_MCP_CIMD") == "1")
        val issuers = mapOf(
            "https://mcp.linear.app" to "read",
            "https://mcp.notion.com" to "default",
            "https://mcp.cloudflare.com" to "user:read",
        )
        val allowed = issuers.keys.flatMap { issuer ->
            listOf("$issuer/.well-known/oauth-protected-resource/mcp",
                "$issuer/.well-known/oauth-authorization-server", "$issuer/authorize")
        }.toSet() + MCP_HOSTED_CLIENT_ID
        val transport = OkHttpClient.Builder()
            .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
            .callTimeout(20, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val request = chain.request()
                check(request.method == "GET" && request.url.toString().substringBefore('?') in allowed)
                check(request.header("Authorization") == null && request.header("Cookie") == null)
                chain.proceed(request)
            }.build()
        val client = transport.newCall(Request.Builder().url(MCP_HOSTED_CLIENT_ID).build()).execute().use {
            assertEquals(200, it.code)
            Json.parseToJsonElement(it.peekBody(65_536).string()).jsonObject
        }
        assertEquals(MCP_HOSTED_CLIENT_ID, client.getValue("client_id").jsonPrimitive.content)
        assertEquals("none", client.getValue("token_endpoint_auth_method").jsonPrimitive.content)
        assertEquals(listOf(mcpOAuthRedirectUri(MCP_HOSTED_CALLBACK_PORT)),
            client.getValue("redirect_uris").jsonArray.map { it.jsonPrimitive.content })
        assertTrue(client.getValue("grant_types").jsonArray.any { it.jsonPrimitive.content == "authorization_code" })
        assertTrue(client.getValue("response_types").jsonArray.any { it.jsonPrimitive.content == "code" })
        val inspector = McpAuthorizationInspector(transport)
        for ((issuer, scope) in issuers) {
            val resource = (inspector.inspectResource(McpAuthorizationChallenge("$issuer/mcp"))
                as McpAuthorizationInspection.Found).metadata
            assertTrue(scope in resource.scopes && issuer in resource.authorizationServers)
            val server = (inspector.inspectServer(resource, issuer) as McpAuthorizationInspection.Found).metadata
            assertTrue(server.supportsClientMetadata)
            assertEquals("$issuer/authorize", server.authorizationEndpoint)
            val pending = requireNotNull(McpOAuthPending.prepare(
                resource.resource, resource.copy(scopes = listOf(scope)), server,
                MCP_HOSTED_CLIENT_ID, MCP_HOSTED_CALLBACK_PORT,
            ))
            val url = pending.authorizationUrl.toHttpUrl()
            assertEquals(MCP_HOSTED_CLIENT_ID, url.queryParameter("client_id"))
            assertEquals("S256", url.queryParameter("code_challenge_method"))
            assertEquals(resource.resource, url.queryParameter("resource"))
            assertEquals(pending.redirectUri, url.queryParameter("redirect_uri"))
            // Only observe the initial unauthenticated response. Never follow or print the Location.
            transport.newCall(Request.Builder().url(url).build()).execute().use { response ->
                val redirect = response.header("Location")?.let(url::resolve)
                val rejected = redirect?.queryParameter("error") != null
                println("${url.host} · HTTP ${response.code} · OAuth error redirect: $rejected")
                assertFalse(rejected)
                assertTrue(response.code == 200 || (response.isRedirect && redirect?.isHttps == true))
            }
        }
    }
}
