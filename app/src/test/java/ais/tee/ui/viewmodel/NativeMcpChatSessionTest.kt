package ais.tee.ui.viewmodel

import ais.tee.data.engine.AiChatService
import ais.tee.data.engine.McpAuthorizationChallenge
import ais.tee.data.engine.McpDiscoveryOutcome
import ais.tee.data.engine.McpOAuthGrant
import ais.tee.data.engine.validatedMcpEndpoint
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
import java.util.concurrent.atomic.AtomicLong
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
    internal class Harness(
        scope: CoroutineScope, endpoint: String = "https://example.com/mcp",
        paired: Boolean = false, onCancelSend: () -> Unit = {},
    ) {
        val server = McpServerConfiguration("demo", "Demo", endpoint)
        private val extra = if (paired) """,{"name":"lookup","inputSchema":{"type":"object"}}""" else ""
        val catalog = requireNotNull(McpToolCatalog.fromToolsListResponse(
            server.id, "a".repeat(32),
            """{"jsonrpc":"2.0","id":1,"result":{"tools":[{"name":"read","inputSchema":{"type":"object"}}$extra]}}""",
            discoveryEndpoint = ais.tee.data.engine.validatedMcpEndpoint(server.endpoint)?.toString(),
        ))
        val alias = catalog.browse().first().nativeName
        private val conversation = NativeChatConversation(
            id = "chat", createdAtEpochMs = 1L, selectedProvider = AiProvider.CHATGPT,
            selectedModel = if (paired) "gpt-5.6" else "gpt-test",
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
        var discoveryAuthorization: McpOAuthGrant? = null
        var discoveryOutcome: McpDiscoveryOutcome? = null
        var callAuthorization: McpOAuthGrant? = null
        var toolOutcome: McpToolCallOutcome? = null
        var calls = 0
        var cancellations = 0
        val approvalReceipts = mutableListOf<NativeToolReceipt>()
        val messages = mutableListOf<String>()
        var approvalPersisted = true
        var beforeApprovalSaved: suspend () -> Unit = {}
        val session = NativeMcpChatSession(
            scope, chat, privacy, revision,
            loadServers = { McpServerSnapshot(saved) },
            discoverServer = { _, grant, requestScope ->
                assertTrue(requestScope.isAllowed())
                discoveries++
                discoveryAuthorization = grant
                discoveryOutcome ?: McpDiscoveryOutcome.Success(catalog)
            },
            callTool = { review, grant ->
                assertTrue(review.takeForExecution())
                calls++
                callAuthorization = grant
                toolOutcome ?: McpToolCallOutcome.Completed(NativeToolResult(review.call.callId, review.call.name, "private output"))
            },
            cancelSend = { cancellations++; onCancelSend() },
            message = { messages += it },
            promptDispatcher = Dispatchers.Unconfined,
        )

        suspend fun choose() {
            session.openPicker()
            withTimeout(3_000) { session.ui.first { it.pickerOpen && !it.busy } }
            assertEquals(0, discoveries)
            session.chooseServer(server)
            assertEquals(0, discoveries)
        }

        suspend fun arm(): NativeMcpChatSelection {
            choose()
            session.discover()
            withTimeout(3_000) { session.ui.first { it.catalog === catalog && !it.busy } }
            assertEquals(1, discoveries)
            return armDiscovered()
        }

        fun armDiscovered(): NativeMcpChatSelection {
            session.toggleTool(alias)
            session.arm()
            return requireNotNull(session.armedSelection())
        }

        fun grant(endpoint: String = server.endpoint): McpOAuthGrant = requireNotNull(
            McpOAuthGrant.fromResponse(
                requireNotNull(validatedMcpEndpoint(endpoint)),
                """{"access_token":"test-grant","token_type":"Bearer","expires_in":900}""",
                0L,
                clock = { 0L },
            ),
        )

        suspend fun requestAuthorization(
            challenge: McpAuthorizationChallenge = McpAuthorizationChallenge(server.endpoint),
        ): McpDiscoveryOutcome.AuthorizationRequired {
            choose()
            discoveryOutcome = McpDiscoveryOutcome.AuthorizationRequired(challenge)
            session.discover()
            return withTimeout(3_000) {
                requireNotNull(session.ui.first { it.authorizationRequired != null }.authorizationRequired)
            }
        }

        suspend fun authorize(): Pair<NativeMcpChatSelection, McpOAuthGrant> {
            val request = requestAuthorization()
            val candidate = grant()
            assertTrue(session.acceptAuthorization(request, candidate))
            assertEquals(1, discoveries)
            discoveryOutcome = null
            session.discover()
            withTimeout(3_000) { session.ui.first { it.catalog === catalog && !it.busy } }
            assertSame(candidate, discoveryAuthorization)
            return armDiscovered() to candidate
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
    fun authorizationIsExplicitResourceBoundAndDiscardedAfterOneSend() = runBlocking {
        val h = Harness(this)
        try {
            val request = h.requestAuthorization()
            assertTrue(h.session.canPauseForAuthorization(request))
            val wrong = h.grant("https://other.example.com/mcp")
            assertFalse(h.session.acceptAuthorization(request, wrong))
            wrong.discard()
            val candidate = h.grant()
            assertFalse(h.session.acceptAuthorization(request.copy(), candidate))
            assertTrue(h.session.acceptAuthorization(request, candidate))
            assertEquals(1, h.discoveries)
            assertFalse(h.session.canPauseForAuthorization(request))
            h.discoveryOutcome = null
            h.session.discover()
            withTimeout(3_000) { h.session.ui.first { it.catalog === h.catalog && !it.busy } }
            assertSame(candidate, h.discoveryAuthorization)
            val selection = h.armDiscovered()
            h.chat.value = h.chat.value.copy(isChatGenerating = true)
            val tools = requireNotNull(h.session.start(selection) { true })
            val execution = async { tools.executeWithReceipt(AiProvider.CHATGPT, h.call()) }
            h.session.answer(h.prompt().id, true)
            val share = withTimeout(3_000) {
                h.session.ui.first { it.prompt?.kind == NativeMcpChatPromptKind.SHARE }.prompt!!
            }
            assertSame(candidate, h.callAuthorization)
            h.session.answer(share.id, true)
            assertFalse(execution.await().result.isError)
            h.session.finish(selection)
            assertFalse(candidate.isUsableFor(requireNotNull(validatedMcpEndpoint(h.server.endpoint))))
        } finally {
            h.session.clear(cancelRunning = false)
        }
    }

    @Test
    fun successfulPersistenceTargetChangeRevokesBeforeEnqueue() = runBlocking {
        val h = Harness(this)
        try {
            val selection = h.arm()
            h.chat.value = h.chat.value.copy(isChatGenerating = true)
            requireNotNull(h.session.start(selection) { true })
            val scope = h.session.providerScope(selection) { true }
            val next = h.chat.value.copy(currentTab = NavigationTab.WEB_CHATS)
            assertTrue(scope.isAllowed())
            assertFalse(h.session.publishTargetChange(next) { false })
            assertTrue(scope.isAllowed())
            assertTrue(h.session.publishTargetChange(next) { h.chat.value = next; true })
            assertFalse(scope.tryEnqueue { throw AssertionError("Revoked request") })
            assertEquals(1, h.cancellations)
        } finally {
            h.session.clear(cancelRunning = false)
        }
    }

    @Test
    fun rediscoveryPreservesPreviousMetadataAndRequestedScopes() = runBlocking {
        val h = Harness(this)
        try {
            val metadata = "https://example.com/.well-known/oauth-protected-resource"
            val request = h.requestAuthorization(McpAuthorizationChallenge(h.server.endpoint, metadata))
            val candidate = h.grant()
            assertTrue(h.session.acceptAuthorization(request, candidate, request.challenge.copy(scopes = listOf("tools:read"))))
            h.discoveryOutcome = McpDiscoveryOutcome.AuthorizationRequired(
                McpAuthorizationChallenge(h.server.endpoint, scopes = listOf("tools:write"), insufficientScope = true),
            )
            h.session.discover()
            val next = withTimeout(3_000) {
                requireNotNull(h.session.ui.first { it.authorizationRequired != null }.authorizationRequired)
            }
            assertEquals(metadata, next.challenge.resourceMetadata)
            assertEquals(listOf("tools:read", "tools:write"), next.challenge.scopes)
            assertFalse(candidate.isUsableFor(requireNotNull(validatedMcpEndpoint(h.server.endpoint))))
            assertEquals(2, h.discoveries)
            assertEquals(0, h.calls)
        } finally {
            h.session.clear(cancelRunning = false)
        }
    }

    @Test
    fun expiredGrantClearsPickerAndExplainsSignInRequired() = runBlocking {
        val h = Harness(this)
        try {
            val request = h.requestAuthorization()
            val clock = AtomicLong(0L)
            val endpoint = requireNotNull(validatedMcpEndpoint(h.server.endpoint))
            val candidate = requireNotNull(McpOAuthGrant.fromResponse(endpoint,
                """{"access_token":"test-grant","token_type":"Bearer","expires_in":1}""",
                0L, clock::get))
            assertTrue(h.session.acceptAuthorization(request, candidate))
            clock.set(1_000_000_000L)
            withTimeout(3_000) { h.session.ui.first { !it.pickerOpen } }
            assertFalse(candidate.isUsableFor(endpoint))
            assertTrue(h.messages.any { it.contains("sign-in expired") })
            assertEquals(1, h.discoveries)
            assertEquals(0, h.calls)
        } finally {
            h.session.clear(cancelRunning = false)
        }
    }

    @Test
    fun replacedGrantDoesNotExpireNewSession() = runBlocking {
        val h = Harness(this)
        try {
            val firstRequest = h.requestAuthorization()
            val clock = AtomicLong(0L)
            val endpoint = requireNotNull(validatedMcpEndpoint(h.server.endpoint))
            val oldGrant = requireNotNull(McpOAuthGrant.fromResponse(endpoint,
                """{"access_token":"old-grant","token_type":"Bearer","expires_in":1}""",
                0L, clock::get))
            assertTrue(h.session.acceptAuthorization(firstRequest, oldGrant))
            h.session.discover()
            val nextRequest = withTimeout(3_000) {
                requireNotNull(h.session.ui.first { it.authorizationRequired != null }.authorizationRequired)
            }
            val fresh = h.grant()
            assertTrue(h.session.acceptAuthorization(nextRequest, fresh))
            clock.set(1_000_000_000L)
            // Simulate the old expiry callback already in flight despite job cancellation.
            assertFalse(h.session.expireGrantIfCurrent(oldGrant))
            assertFalse(oldGrant.isUsableFor(endpoint))
            assertTrue(fresh.isUsableFor(endpoint))
            assertTrue(h.session.ui.value.authorized)
            assertFalse(h.messages.any { it.contains("sign-in expired") })
        } finally {
            h.session.clear(cancelRunning = false)
        }
    }

    @Test
    fun revokedAuthorizationFormCannotTransferLateGrant() = runBlocking {
        val h = Harness(this)
        try {
            val request = h.requestAuthorization()
            val candidate = h.grant()
            h.revision.value++
            assertFalse(h.session.canPauseForAuthorization(request))
            assertFalse(h.session.acceptAuthorization(request, candidate))
            candidate.discard()
            assertEquals(1, h.discoveries)
            assertEquals(0, h.calls)
        } finally {
            h.session.clear(cancelRunning = false)
        }
    }

    @Test
    fun rejectedGrantIsNeverRetriedAnonymously() = runBlocking {
        val h = Harness(this)
        try {
            val (selection, candidate) = h.authorize()
            h.toolOutcome = McpToolCallOutcome.AuthorizationRequired(
                McpAuthorizationChallenge(h.server.endpoint), requestSent = true,
            )
            h.chat.value = h.chat.value.copy(isChatGenerating = true)
            val tools = requireNotNull(h.session.start(selection) { true })
            val execution = async { tools.executeWithReceipt(AiProvider.CHATGPT, h.call()) }
            h.session.answer(h.prompt().id, true)
            assertTrue(execution.await().result.isError)
            withTimeout(3_000) { h.session.ui.first { !it.running } }
            assertEquals(1, h.calls)
            assertSame(candidate, h.callAuthorization)
            assertFalse(candidate.isUsableFor(requireNotNull(validatedMcpEndpoint(h.server.endpoint))))
            assertFalse(h.session.isRequestAllowed(selection))
        } finally {
            h.session.clear(cancelRunning = false)
        }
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
