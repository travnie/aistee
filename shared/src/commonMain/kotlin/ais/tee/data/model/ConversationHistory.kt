package ais.tee.data.model

private const val DEFAULT_HISTORY_CHARACTER_BUDGET = 96_000
private const val DEFAULT_HISTORY_TURN_LIMIT = 24
private const val MESSAGE_OVERHEAD_CHARACTERS = 32

const val CHAT_ROLE_USER = "user"
const val CHAT_ROLE_ASSISTANT = "assistant"

data class ProviderTextTurn(
    val role: String,
    val text: String,
    val providerReplayState: String? = null,
    val modelName: String? = null
) {
    /** Provider replay payloads and conversation text are sensitive debug content. */
    override fun toString(): String {
        val safeRole = when (role) {
            CHAT_ROLE_USER -> CHAT_ROLE_USER
            CHAT_ROLE_ASSISTANT -> CHAT_ROLE_ASSISTANT
            else -> "other"
        }
        return "ProviderTextTurn(role=$safeRole, text=<redacted>, " +
            "providerReplayState=<redacted>, modelName=<redacted>)"
    }
}

fun ModelChatMessage.isCompletedAssistantResponse(): Boolean =
    sender == CHAT_ROLE_ASSISTANT &&
        provider != null &&
        provider != AiProvider.ALL &&
        !isPartial &&
        !isError &&
        text.isNotBlank()

private fun ModelChatMessage.isReplayableAssistantFor(provider: AiProvider): Boolean =
    sender == CHAT_ROLE_ASSISTANT &&
        (this.provider == provider || (isImported && this.provider == null)) &&
        !isError &&
        !isSimulated &&
        !isPartial

/**
 * Custom-endpoint replies are scoped to the endpoint that produced them, as replies are scoped to
 * a provider: after the endpoint changes, earlier replies stay on screen but are dropped here, and
 * [buildBoundedProviderTextTurns] then leaves their prompts out too.
 */
fun List<ModelChatMessage>.scopedToCustomEndpoint(endpointTag: String?): List<ModelChatMessage> =
    filterNot { message ->
        message.sender == CHAT_ROLE_ASSISTANT &&
            message.provider == AiProvider.CUSTOM &&
            message.endpointTag != endpointTag
    }

/**
 * Builds a provider-scoped conversation suffix for stateless chat APIs.
 *
 * Real assistant responses from the selected provider are replayed. Explicitly imported assistant
 * turns with no provider identity are portable text context and may replay to the provider the user
 * chooses next. Ordinary provider-scoped user prompts still replay only when that provider produced
 * a real response to the same turn, so switching providers does not disclose unrelated prior prompts. The newest complete user/assistant turns are
 * retained within conservative transport limits so a long chat does not
 * grow without bound and eventually make every subsequent request fail. The current prompt is
 * always appended and is never duplicated when the caller already inserted it into history.
 * Replay-state validation must be pure; only the newest candidate suffix is inspected.
 */
fun buildBoundedProviderTextTurns(
    prompt: String,
    conversationHistory: List<ModelChatMessage>,
    provider: AiProvider,
    systemInstruction: String? = null,
    replayStateModelName: String? = null,
    replayStateValidator: ((String) -> Boolean)? = null,
    maxHistoryCharacters: Int = DEFAULT_HISTORY_CHARACTER_BUDGET,
    maxHistoryTurns: Int = DEFAULT_HISTORY_TURN_LIMIT
): List<ProviderTextTurn> {
    var remainingCharacters = maxHistoryCharacters.toLong() - prompt.length - systemInstruction.orEmpty().length
    var remainingTurns = maxHistoryTurns
    val currentPrompt = ProviderTextTurn(CHAT_ROLE_USER, prompt)
    if (remainingCharacters <= 0 || remainingTurns <= 0) return listOf(currentPrompt)

    val duplicatePrompt = conversationHistory.lastOrNull()?.let {
        it.sender == CHAT_ROLE_USER && it.text == prompt
    } == true
    val cursor = conversationHistory.listIterator(conversationHistory.size - if (duplicatePrompt) 1 else 0)

    // Scan newest first; stop once the bounded suffix is full. Keep complete user/assistant groups.
    val retained = mutableListOf<ProviderTextTurn>()
    val pendingAnswers = mutableListOf<ModelChatMessage>()
    var visibleCost = 0L
    while (cursor.hasPrevious() && remainingTurns > 0 && remainingCharacters > 0) {
        val message = cursor.previous()
        if (message.sender == CHAT_ROLE_USER) {
            if (pendingAnswers.isEmpty()) continue
            val group = buildReplayGroup(
                message, pendingAnswers, visibleCost, remainingCharacters,
                replayStateModelName, replayStateValidator,
            ) ?: break
            retained.addAll(group.newestFirst)
            pendingAnswers.clear()
            visibleCost = 0L
            remainingCharacters -= group.cost
            remainingTurns--
        } else if (message.isReplayableAssistantFor(provider)) {
            visibleCost += message.text.length.toLong() + MESSAGE_OVERHEAD_CHARACTERS
            if (visibleCost + MESSAGE_OVERHEAD_CHARACTERS > remainingCharacters) break
            pendingAnswers.add(message)
        }
    }

    return buildList {
        addAll(retained.asReversed())
        add(currentPrompt)
    }
}

private data class ReplayGroup(val newestFirst: List<ProviderTextTurn>, val cost: Long)

/** Validate opaque state only after the complete group's visible text fits. */
private fun buildReplayGroup(
    user: ModelChatMessage,
    newestAnswers: List<ModelChatMessage>,
    visibleAnswerCost: Long,
    remainingCharacters: Long,
    replayStateModelName: String?,
    replayStateValidator: ((String) -> Boolean)?,
): ReplayGroup? {
    var cost = visibleAnswerCost + user.text.length + MESSAGE_OVERHEAD_CHARACTERS
    if (cost > remainingCharacters) return null
    val turns = ArrayList<ProviderTextTurn>(newestAnswers.size + 1)
    for (answer in newestAnswers) {
        val state = answer.providerReplayState
            .takeIf { replayStateModelName == null || answer.modelName == replayStateModelName }
            ?.takeIf { replayStateValidator?.invoke(it) != false }
        cost += maxOf(0L, (state?.length ?: 0).toLong() - answer.text.length)
        if (cost > remainingCharacters) return null
        turns.add(ProviderTextTurn(CHAT_ROLE_ASSISTANT, answer.text, state, answer.modelName))
    }
    turns.add(ProviderTextTurn(CHAT_ROLE_USER, user.text))
    return ReplayGroup(turns, cost)
}
