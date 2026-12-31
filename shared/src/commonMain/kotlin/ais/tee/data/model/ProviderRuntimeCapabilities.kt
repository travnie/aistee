package ais.tee.data.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

@Serializable
enum class ApiProcessingMode(
    val displayName: String,
    val description: String,
) {
    AUTO("Auto", "Use the provider or project default"),
    STANDARD("Standard", "Normal price and latency"),
    FLEX("Flex", "Lower cost on supported older models; being retired"),
    FAST("Fast", "Higher cost, lower latency"),
}

fun AiProvider.supportedApiProcessingModes(): List<ApiProcessingMode> = when (this) {
    AiProvider.CHATGPT -> listOf(
        ApiProcessingMode.AUTO,
        ApiProcessingMode.STANDARD,
        ApiProcessingMode.FLEX,
        ApiProcessingMode.FAST,
    )
    else -> listOf(ApiProcessingMode.AUTO)
}

fun AiProvider.normalizeApiProcessingMode(mode: ApiProcessingMode): ApiProcessingMode =
    mode.takeIf { it in supportedApiProcessingModes() } ?: ApiProcessingMode.AUTO

// Legacy Flex pricing: GPT-6.2 and later do not support Flex.
// Older model IDs and the documented gpt-5.6 alias remain eligible.
private val openAiFlexModels = setOf(
    "gpt-6-astra", "gpt-6.1-sol", "gpt-6.1-terra", "gpt-6-luna", "gpt-6-sol",
    "gpt-5.6", "gpt-5.6-sol", "gpt-5.6-terra", "gpt-5.6-luna", "gpt-5.5", "gpt-5.5-pro",
    "gpt-5.4", "gpt-5.4-pro", "gpt-5.4-mini", "gpt-5.4-nano", "gpt-5.2", "gpt-5.1",
)

fun supportsOpenAiFlex(model: String): Boolean = model in openAiFlexModels

/** Do not silently switch a saved Flex conversation to a differently priced tier. */
fun requiresOpenAiFlexModeChange(
    provider: AiProvider,
    model: String,
    mode: ApiProcessingMode,
    usesPlanAccount: Boolean,
): Boolean = provider == AiProvider.CHATGPT && !usesPlanAccount &&
    mode == ApiProcessingMode.FLEX && !supportsOpenAiFlex(model)

// Public beta: https://developers.openai.com/api/docs/guides/background#use-discounted-completion-windows
val openAiDiscountedBackgroundModels = setOf(
    "gpt-6.3-astra", "gpt-6.2-astra", "gpt-6.2-sol", "gpt-6.1-terra", "gpt-6-luna",
)

fun supportsOpenAiDiscountedBackground(model: String): Boolean = model in openAiDiscountedBackgroundModels

@Serializable
enum class OpenAiCompletionWindow(val apiValue: String, val label: String) {
    SOONEST("soonest", "Soonest"),
    TWO_HOURS("2h", "2h · 30% off"),
    EIGHT_HOURS("8h", "8h · 40% off"),
}

val deepSeekLegacyAliases: Map<String, String> = mapOf(
    "deepseek-chat" to "none",
    "deepseek-reasoner" to "high",
)

val deepSeekReasoningEfforts: List<String> = listOf("none", "low", "high", "max")

private val deepSeekModelAliases = mapOf(
    "deepseek-chat" to "deepseek-flash",
    "deepseek-reasoner" to "deepseek-flash",
    "deepseek-v4-flash" to "deepseek-flash",
)

private val deepSeekReasoningModels = setOf("deepseek-flash", "deepseek-v4-pro") +
    deepSeekModelAliases.keys

fun deepSeekCanonicalModel(model: String): String = deepSeekModelAliases[model] ?: model

fun deepSeekSupportsReasoningEffort(model: String): Boolean = model in deepSeekReasoningModels

fun normalizeDeepSeekReasoningEffort(
    provider: AiProvider,
    model: String,
    effort: String?,
): String? {
    if (provider != AiProvider.DEEPSEEK || !deepSeekSupportsReasoningEffort(model)) return null
    return effort?.trim()?.lowercase()?.takeIf { it in deepSeekReasoningEfforts }
}

