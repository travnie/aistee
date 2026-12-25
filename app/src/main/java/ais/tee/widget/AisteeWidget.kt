package ais.tee.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.glance.Button
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.LocalSize
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.padding
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import ais.tee.R
import ais.tee.data.model.CHAT_ROLE_ASSISTANT
import ais.tee.data.model.CHAT_ROLE_USER
import ais.tee.data.model.NativeChatArchive
import ais.tee.data.model.NativeChatConversation
import ais.tee.data.model.NATIVE_CHAT_WELCOME_MESSAGE_ID
import ais.tee.data.model.messagesForCrossChatFeed
import ais.tee.data.preferences.AisteeWidgetMode
import ais.tee.data.preferences.AisteeWidgetPreferencesStore
import ais.tee.data.preferences.NativeChatStore
import ais.tee.navigation.AisteeQuickActionNavigation
import ais.tee.security.QuickPrivacyModeStore
import ais.tee.security.effectivePrivacySurfaceVisibility
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicReference

private const val MAX_WIDGET_ROWS = 8
private const val MAX_WIDGET_CONVERSATIONS = MAX_WIDGET_ROWS
private const val MAX_WIDGET_MESSAGES = MAX_WIDGET_ROWS
private const val MAX_WIDGET_MESSAGE_PREVIEW_CHARS = 180
// Outer padding, app title, quick actions, section title and their spacing consume most of a
// compact widget. Keep the first row budget conservative so "more rows" means actually visible
// rows rather than merely a longer scrollable LazyColumn viewport.
private const val WIDGET_HEIGHT_FOR_ONE_ROW_DP = 180f
private const val WIDGET_ROW_HEIGHT_STEP_DP = 56f

internal data class NativeChatWidgetConversation(
    val id: String,
    val title: String,
)

internal data class NativeChatWidgetMessage(
    val conversationId: String,
    val messageId: String,
    val conversationTitle: String,
    val sender: String,
    val text: String,
    val timestamp: Long,
)

internal data class NativeChatWidgetArchiveFingerprint(
    val recentConversations: List<NativeChatWidgetConversation>,
    val conversationDirectory: List<NativeChatWidgetConversation>,
    val latestMessages: List<NativeChatWidgetMessage>,
    val pinnedConversationMessages: List<NativeChatWidgetMessage>,
)

internal fun privacySafeWidgetConversationTitle(
    title: String,
    hiddenTitle: String,
    showConversationTitles: Boolean,
): String = if (showConversationTitles) title else hiddenTitle

internal fun privacySafeWidgetMessagePreview(
    text: String,
    hiddenText: String,
    showMessagePreviews: Boolean,
): String = if (showMessagePreviews) text else hiddenText

internal fun widgetRowLimitForHeightDp(heightDp: Float): Int {
    if (!heightDp.isFinite()) return 1
    val extraHeight = (heightDp - WIDGET_HEIGHT_FOR_ONE_ROW_DP).coerceAtLeast(0f)
    return (1 + (extraHeight / WIDGET_ROW_HEIGHT_STEP_DP).toInt())
        .coerceIn(1, MAX_WIDGET_ROWS)
}

internal fun recentNativeConversationsForWidget(
    archive: NativeChatArchive,
    limit: Int = MAX_WIDGET_CONVERSATIONS,
): List<NativeChatWidgetConversation> {
    if (limit <= 0) return emptyList()
    return archive.conversations
        .sortedWith(
            compareByDescending<ais.tee.data.model.NativeChatConversation> { it.updatedAtEpochMs }
                .thenByDescending { it.createdAtEpochMs }
                .thenBy { it.id }
        )
        .take(limit)
        .map { conversation ->
            NativeChatWidgetConversation(
                id = conversation.id,
                title = conversation.title,
            )
        }
}

