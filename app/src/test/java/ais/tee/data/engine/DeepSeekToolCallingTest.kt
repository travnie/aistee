package ais.tee.data.engine

import ais.tee.data.model.AiProvider
import ais.tee.data.model.ApiKeyConfig
import ais.tee.data.model.CapabilityDecision
import ais.tee.data.model.MAX_NATIVE_TOOL_ROUNDS
import ais.tee.data.model.NativeToolCall
import ais.tee.data.model.NativeToolDefinition
import ais.tee.data.model.NativeToolResult
import ais.tee.data.model.NativeToolReceipt
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeepSeekToolCallingTest {
    private val tool = NativeToolDefinition(
        name = "inspect_text",
        description = "Inspect inline text.",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("text", buildJsonObject { put("type", "string") })
            })
        },
    )

    private data class RecordedRequest(
        val request: Request,
        val payload: JsonObject,
    )

    private class Harness(
        responses: List<String>,
        private val streaming: Boolean = false,
        private val statusCode: Int = 200,
        client: OkHttpClient? = null,
        beforeResponse: (Int) -> Unit = {},
    ) {
        val requests = mutableListOf<RecordedRequest>()
        val service = AiChatService(client ?: OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = Buffer().also { checkNotNull(request.body).writeTo(it) }.readUtf8()
            requests += RecordedRequest(request, Json.parseToJsonElement(body).jsonObject)
            beforeResponse(requests.size)
            val responseBody = responses[minOf(requests.size - 1, responses.lastIndex)]
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(statusCode)
                .message(if (statusCode == 200) "OK" else "Error")
                .body(
                    responseBody.toResponseBody(
                        (if (streaming) "text/event-stream" else "application/json").toMediaType()
                    )
                )
                .build()
        }.build())
    }

    private suspend fun Harness.send(
        tools: List<NativeToolDefinition> = listOf(tool),
        provider: AiProvider = AiProvider.DEEPSEEK,
        modelName: String = "deepseek-v4-pro",
        apiKeys: ApiKeyConfig = ApiKeyConfig(deepseekKey = "test-key"),
        allowSimulationFallback: Boolean = false,
        reasoningEffort: String? = null,
        onTextDelta: ((String) -> Unit)? = null,
        requestScope: NativeToolRequestScope? = null,
        executeTool: suspend (NativeToolCall) -> NativeToolResult = { call ->
            NativeToolResult(call.callId, call.name, "tool ok")
        },
    ) = service.generateResponse(
        prompt = "inspect this",
        provider = provider,
        modelName = modelName,
        apiKeys = apiKeys,
        systemInstruction = null,
        profile = null,
        allowSimulationFallback = allowSimulationFallback,
        deepSeekReasoningEffort = reasoningEffort,
        onTextDelta = onTextDelta,
        tools = tools,
        executeTool = executeTool,
        toolRequestScope = requestScope,
    )

    private fun runtimeRequest(
        enabled: Boolean,
        requestScope: NativeToolRequestScope? = null,
        onExecute: (NativeToolCall) -> Unit = {},
    ) = NativeChatSendRequest(
        prompt = "inspect this",
        targetProvider = AiProvider.DEEPSEEK,
        providersToRun = listOf(AiProvider.DEEPSEEK),
        selectedModel = "deepseek-v4-pro",
        apiKeys = ApiKeyConfig(deepseekKey = "test-key"),
        systemInstruction = null,
        profile = null,
        conversationHistory = emptyList(),
        allowSingleProviderSimulationFallback = true,
        tools = listOf(tool),
        enableDeepSeekToolCalling = enabled,
        toolRequestScope = requestScope,
        executeTool = { call ->
            onExecute(call)
            NativeToolExecution(
                result = NativeToolResult(call.callId, call.name, "tool ok"),
                receipt = NativeToolReceipt(
                    toolName = call.name,
                    inputScope = "Synthetic inline text",
                    decision = CapabilityDecision.ALLOW,
                    destination = "Local test executor",
                    outcome = "Result returned",
                ),
            )
        },
    )

    private val bufferedToolResponse = """
        {"model":"deepseek-v4-pro","choices":[{"message":{"role":"assistant","content":"","reasoning_content":"private reasoning","tool_calls":[{"id":"call_1","type":"function","function":{"name":"inspect_text","arguments":"{\"text\":\"hello\"}"}}]},"finish_reason":"tool_calls"}],"usage":{"prompt_tokens":10,"completion_tokens":2,"total_tokens":12}}
    """.trimIndent()

    private val bufferedFinalResponse = """
        {"model":"deepseek-v4-pro","choices":[{"message":{"role":"assistant","content":"done"},"finish_reason":"stop"}],"usage":{"prompt_tokens":5,"completion_tokens":1,"total_tokens":6}}
    """.trimIndent()

    private fun sse(vararg events: String): String =
        events.joinToString(separator = "\n\n", postfix = "\n\n") { "data: $it" }

    private fun withoutUsage(response: String): String =
        response.replace(Regex(",\\\"usage\\\":\\{[^}]*\\}"), "")

    private val streamingToolResponse = sse(
        """{"model":"deepseek-v4-pro","choices":[{"delta":{"role":"assistant","reasoning_content":"think"}}]}""",
        """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_1","type":"function","function":{"name":"inspect_text","arguments":"{\"text\":"}}]}}]}""",
        """{"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"\"hello\"}"}}]}}]}""",
        """{"choices":[{"delta":{},"finish_reason":"tool_calls"}],"usage":{"prompt_tokens":10,"completion_tokens":2,"total_tokens":12}}""",
    )

    private val streamingTwoToolResponse = sse(
        """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_1","type":"function","function":{"name":"inspect_text","arguments":"{}"}}]}}]}""",
        """{"choices":[{"delta":{"tool_calls":[{"index":1,"id":"call_2","type":"function","function":{"name":"inspect_text","arguments":"{}"}}]}}]}""",
        """{"choices":[{"delta":{},"finish_reason":"tool_calls"}]}""",
    )

    private val streamingFinalResponse = sse(
        """{"model":"deepseek-v4-pro","choices":[{"delta":{"content":"hel"}}]}""",
        """{"choices":[{"delta":{"content":"lo"}}]}""",
        """{"choices":[{"delta":{},"finish_reason":"stop"}],"usage":{"prompt_tokens":5,"completion_tokens":1,"total_tokens":6}}""",
    )

    @Test
    fun bufferedToolRoundReplaysReasoningAndReturnsBoundedUsage() = runBlocking {
        val harness = Harness(listOf(bufferedToolResponse, bufferedFinalResponse))
        var executions = 0
        val reply = harness.send(reasoningEffort = "low") {
            executions++
            assertEquals("call_1", it.callId)
            assertEquals("hello", it.arguments["text"]?.jsonPrimitive?.content)
            NativeToolResult(it.callId, it.name, "tool ok")
        }

        assertFalse(reply.isError)
        assertFalse(reply.isSimulated)
        assertEquals("done", reply.text)
        assertEquals(1, executions)
        assertEquals(2, harness.requests.size)
        assertEquals(18L, reply.usage?.totalTokens)
        assertTrue(harness.requests.all {
            it.payload["reasoning_effort"]?.jsonPrimitive?.content == "low"
        })
        assertNull(reply.providerReplayState)
        assertFalse(reply.text.contains("private reasoning"))

        val firstTool = harness.requests.first().payload.getValue("tools").jsonArray.single().jsonObject
        assertEquals("function", firstTool["type"]?.jsonPrimitive?.content)
        assertEquals(
            "inspect_text",
            firstTool["function"]?.jsonObject?.get("name")?.jsonPrimitive?.content,
        )
        val secondMessages = harness.requests[1].payload.getValue("messages").jsonArray
        val assistant = secondMessages.first {
            it.jsonObject["role"]?.jsonPrimitive?.content == "assistant" &&
                it.jsonObject["tool_calls"] != null
        }.jsonObject
        assertEquals("private reasoning", assistant["reasoning_content"]?.jsonPrimitive?.content)
        val toolMessage = secondMessages.first {
            it.jsonObject["role"]?.jsonPrimitive?.content == "tool"
        }.jsonObject
        assertEquals("call_1", toolMessage["tool_call_id"]?.jsonPrimitive?.content)
        assertEquals("tool ok", toolMessage["content"]?.jsonPrimitive?.content)
    }

    @Test
    fun usageStaysUnknownWhenEitherToolRoundOmitsIt() = runBlocking {
        val missingFinal = Harness(
            listOf(bufferedToolResponse, withoutUsage(bufferedFinalResponse)),
        )
        val missingFirst = Harness(
            listOf(withoutUsage(bufferedToolResponse), bufferedFinalResponse),
        )

        val finalReply = missingFinal.send()
        val firstReply = missingFirst.send()

        assertFalse(finalReply.isError)
        assertFalse(firstReply.isError)
        assertNull(finalReply.usage)
        assertNull(firstReply.usage)
    }

    @Test
    fun streamingToolRoundJoinsIndexedArgumentsAndEmitsOnlyFinalText() = runBlocking {
        val harness = Harness(listOf(streamingToolResponse, streamingFinalResponse), streaming = true)
        val deltas = mutableListOf<String>()
        var executions = 0
        val reply = harness.send(
            onTextDelta = { deltas += it },
            executeTool = {
                executions++
                assertEquals("hello", it.arguments["text"]?.jsonPrimitive?.content)
                NativeToolResult(it.callId, it.name, "tool ok")
            },
        )

        assertFalse(reply.isError)
        assertEquals("hello", reply.text)
        assertEquals(listOf("hel", "lo"), deltas)
        assertEquals(1, executions)
        assertEquals(2, harness.requests.size)
        assertEquals(18L, reply.usage?.totalTokens)
        assertTrue(harness.requests.all {
            it.payload["stream"]?.jsonPrimitive?.content == "true"
        })
        val secondMessages = harness.requests[1].payload.getValue("messages").jsonArray
        val assistant = secondMessages.first {
            it.jsonObject["role"]?.jsonPrimitive?.content == "assistant" &&
                it.jsonObject["tool_calls"] != null
        }.jsonObject
        assertEquals("think", assistant["reasoning_content"]?.jsonPrimitive?.content)
        val replayedCall = assistant["tool_calls"]!!.jsonArray.single().jsonObject
        assertEquals(setOf("id", "type", "function"), replayedCall.keys)
        assertEquals(
            "{\"text\":\"hello\"}",
            replayedCall["function"]?.jsonObject?.get("arguments")?.jsonPrimitive?.content,
        )
    }

    @Test
    fun runtimeOptInUsesSyntheticToolsAndReceipts() = runBlocking {
        val harness = Harness(listOf(streamingToolResponse, streamingFinalResponse), streaming = true)
        var executions = 0
        val response = executeNativeChatSend(
            request = runtimeRequest(enabled = true) { executions++ },
            aiChatService = harness.service,
        ).single()

        assertFalse(response.message.isError)
        assertFalse(response.message.isSimulated)
        assertEquals("hello", response.message.text)
        assertEquals(1, executions)
        assertEquals(2, harness.requests.size)
        assertEquals("inspect_text", response.toolReceipts.single().toolName)
    }

    @Test
    fun runtimeDefaultDoesNotOfferDeepSeekTools() = runBlocking {
        val harness = Harness(listOf(streamingFinalResponse), streaming = true)
        var executions = 0
        val response = executeNativeChatSend(
            request = runtimeRequest(enabled = false) { executions++ },
            aiChatService = harness.service,
        ).single()

        assertFalse(response.message.isError)
        assertEquals("hello", response.message.text)
        assertEquals(0, executions)
        assertEquals(1, harness.requests.size)
        assertFalse("tools" in harness.requests.single().payload)
    }

    @Test
    fun scopedBufferedAndStreamingBodiesAreOneShot() = runBlocking {
        val buffered = Harness(listOf(bufferedToolResponse, bufferedFinalResponse))
        val bufferedReply = buffered.send(
            requestScope = NativeToolRequestScope(Any(), allowed = { true }),
        )

        assertFalse(bufferedReply.isError)
        assertEquals(2, buffered.requests.size)
        assertTrue(buffered.requests.all { it.request.body?.isOneShot() == true })

        val streaming = Harness(listOf(streamingToolResponse, streamingFinalResponse), streaming = true)
        val streamingReply = streaming.send(
            onTextDelta = {},
            requestScope = NativeToolRequestScope(Any(), allowed = { true }),
        )

        assertFalse(streamingReply.isError)
        assertEquals(2, streaming.requests.size)
        assertTrue(streaming.requests.all { it.request.body?.isOneShot() == true })
    }

    @Test
    fun scoped503RetryAfterZeroCannotReplayRequest() = runBlocking {
        val requests = AtomicInteger()
        val oneShotRequests = AtomicInteger()
        ServerSocket(0, 2, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 1_500
            val worker = Thread {
                repeat(2) {
                    val socket = try {
                        server.accept()
                    } catch (_: SocketTimeoutException) {
                        return@Thread
                    }
                    socket.use {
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
                        it.getOutputStream().write((
                            "HTTP/1.1 503 Unavailable\r\n" +
                                "Retry-After: 0\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                            ).toByteArray()
                        )
                    }
                }
            }.apply { start() }
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                if (request.body?.isOneShot() == true) oneShotRequests.incrementAndGet()
                chain.proceed(
                    request.newBuilder()
                        .url("http://127.0.0.1:${server.localPort}/v1/chat/completions")
                        .build()
                )
            }.build()
            val harness = Harness(emptyList(), client = client)

            val reply = harness.send(
                requestScope = NativeToolRequestScope(Any(), allowed = { true }),
            )

            assertTrue(reply.isError)
            worker.join(3_000)
            assertFalse(worker.isAlive)
            assertEquals(1, requests.get())
            assertEquals(1, oneShotRequests.get())
        }
    }

    @Test
    fun unscopedBodyRemainsReplayable() = runBlocking {
        val harness = Harness(listOf(bufferedFinalResponse))
        val reply = harness.send()

        assertFalse(reply.isError)
        assertTrue(harness.requests.all { it.request.body?.isOneShot() == false })
    }

    @Test
    fun requestScopeRevocationIsIrreversible() {
        val allowed = AtomicBoolean(true)
        val scope = NativeToolRequestScope(Any(), allowed = allowed::get)
        assertTrue(scope.isAllowed())

        allowed.set(false)
        assertFalse(scope.isAllowed())
        allowed.set(true)

        assertFalse(scope.isAllowed())
        assertFalse(scope.tryEnqueue { throw AssertionError("Revoked request") })
    }

    @Test
    fun revokedRuntimeScopeCancelsWholeBatchAndFollowUp() = runBlocking {
        val harness = Harness(listOf(streamingTwoToolResponse, streamingFinalResponse), streaming = true)
        val allowed = AtomicBoolean(true)
        val executions = mutableListOf<String>()
        val request = runtimeRequest(
            enabled = true,
            requestScope = NativeToolRequestScope(Any(), allowed = allowed::get),
        ) { call ->
            executions += call.callId
            allowed.set(false)
        }

        val result = runCatching { executeNativeChatSend(request, harness.service) }

        val failure = result.exceptionOrNull()
        val outcome = failure?.toString() ?: result.getOrNull().toString()
        assertTrue(
            "executions=$executions requests=${harness.requests.size} outcome=$outcome",
            executions == listOf("call_1") && harness.requests.size == 1 &&
                failure is NativeToolScopeRevokedException,
        )
    }

    @Test
    fun revokedScopePreventsBufferedFollowUpWithEarlierToolOutput() = runBlocking {
        val harness = Harness(listOf(bufferedToolResponse, bufferedFinalResponse))
        val allowed = AtomicBoolean(true)

        val result = runCatching {
            harness.send(requestScope = NativeToolRequestScope(Any(), allowed = allowed::get)) { call ->
                allowed.set(false)
                NativeToolResult(call.callId, call.name, "private library output")
            }
        }

        assertTrue(result.exceptionOrNull() is NativeToolScopeRevokedException)
        assertEquals(1, harness.requests.size)
    }

    @Test
    fun revokedScopePreventsStreamingFollowUpAndTextEmission() = runBlocking {
        val harness = Harness(listOf(streamingToolResponse, streamingFinalResponse), streaming = true)
        val allowed = AtomicBoolean(true)
        val deltas = mutableListOf<String>()

        val result = runCatching {
            harness.send(
                onTextDelta = { deltas += it },
                requestScope = NativeToolRequestScope(Any(), allowed = allowed::get),
            ) { call ->
                allowed.set(false)
                NativeToolResult(call.callId, call.name, "private library output")
            }
        }

        assertTrue(result.exceptionOrNull() is NativeToolScopeRevokedException)
        assertEquals(1, harness.requests.size)
        assertTrue(deltas.isEmpty())
    }

    @Test
    fun revokedScopeDuringFinalStreamSuppressesText() = runBlocking {
        val allowed = AtomicBoolean(true)
        val harness = Harness(
            listOf(streamingToolResponse, streamingFinalResponse),
            streaming = true,
            beforeResponse = { request -> if (request == 2) allowed.set(false) },
        )
        val deltas = mutableListOf<String>()

        val result = runCatching {
            harness.send(
                onTextDelta = { deltas += it },
                requestScope = NativeToolRequestScope(Any(), allowed = allowed::get),
            )
        }

        assertTrue(result.exceptionOrNull() is NativeToolScopeRevokedException)
        assertEquals(2, harness.requests.size)
        assertTrue(deltas.isEmpty())
    }

    @Test
    fun revokedScopeDuringFinalStreamStopsReadingLaterEvents() = runBlocking {
        val allowed = AtomicBoolean(true)
        val requests = AtomicInteger()
        val available = Buffer().writeUtf8(streamingFinalResponse)
        val totalBytes = available.size
        val firstEventBytes = streamingFinalResponse.indexOf("\n\n") + 2
        var readBytes = 0L
        val stream = object : Source {
            override fun read(sink: Buffer, byteCount: Long): Long {
                if (available.size == 0L) return -1
                val read = available.read(sink, minOf(byteCount, 1L))
                if (read > 0) {
                    readBytes += read
                    if (readBytes > firstEventBytes.toLong()) allowed.set(false)
                }
                return read
            }

            override fun timeout(): Timeout = Timeout.NONE
            override fun close() = Unit
        }.buffer()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val requestNumber = requests.incrementAndGet()
            val body = if (requestNumber == 1) {
                streamingToolResponse.toResponseBody("text/event-stream".toMediaType())
            } else {
                object : ResponseBody() {
                    override fun contentType() = "text/event-stream".toMediaType()
                    override fun contentLength() = -1L
                    override fun source(): BufferedSource = stream
                }
            }
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(body)
                .build()
        }.build()
        val harness = Harness(emptyList(), client = client)
        val deltas = mutableListOf<String>()

        val result = runCatching {
            harness.send(
                onTextDelta = { deltas += it },
                requestScope = NativeToolRequestScope(Any(), allowed = allowed::get),
            )
        }

        assertTrue(result.exceptionOrNull() is NativeToolScopeRevokedException)
        assertEquals(2, requests.get())
        assertTrue(deltas.isEmpty())
        assertTrue("readBytes=$readBytes totalBytes=$totalBytes", readBytes < totalBytes)
    }

    @Test
    fun revokedScopeDuringFinalEmissionStopsRemainingDeltas() = runBlocking {
        val harness = Harness(listOf(streamingToolResponse, streamingFinalResponse), streaming = true)
        val allowed = AtomicBoolean(true)
        val deltas = mutableListOf<String>()

        val result = runCatching {
            harness.send(
                onTextDelta = { delta ->
                    deltas += delta
                    allowed.set(false)
                },
                requestScope = NativeToolRequestScope(Any(), allowed = allowed::get),
            )
        }

        assertTrue(result.exceptionOrNull() is NativeToolScopeRevokedException)
        assertEquals(2, harness.requests.size)
        assertEquals(listOf("hel"), deltas)
    }

    @Test
    fun malformedToolCallNeverFallsBackToPersonaSimulation() = runBlocking {
        val malformed = bufferedToolResponse.replace("""{\"text\":\"hello\"}""", "not-json")
        val harness = Harness(listOf(malformed))
        var executions = 0
        val reply = harness.send(
            allowSimulationFallback = true,
            executeTool = {
                executions++
                NativeToolResult(it.callId, it.name, "should not run")
            },
        )

        assertTrue(reply.isError)
        assertFalse(reply.isSimulated)
        assertEquals(0, executions)
        assertEquals(1, harness.requests.size)
        assertFalse(reply.text.contains("Falling back"))
    }

    @Test
    fun toolTurnWithoutKeyIsAnErrorInsteadOfSimulation() = runBlocking {
        val harness = Harness(emptyList())
        val reply = harness.send(
            apiKeys = ApiKeyConfig(),
            allowSimulationFallback = true,
        )

        assertTrue(reply.isError)
        assertFalse(reply.isSimulated)
        assertTrue(harness.requests.isEmpty())
    }

    @Test
    fun toolRoundLimitStopsBeforeExecutingTheLastRequestedBatch() = runBlocking {
        val harness = Harness(List(MAX_NATIVE_TOOL_ROUNDS) { bufferedToolResponse })
        var executions = 0
        val reply = harness.send {
            executions++
            NativeToolResult(it.callId, it.name, "tool ok")
        }

        assertTrue(reply.isError)
        assertEquals(MAX_NATIVE_TOOL_ROUNDS, harness.requests.size)
        assertEquals(MAX_NATIVE_TOOL_ROUNDS - 1, executions)
        assertTrue(reply.text.contains("round limit"))
    }

    @Test
    fun inconsistentToolFinishReasonFailsBeforeExecutor() = runBlocking {
        val invalid = bufferedToolResponse.replace(
            "\"finish_reason\":\"tool_calls\"",
            "\"finish_reason\":\"stop\"",
        )
        val harness = Harness(listOf(invalid))
        var executions = 0
        val reply = harness.send {
            executions++
            NativeToolResult(it.callId, it.name, "should not run")
        }

        assertTrue(reply.isError)
        assertEquals(0, executions)
        assertEquals(1, harness.requests.size)
    }

    @Test
    fun tooManyCallsInOneRoundFailBeforeExecutor() = runBlocking {
        val calls = buildJsonArray {
            repeat(9) { index ->
                add(buildJsonObject {
                    put("id", "call_$index")
                    put("type", "function")
                    putJsonObject("function") {
                        put("name", "inspect_text")
                        put("arguments", "{}")
                    }
                })
            }
        }
        val response = buildJsonObject {
            put("choices", buildJsonArray {
                add(buildJsonObject {
                    put("message", buildJsonObject {
                        put("role", "assistant")
                        put("content", "")
                        put("tool_calls", calls)
                    })
                    put("finish_reason", "tool_calls")
                })
            })
        }.toString()
        val harness = Harness(listOf(response))
        var executions = 0
        val reply = harness.send {
            executions++
            NativeToolResult(it.callId, it.name, "should not run")
        }

        assertTrue(reply.isError)
        assertEquals(0, executions)
        assertEquals(1, harness.requests.size)
    }

    @Test
    fun compatibleProvidersRejectToolsBeforeSending() = runBlocking {
        val apiKeys = ApiKeyConfig(
            kimiKey = "test-key",
            mistralKey = "test-key",
            openRouterKey = "test-key",
            aiHubMixKey = "test-key",
            vercelAiGatewayKey = "test-key",
        )
        listOf(
            AiProvider.KIMI,
            AiProvider.MISTRAL,
            AiProvider.OPENROUTER,
            AiProvider.AIHUBMIX,
            AiProvider.VERCEL,
        ).forEach { provider ->
            val harness = Harness(listOf(bufferedFinalResponse))
            var executions = 0
            val result = runCatching {
                harness.send(
                    provider = provider,
                    modelName = "test-model",
                    apiKeys = apiKeys,
                    executeTool = {
                        executions++
                        NativeToolResult(it.callId, it.name, "should not run")
                    },
                )
            }

            assertTrue(provider.name, result.isFailure)
            assertTrue(provider.name, harness.requests.isEmpty())
            assertEquals(provider.name, 0, executions)
        }
    }

    @Test
    fun bufferedFinalRoundRequiresCleanStop() = runBlocking {
        listOf(null, "aborted", "insufficient_system_resource", "length", "content_filter")
            .forEach { finishReason ->
                val response = if (finishReason == null) {
                    bufferedFinalResponse.replace(",\"finish_reason\":\"stop\"", "")
                } else {
                    bufferedFinalResponse.replace(
                        "\"finish_reason\":\"stop\"",
                        "\"finish_reason\":\"$finishReason\"",
                    )
                }
                val harness = Harness(listOf(response))
                val reply = harness.send(allowSimulationFallback = true)

                assertTrue("finish_reason=$finishReason", reply.isError)
                assertFalse("finish_reason=$finishReason", reply.isSimulated)
                assertEquals("finish_reason=$finishReason", 1, harness.requests.size)
            }
    }

    @Test
    fun streamingFinalRoundRequiresCleanStopBeforeEmittingText() = runBlocking {
        listOf(null, "aborted", "insufficient_system_resource").forEach { finishReason ->
            val response = if (finishReason == null) {
                streamingFinalResponse.replace(",\"finish_reason\":\"stop\"", "")
            } else {
                streamingFinalResponse.replace(
                    "\"finish_reason\":\"stop\"",
                    "\"finish_reason\":\"$finishReason\"",
                )
            }
            val harness = Harness(listOf(response), streaming = true)
            val deltas = mutableListOf<String>()
            val reply = harness.send(
                allowSimulationFallback = true,
                onTextDelta = { deltas += it },
            )

            assertTrue("finish_reason=$finishReason", reply.isError)
            assertFalse("finish_reason=$finishReason", reply.isSimulated)
            assertTrue("finish_reason=$finishReason", deltas.isEmpty())
        }
    }

    @Test
    fun cancellationBetweenToolCallsPreventsNextExecution() = runBlocking {
        val calls = listOf("call_1", "call_2").map { callId ->
            ParsedProviderToolCall(NativeToolCall(callId, tool.name, buildJsonObject {}))
        }
        val executions = mutableListOf<String>()
        val batch = async {
            executeNativeToolBatch(calls, listOf(tool)) { call ->
                executions += call.callId
                if (call.callId == "call_1") {
                    currentCoroutineContext().cancel()
                }
                NativeToolResult(call.callId, call.name, "tool ok")
            }
        }
        batch.join()

        assertTrue(batch.isCancelled)
        assertEquals(listOf("call_1"), executions)
    }

    @Test
    fun cancellationFromToolExecutorIsNotConvertedToProviderError() = runBlocking {
        val harness = Harness(listOf(bufferedToolResponse))
        val result = runCatching {
            harness.send {
                throw CancellationException("stop")
            }
        }

        assertTrue(result.exceptionOrNull() is CancellationException)
        assertEquals(1, harness.requests.size)
    }

    @Test
    fun providerFailureWithFallbackEnabledStaysAnErrorForToolTurns() = runBlocking {
        val harness = Harness(
            listOf("""{"error":{"message":"provider unavailable"}}"""),
            statusCode = 503,
        )
        val reply = harness.send(allowSimulationFallback = true)

        assertTrue(reply.isError)
        assertFalse(reply.isSimulated)
        assertFalse(reply.text.contains("Falling back"))
    }
}
