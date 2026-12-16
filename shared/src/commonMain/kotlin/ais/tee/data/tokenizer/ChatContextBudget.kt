package ais.tee.data.tokenizer

import ais.tee.data.model.AiProvider

/** Output space kept free when checking whether a native chat request fits the context window. */
const val CHAT_CONTEXT_OUTPUT_RESERVE_TOKENS = 4_096

private data class ModelContextLimits(val window: Int, val maxInput: Int? = null)

private val gpt56Limits = ModelContextLimits(window = 1_050_000, maxInput = 922_000)
private val gemini1MLimits = ModelContextLimits(window = 1_048_576)

/** Published direct API limits; unknown models get no guessed warning. */
private val knownContextWindows: Map<AiProvider, Map<String, ModelContextLimits>> = mapOf(
    // https://developers.openai.com/api/docs/models — direct API model cards, not account plans.
    AiProvider.CHATGPT to mapOf(
        "gpt-5.6" to gpt56Limits,
        "gpt-5.6-sol" to gpt56Limits,
        "gpt-5.6-terra" to gpt56Limits,
        "gpt-5.6-luna" to gpt56Limits,
        "gpt-5.5" to ModelContextLimits(1_050_000),
        "gpt-6.2-sol" to gpt56Limits,
        "gpt-6.2-astra" to gpt56Limits,
        "gpt-6.1-terra" to gpt56Limits,
        "gpt-6-luna" to gpt56Limits,
    ),
    AiProvider.CLAUDE to mapOf(
        "claude-sonnet-5" to ModelContextLimits(1_000_000),
        "claude-fable-5" to ModelContextLimits(1_000_000),
        "claude-opus-5" to ModelContextLimits(1_000_000),
        "claude-haiku-4-5-20251001" to ModelContextLimits(200_000),
    ),
    // https://aistudio.google.com/docs/models — 1M context window for current Gemini 3.x and 4 models.
    AiProvider.GEMINI to mapOf(
        "gemini-4-hydrogen" to gemini1MLimits,
        "gemini-4-neon" to gemini1MLimits,
        "gemini-4-carbon" to gemini1MLimits,
        "gemini-3.8-flash" to gemini1MLimits,
        "gemini-3.5-flash-lite" to gemini1MLimits,
    ),
)

fun knownChatContextWindowTokens(provider: AiProvider, model: String): Int? =
    knownContextWindows[provider]?.get(model.trim())?.window

fun knownChatMaxInputTokens(provider: AiProvider, model: String): Int? =
    knownContextWindows[provider]?.get(model.trim())?.maxInput

/**
 * Pre-send budget for what a native chat request carries besides the new prompt: the system
 * instruction (profile and enabled skills), selected tool schemas and the earlier turns.
 */
fun planChatContextBudget(
    counter: TokenCounter,
    contextTokens: Int,
    prompt: String,
    systemInstruction: String?,
    history: List<String>,
    reservedOutputTokens: Int = CHAT_CONTEXT_OUTPUT_RESERVE_TOKENS,
    toolSchema: String? = null,
    maxInputTokens: Int? = null,
): AttachmentTokenBudget {
    val sources = buildList {
        systemInstruction?.takeIf(String::isNotBlank)?.let {
            add(AttachmentTokens("Profile and skills", counter.count(it)))
        }
        toolSchema?.takeIf(String::isNotBlank)?.let {
            add(AttachmentTokens("Selected tools", counter.count(it)))
        }
        if (history.isNotEmpty()) {
            add(AttachmentTokens("Earlier messages", history.sumOf { counter.count(it).toLong() }.toSaturatedInt()))
        }
    }
    // Independent input ceiling; reserve output only once.
    val effectiveWindow = maxInputTokens?.let {
        minOf(contextTokens, (it.coerceAtLeast(0).toLong() + reservedOutputTokens.coerceAtLeast(0)).toSaturatedInt())
    } ?: contextTokens
    return planAttachmentTokenBudget(
        encodingLabel = counter.encodingLabel,
        contextTokens = effectiveWindow,
        promptTokens = counter.count(prompt),
        reservedOutputTokens = reservedOutputTokens,
        attachments = sources,
    )
}

/** Inline warning shown above the composer when the chat context does not fit completely. */
data class ChatContextWarning(
    val readablePercent: Int,
    val encodingLabel: String,
    /** The new message plus the output reserve alone does not fit the window. */
    val promptExceedsWindow: Boolean = false,
) {
    val message: String
        get() = if (promptExceedsWindow) {
            "This message alone is larger than the model can read " +
                "(counted with $encodingLabel, not the provider's own count)."
        } else {
            "The model can read about $readablePercent% of this chat's context " +
                "(counted with $encodingLabel, not the provider's own count)."
        }
}

fun chatContextWarning(budget: AttachmentTokenBudget): ChatContextWarning? {
    val promptExceedsWindow =
        budget.promptTokens.toLong() + budget.reservedOutputTokens > budget.contextTokens
    if (budget.fitsCompletely && !promptExceedsWindow) return null
    return ChatContextWarning(
        readablePercent = if (promptExceedsWindow) 0 else budget.readablePercent,
        encodingLabel = budget.encodingLabel,
        promptExceedsWindow = promptExceedsWindow,
    )
}

private fun Long.toSaturatedInt(): Int = coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
