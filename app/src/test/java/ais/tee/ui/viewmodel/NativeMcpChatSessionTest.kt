package ais.tee.ui.viewmodel

import ais.tee.data.engine.AiChatService
import ais.tee.data.engine.McpDiscoveryOutcome
import ais.tee.data.engine.McpServerSnapshot
import ais.tee.data.engine.McpToolCallOutcome
import ais.tee.data.engine.NativeMcpChatTools
import ais.tee.data.model.AiProvider
import ais.tee.data.model.ApiKeyConfig
import ais.tee.data.model.McpServerConfiguration
import ais.tee.data.model.McpToolCatalog
import ais.tee.data.model.NativeChatArchive
import ais.tee.data.model.NativeChatConversation
import ais.tee.data.model.NativeToolCall
import ais.tee.data.model.NativeToolReceipt
import ais.tee.data.model.NativeToolResult
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Test

class NativeMcpChatSessionTest {
    internal class Harness(scope: CoroutineScope, endpoint: String = "https://example.com/mcp", onCancelSend: () -> Unit = {}) {
        val server = McpServerConfiguration("demo", "Demo", endpoint)
        val catalog = requireNotNull(McpToolCatalog.fromToolsListResponse(
            server.id, "a".repeat(32),
            """{"jsonrpc":"2.0","id":1,"result":{"tools":[{"name":"read","inputSchema":{"type":"object"}}]}}""",
            discoveryEndpoint = ais.tee.data.engine.validatedMcpEndpoint(server.endpoint)?.toString(),
        ))
        val alias = catalog.browse().single().nativeName
        private val conversation = NativeChatConversation(
            id = "chat", createdAtEpochMs = 1L, selectedProvider = AiProvider.CHATGPT,
            selectedModel = "gpt-test",
        )
        val chat = MutableStateFlow(StudioUiState(
            currentTab = NavigationTab.COMPARE_HUB,
            isNativeConversationStoreReady = true,
            nativeChat = NativeChatArchive(activeConversationId = conversation.id, conversations = listOf(conversation)),
            apiKeyConfig = ApiKeyConfig(openAiKey = "test-key"),
        ))
        val privacy = MutableStateFlow(false)
        val revision = MutableStateFlow(0L)
        var saved = listOf(server)
        var discoveries = 0
        var calls = 0
        var cancellations = 0
        val approvalReceipts = mutableListOf<NativeToolReceipt>()
        var approvalPersisted = true
        var beforeApprovalSaved: suspend () -> Unit = {}
        val session = NativeMcpChatSession(
            scope, chat, privacy, revision,
            loadServers = { McpServerSnapshot(saved) },
            discoverServer = { discoveries++; McpDiscoveryOutcome.Success(catalog) },
            callTool = { review ->
                assertTrue(review.takeForExecution())
                calls++
                McpToolCallOutcome.Completed(NativeToolResult(review.call.callId, review.call.name, "private output"))
            },
            cancelSend = { cancellations++; onCancelSend() },
            message = {},
            promptDispatcher = Dispatchers.Unconfined,
        )

        suspend fun arm(): NativeMcpChatSelection {
            session.openPicker()
            withTimeout(3_000) { session.ui.first { it.pickerOpen && !it.busy } }
            assertEquals(0, discoveries)
            session.chooseServer(server)
            assertEquals(0, discoveries)
            session.discover()
            withTimeout(3_000) { session.ui.first { it.catalog === catalog && !it.busy } }
            assertEquals(1, discoveries)
            session.toggleTool(alias)
            session.arm()
            return requireNotNull(session.armedSelection())
        }

        suspend fun start(): Pair<NativeMcpChatSelection, NativeMcpChatTools> {
            val selection = arm()
            chat.value = chat.value.copy(isChatGenerating = true)
            return selection to requireNotNull(session.start(selection) {
                approvalReceipts += it
                beforeApprovalSaved()
                approvalPersisted
            })
        }

        fun call() = NativeToolCall("model-call", alias, buildJsonObject { put("query", "test") })

        suspend fun prompt(): NativeMcpChatPrompt =
            withTimeout(3_000) { session.ui.first { it.prompt != null }.prompt!! }
    }

    @Test
    fun canonicalEndpointCanBeArmed() = runBlocking {
        val h = Harness(this, endpoint = "https://EXAMPLE.com:443")
        try {
            val selection = h.arm()
            assertEquals("https://example.com/", selection.catalog.discoveryEndpoint)
        } finally {
            h.session.clear(cancelRunning = false)
        }
    }

    @Test
    fun explicitDiscoveryAndSeparateConsentsAreOneSendOnly() = runBlocking {
        val h = Harness(this)
        try {
            val (selection, tools) = h.start()
            assertNull(h.session.armedSelection())
            assertEquals(listOf(h.alias), tools.definitions(AiProvider.CHATGPT).map { it.name })
            val execution = async { tools.executeWithReceipt(AiProvider.CHATGPT, h.call()) }
            val run = h.prompt()
            assertEquals(NativeMcpChatPromptKind.RUN, run.kind)
            assertEquals(0, h.calls)
            h.session.answer(run.id + 100, true)
            assertEquals(0, h.calls)
            h.session.answer(run.id, true)
            val share = withTimeout(3_000) {
                h.session.ui.first { it.prompt?.kind == NativeMcpChatPromptKind.SHARE }.prompt!!
            }
            assertEquals(1, h.calls)
            assertEquals(1, h.approvalReceipts.size)
            assertTrue(h.approvalReceipts.single().outcome.contains("unconfirmed"))
            assertEquals("private output", share.content)
            assertFalse(execution.isCompleted)
            h.session.answer(run.id, true)
            assertFalse(execution.isCompleted)
            h.session.answer(share.id, false)
            assertTrue(execution.await().result.isError)
            assertEquals(1, h.calls)
            h.session.finish(selection)
            assertFalse(h.session.isRequestAllowed(selection))
            assertTrue(tools.definitions(AiProvider.CHATGPT).isEmpty())
            assertNull(h.session.start(selection))
        } finally {
            h.session.clear(cancelRunning = false)
        }
    }

