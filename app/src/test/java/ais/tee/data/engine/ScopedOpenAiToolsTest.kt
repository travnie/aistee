package ais.tee.data.engine

import ais.tee.data.model.AiProvider
import ais.tee.data.model.ApiKeyConfig
import ais.tee.data.model.CapabilityDecision
import ais.tee.data.model.McpChatToolSelection
import ais.tee.data.model.McpToolCatalog
import ais.tee.data.model.NativeToolCall
import ais.tee.data.model.NativeToolDefinition
import ais.tee.data.model.NativeToolResult
import ais.tee.data.model.NativeToolReceipt
import ais.tee.data.tokenizer.LocalTokenCounter
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class ScopedOpenAiToolsTest {
    private val tool = NativeToolDefinition("read", "Read", buildJsonObject { put("type", "object") })
    private val otherMcpTool = tool.copy(name = "lookup", description = "Look up entries")
    private val localTool = tool.copy(name = "local", description = "Inspect local data")

    private class Harness(
        firstResponse: String = """{"status":"completed","output":[{"type":"function_call","call_id":"c1","name":"read","arguments":"{}"}]}""",
        finalResponse: String = """{"status":"completed","output":[{"type":"message","role":"assistant","status":"completed","content":[{"type":"output_text","text":"done"}]}]}""",
    ) {
        val allowed = AtomicBoolean(true)
        val requests = AtomicInteger()
        val oneShotRequests = AtomicInteger()
        val payloads = CopyOnWriteArrayList<JsonObject>()
        val service = AiChatService(OkHttpClient.Builder().addInterceptor { chain ->
            val buffer = Buffer()
            checkNotNull(chain.request().body).writeTo(buffer)
            payloads += Json.parseToJsonElement(buffer.readUtf8()).jsonObject
            val count = requests.incrementAndGet()
            if (chain.request().body?.isOneShot() == true) oneShotRequests.incrementAndGet()
            val body = if (count == 1) firstResponse else finalResponse
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body.toResponseBody("application/json".toMediaType())).build()
        }.build())
    }

    private suspend fun send(
        h: Harness,
        model: String = "gpt-test-model",
        tools: List<NativeToolDefinition> = listOf(tool),
        mcpNames: Set<String> = setOf(tool.name),
        preferDeferred: Boolean = true,
        executor: suspend (NativeToolCall) -> NativeToolResult,
    ) =
        h.service.generateResponse(
            prompt = "test", provider = AiProvider.CHATGPT, modelName = model,
            apiKeys = ApiKeyConfig(openAiKey = "test-key"), systemInstruction = null, profile = null,
            allowSimulationFallback = false, tools = tools, executeTool = executor,
            onTextDelta = { throw AssertionError("Scoped tools must use the buffered route") },
            openAiToolRequestScope = NativeToolRequestScope(h.allowed, mcpNames, preferDeferred, h.allowed::get),
        )

    @Test
    fun scopedClientDisablesAutomaticFollowUps() {
        val client = buildScopedProviderHttpClient(OkHttpClient())
        assertFalse(client.retryOnConnectionFailure)
        assertFalse(client.followRedirects)
        assertFalse(client.followSslRedirects)
    }

    private val pendingReceipt = NativeToolReceipt(
        "read", "Model-supplied MCP arguments", CapabilityDecision.REQUIRES_USER_INTERACTION,
        "MCP server; current model turn", "Result share approved; delivery unconfirmed",
    )

    private fun runtimeRequest(h: Harness, revoke: Boolean) = NativeChatSendRequest(
        prompt = "test", targetProvider = AiProvider.CHATGPT, providersToRun = listOf(AiProvider.CHATGPT),
        selectedModel = "gpt-test-model", apiKeys = ApiKeyConfig(openAiKey = "test-key"),
        systemInstruction = null, profile = null, conversationHistory = emptyList(),
        allowSingleProviderSimulationFallback = false, tools = listOf(tool),
        openAiToolRequestScope = NativeToolRequestScope(h.allowed, allowed = h.allowed::get),
        executeTool = { call ->
            if (revoke) h.allowed.set(false)
            NativeToolExecution(NativeToolResult(call.callId, call.name, "private output"), pendingReceipt)
        },
    )

    @Test
    fun revokedScopeRetainsUnconfirmedReceiptWithoutSubmittingOutput() = runBlocking {
        val h = Harness()
        val streamed = mutableListOf<NativeToolReceipt>()
        val result = runCatching {
            executeNativeChatSend(runtimeRequest(h, revoke = true), h.service,
                onToolReceipt = { _, _, receipt -> streamed += receipt })
        }
        assertTrue(result.exceptionOrNull() is NativeToolScopeRevokedException)
        assertEquals(listOf(pendingReceipt), streamed)
        assertEquals(1, h.requests.get())
    }

    @Test
    fun successfulScopedResponseConfirmsReceiptOnlyAfterDelivery() = runBlocking {
        val h = Harness()
        val streamed = mutableListOf<NativeToolReceipt>()
        val response = executeNativeChatSend(runtimeRequest(h, revoke = false), h.service,
            onToolReceipt = { _, _, receipt -> streamed += receipt }).single()
        assertFalse(response.message.isError)
        assertEquals(listOf(pendingReceipt), streamed)
        assertEquals(listOf(pendingReceipt.copy(outcome = "Result shared")), response.toolReceipts)
        assertEquals(2, h.requests.get())
    }

    @Test
    fun revokedScopeDoesNotSendApprovedOutputInAnotherRequest() = runBlocking {
        val h = Harness()
        val result = runCatching {
            send(h) { call ->
                h.allowed.set(false)
                NativeToolResult(call.callId, call.name, "private tool output")
            }
        }
        assertTrue(result.exceptionOrNull() is NativeToolScopeRevokedException)
        assertEquals(1, h.requests.get())
    }

    @Test
    fun revokedScopeBeforeFirstRequestSendsNothing() = runBlocking {
        val h = Harness()
        h.allowed.set(false)
        val result = runCatching { send(h) { throw AssertionError("Unexpected call") } }
        assertTrue(result.exceptionOrNull() is NativeToolScopeRevokedException)
        assertEquals(0, h.requests.get())
    }

    @Test
    fun scopedSendDoesNotRetainRawToolReplay() = runBlocking {
        val h = Harness()
        val response = send(h) { call -> NativeToolResult(call.callId, call.name, "private tool output") }
        assertEquals(2, h.requests.get())
        assertEquals(2, h.oneShotRequests.get())
        assertFalse(response.isError)
        assertEquals("done", response.text)
        assertNull(response.providerReplayState)
    }

    @Test
    fun hostedSearchDefersOnlySelectedMcpToolsAndReplaysWithinTheSend() = runBlocking {
        val h = Harness(
            """{"status":"completed","output":[
                {"type":"tool_search_call","execution":"server","call_id":null,"status":"completed","arguments":{"paths":["aistee_mcp"]}},
                {"type":"tool_search_output","execution":"server","call_id":null,"status":"completed","created_by":"provider","tools":[
                    {"type":"namespace","name":"aistee_mcp","description":"Selected MCP tools: Read, Look up entries","tools":[
                        {"type":"function","name":"read","description":"Read","parameters":{"type":"object"},"strict":false,"defer_loading":true}
                    ]}
                ]},
                {"type":"function_call","namespace":"aistee_mcp","call_id":"c1","name":"read","arguments":"{}"}
            ]}"""
        )
        val response = send(h, "gpt-5.6", listOf(localTool, tool, otherMcpTool), setOf("read", "lookup")) { call ->
            assertEquals("read", call.name)
            NativeToolResult(call.callId, call.name, "approved result")
        }
        assertEquals("done", response.text)
        assertNull(response.providerReplayState)
        assertFalse("parallel_tool_calls" in h.payloads.first())
        val receipt = requireNotNull(response.mcpToolLoading)
        assertTrue(receipt.deferred)
        assertEquals(1, receipt.completedSearches)
        assertEquals(2, receipt.selectedTools)
        assertEquals(2, receipt.providerRequests)
        assertEquals(1, receipt.successfulShares)
        assertEquals(1, receipt.requestedCalls)
        assertNull(response.usage)

        val declared = h.payloads.first().getValue("tools").jsonArray.map { it.jsonObject }
        assertEquals(3, declared.size)
        val (local, namespace, search) = declared
        assertEquals("local", local.getValue("name").jsonPrimitive.content)
        assertFalse("defer_loading" in local)
        assertEquals("aistee_mcp", namespace.getValue("name").jsonPrimitive.content)
        assertEquals("Selected MCP tools: Read, Look up entries", namespace.getValue("description").jsonPrimitive.content)
        val deferred = namespace.getValue("tools").jsonArray.map { it.jsonObject }
        assertEquals(listOf("read", "lookup"), deferred.map { it.getValue("name").jsonPrimitive.content })
        assertTrue(deferred.all { it.getValue("defer_loading").jsonPrimitive.content == "true" })
        assertEquals("tool_search", search.getValue("type").jsonPrimitive.content)
        assertEquals("server", search.getValue("execution").jsonPrimitive.content)

        val continuation = h.payloads[1]
        assertEquals("false", continuation.getValue("store").jsonPrimitive.content)
        assertEquals(h.payloads.first()["tools"], continuation["tools"])
        val replay = continuation.getValue("input").jsonArray.takeLast(4).map { it.jsonObject }
        assertEquals(
            listOf("tool_search_call", "tool_search_output", "function_call", "function_call_output"),
            replay.map { it.getValue("type").jsonPrimitive.content },
        )
        assertEquals("c1", replay.last().getValue("call_id").jsonPrimitive.content)
        assertEquals("aistee_mcp", replay.last().getValue("namespace").jsonPrimitive.content)
        assertTrue(replay.none { "created_by" in it })
    }

    @Test
    fun bothLoadingModesMeasureTheSameSelectionWithoutAddingRequestsOrCountingLocalTools() = runBlocking {
        val names = setOf("read", "lookup")
        val tools = listOf(tool, otherMcpTool, localTool)
        for (defer in listOf(false, true)) {
            val namespace = if (defer) """"namespace":"aistee_mcp",""" else ""
            val h = Harness(
                """{"status":"completed","usage":{"input_tokens":100,"output_tokens":5},"output":[
                    {"type":"function_call",$namespace"call_id":"first","name":"read","arguments":"{}"},
                    {"type":"function_call",$namespace"call_id":"second","name":"lookup","arguments":"{}"},
                    {"type":"function_call","call_id":"third","name":"local","arguments":"{}"}
                ]}""",
                """{"status":"completed","usage":{"input_tokens":175,"output_tokens":11,
                    "input_tokens_details":{"cached_tokens":80}},"output":[{"type":"message","role":"assistant",
                    "content":[{"type":"output_text","text":"done"}]}]}""",
            )
            val response = send(h, "gpt-5.6", tools, names, preferDeferred = defer) {
                NativeToolResult(it.callId, it.name, "private output", isError = it.name == "lookup")
            }
            assertFalse(response.isError)
            assertEquals(2, h.requests.get())
            assertEquals(2, h.oneShotRequests.get())
            assertEquals(defer, h.payloads.first()["tools"].toString().contains("defer_loading"))
            assertEquals(275L, response.usage?.inputTokens)
            assertEquals(16L, response.usage?.outputTokens)
            assertEquals(291L, response.usage?.totalTokens)
            assertNull(response.usage?.cachedInputTokens)
            val receipt = requireNotNull(response.mcpToolLoading)
            assertEquals(defer, receipt.deferred)
            assertEquals(2, receipt.selectedTools)
            assertEquals(2, receipt.providerRequests)
            assertEquals(0, receipt.completedSearches)
            assertEquals(2, receipt.requestedCalls)
            assertEquals(1, receipt.successfulShares)
            assertTrue(receipt.providerMillis >= 0)
            assertFalse(receipt.toString().contains("private"))
            assertNull(response.providerReplayState)
        }
    }

    @Test
    fun measureSerializedToolDeclarationsForTheSameDiscoveredSubset() = runBlocking {
        // Only the serialized tools array is measured locally. Provider context and billing
        // depend on hosted search and must be read from a real response, never inferred here.
        val entries = (1..9).joinToString(",") { index ->
            """{"name":"read_$index","description":"Read entry $index by title","inputSchema":{"type":"object","properties":{"title":{"type":"string","description":"Exact title of the requested entry."}},"required":["title"],"additionalProperties":false}}"""
        }
        val catalog = requireNotNull(McpToolCatalog.fromToolsListResponse(
            "demo", "a".repeat(32), """{"jsonrpc":"2.0","id":1,"result":{"tools":[$entries]}}""",
            discoveryEndpoint = "https://example.org/mcp",
        ))
        for (size in listOf(2, 8)) {
            val names = catalog.browse().take(size).map { it.nativeName }
            val tools = requireNotNull(McpChatToolSelection.prepare(catalog, names)).definitions
            for (defer in listOf(false, true)) {
                val h = Harness("""{"status":"completed","output":[]}""")
                val response = send(h, "gpt-5.6", tools, names.toSet(), preferDeferred = defer) {
                    error("No tool call requested")
                }
                assertEquals(defer, response.mcpToolLoading?.deferred)
                assertNull(response.usage)
                val declared = h.payloads.single().getValue("tools").jsonArray
                val functions = if (defer) declared.first().jsonObject.getValue("tools").jsonArray else declared
                assertEquals(names, functions.map { it.jsonObject.getValue("name").jsonPrimitive.content })
                assertEquals(if (defer) size else 0, functions.count { "defer_loading" in it.jsonObject })
                val wire = declared.toString()
                println("tools=$size deferred=$defer bytes=${wire.toByteArray().size} o200k=${LocalTokenCounter.count(wire)}")
            }
        }
    }

    @Test
    fun usageRemainsUnknownWhenEitherCompletedRoundOmitsIt() = runBlocking {
        val usage = """"usage":{"input_tokens":11,"output_tokens":2},"""
        for (first in listOf(true, false)) {
            val h = Harness(
                """{${if (first) usage else ""}"status":"completed","output":[
                    {"type":"function_call","call_id":"c1","name":"read","arguments":"{}"}]}""",
                """{${if (!first) usage else ""}"status":"completed","output":[]}""",
            )
            val response = send(h) { NativeToolResult(it.callId, it.name, "ok") }
            assertFalse(response.isError)
            assertNull(response.usage)
            assertEquals(2, response.mcpToolLoading?.providerRequests)
        }
    }

    @Test
    fun eagerScopeAlsoRejectsUnexpectedNamespaces() = runBlocking {
        val h = Harness("""{"status":"completed","output":[{"type":"function_call","namespace":"aistee_mcp",
            "call_id":"c1","name":"read","arguments":"{}"}]}""")
        val response = send(h, "gpt-5.6", listOf(tool, otherMcpTool), setOf("read", "lookup"),
            preferDeferred = false) { throw AssertionError("Unexpected call") }
        assertTrue(response.isError)
        assertNull(response.mcpToolLoading)
        assertEquals(1, h.requests.get())
    }

    @Test
    fun unknownModelsAndSingleSelectionsUseFlatFunctionTools() = runBlocking {
        for ((model, names) in listOf("gpt-test-model" to setOf("read", "lookup"), "gpt-5.6" to setOf("read"))) {
            val h = Harness()
            val tools = listOf(tool, otherMcpTool).filter { it.name in names }
            val response = send(h, model, tools, names) { call -> NativeToolResult(call.callId, call.name, "ok") }
            assertFalse(response.isError)
            val declared = h.payloads.first().getValue("tools").jsonArray.map { it.jsonObject }
            assertEquals(tools.map { it.name }, declared.map { it.getValue("name").jsonPrimitive.content })
            assertTrue(declared.all { it.getValue("type").jsonPrimitive.content == "function" && "defer_loading" !in it })
            assertEquals(false, response.mcpToolLoading?.deferred)
        }
    }

    @Test
    fun functionCallOutsideDeclaredMcpNamespaceCannotReachExecutor() = runBlocking {
        for (namespaceField in listOf("", "\"namespace\":\"other_ns\",")) {
            val h = Harness(
                """{"status":"completed","output":[
                    {"type":"function_call",${namespaceField}"call_id":"c1","name":"read","arguments":"{}"}
                ]}"""
            )
            val response = send(h, "gpt-5.6", listOf(tool, otherMcpTool), setOf("read", "lookup")) {
                throw AssertionError("Unexpected call")
            }
            assertTrue(response.isError)
            assertTrue(response.text.contains("OpenAI returned a function call outside its declared namespace"))
            assertEquals(1, h.requests.get())
        }
    }
}