internal fun latestNativeMessagesForWidget(
    archive: NativeChatArchive,
    limit: Int = MAX_WIDGET_MESSAGES,
): List<NativeChatWidgetMessage> {
    if (limit <= 0) return emptyList()
    val feedMessages = archive.messagesForCrossChatFeed()
    return archive.conversations
        .asSequence()
        .flatMap { conversation ->
            feedMessages[conversation.id].orEmpty().asSequence()
                .filter { message ->
                    (message.sender == CHAT_ROLE_USER || message.sender == CHAT_ROLE_ASSISTANT) &&
                        message.id != NATIVE_CHAT_WELCOME_MESSAGE_ID &&
                        !message.isError &&
                        !message.isPartial &&
                        !message.isSimulated &&
                        message.text.isNotBlank()
                }
                .map { message ->
                    NativeChatWidgetMessage(
                        conversationId = conversation.id,
                        messageId = message.id,
                        conversationTitle = conversation.title,
                        sender = message.sender,
                        text = message.text.trim().take(MAX_WIDGET_MESSAGE_PREVIEW_CHARS),
                        timestamp = message.timestamp,
                    )
                }
        }
        .sortedWith(
            compareByDescending<NativeChatWidgetMessage> { it.timestamp }
                .thenBy { it.conversationId }
                .thenBy { it.messageId }
        )
        .take(limit)
        .toList()
}

internal fun latestNativeMessageForConversationForWidget(
    conversation: NativeChatConversation,
): NativeChatWidgetMessage? =
    latestNativeMessagesForWidget(
        NativeChatArchive(
            activeConversationId = conversation.id,
            conversations = listOf(conversation),
        ),
        limit = 1,
    ).singleOrNull()

internal fun pinnedNativeConversationForWidget(
    archive: NativeChatArchive,
    conversationId: String?,
): NativeChatWidgetConversation? {
    val id = conversationId?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val conversation = archive.conversations.firstOrNull { it.id == id } ?: return null
    return NativeChatWidgetConversation(
        id = conversation.id,
        title = conversation.title,
    )
}

internal fun nativeChatWidgetArchiveFingerprint(
    archive: NativeChatArchive,
): NativeChatWidgetArchiveFingerprint =
    NativeChatWidgetArchiveFingerprint(
        recentConversations = recentNativeConversationsForWidget(archive),
        conversationDirectory = archive.conversations
            .map { conversation ->
                NativeChatWidgetConversation(
                    id = conversation.id,
                    title = conversation.title,
                )
            }
            .sortedBy { it.id },
        latestMessages = latestNativeMessagesForWidget(archive),
        pinnedConversationMessages = archive.conversations
            .asSequence()
            .flatMap { conversation ->
                latestNativeMessagesForWidget(
                    NativeChatArchive(
                        activeConversationId = conversation.id,
                        conversations = listOf(conversation),
                    )
                ).asSequence()
            }
            .sortedWith(
                compareBy<NativeChatWidgetMessage> { it.conversationId }
                    .thenByDescending { it.timestamp }
                    .thenBy { it.messageId }
            )
            .toList(),
    )

private data class NativeChatWidgetRow(
    val id: String,
    val conversationId: String,
    val label: String,
)

private fun widgetItemId(itemId: String): Long =
    itemId.hashCode().toLong() and Long.MAX_VALUE

internal object NativeChatWidgetUpdater {
    private val lastFingerprint = AtomicReference<NativeChatWidgetArchiveFingerprint?>(null)

    suspend fun onArchiveSaved(context: Context, archive: NativeChatArchive) {
        val fingerprint = nativeChatWidgetArchiveFingerprint(archive)
        if (lastFingerprint.get() == fingerprint) return
        AisteeWidget().updateAll(context.applicationContext)
        lastFingerprint.set(fingerprint)
    }
}

