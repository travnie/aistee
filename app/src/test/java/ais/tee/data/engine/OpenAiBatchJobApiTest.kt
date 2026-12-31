package ais.tee.data.engine

import ais.tee.data.model.AiProvider
import ais.tee.data.model.AsyncProviderJobKind
import ais.tee.data.model.AsyncProviderJobState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenAiBatchJobApiTest {
    private val service = AiChatService()

    @Test
    fun openAiJobsExposeDistinctBackgroundAndBatchBackends() {
        assertEquals(OpenAiBackgroundJobBackend, AsyncJobBackends.forProvider(AiProvider.CHATGPT))
        assertEquals(OpenAiBatchJobBackend, AsyncJobBackends.forProvider(AiProvider.CHATGPT, AsyncProviderJobKind.BATCH))
    }

    @Test
    fun oneRequestJsonlPreservesMultilinePromptAndNeverStreams() {
        val raw = service.buildOpenAiBatchInput("first\nsecond", "gpt-6.2-sol")
        assertEquals(1, raw.lineSequence().count { it.isNotBlank() })
        val request = Json.parseToJsonElement(raw.trim()).jsonObject
        assertEquals("aistee-job", request["custom_id"]?.jsonPrimitive?.content)
        assertEquals("POST", request["method"]?.jsonPrimitive?.content)
        assertEquals("/v1/responses", request["url"]?.jsonPrimitive?.content)
        val body = request.getValue("body").jsonObject
        assertEquals("gpt-6.2-sol", body["model"]?.jsonPrimitive?.content)
        assertEquals("first\nsecond", body["input"]?.jsonPrimitive?.content)
        assertEquals("false", body["store"]?.jsonPrimitive?.content)
        assertNull(body["stream"])
        assertNull(body["service_tier"])
    }

    @Test
    fun statusMappingAndNullableResultFiles() {
        val queued = service.parseOpenAiBatch("""{"id":"batch_1","status":"validating","output_file_id":null}""")
        assertEquals(AsyncProviderJobState.QUEUED, queued.state)
        assertNull(queued.outputFileId)
        val cancelling = service.parseOpenAiBatch("""{"id":"batch_1","status":"cancelling"}""")
        assertEquals(AsyncProviderJobState.RUNNING, cancelling.state)
        assertTrue(cancelling.cancelling)
        val completed = service.parseOpenAiBatch("""{"id":"batch_1","status":"completed","output_file_id":"file_out"}""")
        assertEquals(AsyncProviderJobState.SUCCEEDED, completed.state)
        assertEquals("file_out", completed.outputFileId)
        val expired = service.parseOpenAiBatch("""{"id":"batch_1","status":"expired","error_file_id":"file_error"}""")
        assertEquals(AsyncProviderJobState.EXPIRED, expired.state)
        assertEquals("file_error", expired.errorFileId)
    }

    @Test
    fun outputMatchesCustomIdRatherThanOrderAndReadsResponsesText() {
        val wrong = """{"custom_id":"other","response":null,"error":{"code":"batch_expired"}}"""
        val right = """{"custom_id":"aistee-job","response":{"status_code":200,"body":{"id":"resp_1","status":"completed","model":"gpt-6.2-sol","output":[{"type":"message","content":[{"type":"output_text","text":"done"}]}]}},"error":null}"""
        val result = service.parseOpenAiBatchResult(wrong + "\n" + right)
        assertEquals(AsyncProviderJobState.SUCCEEDED, result?.state)
        assertEquals("done", result?.outputText)
        assertEquals("gpt-6.2-sol", result?.model)
        assertNull(service.parseOpenAiBatchResult(wrong))
    }

    @Test
    fun cancelTransportFailureReconcilesAndDoesNotInventFailure() = runBlocking {
        val cancelling = service.parseOpenAiBatch("""{"id":"batch_1","status":"cancelling"}""")
        val reconciled = reconcileOpenAiBatchCancellation(
            cancel = { throw IOException("network") },
            retrieve = { cancelling },
        )
        assertEquals(cancelling, reconciled.snapshot)
        assertEquals("Cancelling…", reconciled.pendingMessage)

        val unknown = reconcileOpenAiBatchCancellation(
            cancel = { throw IOException("network") },
            retrieve = { throw IOException("offline") },
        )
        assertNull(unknown.snapshot)
        assertTrue(unknown.pendingMessage.orEmpty().contains("tap Cancel again"))
        val running = service.parseOpenAiBatch("""{"id":"batch_1","status":"in_progress"}""")
        assertEquals(unknown.pendingMessage, openAiBatchRefreshPendingMessage(unknown.pendingMessage, running))
        val paused = openAiBatchPausedMessage(unknown.pendingMessage)
        assertTrue(paused.orEmpty().contains("Automatic polling paused"))
        assertTrue(paused.orEmpty().contains("tap Cancel again"))
        assertEquals(unknown.pendingMessage, openAiBatchRefreshPendingMessage(paused, running))
        assertNull(openAiBatchRefreshPendingMessage(paused, cancelling))
        assertNull(openAiBatchPausedMessage("Other provider error"))

        val completed = service.parseOpenAiBatch("""{"id":"batch_1","status":"completed"}""")
        val terminal = reconcileOpenAiBatchCancellation(
            cancel = { throw IOException("network") },
            retrieve = { completed },
        )
        assertEquals(completed, terminal.snapshot)
        assertNull(terminal.pendingMessage)

        val stopped = runCatching {
            reconcileOpenAiBatchCancellation(
                cancel = { throw CancellationException("stopped") },
                retrieve = { error("must not reconcile coroutine cancellation") },
            )
        }
        assertTrue(stopped.exceptionOrNull() is CancellationException)
    }

    @Test
    fun perRequestErrorTakesPriorityOverAggregateFailure() = runBlocking {
        assertEquals(
            AsyncProviderJobState.EXPIRED,
            errorFileResult("failed", "batch_expired").state,
        )
    }

    @Test
    fun cancelledBatchErrorRowPreservesCancelledState() = runBlocking {
        val result = errorFileResult("cancelled", "batch_cancelled")
        assertEquals(AsyncProviderJobState.CANCELLED, result.state)
        assertEquals("Request did not run.", result.errorMessage)
    }

    private suspend fun errorFileResult(status: String, code: String): BatchResultSnapshot {
        val errorJsonl = """{"custom_id":"aistee-job","response":null,"error":{"code":"$code","message":"Request did not run."}}"""
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            assertEquals("/v1/files/file_error/content", chain.request().url.encodedPath)
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK")
                .body(errorJsonl.toResponseBody("application/json".toMediaType()))
                .build()
        }.build()
        val snapshot = service.parseOpenAiBatch("""{"id":"batch_1","status":"$status","error_file_id":"file_error"}""")
        return AiChatService(client).retrieveOpenAiBatchResult(snapshot, "test-key")
    }

    @Test
    fun expiredRequestIsNotTreatedAsSuccessfulOutput() {
        val result = service.parseOpenAiBatchResult("""{"custom_id":"aistee-job","response":null,"error":{"code":"batch_expired","message":"Expired"}}""")
        assertEquals(AsyncProviderJobState.EXPIRED, result?.state)
        assertEquals("Expired", result?.errorMessage)
        assertNull(result?.outputText)
    }
}
