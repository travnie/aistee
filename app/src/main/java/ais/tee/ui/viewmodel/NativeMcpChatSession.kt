package ais.tee.ui.viewmodel

import ais.tee.data.engine.McpAuthorizationChallenge
import ais.tee.data.engine.McpDiscoveryOutcome
import ais.tee.data.engine.McpOAuthGrant
import ais.tee.data.engine.McpServerSnapshot
import ais.tee.data.engine.McpToolCallOutcome
import ais.tee.data.engine.McpToolCallReview
import ais.tee.data.engine.NativeMcpChatTools
import ais.tee.data.engine.NativeToolRequestScope
import ais.tee.data.engine.validatedMcpEndpoint
import ais.tee.data.engine.withPrevious
import ais.tee.data.model.AiProvider
import ais.tee.data.model.ApiProcessingMode
import ais.tee.data.model.CapabilityDecision
import ais.tee.data.model.McpChatToolSelection
import ais.tee.data.model.canDeferMcpTools
import ais.tee.data.model.McpServerConfiguration
import ais.tee.data.model.McpToolCatalog
import ais.tee.data.model.McpToolHints
import ais.tee.data.model.NativeToolReceipt
import ais.tee.data.model.NativeToolResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** First route: single foreground OpenAI API-key chat only. No account-plan or queued sends. */
internal fun nativeMcpChatEligible(state: StudioUiState): Boolean =
    state.currentTab == NavigationTab.COMPARE_HUB &&
        state.isNativeConversationStoreReady &&
        state.nativeChat.activeConversationId.isNotBlank() &&
        state.nativeChat.activeConversation?.id == state.nativeChat.activeConversationId &&
        !state.isActiveConversationIncognito &&
        state.selectedChatProvider == AiProvider.CHATGPT &&
        state.selectedChatModel.isNotBlank() &&
        state.chatGptPlanClientId == null &&
        state.apiKeyConfig.openAiKey.isNotBlank()

internal class NativeMcpChatTarget private constructor(
    private val conversationId: String,
    private val projectId: String?,
    private val model: String,
    private val processingMode: ApiProcessingMode,
    private val apiKey: String,
    private val privacyRevision: Long,
) {
    fun matches(state: StudioUiState, privacyEnabled: Boolean, revision: Long): Boolean =
        !privacyEnabled && revision == privacyRevision &&
            nativeMcpChatEligible(state) &&
            state.nativeChat.activeConversationId == conversationId &&
            state.nativeChat.activeConversation?.projectId == projectId &&
            state.selectedChatModel == model &&
            state.apiProcessingMode == processingMode &&
            state.apiKeyConfig.openAiKey == apiKey

    companion object {
        fun capture(state: StudioUiState, privacyEnabled: Boolean, revision: Long): NativeMcpChatTarget? =
            if (privacyEnabled || !nativeMcpChatEligible(state)) null
            else NativeMcpChatTarget(
                state.nativeChat.activeConversationId, state.nativeChat.activeConversation?.projectId, state.selectedChatModel,
                state.apiProcessingMode, state.apiKeyConfig.openAiKey, revision,
            )
    }
}

// skipcq: KT-W1058 - One-use grant-bound identity, not a copyable value.
internal class NativeMcpChatSelection(
    val id: Long,
    val server: McpServerConfiguration,
    val catalog: McpToolCatalog,
    val names: List<String>,
    val grant: McpOAuthGrant? = null,
    val preferDeferred: Boolean = true,
)

internal enum class NativeMcpChatPromptKind { RUN, SHARE }

// skipcq: KT-W1058 - Identity-bound consent payload; no generated copy or component accessors.
internal class NativeMcpChatPrompt(
    val id: Long,
    val kind: NativeMcpChatPromptKind,
    val endpoint: String,
    val toolName: String,
    val content: String,
    val hints: McpToolHints? = null,
    val mappedHeaders: List<String> = emptyList(),
    val isError: Boolean = false,
) {
    override fun toString(): String = "NativeMcpChatPrompt([redacted])"
}

internal data class NativeMcpChatUi(
    val pickerOpen: Boolean = false,
    val busy: Boolean = false,
    val servers: List<McpServerConfiguration> = emptyList(),
    val server: McpServerConfiguration? = null,
    val catalog: McpToolCatalog? = null,
    val names: List<String> = emptyList(),
    val preferDeferred: Boolean = true,
    val armed: Boolean = false,
    val running: Boolean = false,
    val notice: String? = null,
    val authorizationRequired: McpDiscoveryOutcome.AuthorizationRequired? = null,
    val authorized: Boolean = false,
    val prompt: NativeMcpChatPrompt? = null,
) {
    override fun toString(): String = "NativeMcpChatUi([redacted])"
}

