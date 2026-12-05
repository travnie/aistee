package ais.tee.data.engine

import ais.tee.data.model.AiProvider
import ais.tee.data.model.ApiKeyConfig
import ais.tee.data.model.NativeToolCall
import ais.tee.data.model.NativeToolDefinition
import ais.tee.data.model.NativeToolResult
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class ScopedOpenAiToolsTest {
    private val tool = NativeToolDefinition("read", "Read", buildJsonObject { put("type", "object") })

    private class Harness {
        val allowed = AtomicBoolean(true)
        val requests = AtomicInteger()
        val service = AiChatService(OkHttpClient.Builder().addInterceptor { chain ->
            val count = requests.incrementAndGet()
            val body = if (count == 1) {
                """{"status":"completed","output":[{"type":"function_call","call_id":"c1","name":"read","arguments":"{}"}]}"""
            } else {
                """{"status":"completed","output":[{"type":"message","role":"assistant","status":"completed","content":[{"type":"output_text","text":"done"}]}]}"""
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body.toResponseBody("application/json".toMediaType())).build()
        }.build())
    }

    private suspend fun send(h: Harness, executor: suspend (NativeToolCall) -> NativeToolResult) =
        h.service.generateResponse(
            prompt = "test", provider = AiProvider.CHATGPT, modelName = "gpt-test-model",
            apiKeys = ApiKeyConfig(openAiKey = "test-key"), systemInstruction = null, profile = null,
            allowSimulationFallback = false, tools = listOf(tool), executeTool = executor,
            onTextDelta = { throw AssertionError("Scoped tools must use the buffered route") },
            openAiToolRequestScope = NativeToolRequestScope(h.allowed, h.allowed::get),
        )

    @Test
    fun revokedScopeDoesNotSendApprovedOutputInAnotherRequest() = runBlocking {
        val h = Harness()
        val result = runCatching {
            send(h) { call ->
                h.allowed.set(false)
                NativeToolResult(call.callId, call.name, "private tool output")
            }
        }
        assertTrue(result.exceptionOrNull() is CancellationException)
        assertEquals(1, h.requests.get())
    }

    @Test
    fun revokedScopeBeforeFirstRequestSendsNothing() = runBlocking {
        val h = Harness()
        h.allowed.set(false)
        val result = runCatching { send(h) { throw AssertionError("Unexpected call") } }
        assertTrue(result.exceptionOrNull() is CancellationException)
        assertEquals(0, h.requests.get())
    }

    @Test
    fun scopedSendDoesNotRetainRawToolReplay() = runBlocking {
        val h = Harness()
        val response = send(h) { call -> NativeToolResult(call.callId, call.name, "private tool output") }
        assertEquals(2, h.requests.get())
        assertFalse(response.isError)
        assertEquals("done", response.text)
        assertNull(response.providerReplayState)
    }
}
