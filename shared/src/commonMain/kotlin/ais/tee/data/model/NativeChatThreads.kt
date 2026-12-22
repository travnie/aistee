package ais.tee.data.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

const val NATIVE_CHAT_ARCHIVE_VERSION = 1
const val DEFAULT_NATIVE_CONVERSATION_TITLE = "New conversation"
const val NATIVE_CHAT_WELCOME_MESSAGE_ID = "welcome_assistant_intro"

/**
 * Marks a message a branch copied from its source: `fork-<new id>/<original id>`. The original id
 * survives nested branches, so feeds can tell copies from the branch's own turns and recognize
 * copies of the same message by identity.
 */
const val NATIVE_CHAT_FORK_COPY_ID_PREFIX = "fork-"
private const val NATIVE_CHAT_FORK_COPY_ROOT_SEPARATOR = '/'

/** The id of the message this one was ultimately copied from, or its own id if it is not a copy. */
fun ModelChatMessage.forkRootMessageId(): String =
    if (id.startsWith(NATIVE_CHAT_FORK_COPY_ID_PREFIX)) id.substringAfter(NATIVE_CHAT_FORK_COPY_ROOT_SEPARATOR, id) else id
private const val MAX_NATIVE_CONVERSATION_TITLE_CHARS = 56

/** Longest note a starred message can carry; notes are one short line, not a second message. */
const val MAX_NATIVE_STAR_NOTE_CHARS = 140

@Serializable
data class NativeChatConversation(
    val id: String,
    val title: String = DEFAULT_NATIVE_CONVERSATION_TITLE,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long = createdAtEpochMs,
    val messages: List<ModelChatMessage> = emptyList(),
    val draft: String = "",
    /** Library assets whose exact inserted text is still represented by [draft]. */
    val draftSourceAssetIds: List<String> = emptyList(),
    val selectedProvider: AiProvider = AiProvider.ALL,
    val selectedModel: String = "all",
    val apiProcessingMode: ApiProcessingMode = ApiProcessingMode.AUTO,
    val deepSeekReasoningEffort: String? = null,
    /**
     * Issued client ID of the ChatGPT account whose plan funds ChatGPT replies in this chat.
     * Null: ChatGPT uses the API key. Set only by the user; never switched to make a send work.
     */
    val chatGptPlanClientId: String? = null,
    val includeSystemProfile: Boolean = true,
    val projectId: String = DEFAULT_PROJECT_ID,
    val replyEpoch: Long = 0L,
    /** Set on a branch made from another local conversation; the source is never modified. */
    val forkedFrom: NativeChatForkOrigin? = null,
    /** Local bookmarks on this chat's own messages, in the order they were starred. */
    val starredMessageIds: List<String> = emptyList(),
    /** Optional short user notes on starred messages, keyed by message id. */
    val starNotes: Map<String, String> = emptyMap(),
) {
    override fun toString(): String =
        "NativeChatConversation(id=<redacted>, title=<redacted>, messages=${messages.size}, " +
            "draftSourceAssetIds=${draftSourceAssetIds.size}, selectedProvider=${selectedProvider.id}, " +
            "selectedModel=<redacted>, projectId=<redacted>, forked=${forkedFrom != null}, " +
            "starred=${starredMessageIds.size}, starNotes=${starNotes.size})"
}

/** Where a branch came from: its first [inheritedMessageCount] messages are copies from the source. */
@Serializable
data class NativeChatForkOrigin(
    val sourceConversationId: String,
    val sourceMessageId: String,
    val inheritedMessageCount: Int,
    val forkedAtEpochMs: Long,
) {
    override fun toString(): String =
        "NativeChatForkOrigin(sourceConversationId=<redacted>, sourceMessageId=<redacted>, " +
            "inheritedMessageCount=$inheritedMessageCount)"
}