class AisteeWidget : GlanceAppWidget() {
    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val appWidgetId = GlanceAppWidgetManager(context).getAppWidgetId(id)
        val (archive, preferences, quickPrivacyEnabled) = withContext(Dispatchers.IO) {
            val loadedArchive = NativeChatStore(context.noBackupFilesDir).load() ?: NativeChatArchive()
            val widgetPreferences = AisteeWidgetPreferencesStore(context).load(appWidgetId)
            val quickPrivacy = QuickPrivacyModeStore.get(context).enabled.value
            Triple(loadedArchive, widgetPreferences, quickPrivacy)
        }
        val privacyVisibility = effectivePrivacySurfaceVisibility(
            showConversationTitles = preferences.showConversationTitles,
            showMessagePreviews = preferences.showMessagePreviews,
            quickPrivacyEnabled = quickPrivacyEnabled,
        )

        val pinnedConversation = if (preferences.mode == AisteeWidgetMode.PINNED_CHAT) {
            pinnedNativeConversationForWidget(archive, preferences.pinnedConversationId)
        } else {
            null
        }
        val rows = when (preferences.mode) {
            AisteeWidgetMode.RECENT_CHATS -> {
                val conversationsById = archive.conversations.associateBy { it.id }
                recentNativeConversationsForWidget(archive).mapIndexed { index, conversation ->
                    val title = privacySafeWidgetConversationTitle(
                        title = conversation.title,
                        hiddenTitle = context.getString(R.string.widget_recent_chat_hidden, index + 1),
                        showConversationTitles = privacyVisibility.showConversationTitles,
                    )
                    val latestMessage =
                        if (privacyVisibility.showMessagePreviews) {
                            conversationsById[conversation.id]
                                ?.let(::latestNativeMessageForConversationForWidget)
                        } else {
                            null
                        }
                    NativeChatWidgetRow(
                        id = conversation.id,
                        conversationId = conversation.id,
                        label = latestMessage?.let { message ->
                            context.getString(
                                R.string.widget_message_with_conversation,
                                title,
                                message.text,
                            )
                        } ?: title,
                    )
                }
            }
            AisteeWidgetMode.MESSAGES ->
                latestNativeMessagesForWidget(archive).map { message ->
                    val hiddenMessage = when (message.sender) {
                        CHAT_ROLE_USER -> context.getString(R.string.widget_user_message)
                        else -> context.getString(R.string.widget_assistant_message)
                    }
                    val preview = privacySafeWidgetMessagePreview(
                        text = message.text,
                        hiddenText = hiddenMessage,
                        showMessagePreviews = privacyVisibility.showMessagePreviews,
                    )
                    val label =
                        if (privacyVisibility.showConversationTitles) {
                            context.getString(
                                R.string.widget_message_with_conversation,
                                message.conversationTitle,
                                preview,
                            )
                        } else {
                            preview
                        }
                    NativeChatWidgetRow(
                        id = "${message.conversationId}:${message.messageId}",
                        conversationId = message.conversationId,
                        label = label,
                    )
                }
            AisteeWidgetMode.PINNED_CHAT -> pinnedConversation?.let { conversation ->
                val messages = archive.conversations
                    .firstOrNull { it.id == conversation.id }
                    ?.let { pinned ->
                        latestNativeMessagesForWidget(
                            NativeChatArchive(
                                activeConversationId = pinned.id,
                                conversations = listOf(pinned),
                            )
                        )
                    }
                    .orEmpty()
                if (messages.isEmpty()) {
                    listOf(
                        NativeChatWidgetRow(
                            id = conversation.id,
                            conversationId = conversation.id,
                            label = context.getString(R.string.widget_no_messages),
                        )
                    )
                } else {
                    messages.map { message ->
                        val hiddenMessage = when (message.sender) {
                            CHAT_ROLE_USER -> context.getString(R.string.widget_user_message)
                            else -> context.getString(R.string.widget_assistant_message)
                        }
                        NativeChatWidgetRow(
                            id = "${message.conversationId}:${message.messageId}",
                            conversationId = message.conversationId,
                            label = privacySafeWidgetMessagePreview(
                                text = message.text,
                                hiddenText = hiddenMessage,
                                showMessagePreviews = privacyVisibility.showMessagePreviews,
                            ),
                        )
                    }
                }
            }.orEmpty()
        }
        val sectionTitle = when (preferences.mode) {
            AisteeWidgetMode.RECENT_CHATS -> context.getString(R.string.widget_recent_chats)
            AisteeWidgetMode.MESSAGES -> context.getString(R.string.widget_messages)
            AisteeWidgetMode.PINNED_CHAT -> pinnedConversation?.let { conversation ->
                privacySafeWidgetConversationTitle(
                    title = conversation.title,
                    hiddenTitle = context.getString(R.string.widget_pinned_chat),
                    showConversationTitles = privacyVisibility.showConversationTitles,
                )
            } ?: context.getString(R.string.widget_pinned_chat)
        }
        val emptyText = when (preferences.mode) {
            AisteeWidgetMode.RECENT_CHATS -> context.getString(R.string.widget_no_recent_chats)
            AisteeWidgetMode.MESSAGES -> context.getString(R.string.widget_no_messages)
            AisteeWidgetMode.PINNED_CHAT -> context.getString(R.string.widget_pinned_chat_unavailable)
        }