@Serializable
enum class ProviderExecutionSource {
    API_KEY,
    ACCOUNT_PLAN,
    WEB_HANDOFF,
    GATEWAY,
    LOCAL,
}

/** Direct API model cards with documented hosted Web Search support. Not account-plan slugs. */
private val openAiWebSearchModels = setOf(
    "gpt-5.5", "gpt-5.6", "gpt-5.6-sol", "gpt-5.6-terra", "gpt-5.6-luna",
    "gpt-6.2-sol", "gpt-6.2-astra", "gpt-6.1-terra", "gpt-6-luna",
)

fun supportsOpenAiWebSearch(model: String): Boolean = model in openAiWebSearchModels

// Direct API model IDs. Avoid guessing support for unrecognized aliases.
private val openAiToolSearchModels = setOf(
    "gpt-5.4", "gpt-5.5", "gpt-5.6", "gpt-5.6-sol", "gpt-5.6-terra", "gpt-5.6-luna",
    "gpt-6.2-sol", "gpt-6.2-astra", "gpt-6.1-terra", "gpt-6-luna",
)

fun supportsOpenAiToolSearch(model: String): Boolean = model in openAiToolSearchModels

data class OpenAiResponsesRouteCapabilities(
    val available: Boolean,
    val requiresStreaming: Boolean,
    val permitsBackground: Boolean,
    val permitsServiceTierOverride: Boolean,
    val permitsFunctionTools: Boolean,
    val permitsHostedImageGeneration: Boolean,
    val permitsFileSearch: Boolean,
    val permitsCodeInterpreter: Boolean,
    val permitsNativeComputerUse: Boolean,
    val permitsHostedMcp: Boolean,
    val permitsToolSearch: Boolean,
    val permitsPreviousResponseId: Boolean,
    val permitsFilesUploadApi: Boolean,
    val permitsWebSearch: Boolean,
)

fun ProviderExecutionSource.openAiResponsesRouteCapabilities(): OpenAiResponsesRouteCapabilities =
    when (this) {
        ProviderExecutionSource.API_KEY -> OpenAiResponsesRouteCapabilities(
            available = true,
            requiresStreaming = false,
            permitsBackground = true,
            permitsServiceTierOverride = true,
            permitsFunctionTools = true,
            permitsHostedImageGeneration = true,
            permitsFileSearch = true,
            permitsCodeInterpreter = true,
            permitsNativeComputerUse = true,
            permitsHostedMcp = true,
            permitsToolSearch = true,
            permitsPreviousResponseId = true,
            permitsFilesUploadApi = true,
            permitsWebSearch = true,
        )
        ProviderExecutionSource.ACCOUNT_PLAN -> OpenAiResponsesRouteCapabilities(
            available = true,
            requiresStreaming = true,
            permitsBackground = false,
            permitsServiceTierOverride = false,
            permitsFunctionTools = true,
            permitsHostedImageGeneration = false,
            permitsFileSearch = false,
            permitsCodeInterpreter = false,
            permitsNativeComputerUse = false,
            permitsHostedMcp = false,
            permitsToolSearch = false,
            permitsPreviousResponseId = false,
            permitsFilesUploadApi = false,
            permitsWebSearch = false,
        )
        ProviderExecutionSource.WEB_HANDOFF,
        ProviderExecutionSource.GATEWAY,
        ProviderExecutionSource.LOCAL -> OpenAiResponsesRouteCapabilities(
            available = false,
            requiresStreaming = false,
            permitsBackground = false,
            permitsServiceTierOverride = false,
            permitsFunctionTools = false,
            permitsHostedImageGeneration = false,
            permitsFileSearch = false,
            permitsCodeInterpreter = false,
            permitsNativeComputerUse = false,
            permitsHostedMcp = false,
            permitsToolSearch = false,
            permitsPreviousResponseId = false,
            permitsFilesUploadApi = false,
            permitsWebSearch = false,
        )
    }

enum class NativeChatTransport {
    COMPARE_FAN_OUT,
    GEMINI_GENERATE_CONTENT,
    OPENAI_RESPONSES,
    ANTHROPIC_MESSAGES,
    OPENAI_COMPATIBLE_CHAT_COMPLETIONS
}

