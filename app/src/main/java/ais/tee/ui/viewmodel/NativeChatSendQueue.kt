package ais.tee.ui.viewmodel

import ais.tee.data.model.CHAT_ROLE_USER
import ais.tee.data.model.ModelChatMessage
import ais.tee.data.model.NativeChatConversation
import ais.tee.data.model.nativeConversationTitle
import ais.tee.data.model.requiresOpenAiFlexModeChange
import ais.tee.notifications.MAX_REPLY_TEXT_CHARS
import ais.tee.notifications.nativeChatReplyUserMessageId

/**
 * Queue only when offline and the conversation can be answered in the background (native/API
 * provider with a key, same rule as Direct Reply). Account-backed Web providers never use this path.
 */
internal fun shouldQueueNativeChatSend(isOnline: Boolean, canSendInBackground: Boolean, text: String): Boolean =
    !isOnline && canSendInBackground && text.isNotBlank() && text.trim().length <= MAX_REPLY_TEXT_CHARS

/** Snapshots staged Project Library provenance for exactly the prompt the user chose to send. */
internal fun NativeChatConversation.stagedSourceAssetIdsForPrompt(text: String): List<String> =
    draftSourceAssetIds
        .takeIf { draft.trim() == text.trim() }
        ?.toList()
        .orEmpty()

/** Restores a queued turn without overwriting a draft or staged provenance created meanwhile. */
internal fun NativeChatConversation.restoreQueuedMessageToDraft(message: ModelChatMessage): NativeChatConversation =
    copy(
        draft = if (draft.isBlank()) message.text else message.text + "\n\n" + draft.trimStart(),
        draftSourceAssetIds = (draftSourceAssetIds + message.sourceAssetIds).distinct(),
    )

/** Appends the queued user turn; the background job later adds the answers after it. */
internal fun NativeChatConversation.withQueuedMessage(
    replyId: String,
    text: String,
    now: Long,
    sourceAssetIds: List<String> = emptyList(),
): NativeChatConversation {
    val trimmed = text.trim()
    val firstUserTurn = messages.none { it.sender == CHAT_ROLE_USER }
    val clearsDraft = draft.trim() == trimmed
    return copy(
        title = if (firstUserTurn) nativeConversationTitle(trimmed) else title,
        updatedAtEpochMs = now,
        messages = messages + ModelChatMessage(
            id = nativeChatReplyUserMessageId(replyId),
            sender = CHAT_ROLE_USER,
            text = trimmed,
            timestamp = now,
            isQueued = true,
            sourceAssetIds = sourceAssetIds.filter { it.isNotBlank() }.distinct(),
        ),
        draft = if (clearsDraft) "" else draft,
        draftSourceAssetIds = if (clearsDraft) emptyList() else draftSourceAssetIds,
    )
}

/** Removes a still-queued turn (cancel or edit); returns null when it is no longer queued. */
internal fun NativeChatConversation.withoutQueuedMessage(messageId: String): Pair<NativeChatConversation, ModelChatMessage>? {
    val message = messages.firstOrNull { it.id == messageId && it.isQueued } ?: return null
    return copy(messages = messages.filterNot { it.id == messageId }) to message
}

/** A restored, unsupported Flex turn must await an explicit tier/model choice. */
internal fun NativeChatConversation.restoreQueuedFlexTurn(
    replyId: String,
    expectedReplyEpoch: Long,
): NativeChatConversation? {
    if (replyEpoch != expectedReplyEpoch ||
        !requiresOpenAiFlexModeChange(selectedProvider, selectedModel, apiProcessingMode, chatGptPlanClientId != null)
    ) return null
    val (conversation, message) = withoutQueuedMessage(nativeChatReplyUserMessageId(replyId)) ?: return null
    return conversation.restoreQueuedMessageToDraft(message)
}