        provideContent {
            WidgetContent(
                context = context,
                sectionTitle = sectionTitle,
                emptyText = emptyText,
                rows = rows,
            )
        }
    }

    @Composable
    private fun WidgetContent(
        context: Context,
        sectionTitle: String,
        emptyText: String,
        rows: List<NativeChatWidgetRow>,
    ) {
        val visibleRows = rows.take(widgetRowLimitForHeightDp(LocalSize.current.height.value))

        // Glance text is black by default and the widget sits on the wallpaper.
        val textStyle = TextStyle(color = GlanceTheme.colors.onSurface)
        Column(
            modifier = GlanceModifier
                .fillMaxSize()
                .appWidgetBackground()
                .background(GlanceTheme.colors.widgetBackground)
                .cornerRadius(16.dp)
                .padding(12.dp),
            verticalAlignment = Alignment.Top,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("Aistee", style = textStyle)
            Row(
                modifier = GlanceModifier.fillMaxWidth().padding(top = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                WidgetButton(context, "Web AI", AisteeQuickActionNavigation.DESTINATION_WEB_AI)
                WidgetButton(context, "Compare", AisteeQuickActionNavigation.DESTINATION_COMPARE)
                WidgetButton(context, "Studio", AisteeQuickActionNavigation.DESTINATION_STUDIO)
            }
            Text(
                text = sectionTitle,
                style = textStyle,
                modifier = GlanceModifier.fillMaxWidth().padding(top = 8.dp),
            )
            if (visibleRows.isEmpty()) {
                Text(
                    text = emptyText,
                    style = textStyle,
                    modifier = GlanceModifier.fillMaxWidth().padding(top = 4.dp),
                )
            } else {
                LazyColumn(
                    modifier = GlanceModifier.fillMaxWidth().padding(top = 4.dp),
                ) {
                    items(
                        items = visibleRows,
                        itemId = { row -> widgetItemId(row.id) },
                    ) { row ->
                        Button(
                            text = row.label,
                            onClick = actionStartActivity(
                                AisteeQuickActionNavigation.nativeConversationLaunchIntent(
                                    context,
                                    row.conversationId,
                                )
                            ),
                            modifier = GlanceModifier.fillMaxWidth().padding(top = 2.dp),
                            maxLines = 2,
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun WidgetButton(context: Context, label: String, destination: String) {
        Button(
            text = label,
            onClick = actionStartActivity(AisteeQuickActionNavigation.launchIntent(context, destination)),
        )
    }
}

class AisteeWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = AisteeWidget()

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        val preferences = AisteeWidgetPreferencesStore(context)
        appWidgetIds.forEach(preferences::remove)
    }
}