@Serializable
data class NativeChatArchive(
    val version: Int = NATIVE_CHAT_ARCHIVE_VERSION,
    val activeConversationId: String = "",
    val conversations: List<NativeChatConversation> = emptyList(),
) {
    val activeConversation: NativeChatConversation?
        get() {
            if (conversations.isEmpty()) return null
            return conversations.firstOrNull { it.id == activeConversationId }
                ?: conversations.maxBy { it.updatedAtEpochMs }
        }

    override fun toString(): String =
        "NativeChatArchive(version=$version, activeConversationId=<redacted>, " +
            "conversations=${conversations.size})"
}

fun nativeConversationTitle(prompt: String): String {
    val normalized = prompt.trim().replace(Regex("\\s+"), " ")
    if (normalized.isEmpty()) return DEFAULT_NATIVE_CONVERSATION_TITLE
    if (normalized.length <= MAX_NATIVE_CONVERSATION_TITLE_CHARS) return normalized
    return normalized.take(MAX_NATIVE_CONVERSATION_TITLE_CHARS - 1).trimEnd() + "…"
}

/** Only a finished real provider reply can start a branch; simulated replies are never replayed. */
fun ModelChatMessage.canStartNativeChatFork(): Boolean =
    id != NATIVE_CHAT_WELCOME_MESSAGE_ID && !isSimulated && isCompletedAssistantResponse()

fun NativeChatConversation.canForkAt(messageId: String): Boolean =
    messages.any { it.id == messageId && it.canStartNativeChatFork() }

/**
 * Branches this conversation at a completed assistant reply. The branch keeps every earlier turn,
 * the reply's own prompt and that reply only (compare-mode siblings from the same turn are
 * dropped), and continues with the reply's provider. Copied messages get fresh ids so the two
 * conversations never share message identity; the welcome message keeps its well-known id.
 * History replay stays provider-scoped: whichever provider the branch uses replays only the
 * inherited turns that provider itself answered, so branching discloses nothing new.
 */
fun NativeChatConversation.forkAt(
    messageId: String,
    newConversationId: String,
    nowEpochMs: Long,
    newMessageId: () -> String,
): NativeChatConversation? {
    if (!canForkAt(messageId)) return null
    val targetIndex = messages.indexOfFirst { it.id == messageId }
    val target = messages[targetIndex]
    val provider = target.provider ?: return null
    val promptIndex = messages.subList(0, targetIndex).indexOfLast { it.sender == CHAT_ROLE_USER }
    val inherited = buildList {
        if (promptIndex >= 0) addAll(messages.subList(0, promptIndex + 1))
        add(target)
    }.filterNot { it.isQueued }
    val model = when {
        selectedProvider == provider && selectedModel.isNotBlank() -> selectedModel
        target.modelName in provider.availableModels -> target.modelName.orEmpty()
        else -> provider.defaultModel
    }
    val copies = inherited.map { message ->
        if (message.id == NATIVE_CHAT_WELCOME_MESSAGE_ID) {
            message
        } else {
            message.copy(
                id = NATIVE_CHAT_FORK_COPY_ID_PREFIX + newMessageId() + NATIVE_CHAT_FORK_COPY_ROOT_SEPARATOR +
                    message.forkRootMessageId(),
            )
        }
    }
    val copyIds = inherited.map { it.id }.zip(copies.map { it.id }).toMap()
    return copy(
        id = newConversationId,
        title = nativeConversationTitle("Branch: ${title.removePrefix("Branch: ")}"),
        createdAtEpochMs = nowEpochMs,
        updatedAtEpochMs = nowEpochMs,
        messages = copies,
        starredMessageIds = starredMessageIds.mapNotNull(copyIds::get),
        starNotes = starNotes.mapNotNull { (id, note) -> copyIds[id]?.let { it to note } }.toMap(),
        draft = "",
        draftSourceAssetIds = emptyList(),
        selectedProvider = provider,
        selectedModel = model,
        apiProcessingMode = provider.normalizeApiProcessingMode(apiProcessingMode),
        deepSeekReasoningEffort = normalizeDeepSeekReasoningEffort(
            provider, model, deepSeekReasoningEffort,
        ),
        replyEpoch = 0L,
        forkedFrom = NativeChatForkOrigin(
            sourceConversationId = id,
            sourceMessageId = messageId,
            inheritedMessageCount = inherited.size,
            forkedAtEpochMs = nowEpochMs,
        ),
    )
}