enum class SystemInstructionPlacement {
    PER_PROVIDER,
    NATIVE_FIELD,
    SYSTEM_MESSAGE
}

enum class ConversationStateStrategy {
    PROVIDER_FAN_OUT,
    BOUNDED_PROVIDER_TEXT_REPLAY,
    BOUNDED_PROVIDER_CONTENT_REPLAY
}

enum class ReasoningControlStrategy {
    PER_PROVIDER,
    PROVIDER_DEFAULT,
    MODEL_CAPABILITY_METADATA
}

enum class ClientToolCallingStrategy {
    PER_PROVIDER,
    NONE,
    GEMINI_FUNCTIONS,
    OPENAI_RESPONSES_FUNCTIONS,
    ANTHROPIC_CLIENT_TOOLS,
    DEEPSEEK_CHAT_COMPLETIONS_FUNCTIONS,
}

fun AiProvider.reasoningControlStrategy(): ReasoningControlStrategy = when (this) {
    AiProvider.ALL,
    AiProvider.DEEPSEEK -> ReasoningControlStrategy.PER_PROVIDER
    AiProvider.CLAUDE -> ReasoningControlStrategy.MODEL_CAPABILITY_METADATA
    else -> ReasoningControlStrategy.PROVIDER_DEFAULT
}

private const val CLAUDE_CAPABILITIES_KEY = "capabilities"
private const val CLAUDE_THINKING_KEY = "thinking"
private const val CLAUDE_TYPES_KEY = "types"
private const val CLAUDE_SUPPORTED_KEY = "supported"
private const val CLAUDE_ADAPTIVE_KEY = "adaptive"
private const val CLAUDE_ENABLED_KEY = "enabled"
private const val CLAUDE_EFFORT_KEY = "effort"
private const val CLAUDE_HIGH_EFFORT_KEY = "high"
private const val CLAUDE_MIN_THINKING_BUDGET = 1024
private const val CLAUDE_DEFAULT_THINKING_BUDGET = 4096

data class ClaudeReasoningCapabilities(
    val supportsAdaptive: Boolean = false,
    val supportsEnabled: Boolean = false,
    val supportsHighEffort: Boolean = false
)

fun parseClaudeReasoningCapabilities(rawJson: String): ClaudeReasoningCapabilities? = runCatching {
    val root = Json.parseToJsonElement(rawJson).jsonObject
    val capabilities = root[CLAUDE_CAPABILITIES_KEY] as? JsonObject ?: return@runCatching null
    val thinking = capabilities[CLAUDE_THINKING_KEY] as? JsonObject ?: return@runCatching null
    if (thinking[CLAUDE_SUPPORTED_KEY]?.jsonPrimitive?.booleanOrNull != true) {
        return@runCatching ClaudeReasoningCapabilities()
    }
    val types = thinking[CLAUDE_TYPES_KEY] as? JsonObject
    val effort = capabilities[CLAUDE_EFFORT_KEY] as? JsonObject
    ClaudeReasoningCapabilities(
        supportsAdaptive = types.supportsClaudeCapability(CLAUDE_ADAPTIVE_KEY),
        supportsEnabled = types.supportsClaudeCapability(CLAUDE_ENABLED_KEY),
        supportsHighEffort = effort.supportsClaudeCapability(CLAUDE_HIGH_EFFORT_KEY)
    )
}.getOrNull()

private fun JsonObject?.supportsClaudeCapability(name: String): Boolean =
    ((this?.get(name) as? JsonObject)?.get(CLAUDE_SUPPORTED_KEY) as? JsonPrimitive)
        ?.booleanOrNull == true

fun resolveClaudeThinkingBudget(maxTokens: Int): Int? {
    val budget = minOf(CLAUDE_DEFAULT_THINKING_BUDGET, maxTokens / 2)
    return budget.takeIf { it >= CLAUDE_MIN_THINKING_BUDGET && it < maxTokens }
}

data class ProviderRuntimeCapabilities(
    val transport: NativeChatTransport,
    val systemInstructionPlacement: SystemInstructionPlacement,
    val conversationStateStrategy: ConversationStateStrategy,
    val clientToolCallingStrategy: ClientToolCallingStrategy,
    val streamsText: Boolean,
    val reportsResolvedModel: Boolean
)

