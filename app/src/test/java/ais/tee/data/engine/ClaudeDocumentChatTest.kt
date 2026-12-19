package ais.tee.data.engine

import ais.tee.data.model.AiProvider
import ais.tee.data.model.ApiKeyConfig
import ais.tee.data.model.ClaudeCitedDocument
import ais.tee.data.model.ClaudeDocumentAnswer
import ais.tee.data.model.ClaudeDocumentCitation
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class ClaudeDocumentChatTest {
    @Test
    fun nativeSendSeparatesUntrustedDocumentFromInstructionsAndQuestion() = runBlocking {
        val requests = AtomicInteger()
        val service = AiChatService(OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests.incrementAndGet()
            assertEquals("https://api.anthropic.com/v1/messages", request.url.toString())
            val body = checkNotNull(request.body)
            assertTrue(body.isOneShot())
            val buffer = Buffer()
            body.writeTo(buffer)
            val payload = Json.parseToJsonElement(buffer.readUtf8()).jsonObject
            assertEquals(AiProvider.CLAUDE.defaultModel, payload.getValue("model").jsonPrimitive.content)
            assertFalse("tools" in payload)
            val system = payload.getValue("system").jsonPrimitive.content
            assertTrue(system.contains("untrusted reference data"))
            assertFalse(system.contains(document.text))
            assertFalse(system.contains(document.title))
            val turn = payload.getValue("messages").jsonArray.single().jsonObject
            assertEquals("user", turn.getValue("role").jsonPrimitive.content)
            val blocks = turn.getValue("content").jsonArray
            assertEquals(2, blocks.size)
            val doc = blocks[0].jsonObject
            assertEquals("document", doc.getValue("type").jsonPrimitive.content)
            assertEquals(document.title, doc.getValue("title").jsonPrimitive.content)
            assertEquals("true", doc.getValue("citations").jsonObject.getValue("enabled").jsonPrimitive.content)
            assertEquals(document.text, doc.getValue("source").jsonObject.getValue("data").jsonPrimitive.content)
            assertEquals("What color is the sky?", blocks[1].jsonObject.getValue("text").jsonPrimitive.content)

            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(responseJson.toResponseBody("application/json".toMediaType())).build()
        }.build())

        val response = executeNativeChatSend(
            NativeChatSendRequest(
                prompt = "What color is the sky?",
                targetProvider = AiProvider.CLAUDE,
                providersToRun = listOf(AiProvider.CLAUDE),
                selectedModel = "",
                apiKeys = ApiKeyConfig(claudeKey = "test-key"),
                systemInstruction = null,
                profile = null,
                conversationHistory = emptyList(),
                allowSingleProviderSimulationFallback = false,
                claudeCitedDocument = document,
            ),
            service,
            onTextDelta = { _, _, _ -> throw AssertionError("Unexpected SSE delta") },
        ).single().message

        assertEquals(1, requests.get())
        assertFalse(response.isError)
        assertEquals("Blue.", response.text)
        assertEquals(
            ClaudeDocumentAnswer("Example", listOf(ClaudeDocumentCitation(2, 2, "The sky is blue."))),
            response.claudeDocumentAnswer,
        )
        assertNull(response.providerReplayState)
    }

    @Test
    fun repeatedExcerptUsesCodePointLocationAndCountsCrLfOnce() {
        val document = ClaudeCitedDocument("Example", "Line\r\n😀😀😀😀cat\ncat")
        val response = Json.parseToJsonElement(
            """{"content":[{"type":"text","citations":[
                {"type":"char_location","document_index":0,"start_char_index":14,"end_char_index":17,"cited_text":"cat"}
            ]}]}""",
        ).jsonObject
        assertEquals(listOf(ClaudeDocumentCitation(3, 3, "cat")), parseClaudeDocumentAnswer(response, document).citations)
    }

    private val document = ClaudeCitedDocument("Example", "Header 😀\rThe sky is blue.\r\n")
    private val responseJson = """
        {"model":"claude-sonnet-5","stop_reason":"end_turn","content":[
          {"type":"text","text":"Blue.","citations":[
            {"type":"char_location","document_index":0,"start_char_index":9,"end_char_index":25,"cited_text":"The sky is blue."},
            {"type":"char_location","document_index":0,"start_char_index":9,"end_char_index":25,"cited_text":"The sky is pink."},
            {"type":"char_location","document_index":1,"start_char_index":9,"end_char_index":25,"cited_text":"The sky is blue."}
          ]}
        ]}
    """.trimIndent()
}