/**
 * Messages per conversation id for a feed across every chat. A turn a branch inherited appears
 * once: a copy is dropped when its original message is still in the archive or another copy of
 * the same original was already kept, so sibling branches and branches of a deleted source show
 * it once. Copies are matched by the original id they carry, never by content or clock order,
 * and turns written in a branch are never copies. A branch shown on its own keeps them all.
 */
fun NativeChatArchive.messagesForCrossChatFeed(): Map<String, List<ModelChatMessage>> {
    val prefix = NATIVE_CHAT_FORK_COPY_ID_PREFIX
    if (conversations.none { conversation -> conversation.messages.any { it.id.startsWith(prefix) } }) {
        return conversations.associate { it.id to it.messages }
    }
    val originalIds = conversations.flatMapTo(HashSet()) { conversation ->
        conversation.messages.filterNot { it.id.startsWith(prefix) }.map { it.id }
    }
    val keptRoots = HashSet<String>()
    return conversations
        .sortedWith(compareBy<NativeChatConversation> { it.createdAtEpochMs }.thenBy { it.id })
        .associate { conversation ->
            conversation.id to conversation.messages.filter { message ->
                if (!message.id.startsWith(prefix)) return@filter true
                val root = message.forkRootMessageId()
                root !in originalIds && keptRoots.add(root)
            }
        }
}

/** Whether [message] can be starred: any real turn in the chat, not the welcome message or a queued send. */
fun ModelChatMessage.canBeStarred(): Boolean =
    id != NATIVE_CHAT_WELCOME_MESSAGE_ID && !isQueued && !isPartial

/** Stars or unstars one of this chat's messages; unknown ids leave the chat unchanged. */
fun NativeChatConversation.withStarToggled(messageId: String): NativeChatConversation {
    if (messageId in starredMessageIds) {
        return copy(starredMessageIds = starredMessageIds - messageId, starNotes = starNotes - messageId)
    }
    if (messages.none { it.id == messageId && it.canBeStarred() }) return this
    return copy(starredMessageIds = starredMessageIds + messageId)
}

/** One trimmed line of at most [MAX_NATIVE_STAR_NOTE_CHARS] characters; blank means no note. */
fun normalizeNativeStarNote(note: String): String =
    clipNativeStarNote(note.trim().replace(Regex("\\s+"), " ")).trimEnd()

/** Clips to [MAX_NATIVE_STAR_NOTE_CHARS] without splitting a surrogate pair such as an emoji. */
fun clipNativeStarNote(text: String): String {
    if (text.length <= MAX_NATIVE_STAR_NOTE_CHARS) return text
    val clipped = text.take(MAX_NATIVE_STAR_NOTE_CHARS)
    return if (clipped.last().isHighSurrogate()) clipped.dropLast(1) else clipped
}

/** Sets or clears the note on a starred message; messages that are not starred stay without one. */
fun NativeChatConversation.withStarNote(messageId: String, note: String): NativeChatConversation {
    if (messageId !in starredMessageIds) return this
    val normalized = normalizeNativeStarNote(note)
    val notes = if (normalized.isEmpty()) starNotes - messageId else starNotes + (messageId to normalized)
    return if (notes == starNotes) this else copy(starNotes = notes)
}

/** Starred messages in conversation order, for a jump list. */
val NativeChatConversation.starredMessages: List<ModelChatMessage>
    get() {
        if (starredMessageIds.isEmpty()) return emptyList()
        val starred = starredMessageIds.toSet()
        return messages.filter { it.id in starred }
    }

