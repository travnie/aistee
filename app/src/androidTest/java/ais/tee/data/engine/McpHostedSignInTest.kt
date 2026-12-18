package ais.tee.data.engine

import ais.tee.data.model.McpAuthorizationServerMetadata
import ais.tee.data.model.McpProtectedResourceMetadata
import ais.tee.data.model.McpServerSaveResult
import ais.tee.data.security.EncryptedJsonStore
import ais.tee.ui.screens.McpPreviewState
import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.net.Socket
import java.security.KeyStore
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Real Android loopback and Keystore. The synthetic issuer never makes an external request. */
@RunWith(AndroidJUnit4::class)
class McpHostedSignInTest {
    private val endpoint = "https://tools.example.org/mcp"
    private val issuer = "https://identity.example.org"
    private val requests = AtomicInteger()
    private val exchange = McpOAuthTokenExchange(OkHttpClient.Builder().addInterceptor { chain ->
        val n = requests.incrementAndGet()
        val json = """{"access_token":"volatile-$n","token_type":"Bearer","refresh_token":"renew-$n","expires_in":120}"""
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(json.toResponseBody("application/json".toMediaType())).build()
    }.build())

    @Test
    fun hostedCallbackThenExplicitRotationSurvivesReopeningOnlyForTheSavedServer() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "mcp-fixture-${UUID.randomUUID()}"
        // Never read, modify or delete the application's actual saved servers or keys.
        val encrypted = EncryptedJsonStore(context, name, name)
        fun openStore() = McpServerStore(object : McpServerPersistence {
            override fun read() = encrypted.read()
            override fun hasStoredData() = encrypted.hasStoredData()
            override fun write(value: String) = encrypted.write(value)
            override fun clear() = encrypted.clear()
        })
        try {
            withTimeout(30_000) {
                val store = openStore()
                val saved = (store.save(null, "Fixture", endpoint) as McpServerSaveResult.Saved).server
                val first = McpPreviewState()
                first.savedServers.load(store)
                first.selectServer(saved)
                val grant = completeHostedCallback()
                first.oauthGrant = grant
                coroutineScope { first.savedServers.rememberSignIn(this, store, first, grant) }
                first.reset()
                assertFalse(grant.isUsableFor(endpoint.toHttpUrl()))
                val record = requireNotNull(encrypted.read())
                assertFalse(record.contains("volatile-"))
                assertTrue(record.contains("renew-1"))
                val preferences = context.getSharedPreferences(name, Context.MODE_PRIVATE)
                assertTrue(preferences.all.isNotEmpty())
                assertFalse(preferences.all.values.any { it.toString().contains("renew-") })

                val reopened = openStore()
                val restored = McpPreviewState()
                restored.savedServers.load(reopened)
                restored.selectServer(reopened.load().servers.single())
                assertNull(restored.oauthGrant)
                assertEquals(1, requests.get())
                coroutineScope {
                    restored.savedServers.refresh(this, reopened, restored) { server ->
                        exchange.refreshGrant(server.tokenEndpoint.toHttpUrl(), server.clientId,
                            server.refreshToken, server.endpoint.toHttpUrl())
                    }
                }
                assertEquals(2, requests.get())
                val refreshed = requireNotNull(restored.oauthGrant)
                assertTrue(refreshed.isUsableFor(endpoint.toHttpUrl()))
                assertFalse(refreshed.isUsableFor("https://tools.example.org/other".toHttpUrl()))
                assertTrue(openStore().load().servers.single().refreshToken == "renew-2")
                assertFalse(requireNotNull(encrypted.read()).contains("volatile-"))
                coroutineScope { restored.savedServers.forgetSignIn(this, reopened, restored) }
                assertFalse(refreshed.isUsableFor(endpoint.toHttpUrl()))
                assertTrue(openStore().load().servers.single().refreshToken.isEmpty())
                assertEquals(2, requests.get())
            }
        } finally {
            context.deleteSharedPreferences(name)
            KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(name)
        }
    }

    private suspend fun completeHostedCallback(): McpOAuthGrant = coroutineScope {
        val resource = McpProtectedResourceMetadata(endpoint, listOf(issuer), listOf("tools:read"))
        val server = McpAuthorizationServerMetadata(issuer, "$issuer/authorize", "$issuer/token",
            supportsS256 = true, supportsClientMetadata = true, hasRegistrationEndpoint = false,
            authorizationResponseIssuerRequired = true)
        requireNotNull(McpOAuthSignIn(exchange).startHosted(endpoint, resource, server)).use { attempt ->
            val auth = attempt.authorizationUrl.toHttpUrl()
            assertEquals(MCP_HOSTED_CLIENT_ID, auth.queryParameter("client_id"))
            assertEquals("S256", auth.queryParameter("code_challenge_method"))
            val redirect = requireNotNull(auth.queryParameter("redirect_uri")).toHttpUrl()
            assertEquals("http://127.0.0.1:47836/mcp/oauth/callback", redirect.toString())
            val target = redirect.newBuilder().addQueryParameter("state", auth.queryParameter("state"))
                .addQueryParameter("iss", issuer).addQueryParameter("code", "fixture-code").build()
            val result = async(start = CoroutineStart.UNDISPATCHED) { attempt.finish() }
            withContext(Dispatchers.IO) {
                Socket("127.0.0.1", redirect.port).use { socket ->
                    socket.soTimeout = 5_000
                    val path = "${target.encodedPath}?${target.encodedQuery}"
                    val request = "GET $path HTTP/1.1\r\nHost: 127.0.0.1:${redirect.port}\r\n\r\n"
                    socket.getOutputStream().apply { write(request.toByteArray(Charsets.US_ASCII)); flush() }
                    assertTrue(socket.getInputStream().bufferedReader().readLine().startsWith("HTTP/1.1 200"))
                }
            }
            (result.await() as McpOAuthResult.Connected).grant
        }
    }
}
