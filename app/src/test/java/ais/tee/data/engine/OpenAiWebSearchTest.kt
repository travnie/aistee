package ais.tee.data.engine

import ais.tee.data.model.ProviderExecutionSource
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

class OpenAiWebSearchTest {
    private val service = AiChatService()

    @Test
    fun searchRequiresExplicitSupportedApiKeyRoute() {
        fun payload(search: Boolean, source: ProviderExecutionSource, model: String = "gpt-5.6") =
            service.buildOpenAiRequestPayload(
                model = model,
                stream = true,
                systemInstruction = null,
                input = JsonArray(emptyList()),
                executionSource = source,
                useWebSearch = search,
            )

        assertFalse("tools" in payload(false, ProviderExecutionSource.API_KEY))
        assertEquals(
            "web_search",
            payload(true, ProviderExecutionSource.API_KEY).getValue("tools")
                .jsonArray.single().jsonObject.getValue("type").jsonPrimitive.content,
        )
        assertTrue(runCatching { payload(true, ProviderExecutionSource.ACCOUNT_PLAN) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { payload(true, ProviderExecutionSource.WEB_HANDOFF) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { payload(true, ProviderExecutionSource.API_KEY, "unknown") }.exceptionOrNull() is IllegalArgumentException)
    }

    @Test
    fun webSearchPostIsOneShot() {
        val body = oneShotProviderBody("{}".toRequestBody("application/json".toMediaType()))
        assertTrue(body.isOneShot())
        assertEquals(2L, body.contentLength())
    }

    @Test
    fun providerCitationUrlsNormalizeBeforeStorageValidation() {
        assertEquals("https://xn--bcher-kva.example/", service.normalizeOpenAiCitationUrl("https://bücher.example/"))
        assertEquals("https://[2001:db8::1]/", service.normalizeOpenAiCitationUrl("https://[2001:db8::1]/"))
        assertEquals("https://example.com/50%25-off", service.normalizeOpenAiCitationUrl("https://example.com/50%-off"))
        assertEquals(null, service.normalizeOpenAiCitationUrl("https://@evil.example/"))
    }

    @Test
    fun citationsKeepBlockLocalOffsetsAndRejectMalformedLinks() {
        val response = Json.parseToJsonElement("""
            {"output":[
                {"type":"web_search_call"},
                {"type":"message","content":[
                    {"type":"output_text","text":"😀First","annotations":[
                        {"type":"url_citation","start_index":1,"end_index":5,"title":"First","url":"https://example.com/"},
                        {"type":"url_citation","start_index":0,"end_index":8,"title":"Out of block","url":"https://example.com/"},
                        {"type":"url_citation","start_index":0,"end_index":3,"title":"Invalid","url":"javascript:alert(1)"},
                        {"type":"url_citation","start_index":0,"end_index":3,"title":"Credentials","url":"https://user:pass@example.com/"},
                        {"type":"url_citation","start_index":{},"end_index":3,"title":"Bad","url":"https://example.com/"}
                    ]},
                    {"type":"output_text","text":"Second","annotations":[
                        {"type":"url_citation","start_index":1,"end_index":5,"title":"Second","url":"https://example.org/"}
                    ]}
                ]}
            ]}
        """.trimIndent()).jsonObject
        val citations = service.extractOpenAiCitations(response)
        assertEquals(listOf("First", "Second"), citations.map { it.title })
        assertEquals(listOf(0, 1), citations.map { it.textBlockIndex })
        assertEquals(listOf(1, 1), citations.map { it.startIndex })
        assertEquals(listOf(5, 5), citations.map { it.endIndex })
        assertEquals(listOf(7, 13), citations.map { it.absoluteEndIndex })
    }
}