/**
 * Ephemeral picker and one-send consent host. Main-confined mutations; transport guards read
 * immutable flow snapshots and volatile session identities. No persistence of tool data.
 */
internal class NativeMcpChatSession(
    private val scope: CoroutineScope,
    private val chatState: StateFlow<StudioUiState>,
    private val privacyEnabled: StateFlow<Boolean>,
    private val privacyRevision: StateFlow<Long>,
    private val loadServers: suspend () -> McpServerSnapshot,
    private val discoverServer: suspend (McpServerConfiguration, McpOAuthGrant?, NativeToolRequestScope) -> McpDiscoveryOutcome,
    private val callTool: suspend (McpToolCallReview, McpOAuthGrant?) -> McpToolCallOutcome,
    private val cancelSend: () -> Unit,
    private val message: (String) -> Unit,
    private val promptDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val dispatchGate: Any = Any(),
) {
    // skipcq: KT-W1058 - Session identity is the revocation boundary.
    private class Session(val id: Long, val target: NativeMcpChatTarget)
    // skipcq: KT-W1058 - One-use answer identity, not a copyable value.
    private class PendingAnswer(val id: Long, val answer: CompletableDeferred<Boolean>)

    private val mutableUi = MutableStateFlow(NativeMcpChatUi())
    val ui: StateFlow<NativeMcpChatUi> = mutableUi.asStateFlow()

    private var nextId = 0L
    @Volatile private var live: Session? = null
    @Volatile private var activeRun: NativeMcpChatSelection? = null
    @Volatile private var grant: McpOAuthGrant? = null
    private var armed: NativeMcpChatSelection? = null
    private var pendingAnswer: PendingAnswer? = null
    private var operation: Job? = null
    private var watcher: Job? = null
    private var grantExpiry: Job? = null
    private var lastOAuthChallenge: McpAuthorizationChallenge? = null

    private fun current(session: Session): Boolean =
        live === session && session.target.matches(chatState.value, privacyEnabled.value, privacyRevision.value)

    fun isRequestAllowed(selection: NativeMcpChatSelection): Boolean {
        val session = live ?: return false
        return chatState.value.isChatGenerating && activeRun === selection && session.id == selection.id && current(session) &&
            mutableUi.value.catalog === selection.catalog && selection.grant === grant &&
            grantUsable(selection.server, selection.grant)
    }

    fun providerScope(selection: NativeMcpChatSelection, generationAllowed: () -> Boolean) =
        NativeToolRequestScope(dispatchGate, selection.names.toSet(), selection.preferDeferred) {
            generationAllowed() && isRequestAllowed(selection)
        }

    private fun grantUsable(server: McpServerConfiguration, candidate: McpOAuthGrant?): Boolean =
        candidate == null || validatedMcpEndpoint(server.endpoint)?.let { candidate.isUsableFor(it) } == true

    fun armedSelection(): NativeMcpChatSelection? = armed

    /** Only the explicitly opened browser attempt may survive a pause; never an armed send. */
    fun canPauseForAuthorization(request: McpDiscoveryOutcome.AuthorizationRequired): Boolean {
        val session = live ?: return false
        val state = mutableUi.value
        return current(session) && state.pickerOpen && !state.busy &&
            !chatState.value.isChatGenerating && armed == null && activeRun == null &&
            state.authorizationRequired === request
    }

    /** Transfer the exact-resource grant from the authorization form. No network request here. */
    fun acceptAuthorization(
        request: McpDiscoveryOutcome.AuthorizationRequired, candidate: McpOAuthGrant,
        requestedChallenge: McpAuthorizationChallenge = request.challenge,
    ): Boolean {
        val state = mutableUi.value
        val server = state.server ?: return false
        val target = validatedMcpEndpoint(server.endpoint) ?: return false
        return synchronized(dispatchGate) {
            if (!canPauseForAuthorization(request) || mutableUi.value.server != server ||
                validatedMcpEndpoint(request.challenge.endpoint) != target ||
                validatedMcpEndpoint(requestedChallenge.endpoint) != target ||
                !candidate.isUsableFor(target)) return@synchronized false
            grantExpiry?.cancel()
            grant?.discard()
            grant = candidate
            lastOAuthChallenge = requestedChallenge.copy(insufficientScope = false)
            mutableUi.value = mutableUi.value.copy(
                authorizationRequired = null, authorized = true, catalog = null, names = emptyList(),
                notice = "Connected for this send. Discover tools when ready.",
            )
            startGrantExpiry(candidate)
            true
        }
    }

    // Called with dispatchGate held. Publish the job before running its expiry check.
    private fun startGrantExpiry(candidate: McpOAuthGrant) {
        val expiry = scope.launch(start = CoroutineStart.LAZY) {
            val owner = coroutineContext[Job]
            while (true) {
                val remaining = synchronized(dispatchGate) {
                    if (grant !== candidate || grantExpiry !== owner) return@launch
                    candidate.remainingMillis().also {
                        if (it == 0L) expireGrantIfCurrent(candidate)
                    }
                }
                if (remaining == 0L) break
                delay(remaining)
            }
        }
        grantExpiry = expiry
        expiry.start()
    }

    /** Expiry callback may arrive after a replacement. Recheck identity under the dispatch gate. */
    internal fun expireGrantIfCurrent(candidate: McpOAuthGrant): Boolean = synchronized(dispatchGate) {
        if (grant !== candidate || candidate.remainingMillis() != 0L) return@synchronized false
        clear()
        message("MCP sign-in expired. Select the server and sign in again.")
        true
    }

    fun openPicker() {
        if (chatState.value.isChatGenerating) return
        val target = NativeMcpChatTarget.capture(chatState.value, privacyEnabled.value, privacyRevision.value)
        if (target == null) {
            message("MCP needs a foreground OpenAI API-key chat with Quick privacy off.")
            return
        }
        clear(cancelRunning = false)
        val session = Session(++nextId, target)
        live = session
        mutableUi.value = NativeMcpChatUi(pickerOpen = true, busy = true)
        watch(session)
        operation = scope.launch {
            val snapshot = loadServers()
            if (!current(session)) return@launch
            mutableUi.update {
                it.copy(
                    busy = false,
                    servers = snapshot.servers.takeIf { snapshot.readable }.orEmpty(),
                    notice = when {
                        !snapshot.readable -> "Saved MCP servers cannot be read."
                        snapshot.servers.isEmpty() -> "Save a server in Studio > MCP first."
                        else -> null
                    },
                )
            }
        }
    }

    private fun watch(session: Session) {
        watcher = scope.launch {
            combine(chatState, privacyEnabled, privacyRevision) { chat, enabled, revision ->
                session.target.matches(chat, enabled, revision)
            }.distinctUntilChanged().collect { valid ->
                if (!valid && live === session) {
                    clear()
                    message("MCP selection cleared because the chat, route or privacy changed.")
                }
            }
        }
    }

    fun chooseServer(server: McpServerConfiguration) {
        val session = live ?: return
        val state = mutableUi.value
        if (!current(session) || !state.pickerOpen || state.busy || server !in state.servers) return
        synchronized(dispatchGate) {
            grantExpiry?.cancel()
            grantExpiry = null
            grant?.discard()
            grant = null
            lastOAuthChallenge = null
        }
        mutableUi.value = state.copy(
            server = server, catalog = null, names = emptyList(), notice = null, preferDeferred = true,
            authorizationRequired = null, authorized = false,
        )
    }

    fun discover() {
        val session = live ?: return
        val state = mutableUi.value
        val server = state.server ?: return
        if (!current(session) || !state.pickerOpen || state.busy || state.authorizationRequired != null) return
        val authorization = grant
        mutableUi.value = state.copy(busy = true, catalog = null, names = emptyList(), notice = null, preferDeferred = true)
        operation = scope.launch { discoverForPicker(session, server, authorization) }
    }

    private suspend fun discoverForPicker(
        session: Session, server: McpServerConfiguration, authorization: McpOAuthGrant?,
    ) {
        if (!serverStillSaved(server)) {
            if (current(session)) mutableUi.update {
                it.copy(busy = false, notice = "Server configuration changed. Reopen the picker.")
            }
            return
        }
        if (!current(session)) return
        val requestScope = NativeToolRequestScope(dispatchGate) {
            current(session) && mutableUi.value.server == server &&
                mutableUi.value.busy && grant === authorization && grantUsable(server, authorization)
        }
        val outcome = discoverServer(server, authorization, requestScope)
        applyDiscoveryOutcome(session, authorization, outcome)
    }

    private fun applyDiscoveryOutcome(
        session: Session, authorization: McpOAuthGrant?, outcome: McpDiscoveryOutcome,
    ) = synchronized(dispatchGate) {
        if (!current(session) || grant !== authorization) return@synchronized
        val next = if (outcome is McpDiscoveryOutcome.AuthorizationRequired) {
            grantExpiry?.cancel()
            grantExpiry = null
            grant?.discard()
            grant = null
            val challenge = outcome.challenge.withPrevious(lastOAuthChallenge, outcome.requestSent)
            lastOAuthChallenge = challenge
            outcome.copy(challenge = challenge)
        } else outcome
        mutableUi.update {
            when (next) {
                is McpDiscoveryOutcome.Success -> it.copy(busy = false, catalog = next.catalog,
                    notice = if (next.catalog.count == 0) "Server returned no tools." else null)
                is McpDiscoveryOutcome.AuthorizationRequired -> it.copy(
                    busy = false, catalog = null, names = emptyList(), authorized = false,
                    authorizationRequired = next, notice = "Sign-in required. No automatic retry.",
                )
                is McpDiscoveryOutcome.Failure -> it.copy(busy = false, notice = "Discovery failed. Try again.")
            }
        }
    }

    fun toggleTool(name: String) {
        val session = live ?: return
        val state = mutableUi.value
        val catalog = state.catalog ?: return
        if (!current(session) || !state.pickerOpen || state.busy || catalog.summary(name) == null) return
        val names = if (name in state.names) state.names - name else state.names + name
        if (names.isNotEmpty() && McpChatToolSelection.prepare(catalog, names) == null) {
            mutableUi.update { it.copy(notice = "Selection exceeds the tool or schema-size limit.") }
            return
        }
        mutableUi.update { it.copy(names = names, notice = null) }
    }

    fun setDeferredLoading(enabled: Boolean) {
        val session = live ?: return
        val state = mutableUi.value
        if (!current(session) || !state.pickerOpen || state.busy || state.catalog == null ||
            !canDeferMcpTools(chatState.value.selectedChatModel, state.names.size)) return
        mutableUi.value = state.copy(preferDeferred = enabled)
    }

    fun arm() {
        val session = live ?: return
        val state = mutableUi.value
        val server = state.server ?: return
        val catalog = state.catalog ?: return
        if (!current(session) || !state.pickerOpen || state.busy) return
        val endpoint = validatedMcpEndpoint(server.endpoint)?.toString()
        if (endpoint == null || catalog.discoveryEndpoint != endpoint ||
            McpChatToolSelection.prepare(catalog, state.names) == null || !grantUsable(server, grant)) {
            mutableUi.update { it.copy(notice = "Selection is no longer valid. Discover tools again.") }
            return
        }
        armed = NativeMcpChatSelection(session.id, server, catalog, state.names.toList(), grant, state.preferDeferred)
        mutableUi.value = state.copy(pickerOpen = false, armed = true, notice = null)
    }

    /** Consume the selection only after the send's existing context-warning preflight. */
    suspend fun start(
        selection: NativeMcpChatSelection,
        onRunApproved: suspend (NativeToolReceipt) -> Boolean = { false },
    ): NativeMcpChatTools? {
        val session = live
        if (session == null || armed !== selection || session.id != selection.id || !current(session)) {
            message("MCP selection expired. Select tools again.")
            return null
        }
        if (!serverStillSaved(selection.server) || !current(session) || armed !== selection ||
            selection.grant !== grant || !grantUsable(selection.server, selection.grant)) {
            if (live === session) clear(cancelRunning = false)
            message("MCP server or chat changed. Select tools again.")
            return null
        }
        synchronized(dispatchGate) { activeRun = selection }
        armed = null
        mutableUi.update { it.copy(armed = false, running = true) }
        val tools = NativeMcpChatTools.prepare(
            provider = AiProvider.CHATGPT,
            endpoint = selection.server.endpoint,
            catalog = selection.catalog,
            selectedNames = selection.names,
            currentCatalog = { mutableUi.value.catalog },
            isAllowed = { isRequestAllowed(selection) },
            runExplicitly = { review -> runReviewed(selection, review, onRunApproved) },
            approveResult = { result -> approveResult(selection, result) },
            dispatchGate = dispatchGate,
            onAuthorizationRequired = {
                // An authorization challenge invalidates the run. Never replay as anonymous.
                val rejected = synchronized(dispatchGate) {
                    if (activeRun !== selection) false else {
                        live = null
                        grantExpiry?.cancel()
                        grantExpiry = null
                        grant?.discard()
                        grant = null
                        true
                    }
                }
                if (rejected) scope.launch {
                    if (activeRun === selection) clear()
                    message("MCP sign-in required. Select the server again; no automatic retry.")
                }
            },
        )
        if (tools == null) {
            clear(cancelRunning = false)
            message("MCP selection is no longer available.")
        }
        return tools
    }

    private suspend fun serverStillSaved(server: McpServerConfiguration): Boolean {
        val snapshot = loadServers()
        return snapshot.readable && server in snapshot.servers
    }

    private suspend fun runReviewed(
        selection: NativeMcpChatSelection, review: McpToolCallReview,
        onRunApproved: suspend (NativeToolReceipt) -> Boolean,
    ): McpToolCallOutcome? {
        val approved = ask(selection) { id ->
            NativeMcpChatPrompt(
                id, NativeMcpChatPromptKind.RUN, review.endpoint, review.target.remoteName,
                review.rawArguments, review.catalog.summary(review.call.name)?.hints,
                review.parameterHeaders.keys.toList(),
            )
        }
        if (!approved || !serverStillSaved(selection.server) || !isRequestAllowed(selection)) return null
        if (!review.approveOnce()) return null
        // Persist an approval receipt before the first possible remote side effect.
        // Cancellation may prevent dispatch or hide its outcome; never claim it completed.
        val recorded = withContext(promptDispatcher) {
            if (!isRequestAllowed(selection)) return@withContext false
            onRunApproved(NativeToolReceipt(
                review.call.name, "Model-supplied MCP arguments",
                CapabilityDecision.REQUIRES_USER_INTERACTION, "MCP server",
                "Run approved; dispatch or outcome unconfirmed",
            ))
        }
        if (!recorded) {
            if (isRequestAllowed(selection)) message("Could not save tool approval. No MCP request sent.")
            return null
        }
        if (!serverStillSaved(selection.server) || !isRequestAllowed(selection)) return null
        return callTool(review, selection.grant)
    }

    private suspend fun approveResult(selection: NativeMcpChatSelection, result: NativeToolResult): Boolean {
        if (!serverStillSaved(selection.server)) return false
        val approved = ask(selection) { id ->
            NativeMcpChatPrompt(
                id, NativeMcpChatPromptKind.SHARE, selection.server.endpoint,
                selection.catalog.summary(result.name)?.remoteName.orEmpty(), result.output,
                isError = result.isError,
            )
        }
        return approved && serverStillSaved(selection.server) && isRequestAllowed(selection)
    }

    private suspend fun ask(
        selection: NativeMcpChatSelection, prompt: (Long) -> NativeMcpChatPrompt,
    ): Boolean = withContext(promptDispatcher) {
        if (!isRequestAllowed(selection) || pendingAnswer != null) return@withContext false
        val pending = PendingAnswer(++nextId, CompletableDeferred())
        pendingAnswer = pending
        mutableUi.update { it.copy(prompt = prompt(pending.id)) }
        try {
            pending.answer.await() && isRequestAllowed(selection)
        } finally {
            if (pendingAnswer === pending) {
                pendingAnswer = null
                mutableUi.update { it.copy(prompt = null) }
            }
        }
    }

    fun answer(promptId: Long, approve: Boolean) {
        val pending = pendingAnswer ?: return
        if (pending.id != promptId) return
        pending.answer.complete(approve && activeRun?.let(::isRequestAllowed) == true)
    }

    fun finish(selection: NativeMcpChatSelection) {
        if (activeRun === selection) clear(cancelRunning = false)
    }

    /** Order successful disk refresh publication and revocation against the final HTTP enqueue. */
    fun publishTargetChange(next: StudioUiState, publish: () -> Boolean): Boolean = synchronized(dispatchGate) {
        if (!publish()) return@synchronized false
        val session = live
        if (session != null && !session.target.matches(next, privacyEnabled.value, privacyRevision.value)) {
            clear()
            message("MCP selection cleared because the chat, route or privacy changed.")
        }
        true
    }

    fun cancelForStop() = clear(cancelRunning = false)

    fun clear(cancelRunning: Boolean = true) {
        val wasRunning = synchronized(dispatchGate) {
            val running = activeRun != null
            live = null
            activeRun = null
            lastOAuthChallenge = null
            grantExpiry?.cancel()
            grantExpiry = null
            grant?.discard()
            grant = null
            running
        }
        armed = null
        pendingAnswer?.answer?.complete(false)
        pendingAnswer = null
        operation?.cancel()
        operation = null
        watcher?.cancel()
        watcher = null
        mutableUi.value = NativeMcpChatUi()
        if (wasRunning && cancelRunning) cancelSend()
    }
}