    @Test
    fun failedApprovalPersistencePreventsRemoteCall() = runBlocking {
        val h = Harness(this)
        try {
            h.approvalPersisted = false
            val (_, tools) = h.start()
            val execution = async { tools.executeWithReceipt(AiProvider.CHATGPT, h.call()) }
            h.session.answer(h.prompt().id, true)
            assertTrue(execution.await().result.isError)
            assertEquals(1, h.approvalReceipts.size)
            assertEquals(0, h.calls)
        } finally {
            h.session.clear(cancelRunning = false)
        }
    }

    @Test
    fun privacyRevisionRevokesEvenIfToggleReturnsToOff() = runBlocking {
        val h = Harness(this)
        try {
            val (selection, tools) = h.start()
            val execution = async { tools.executeWithReceipt(AiProvider.CHATGPT, h.call()) }
            val run = h.prompt()
            h.revision.value += 2
            assertFalse(h.session.isRequestAllowed(selection))
            h.session.answer(run.id, true)
            assertTrue(execution.await().result.isError)
            withTimeout(3_000) { h.session.ui.first { !it.running } }
            assertEquals(0, h.calls)
            assertEquals(1, h.cancellations)
        } finally {
            h.session.clear(cancelRunning = false)
        }
    }

    @Test
    fun revokedSessionCancelsAnInFlightProviderCall() = runBlocking {
        var cancelSend: () -> Unit = {}
        val h = Harness(this) { cancelSend() }
        val started = CompletableDeferred<Call>()
        val release = CountDownLatch(1)
        val requests = AtomicInteger()
        val service = AiChatService(OkHttpClient.Builder().addInterceptor { chain ->
            requests.incrementAndGet()
            started.complete(chain.call())
            release.await(5, TimeUnit.SECONDS)
            throw IOException("Test request released")
        }.build())
        try {
            val (selection, tools) = h.start()
            val execution = async {
                service.generateResponse(
                    prompt = "test", provider = AiProvider.CHATGPT, modelName = "gpt-test-model",
                    apiKeys = ApiKeyConfig(openAiKey = "test-key"), systemInstruction = null, profile = null,
                    allowSimulationFallback = false, tools = tools.definitions(AiProvider.CHATGPT),
                    executeTool = { throw AssertionError("Unexpected tool call") },
                    openAiToolRequestScope = h.session.providerScope(selection) { true },
                )
            }
            cancelSend = { execution.cancel() }
            val call = withTimeout(5_000) { started.await() }
            h.session.clear()
            withTimeout(5_000) { execution.cancelAndJoin() }
            assertTrue(call.isCanceled())
            assertEquals(1, h.cancellations)
            assertEquals(1, requests.get())
            assertEquals(0, h.calls)
        } finally {
            release.countDown()
            h.session.clear(cancelRunning = false)
        }
    }

    @Test
    fun serverRemovedDuringApprovalSavePreventsDispatch() = runBlocking {
        val h = Harness(this)
        try {
            h.beforeApprovalSaved = { h.saved = emptyList() }
            val (_, tools) = h.start()
            val execution = async { tools.executeWithReceipt(AiProvider.CHATGPT, h.call()) }
            h.session.answer(h.prompt().id, true)
            assertTrue(execution.await().result.isError)
            assertEquals(1, h.approvalReceipts.size)
            assertEquals(0, h.calls)
        } finally {
            h.session.clear(cancelRunning = false)
        }
    }

    @Test
    fun removedServerCannotShareItsResult() = runBlocking {
        val h = Harness(this)
        try {
            val (_, tools) = h.start()
            val execution = async { tools.executeWithReceipt(AiProvider.CHATGPT, h.call()) }
            h.session.answer(h.prompt().id, true)
            val share = withTimeout(3_000) {
                h.session.ui.first { it.prompt?.kind == NativeMcpChatPromptKind.SHARE }.prompt!!
            }
            h.saved = emptyList()
            h.session.answer(share.id, true)
            assertTrue(execution.await().result.isError)
            assertEquals(1, h.calls)
        } finally {
            h.session.clear(cancelRunning = false)
        }
    }

    @Test
    fun changedSavedConfigurationBlocksSendBeforeAnyToolCall() = runBlocking {
        val h = Harness(this)
        try {
            val selection = h.arm()
            h.saved = emptyList()
            h.chat.value = h.chat.value.copy(isChatGenerating = true)
            assertNull(h.session.start(selection))
            assertEquals(0, h.calls)
            assertNull(h.session.armedSelection())
        } finally {
            h.session.clear(cancelRunning = false)
        }
    }
}