fun NativeChatArchive.normalized(): NativeChatArchive? {
    if (version != NATIVE_CHAT_ARCHIVE_VERSION) return null
    val seenIds = mutableSetOf<String>()
    val retained = conversations.mapNotNull { conversation ->
        val id = conversation.id.trim()
        if (id.isEmpty() || !seenIds.add(id)) return@mapNotNull null
        val provider = conversation.selectedProvider
        val selectedModel = when {
            provider == AiProvider.ALL -> "all"
            conversation.selectedModel.isNotBlank() -> {
                val model = conversation.selectedModel
                if (provider == AiProvider.DEEPSEEK) deepSeekCanonicalModel(model) else model
            }
            else -> provider.defaultModel
        }
        val deepSeekReasoningEffort = normalizeDeepSeekReasoningEffort(
            provider,
            selectedModel,
            conversation.deepSeekReasoningEffort ?: deepSeekLegacyAliases[conversation.selectedModel],
        )
        conversation.copy(
            id = id,
            title = conversation.title.trim().ifEmpty { DEFAULT_NATIVE_CONVERSATION_TITLE },
            selectedModel = selectedModel,
            apiProcessingMode = provider.normalizeApiProcessingMode(conversation.apiProcessingMode),
            deepSeekReasoningEffort = deepSeekReasoningEffort,
            projectId = conversation.projectId.trim().ifEmpty { DEFAULT_PROJECT_ID },
            draftSourceAssetIds = conversation.draftSourceAssetIds
                .map(String::trim)
                .filter(String::isNotEmpty)
                .distinct(),
            starredMessageIds = if (conversation.starredMessageIds.isEmpty()) {
                conversation.starredMessageIds
            } else {
                val ids = conversation.messages.mapTo(HashSet()) { it.id }
                conversation.starredMessageIds.distinct().filter { it in ids }
            },
        ).let { normalizedConversation ->
            if (normalizedConversation.starNotes.isEmpty()) return@let normalizedConversation
            val starred = normalizedConversation.starredMessageIds.toSet()
            normalizedConversation.copy(
                starNotes = normalizedConversation.starNotes
                    .filterKeys { it in starred }
                    .mapValues { (_, note) -> normalizeNativeStarNote(note) }
                    .filterValues { it.isNotEmpty() },
            )
        }
    }
    if (retained.isEmpty()) return copy(activeConversationId = "", conversations = emptyList())
    val activeId = activeConversationId.takeIf { candidate ->
        retained.any { it.id == candidate }
    } ?: retained.maxByOrNull { it.updatedAtEpochMs }?.id.orEmpty()
    return copy(activeConversationId = activeId, conversations = retained)
}

fun NativeChatArchive.updateActiveConversation(
    transform: (NativeChatConversation) -> NativeChatConversation,
): NativeChatArchive {
    val active = activeConversation ?: return this
    val updated = transform(active)
    return copy(
        activeConversationId = updated.id,
        conversations = conversations.map { conversation ->
            if (conversation.id == active.id) updated else conversation
        },
    )
}

/** Another custom endpoint, another catalog: no conversation keeps the previous server's model name. */
fun NativeChatArchive.withCustomEndpointModel(model: String): NativeChatArchive = copy(
    conversations = conversations.map { conversation ->
        if (conversation.selectedProvider == AiProvider.CUSTOM && conversation.selectedModel != model) {
            conversation.copy(selectedModel = model)
        } else {
            conversation
        }
    },
)

object NativeChatArchiveCodec {
    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    fun encode(archive: NativeChatArchive): ByteArray =
        json.encodeToString(NativeChatArchive.serializer(), archive).encodeToByteArray()

    fun decode(bytes: ByteArray): NativeChatArchive? = runCatching {
        json.decodeFromString(
            NativeChatArchive.serializer(),
            bytes.decodeToString(throwOnInvalidSequence = true),
        ).normalized()
    }.getOrNull()
}
