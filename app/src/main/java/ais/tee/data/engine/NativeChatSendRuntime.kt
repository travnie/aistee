package ais.tee.data.engine

import ais.tee.data.model.AiProvider
import ais.tee.data.model.ApiProcessingMode
import ais.tee.data.model.ApiKeyConfig
import ais.tee.data.model.ClientToolCallingStrategy
import ais.tee.data.model.ClaudeCitedDocument
import ais.tee.data.model.ModelChatMessage
import ais.tee.data.model.NativeToolCall
import ais.tee.data.model.NativeToolDefinition
import ais.tee.data.model.NativeToolResult
import ais.tee.data.model.NativeToolReceipt
import ais.tee.data.model.normalizeApiProcessingMode
import ais.tee.data.model.runtimeCapabilities
import ais.tee.data.model.supportsOpenAiWebSearch
import ais.tee.data.model.Profile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.util.concurrent.atomic.AtomicBoolean

internal class NativeToolScopeRevokedException : CancellationException("Tool scope revoked")

/** Final HTTP enqueue and user revocation share a short, non-suspending gate. */
class NativeToolRequestScope internal constructor(
    private val gate: Any,
    internal val mcpToolNames: Set<String> = emptySet(),
    internal val preferDeferred: Boolean = true,
    private val allowed: () -> Boolean,
) {
    private val revoked = AtomicBoolean(false)

    internal fun isAllowed(): Boolean = synchronized(gate) { isAllowedLocked() }

    internal fun revoke() {
        synchronized(gate) { revoked.set(true) }
    }

    internal fun tryEnqueue(enqueue: () -> Unit): Boolean = synchronized(gate) {
        if (!isAllowedLocked()) return@synchronized false
        enqueue()
        true
    }

    private fun isAllowedLocked(): Boolean {
        if (revoked.get()) return false
        return allowed().also { current -> if (!current) revoked.set(true) }
    }
}

internal data class NativeToolExecution(
    val result: NativeToolResult,
    val receipt: NativeToolReceipt,
)

internal data class NativeChatSendRequest(
    val prompt: String,
    val targetProvider: AiProvider,
    val providersToRun: List<AiProvider>,
    val selectedModel: String,
    val apiProcessingMode: ApiProcessingMode = ApiProcessingMode.AUTO,
    val deepSeekReasoningEffort: String? = null,
    val apiKeys: ApiKeyConfig,
    val systemInstruction: String?,
    val profile: Profile?,
    val conversationHistory: List<ModelChatMessage>,
    val allowSingleProviderSimulationFallback: Boolean,
    val tools: List<NativeToolDefinition> = emptyList(),
    val enableDeepSeekToolCalling: Boolean = false,
    val executeTool: (suspend (NativeToolCall) -> NativeToolExecution)? = null,
    /** Chat's ChatGPT plan binding; ChatGPT then runs only on that plan, never on the API key. */
    val chatGptPlanClientId: String? = null,
    /** Non-null only for an explicitly scoped foreground OpenAI MCP or DeepSeek Library send. */
    val toolRequestScope: NativeToolRequestScope? = null,
    /** Explicit single-send opt-in; never queued, compared, plan-funded, or combined with client tools. */
    val useOpenAiWebSearch: Boolean = false,
    val claudeCitedDocument: ClaudeCitedDocument? = null,
) {
    init {
        require(claudeCitedDocument == null || (
            targetProvider == AiProvider.CLAUDE && providersToRun == listOf(AiProvider.CLAUDE) &&
                apiKeys.claudeKey.isNotBlank() &&
                tools.isEmpty() && toolRequestScope == null && !allowSingleProviderSimulationFallback &&
                systemInstruction == null && profile == null && conversationHistory.isEmpty()
            )) { "Claude citations require a single direct document-only send" }
        require(!useOpenAiWebSearch || (
            targetProvider == AiProvider.CHATGPT && providersToRun == listOf(AiProvider.CHATGPT) &&
                chatGptPlanClientId == null && apiKeys.openAiKey.isNotBlank() &&
                !allowSingleProviderSimulationFallback && tools.isEmpty() && toolRequestScope == null &&
                supportsOpenAiWebSearch(selectedModel)
            )) { "OpenAI Web Search requires a direct API-key send without client tools or fallback" }
    }
    init {
        require(deepSeekReasoningEffort == null || targetProvider == AiProvider.DEEPSEEK) {
            "DeepSeek reasoning effort applies only to a direct DeepSeek send"
        }
        require(toolRequestScope == null || (
            (targetProvider == AiProvider.CHATGPT && providersToRun == listOf(AiProvider.CHATGPT) &&
                chatGptPlanClientId == null && apiKeys.openAiKey.isNotBlank() &&
                !allowSingleProviderSimulationFallback && tools.isNotEmpty()) ||
            (targetProvider == AiProvider.DEEPSEEK && providersToRun == listOf(AiProvider.DEEPSEEK) &&
                enableDeepSeekToolCalling && tools.isNotEmpty())
            )) { "Scoped tools require a single direct OpenAI or DeepSeek tool send" }
        require(tools.isEmpty() || executeTool != null) {
            "A tool executor is required when native tools are offered"
        }
        require(tools.map { it.name }.distinct().size == tools.size) {
            "Native tool names must be unique"
        }
        require(!enableDeepSeekToolCalling || (
            targetProvider == AiProvider.DEEPSEEK && providersToRun == listOf(AiProvider.DEEPSEEK) &&
                tools.isNotEmpty()
            )) { "DeepSeek tool calling requires a single direct send with explicit tools" }
    }
}