fun AiProvider.runtimeCapabilities(): ProviderRuntimeCapabilities = when (this) {
    AiProvider.ALL -> ProviderRuntimeCapabilities(
        transport = NativeChatTransport.COMPARE_FAN_OUT,
        systemInstructionPlacement = SystemInstructionPlacement.PER_PROVIDER,
        conversationStateStrategy = ConversationStateStrategy.PROVIDER_FAN_OUT,
        clientToolCallingStrategy = ClientToolCallingStrategy.PER_PROVIDER,
        streamsText = true,
        reportsResolvedModel = false
    )
    AiProvider.GEMINI -> ProviderRuntimeCapabilities(
        transport = NativeChatTransport.GEMINI_GENERATE_CONTENT,
        systemInstructionPlacement = SystemInstructionPlacement.NATIVE_FIELD,
        conversationStateStrategy = ConversationStateStrategy.BOUNDED_PROVIDER_CONTENT_REPLAY,
        clientToolCallingStrategy = ClientToolCallingStrategy.GEMINI_FUNCTIONS,
        streamsText = true,
        reportsResolvedModel = false
    )
    AiProvider.CHATGPT -> ProviderRuntimeCapabilities(
        transport = NativeChatTransport.OPENAI_RESPONSES,
        systemInstructionPlacement = SystemInstructionPlacement.NATIVE_FIELD,
        conversationStateStrategy = ConversationStateStrategy.BOUNDED_PROVIDER_CONTENT_REPLAY,
        clientToolCallingStrategy = ClientToolCallingStrategy.OPENAI_RESPONSES_FUNCTIONS,
        streamsText = true,
        reportsResolvedModel = false
    )
    AiProvider.CLAUDE -> ProviderRuntimeCapabilities(
        transport = NativeChatTransport.ANTHROPIC_MESSAGES,
        systemInstructionPlacement = SystemInstructionPlacement.NATIVE_FIELD,
        conversationStateStrategy = ConversationStateStrategy.BOUNDED_PROVIDER_CONTENT_REPLAY,
        clientToolCallingStrategy = ClientToolCallingStrategy.ANTHROPIC_CLIENT_TOOLS,
        streamsText = true,
        reportsResolvedModel = false
    )
    AiProvider.XAI -> ProviderRuntimeCapabilities(
        transport = NativeChatTransport.OPENAI_RESPONSES,
        systemInstructionPlacement = SystemInstructionPlacement.NATIVE_FIELD,
        conversationStateStrategy = ConversationStateStrategy.BOUNDED_PROVIDER_CONTENT_REPLAY,
        // Conservative first slice: text chat only until xAI tool support is verified per model.
        clientToolCallingStrategy = ClientToolCallingStrategy.NONE,
        streamsText = true,
        reportsResolvedModel = false
    )
    AiProvider.DEEPSEEK -> ProviderRuntimeCapabilities(
        transport = NativeChatTransport.OPENAI_COMPATIBLE_CHAT_COMPLETIONS,
        systemInstructionPlacement = SystemInstructionPlacement.SYSTEM_MESSAGE,
        conversationStateStrategy = ConversationStateStrategy.BOUNDED_PROVIDER_TEXT_REPLAY,
        clientToolCallingStrategy = ClientToolCallingStrategy.DEEPSEEK_CHAT_COMPLETIONS_FUNCTIONS,
        streamsText = true,
        reportsResolvedModel = true
    )
    AiProvider.KIMI,
    AiProvider.MISTRAL,
    AiProvider.OPENROUTER,
    AiProvider.AIHUBMIX,
    AiProvider.VERCEL,
    // Declared conservatively: a custom endpoint gets text chat only until capabilities are probed.
    AiProvider.CUSTOM -> ProviderRuntimeCapabilities(
        transport = NativeChatTransport.OPENAI_COMPATIBLE_CHAT_COMPLETIONS,
        systemInstructionPlacement = SystemInstructionPlacement.SYSTEM_MESSAGE,
        conversationStateStrategy = ConversationStateStrategy.BOUNDED_PROVIDER_TEXT_REPLAY,
        clientToolCallingStrategy = ClientToolCallingStrategy.NONE,
        streamsText = true,
        reportsResolvedModel = true
    )
}