internal data class NativeChatGeneratedResponse(
    val provider: AiProvider,
    val model: String,
    val message: ModelChatMessage,
    val toolReceipts: List<NativeToolReceipt> = emptyList(),
)

internal suspend fun executeNativeChatSend(
    request: NativeChatSendRequest,
    aiChatService: AiChatService,
    onTextDelta: (provider: AiProvider, model: String, delta: String) -> Unit = { _, _, _ -> },
    onToolReceipt: (provider: AiProvider, model: String, receipt: NativeToolReceipt) -> Unit = { _, _, _ -> },
    onResponse: (NativeChatGeneratedResponse) -> Unit = {},
    chatGptPlanTokens: ChatGptPlanTokens? = null,
): List<NativeChatGeneratedResponse> = coroutineScope {
    suspend fun runProvider(provider: AiProvider): NativeChatGeneratedResponse {
        val isTarget = request.targetProvider == provider && provider != AiProvider.ALL
        val requestedModel = if (isTarget) request.selectedModel.ifBlank { provider.defaultModel } else provider.defaultModel
        val planClientId = request.chatGptPlanClientId?.takeIf { provider == AiProvider.CHATGPT }
        val planAuth = planClientId?.let { clientId ->
            try {
                checkNotNull(chatGptPlanTokens) { "No ChatGPT plan token source" }.auth(clientId)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                // Bound to a plan: report it, never retry on the API key or simulate.
                val reason = (error as? ChatGptPlanUnavailable)?.reason ?: ChatGptPlanUnavailable.Reason.TEMPORARY
                return NativeChatGeneratedResponse(
                    provider = provider,
                    model = requestedModel,
                    message = ModelChatMessage(
                        id = "msg_${System.currentTimeMillis()}_${provider.id}",
                        sender = "assistant",
                        provider = provider,
                        modelName = requestedModel,
                        text = "⚠️ ${chatGptPlanUnavailableText(reason)}",
                        isError = true,
                    ),
                ).also(onResponse)
            }
        }
        // Resolve the subscribed account model before publishing deltas or tool receipts.
        val model = if (planAuth != null && !isTarget) {
            val accountModel = try {
                aiChatService.fetchChatGptPlanModels(planAuth).firstOrNull()?.slug
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            if (accountModel == null) {
                return NativeChatGeneratedResponse(
                    provider = provider,
                    model = requestedModel,
                    message = ModelChatMessage(
                        id = "msg_${System.currentTimeMillis()}_${provider.id}",
                        sender = "assistant",
                        provider = provider,
                        modelName = requestedModel,
                        text = "⚠️ Couldn't resolve this ChatGPT plan account's models.",
                        isError = true,
                    ),
                ).also(onResponse)
            }
            accountModel
        } else requestedModel
        // The plan route reuses Aistee's consent-gated native tools with namespaced definitions.
        val providerTools = when (provider.runtimeCapabilities().clientToolCallingStrategy) {
            ClientToolCallingStrategy.GEMINI_FUNCTIONS,
            ClientToolCallingStrategy.OPENAI_RESPONSES_FUNCTIONS,
            ClientToolCallingStrategy.ANTHROPIC_CLIENT_TOOLS -> request.tools
            ClientToolCallingStrategy.DEEPSEEK_CHAT_COMPLETIONS_FUNCTIONS ->
                request.tools.takeIf { request.enableDeepSeekToolCalling }.orEmpty()
            ClientToolCallingStrategy.NONE,
            ClientToolCallingStrategy.PER_PROVIDER -> emptyList()
        }
        val processingMode = provider.normalizeApiProcessingMode(request.apiProcessingMode)
        val providerReceipts = mutableListOf<NativeToolReceipt>()
        val providerToolExecutor = request.executeTool?.let { execute ->
            suspend { call: NativeToolCall ->
                if (request.toolRequestScope?.isAllowed() == false) throw NativeToolScopeRevokedException()
                val execution = execute(call)
                providerReceipts += execution.receipt
                onToolReceipt(provider, model, execution.receipt)
                if (request.toolRequestScope?.isAllowed() == false) throw NativeToolScopeRevokedException()
                execution.result
            }
        }
        val response = aiChatService.generateResponse(
            prompt = request.prompt,
            provider = provider,
            modelName = model,
            apiProcessingMode = processingMode,
            deepSeekReasoningEffort = request.deepSeekReasoningEffort?.takeIf { provider == AiProvider.DEEPSEEK },
            apiKeys = request.apiKeys,
            systemInstruction = request.systemInstruction,
            profile = request.profile,
            conversationHistory = request.conversationHistory,
            allowSimulationFallback =
                request.allowSingleProviderSimulationFallback && request.targetProvider != AiProvider.ALL,
            onTextDelta = { delta -> onTextDelta(provider, model, delta) },
            tools = providerTools,
            executeTool = providerToolExecutor,
            chatGptPlan = planAuth,
            toolRequestScope = request.toolRequestScope,
            useOpenAiWebSearch = request.useOpenAiWebSearch,
            claudeCitedDocument = request.claudeCitedDocument,
        )
        return NativeChatGeneratedResponse(
            provider = provider,
            model = response.modelName?.takeIf { it.isNotBlank() } ?: model,
            message = response,
            toolReceipts = if (
                provider == AiProvider.CHATGPT && request.toolRequestScope != null && !response.isError
            ) {
                providerReceipts.map { it.confirmMcpDelivery() }
            } else {
                providerReceipts.toList()
            },
        ).also(onResponse)
    }

    if (request.targetProvider == AiProvider.ALL) {
        request.providersToRun.map { provider -> async { runProvider(provider) } }.awaitAll()
    } else {
        listOf(runProvider(request.targetProvider))
    }
}
