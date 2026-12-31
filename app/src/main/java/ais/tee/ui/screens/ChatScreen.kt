package ais.tee.ui.screens

import ais.tee.R
import ais.tee.data.document.MarkdownDocumentFileAccess
import ais.tee.data.document.MarkdownTable
import ais.tee.data.document.MarkdownWorkspaceRecoveryStore
import ais.tee.data.model.AiProvider
import ais.tee.data.model.brandMark
import ais.tee.data.model.modelBrandMark
import ais.tee.ui.components.AiBrandIcon
import ais.tee.data.model.WebAiService
import ais.tee.data.model.CHAT_ROLE_USER
import ais.tee.data.model.CapabilityDecision
import ais.tee.data.model.MAX_NATIVE_STAR_NOTE_CHARS
import ais.tee.data.model.ModelChatMessage
import ais.tee.data.model.openAiCitationLinks
import ais.tee.data.model.NATIVE_CHAT_WELCOME_MESSAGE_ID
import ais.tee.data.model.NativeChatConversation
import ais.tee.data.model.NativeChatTimelineMarker
import ais.tee.data.model.ProjectLibraryArchive
import ais.tee.data.model.ProjectLibraryAsset
import ais.tee.data.model.canBeStarred
import ais.tee.data.model.canCiteInClaude
import ais.tee.data.model.canInsertIntoDraft
import ais.tee.data.model.canStartNativeChatFork
import ais.tee.data.model.clipNativeStarNote
import ais.tee.data.model.customEndpointBaseUrlFromInput
import ais.tee.data.model.deepSeekReasoningEfforts
import ais.tee.data.model.deepSeekSupportsReasoningEffort
import ais.tee.data.model.isCompletedAssistantResponse
import ais.tee.data.model.nativeChatTimeline
import ais.tee.data.model.quoteIntoNativeChatDraft
import ais.tee.data.model.renderChatMarkdown
import ais.tee.data.model.spreadTimelineOffsets
import ais.tee.data.model.starredMessages
import ais.tee.data.model.ApiProcessingMode
import ais.tee.data.model.supportedApiProcessingModes
import ais.tee.data.model.supportsOpenAiFlex
import ais.tee.data.model.requiresOpenAiFlexModeChange
import ais.tee.data.model.thinNativeChatTimeline
import ais.tee.data.preferences.AssistantHandoffPreferencesStore
import ais.tee.data.preferences.WebChatDraftStore
import ais.tee.data.skills.ActiveSkillCardActivity
import ais.tee.data.skills.ActiveSkillToolPerformer
import ais.tee.notifications.NativeChatNotificationPreferences
import ais.tee.notifications.NativeChatNotificationPreferencesStore
import ais.tee.notifications.NativeChatNotificationPublisher
import ais.tee.notifications.NativeChatNotificationSettingsDialog
import ais.tee.share.copyPlainTextToClipboard
import ais.tee.ui.theme.*
import ais.tee.ui.viewmodel.AssistantHandoffDraft
import ais.tee.ui.viewmodel.ExternalMarkdownOpenResult
import ais.tee.ui.viewmodel.MarkdownWorkspaceOrigin
import ais.tee.ui.viewmodel.MarkdownWorkspaceViewModel
import ais.tee.ui.viewmodel.NavigationTab
import ais.tee.ui.viewmodel.StudioUiState
import ais.tee.ui.viewmodel.StudioViewModel
import ais.tee.ui.viewmodel.nativeMcpChatEligible
import ais.tee.ui.viewmodel.openAiWebSearchEligible
import ais.tee.ui.viewmodel.claudeDocumentCitationsEligible
import android.Manifest
import android.content.ActivityNotFoundException
import android.widget.Toast
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.CallSplit
import androidx.compose.material.icons.automirrored.outlined.MenuOpen
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.material3.adaptive.layout.AnimatedPane
import androidx.compose.material3.adaptive.layout.calculatePaneScaffoldDirective
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldRole
import androidx.compose.material3.adaptive.layout.PaneAdaptedValue
import androidx.compose.material3.adaptive.layout.ThreePaneScaffoldDestinationItem
import androidx.compose.material3.adaptive.navigation.NavigableListDetailPaneScaffold
import androidx.compose.material3.adaptive.navigation.rememberListDetailPaneScaffoldNavigator
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.sensitiveContent
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val CHAT_MARKDOWN_EXPORT_NAME = "aistee-chat.md"
private const val MAX_CHAT_PROMPT_IMPORT_CHARS = 128 * 1024

private data class PendingMarkdownAsset(
    val text: String,
    val displayName: String,
    val sourceDescription: String,
    val origin: MarkdownWorkspaceOrigin? = null,
    val markDirty: Boolean = true,
)

internal fun canOpenResponseAsMarkdown(
    message: ModelChatMessage,
    isPreparingChatMarkdown: Boolean,
    isWorkspaceBusy: Boolean,
): Boolean =
    !isPreparingChatMarkdown &&
        !isWorkspaceBusy &&
        message.isCompletedAssistantResponse()

internal fun shouldAutoScrollChat(
    previousMessageCount: Int,
    lastVisibleItemIndex: Int,
): Boolean = previousMessageCount <= 0 || lastVisibleItemIndex >= previousMessageCount - 2

internal fun shouldShowJumpToLatest(
    totalItemCount: Int,
    lastVisibleItemIndex: Int,
): Boolean = totalItemCount > 0 && lastVisibleItemIndex < totalItemCount - 2

internal fun chatMessageContentType(message: ModelChatMessage): String = when {
    message.sender == CHAT_ROLE_USER -> "user"
    message.isError -> "error"
    else -> "assistant"
}

/**
 * Completed assistant answers and the built-in welcome message render Markdown; streaming, error
 * and user text stay plain. The welcome belongs to no single provider, so it is not a "completed
 * response" and must not become one: history replay relies on that.
 */
internal fun shouldRenderChatMarkdown(message: ModelChatMessage): Boolean =
    message.id == NATIVE_CHAT_WELCOME_MESSAGE_ID || message.isCompletedAssistantResponse()

internal fun chatBubbleMaxWidth(containerWidth: Dp): Dp =
    (containerWidth - 32.dp).coerceIn(340.dp, 640.dp)

private fun CapabilityDecision.toolReceiptLabel(): String = when (this) {
    CapabilityDecision.ALLOW -> "Allowed"
    CapabilityDecision.DENY -> "Denied"
    CapabilityDecision.ASK -> "Permission required"
    CapabilityDecision.REQUIRES_USER_INTERACTION -> "User approval"
}

@OptIn(ExperimentalMaterial3AdaptiveApi::class)
internal fun nativeChatInitialDestinationHistory(
    activeConversationId: String,
): List<ThreePaneScaffoldDestinationItem<String>> = buildList {
    add(ThreePaneScaffoldDestinationItem(ListDetailPaneScaffoldRole.List))
    activeConversationId.takeIf(String::isNotBlank)?.let { conversationId ->
        add(
            ThreePaneScaffoldDestinationItem(
                pane = ListDetailPaneScaffoldRole.Detail,
                contentKey = conversationId,
            ),
        )
    }
}

private val COMPACT_CHAT_HEIGHT = 480.dp

@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
fun ChatScreen(
    viewModel: StudioViewModel,
    uiState: StudioUiState,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        // The keyboard pads the composer, not this box, so controls do not flicker while typing.
        NativeChatWorkspace(viewModel, uiState, maxWidth, compactHeight = maxHeight < COMPACT_CHAT_HEIGHT)
    }
}

@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
private fun NativeChatWorkspace(
    viewModel: StudioViewModel,
    uiState: StudioUiState,
    width: Dp,
    compactHeight: Boolean,
) {
    val navigationScope = rememberCoroutineScope()
    val activeConversationId = uiState.nativeChat.activeConversationId
    val projectId = uiState.nativeChat.activeConversation?.projectId
    val archive = uiState.projectLibrary
    val project = archive.projects.firstOrNull { it.id == projectId }
        ?.takeIf { uiState.isNativeConversationStoreReady && uiState.isProjectLibraryReady &&
            !uiState.isActiveConversationIncognito }
    var requested by rememberSaveable { mutableStateOf(NativeWorkspaceMode.Conversations) }
    val directive = calculatePaneScaffoldDirective(currentWindowAdaptiveInfoV2())
    val layout = nativeWorkspaceLayout(
        width, directive.maxHorizontalPartitions,
        folded = directive.excludedBounds.isNotEmpty() || directive.maxVerticalPartitions > 1,
        requested = requested, libraryAvailable = project != null,
    )
    val library = remember(activeConversationId, projectId, requested) { NativeLibraryPaneState() }
    val search = remember { mutableStateOf("") }
    val historyScroll = rememberLazyListState()
    fun restoreConversationList() { requested = NativeWorkspaceMode.Conversations }
    LaunchedEffect(uiState.isActiveConversationIncognito) {
        if (uiState.isActiveConversationIncognito && requested == NativeWorkspaceMode.Library) restoreConversationList()
    }
    val libraryPane: @Composable () -> Unit = {
        if (project != null && layout.showsLibrary) NativeProjectLibraryPane(
            state = library,
            project = project,
            assets = archive.assets,
            canInsert = !uiState.isChatGenerating && uiState.pendingChatContextWarning == null,
            onLoad = viewModel::loadProjectLibraryAssetWithMetadata,
            onInsert = { asset -> viewModel.insertReviewedAsset(asset, activeConversationId) },
            onManage = viewModel::openProjectLibrary,
            onClose = ::restoreConversationList,
        )
    }
    val initialDestinationHistory = remember(activeConversationId) {
        nativeChatInitialDestinationHistory(activeConversationId)
    }
    // The Library is a supporting pane, never a compact destination in the back stack.
    val navigator = rememberListDetailPaneScaffoldNavigator<String>(
        scaffoldDirective = directive.copy(
            maxHorizontalPartitions = layout.partitions,
            defaultPanePreferredWidth = if (layout.wide) 336.dp else directive.defaultPanePreferredWidth,
        ),
        initialDestinationHistory = initialDestinationHistory,
    )
    // A directive change recomputes scaffoldValue, but Adaptive 1.3 keeps the previous
    // transition target until a navigation operation. Seek to the current (0% back) state
    // without adding a fake destination or replacing the detail composition and its IME.
    LaunchedEffect(layout.partitions) {
        if (navigator.scaffoldState.targetState != navigator.scaffoldValue) navigator.seekBack(fraction = 0f)
    }
    // Compact list hides the chat without changing tab or conversation; DeepCode reads end there.
    val chatHidden = navigator.scaffoldValue[ListDetailPaneScaffoldRole.Detail] == PaneAdaptedValue.Hidden
    LaunchedEffect(chatHidden) {
        if (chatHidden) viewModel.revokeDeepCodeLibraryGeneration()
    }
    val conversations = remember(uiState.nativeChat.conversations) {
        uiState.nativeChat.conversations.sortedByDescending { it.updatedAtEpochMs }
    }
    val projectNames = remember(archive.projects) {
        archive.projects.associate { it.id to it.name }
    }
    val navigationRequest = uiState.nativeChatNavigationRequest

    LaunchedEffect(navigationRequest?.id) {
        val request = navigationRequest ?: return@LaunchedEffect
        navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, request.conversationId)
        viewModel.consumeNativeConversationNavigationRequest(request.id)
    }

    fun showConversation(conversationId: String) {
        viewModel.switchNativeConversation(conversationId)
        navigationScope.launch {
            navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, conversationId)
        }
    }

    fun showWorkspace(mode: NativeWorkspaceMode) {
        navigationScope.launch {
            // A phone can be on the list when it unfolds. Selecting a chat workspace
            // makes the active detail the destination to retain on the next fold.
            if (navigator.currentDestination?.pane != ListDetailPaneScaffoldRole.Detail) {
                navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, activeConversationId)
            }
            requested = mode
        }
    }

    fun createConversation() {
        viewModel.newNativeConversation()
        val conversationId = viewModel.uiState.value.nativeChat.activeConversationId
        if (conversationId.isNotBlank()) {
            navigationScope.launch {
                navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, conversationId)
            }
        }
    }

    fun createIncognitoConversation() {
        viewModel.newIncognitoConversation()
        val conversationId = viewModel.uiState.value.nativeChat.activeConversationId
        if (conversationId.isNotBlank()) {
            navigationScope.launch {
                navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, conversationId)
            }
        }
    }

    fun deleteConversation(conversationId: String) {
        val keepDetailVisible =
            navigator.currentDestination?.pane == ListDetailPaneScaffoldRole.Detail
        viewModel.deleteNativeConversation(conversationId)
        if (keepDetailVisible) {
            val nextConversationId = viewModel.uiState.value.nativeChat.activeConversationId
            if (nextConversationId.isNotBlank()) {
                navigationScope.launch {
                    navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, nextConversationId)
                }
            }
        }
    }

    NavigableListDetailPaneScaffold(
        navigator = navigator,
        modifier = Modifier.fillMaxSize(),
        listPane = {
            AnimatedPane {
                if (layout.showsLibrary && layout.partitions == 2) libraryPane()
                else NativeConversationsPane(
                    conversations = conversations,
                    activeConversationId = activeConversationId,
                    incognitoConversationId = uiState.incognitoConversationId,
                    onNew = ::createConversation,
                    onNewIncognito = ::createIncognitoConversation,
                    onSelect = ::showConversation,
                    onDelete = ::deleteConversation,
                    search = search,
                    listState = historyScroll,
                    projectNames = projectNames,
                    showProjectNames = layout.wide,
                    onToggleLibrary = if (layout.wide && project != null) ({
                        if (layout.showsLibrary) restoreConversationList() else showWorkspace(NativeWorkspaceMode.Library)
                    }) else null,
                    libraryVisible = layout.showsLibrary,
                )
            }
        },
        extraPane = if (layout.partitions == 3) ({ AnimatedPane { libraryPane() } }) else null,
        detailPane = {
            AnimatedPane {
                NativeChatDetailPane(
                    viewModel = viewModel,
                    uiState = uiState,
                    showFocusAction = layout.showsConversations,
                    compactHeight = compactHeight,
                    onOpenConversations = {
                        when {
                            !layout.wide -> navigationScope.launch {
                                restoreConversationList()
                                navigator.navigateTo(ListDetailPaneScaffoldRole.List)
                            }
                            layout.showsConversations -> showWorkspace(NativeWorkspaceMode.Focus)
                            else -> restoreConversationList()
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        },
    )
    // Compact back remains owned by the adaptive navigator. Cancelled gestures leave the
    // supporting pane and any open preview in place.
    PredictiveBackHandler(enabled = layout.mode != NativeWorkspaceMode.Conversations) { progress ->
        progress.collect {}
        if (layout.showsLibrary && library.selected != null) library.selected = null
        else restoreConversationList()
    }
}

private suspend fun StudioViewModel.insertReviewedAsset(asset: ProjectLibraryAsset, conversationId: String): Boolean {
    val inserted = insertProjectLibraryAssetIntoDraft(asset, MAX_CHAT_PROMPT_IMPORT_CHARS, conversationId)
    showSnackbar(if (inserted) "Inserted into your prompt. Nothing is sent until you tap Send."
        else "Could not insert this file. Check its size, version and current draft.")
    return inserted
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
// skipcq: KT-R1006 - Existing screen composition complexity is outside this targeted export change.
private fun NativeChatDetailPane(
    viewModel: StudioViewModel,
    uiState: StudioUiState,
    onOpenConversations: () -> Unit,
    showFocusAction: Boolean,
    compactHeight: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val markdownWorkspaceViewModel: MarkdownWorkspaceViewModel = viewModel()
    val markdownUiState by markdownWorkspaceViewModel.uiState.collectAsStateWithLifecycle()
    val recoveryStore = remember(context.applicationContext) {
        MarkdownWorkspaceRecoveryStore(context.noBackupFilesDir)
    }
    val promptInput = uiState.nativeChatDraft
    // Tracks the caret for the user's own edits; when the draft changes elsewhere (a quote, an
    // imported draft, another chat), the caret moves to the end so typing continues below it.
    // Keyed by chat so switching to a chat with an identical draft does not inherit the caret.
    var composerEdit by remember(uiState.nativeChat.activeConversation?.id) { mutableStateOf(TextFieldValue()) }
    val composerValue = if (composerEdit.text == promptInput) {
        composerEdit
    } else {
        TextFieldValue(promptInput, TextRange(promptInput.length))
    }
    var showModelMenu by remember { mutableStateOf(false) }
    var showApiModeMenu by remember { mutableStateOf(false) }
    var showDeepSeekEffortMenu by remember { mutableStateOf(false) }
    var showChatActionsMenu by remember { mutableStateOf(false) }
    // Short screens would leave the message list no height with every control row shown.
    var revealModelControls by rememberSaveable { mutableStateOf(false) }
    val showModelControls = !compactHeight || revealModelControls
    // The ChatGPT plan picker refreshes its accounts when shown; keep that while it is collapsed.
    val usesPlanRoute = uiState.selectedChatProvider == AiProvider.CHATGPT ||
        (uiState.selectedChatProvider == AiProvider.ALL && uiState.chatGptPlanClientId != null)
    if (!showModelControls && usesPlanRoute) {
        LaunchedEffect(Unit) { viewModel.refreshChatGptPlanAccounts() }
    }
    val notificationPreferencesStore = remember(context.applicationContext) {
        NativeChatNotificationPreferencesStore(context.applicationContext)
    }
    var notificationPreferences by remember {
        mutableStateOf(notificationPreferencesStore.load())
    }
    var showNotificationSettings by remember { mutableStateOf(false) }
    var pendingNotificationPreferences by remember {
        mutableStateOf<NativeChatNotificationPreferences?>(null)
    }
    val notificationsDisabledMessage = stringResource(R.string.notification_system_disabled)
    val notificationPermissionDeniedMessage = stringResource(R.string.notification_permission_denied)
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val pending = pendingNotificationPreferences ?: return@rememberLauncherForActivityResult
        val saved = if (granted) pending else pending.copy(enabled = false)
        notificationPreferencesStore.save(saved)
        notificationPreferences = saved
        pendingNotificationPreferences = null
        if (granted) {
            NativeChatNotificationPublisher.ensureChannel(context)
            if (!NativeChatNotificationPublisher.systemNotificationsAllowed(context)) {
                viewModel.showSnackbar(notificationsDisabledMessage)
            }
        } else {
            viewModel.showSnackbar(notificationPermissionDeniedMessage)
        }
    }
    var pendingMarkdownAsset by remember { mutableStateOf<PendingMarkdownAsset?>(null) }
    var pendingMarkdownPromptReplacement by remember { mutableStateOf<String?>(null) }
    var isPreparingChatMarkdown by remember { mutableStateOf(false) }
    var showProjectLibrary by remember { mutableStateOf(false) }
    var claudeDocumentAsset by remember(
        uiState.nativeChat.activeConversationId, uiState.selectedChatProvider, uiState.selectedChatModel,
    ) { mutableStateOf<ProjectLibraryAsset?>(null) }
    val isChatOnline = if (showProjectLibrary || claudeDocumentAsset != null) {
        viewModel.isChatOnline.collectAsStateWithLifecycle().value
    } else false
    val projectLibraryRequestId = uiState.projectLibraryRequestId
    LaunchedEffect(projectLibraryRequestId) {
        if (projectLibraryRequestId > 0L) {
            showProjectLibrary = true
            viewModel.consumeProjectLibraryRequest(projectLibraryRequestId)
        }
    }
    var viewingTable by remember { mutableStateOf<MarkdownTable?>(null) }
    // Keyed by chat so a quote can never land in a different conversation's draft.
    var selectingMessage by remember(uiState.nativeChat.activeConversation?.id) { mutableStateOf<ModelChatMessage?>(null) }
    // Held by the ViewModel, in memory only: the task may come from an incognito chat.
    val handoffChatId = uiState.nativeChat.activeConversation?.id
    fun setHandoff(text: String?) {
        viewModel.setAssistantHandoff(text?.let { AssistantHandoffDraft(handoffChatId, it) })
    }
    var showStarredMessages by remember { mutableStateOf(false) }
    var editingStarNoteId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingCsvExport by remember { mutableStateOf<String?>(null) }

    val csvExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv"),
    ) { uri ->
        val csv = pendingCsvExport
        pendingCsvExport = null
        if (uri != null && csv != null) {
            scope.launch {
                val exported = runCatching {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri, "wt")?.use { output ->
                            output.write(csv.encodeToByteArray())
                        } != null
                    }
                }.getOrDefault(false)
                viewModel.showSnackbar(if (exported) "Exported table as CSV." else "Could not export CSV.")
            }
        }
    }

    val chatMarkdownImportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val imported = runCatching {
                    withContext(Dispatchers.IO) {
                        MarkdownDocumentFileAccess.import(context, uri)
                    }
                }.getOrNull()
                when {
                    imported == null -> viewModel.showSnackbar("Could not read the selected Markdown file.")
                    viewModel.importNativeChatMarkdown(imported.document.text) -> {
                        viewModel.showSnackbar("Imported Aistee chat Markdown into a new conversation.")
                    }
                    else -> viewModel.showSnackbar("This file is not a canonical Aistee chat Markdown export.")
                }
            }
        }
    }

    SideEffect {
        markdownWorkspaceViewModel.attachRecoveryStore(recoveryStore)
        markdownWorkspaceViewModel.attachLifecycle(lifecycleOwner)
    }

    fun openMarkdownAsset(asset: PendingMarkdownAsset, allowDiscardDirty: Boolean) {
        when (
            markdownWorkspaceViewModel.openExternalText(
                text = asset.text,
                displayName = asset.displayName,
                allowDiscardDirty = allowDiscardDirty,
                origin = asset.origin,
                markDirty = asset.markDirty,
            )
        ) {
            ExternalMarkdownOpenResult.OPENED -> {
                pendingMarkdownAsset = null
                viewModel.selectTab(NavigationTab.YAML)
            }
            ExternalMarkdownOpenResult.NEEDS_DISCARD -> pendingMarkdownAsset = asset
            ExternalMarkdownOpenResult.BUSY -> viewModel.showSnackbar(
                "Markdown workspace is still restoring or busy. Try again when it is ready.",
            )
            ExternalMarkdownOpenResult.TOO_LARGE -> viewModel.showSnackbar(
                "Markdown asset is larger than the 8 MiB workspace limit.",
            )
        }
    }

    fun applyNotificationPreferences(next: NativeChatNotificationPreferences) {
        showNotificationSettings = false
        if (!next.enabled) {
            notificationPreferencesStore.save(next)
            notificationPreferences = next
            NativeChatNotificationPublisher.cancelConversations(
                context,
                uiState.nativeChat.conversations.map { it.id },
            )
            return
        }

        NativeChatNotificationPublisher.ensureChannel(context)
        val needsRuntimePermission =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS,
                ) != PackageManager.PERMISSION_GRANTED
        if (needsRuntimePermission) {
            pendingNotificationPreferences = next
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            notificationPreferencesStore.save(next)
            notificationPreferences = next
            if (!NativeChatNotificationPublisher.systemNotificationsAllowed(context)) {
                viewModel.showSnackbar(notificationsDisabledMessage)
            }
        }
    }

    fun useMarkdownDraftAsPrompt() {
        val markdown = markdownUiState.text
        if (markdown.isBlank()) return
        if (markdown.length > MAX_CHAT_PROMPT_IMPORT_CHARS) {
            viewModel.showSnackbar(
                "Markdown draft is too large to place directly in the chat composer. Keep it as a local asset or use a smaller prompt.",
            )
            return
        }
        if (promptInput.isNotBlank() && promptInput != markdown) {
            pendingMarkdownPromptReplacement = markdown
        } else {
            viewModel.updateNativeConversationDraft(markdown)
        }
    }

    val isIncognito = uiState.isActiveConversationIncognito
    val canBranchNativeChat =
        !isIncognito && !uiState.isChatGenerating && uiState.isNativeConversationStoreReady
    val starredMessageIds = uiState.nativeChat.activeConversation?.starredMessageIds.orEmpty().toSet()
    val starredMessages = uiState.nativeChat.activeConversation?.starredMessages.orEmpty()
    val starredIdList = uiState.nativeChat.activeConversation?.starredMessageIds.orEmpty()
    val starNotes = uiState.nativeChat.activeConversation?.starNotes.orEmpty()
    // Streaming only appends text to the newest reply in place, which never changes marker positions
    // or user-turn previews, so key on list shape instead of the text-bearing message list.
    val timelineMessages = uiState.chatMessages
    val timelineMarkers = remember(
        uiState.nativeChat.activeConversation?.id,
        timelineMessages.size,
        timelineMessages.lastOrNull()?.id,
        starredIdList,
    ) {
        nativeChatTimeline(timelineMessages, starredIdList)
    }
    val timelineUserTurns = remember(timelineMarkers) {
        timelineMessages.count { it.sender == CHAT_ROLE_USER }
    }
    val canOpenChatAsMarkdown =
        !isIncognito &&
            !uiState.isChatGenerating &&
            !isPreparingChatMarkdown &&
            uiState.chatMessages.any { it.sender == CHAT_ROLE_USER }

    val samplePrompts = listOf(
        "Compare how you analyze edge cases in code",
        "Explain async coroutines in Kotlin vs threads",
        "Critique my tech architecture proposal",
        "Summarize the key design principles of .ai profiles",
    )

    var previousMessageCount by remember { mutableIntStateOf(0) }
    var previousConversationId by remember { mutableStateOf<String?>(null) }
    val activeConversationId = uiState.nativeChat.activeConversationId
    val showJumpToLatest by remember {
        derivedStateOf {
            val layoutInfo = listState.layoutInfo
            shouldShowJumpToLatest(
                totalItemCount = layoutInfo.totalItemsCount,
                lastVisibleItemIndex = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1,
            )
        }
    }

    // Follow new messages only while the user is already at (or very near) the latest turn.
    LaunchedEffect(activeConversationId, uiState.chatMessages.size, uiState.isChatGenerating) {
        val currentMessageCount = uiState.chatMessages.size
        val lastVisibleItemIndex = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
        val conversationChanged = previousConversationId != activeConversationId
        val shouldFollow = conversationChanged || shouldAutoScrollChat(
            previousMessageCount = previousMessageCount,
            lastVisibleItemIndex = lastVisibleItemIndex,
        )
        previousConversationId = activeConversationId
        previousMessageCount = currentMessageCount
        if (shouldFollow && currentMessageCount > 0) {
            listState.animateScrollToItem(currentMessageCount - 1)
        }
    }

    fun openLibrarySource(asset: ProjectLibraryAsset) {
        scope.launch {
            val loaded = viewModel.loadProjectLibraryAssetWithMetadata(asset.id)
            if (loaded == null) {
                viewModel.showSnackbar("Library source is no longer available.")
            } else {
                openMarkdownAsset(
                    PendingMarkdownAsset(
                        text = loaded.text,
                        displayName = loaded.metadata.title,
                        sourceDescription = "Project Library (current version)",
                        origin = MarkdownWorkspaceOrigin.ProjectLibrary(
                            assetId = loaded.metadata.id,
                            revision = loaded.metadata.revision,
                        ),
                        markDirty = false,
                    ),
                    allowDiscardDirty = false,
                )
                showProjectLibrary = false
            }
        }
    }

    if (showProjectLibrary) {
        ProjectLibraryDialog(
            archive = uiState.projectLibrary,
            activeProjectId = uiState.nativeChat.activeConversation?.projectId,
            onSelectProject = { projectId ->
                if (!viewModel.moveActiveConversationToProject(projectId)) {
                    viewModel.showSnackbar("Could not move this conversation to that project.")
                }
            },
            onCreateProject = { name ->
                scope.launch {
                    if (!viewModel.createProject(name)) {
                        viewModel.showSnackbar("Could not create project.")
                    }
                }
            },
            onOpenAsset = ::openLibrarySource,
            onInsertAsset = if (
                uiState.nativeChat.activeConversation != null && uiState.isNativeConversationStoreReady &&
                !uiState.isChatGenerating && uiState.pendingChatContextWarning == null
            ) {
                { asset ->
                    scope.launch {
                        if (viewModel.insertReviewedAsset(asset, uiState.nativeChat.activeConversationId)) showProjectLibrary = false
                    }
                }
            } else {
                null
            },
            onAskClaude = if (claudeDocumentCitationsEligible(uiState, promptInput, isChatOnline)) {
                { asset ->
                    claudeDocumentAsset = asset
                    showProjectLibrary = false
                }
            } else null,
            onDeleteAsset = { asset ->
                scope.launch {
                    if (!viewModel.deleteProjectLibraryAsset(asset.id)) {
                        viewModel.showSnackbar("Could not delete Library asset.")
                    }
                }
            },
            onDismiss = { showProjectLibrary = false },
        )
    }

    claudeDocumentAsset?.let { asset ->
        ClaudeDocumentConfirmationDialog(
            title = asset.title,
            model = uiState.selectedChatModel,
            question = promptInput.trim(),
            canSend = claudeDocumentCitationsEligible(uiState, promptInput, isChatOnline, asset),
            onSend = {
                if (viewModel.sendClaudeDocumentMessage(promptInput, asset)) claudeDocumentAsset = null
            },
            onDismiss = { claudeDocumentAsset = null },
        )
    }

    if (showStarredMessages) {
        StarredMessagesDialog(
            messages = starredMessages,
            notes = starNotes,
            onEditNote = { message -> editingStarNoteId = message.id },
            onJump = { message ->
                showStarredMessages = false
                val index = uiState.chatMessages.indexOfFirst { it.id == message.id }
                if (index >= 0) scope.launch { listState.animateScrollToItem(index) }
            },
            onDismiss = { showStarredMessages = false },
        )
    }

    // A star removed or a chat switched while editing closes the editor instead of saving to nothing.
    // Wait for the chat store before judging a restored target, so recreation keeps the editor open.
    LaunchedEffect(editingStarNoteId, starredMessageIds, uiState.isNativeConversationStoreReady) {
        if (uiState.isNativeConversationStoreReady && editingStarNoteId?.let { it !in starredMessageIds } == true) {
            editingStarNoteId = null
        }
    }
    editingStarNoteId?.takeIf { it in starredMessageIds }?.let { messageId ->
        // Keyed so one message's unsaved draft never carries over to another message's editor.
        key(uiState.nativeChat.activeConversationId, messageId) {
            StarNoteDialog(
                initialNote = starNotes[messageId].orEmpty(),
                onSave = { note ->
                    viewModel.setNativeStarNote(messageId, note)
                    editingStarNoteId = null
                },
                onDismiss = { editingStarNoteId = null },
            )
        }
    }

    selectingMessage?.let { selected ->
        SelectMessageTextDialog(
            messageId = selected.id,
            text = selected.text,
            onDismiss = { selectingMessage = null },
            onCopy = { excerpt ->
                copyPlainTextToClipboard(
                    context = context,
                    label = "AI Message",
                    text = excerpt,
                    sensitive = true,
                )
                viewModel.showSnackbar("Copied to clipboard")
            },
            onQuote = { excerpt ->
                val draft = quoteIntoNativeChatDraft(excerpt, promptInput, MAX_CHAT_PROMPT_IMPORT_CHARS)
                if (draft == null) {
                    viewModel.showSnackbar("That quote is too large for the composer.")
                } else {
                    selectingMessage = null
                    viewModel.updateNativeConversationDraft(draft)
                    viewModel.showSnackbar("Quote added to your reply. Nothing is sent until you tap Send.")
                }
            },
            onHandOff = { excerpt ->
                selectingMessage = null
                setHandoff(excerpt)
            },
        )
    }

    uiState.assistantHandoff?.takeIf { it.conversationId == handoffChatId }?.let { handoff ->
        val handoffStore = remember { AssistantHandoffPreferencesStore(context.applicationContext) }
        val storedDrafts by produceState<Set<WebAiService>?>(null) {
            value = withContext(Dispatchers.IO) {
                val drafts = WebChatDraftStore(context.noBackupFilesDir)
                AssistantHandoff.webTargets.filterTo(mutableSetOf()) { drafts.peek(it) != null }
            }
        }
        val savedAddress = remember { handoffStore.loadDotAddress() }
        AssistantHandoffDialog(
            initialText = handoff.text,
            onTaskChange = { text -> viewModel.updateAssistantHandoff { it.copy(text = text) } },
            onAddressChange = { address -> viewModel.updateAssistantHandoff { it.copy(address = address) } },
            initialAddress = handoff.address ?: savedAddress,
            webBlocker = { target, text ->
                val drafts = storedDrafts
                if (drafts == null) {
                    "Checking saved drafts…"
                } else {
                    AssistantHandoff.webBlocker(target, text, uiState.pendingWebDraft?.service, target in drafts)
                }
            },
            onOpenWeb = { target, text ->
                viewModel.stageVaultWebDraftReply(target, text).also { staged ->
                    if (staged) setHandoff(null)
                }
            },
            onEmailDot = { email ->
                val outcome = ActiveSkillToolPerformer.perform(context, email)
                (outcome == ActiveSkillToolPerformer.OPENED_EMAIL_COMPOSER).also { opened ->
                    if (opened) handoffStore.saveDotAddress(email.to.single())
                }
            },
            onCopy = { text ->
                val copied = copyPlainTextToClipboard(
                    context = context,
                    label = "Assistant task",
                    text = text,
                    sensitive = true,
                )
                viewModel.showSnackbar(if (copied) "Task copied." else "Could not copy the task.")
            },
            onDismiss = { setHandoff(null) },
        )
    }

    viewingTable?.let { table ->
        MarkdownTableScreen(
            table = table,
            title = "Table",
            onDismiss = { viewingTable = null },
            onCopyCsv = { csv ->
                copyPlainTextToClipboard(
                    context = context,
                    label = "AI table CSV",
                    text = csv,
                    sensitive = true,
                )
                viewModel.showSnackbar("Copied table as CSV")
            },
            onExportCsv = { csv ->
                pendingCsvExport = csv
                try {
                    csvExportLauncher.launch(MARKDOWN_TABLE_CSV_EXPORT_NAME)
                } catch (_: ActivityNotFoundException) {
                    pendingCsvExport = null
                    viewModel.showSnackbar("No document picker is available.")
                }
            },
            onSaveToLibrary = { csv ->
                scope.launch {
                    val saved = viewModel.saveTableCsvToProjectLibrary(csv)
                    viewModel.showSnackbar(if (saved != null) "Saved table to Library." else "Could not save table to Library.")
                }
            },
        )
    }

    if (showNotificationSettings) {
        NativeChatNotificationSettingsDialog(
            initialPreferences = notificationPreferences,
            onDismiss = { showNotificationSettings = false },
            onSave = ::applyNotificationPreferences,
        )
    }

    Scaffold(
        topBar = {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 3.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    if (isIncognito) {
                        IncognitoChatBanner(
                            onSaveAsNormal = viewModel::saveIncognitoAsNormalConversation,
                            modifier = Modifier
                                .padding(bottom = 6.dp)
                                .clip(MaterialTheme.shapes.small),
                        )
                    }
                    // Top header row
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(
                                        Brush.linearGradient(
                                            listOf(
                                                PrimaryDark,
                                                AccentCyan,
                                                AccentEmerald,
                                            ),
                                        ),
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Default.AutoAwesome,
                                    contentDescription = "AI Hub",
                                    tint = Color.White,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "AI Multi-Chat",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (isIncognito) IncognitoBadge()
                                Text(
                                    text = uiState.nativeChat.activeConversation?.title ?: "Native chat",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            IconButton(
                                onClick = onOpenConversations,
                                enabled = uiState.isNativeConversationStoreReady,
                                modifier = Modifier.testTag("btn_native_conversations"),
                            ) {
                                Icon(
                                    imageVector = if (showFocusAction) Icons.AutoMirrored.Outlined.MenuOpen else Icons.Default.History,
                                    contentDescription = if (showFocusAction) "Focus chat" else "Native conversations",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }

                            IconButton(
                                onClick = {
                                    viewModel.toggleIncludeSystemProfile(!uiState.includeSystemProfileInChat)
                                },
                                modifier = Modifier.testTag("btn_toggle_profile_attachment"),
                            ) {
                                Icon(
                                    imageVector = if (uiState.includeSystemProfileInChat) Icons.Default.Psychology else Icons.Outlined.Psychology,
                                    contentDescription = "Toggle System Profile Attachment",
                                    tint = if (uiState.includeSystemProfileInChat) AccentCyan else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }

                            IconButton(
                                onClick = { viewModel.setShowApiKeyDialog(true) },
                                modifier = Modifier.testTag("btn_api_keys_settings"),
                            ) {
                                BadgedBox(
                                    badge = {
                                        val hasAnyKey = uiState.apiKeyConfig.geminiKey.isNotBlank() ||
                                            uiState.apiKeyConfig.openAiKey.isNotBlank() ||
                                            uiState.apiKeyConfig.claudeKey.isNotBlank() ||
                                            uiState.apiKeyConfig.deepseekKey.isNotBlank() ||
                                            uiState.apiKeyConfig.kimiKey.isNotBlank() ||
                                            uiState.apiKeyConfig.mistralKey.isNotBlank() ||
                                            uiState.apiKeyConfig.openRouterKey.isNotBlank() ||
                                            uiState.apiKeyConfig.xaiKey.isNotBlank() ||
                                            uiState.apiKeyConfig.aiHubMixKey.isNotBlank() ||
                                            uiState.apiKeyConfig.vercelAiGatewayKey.isNotBlank() ||
                                            uiState.apiKeyConfig.customEndpointUrl.isNotBlank()
                                        if (hasAnyKey) {
                                            Badge(
                                                containerColor = AccentEmerald,
                                                modifier = Modifier.size(6.dp),
                                            )
                                        }
                                    },
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Key,
                                        contentDescription = "Configure API Keys",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }

                            Box {
                                IconButton(
                                    onClick = { showChatActionsMenu = true },
                                    modifier = Modifier.testTag("btn_chat_more_actions"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.MoreVert,
                                        contentDescription = "More chat actions",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                DropdownMenu(
                                    expanded = showChatActionsMenu,
                                    onDismissRequest = { showChatActionsMenu = false },
                                ) {
                                    if (compactHeight) {
                                        DropdownMenuItem(
                                            text = {
                                                Text(if (revealModelControls) "Hide model controls" else "Show model controls")
                                            },
                                            onClick = {
                                                showChatActionsMenu = false
                                                revealModelControls = !revealModelControls
                                            },
                                            modifier = Modifier.testTag("btn_toggle_model_controls"),
                                        )
                                    }
                                    if (openAiWebSearchEligible(uiState)) {
                                        DropdownMenuItem(
                                            text = {
                                                Column {
                                                    Text("Send with Web Search")
                                                    Text("OpenAI API billed · chat context may inform public searches · local tools off",
                                                        style = MaterialTheme.typography.labelSmall)
                                                }
                                            },
                                            enabled = promptInput.isNotBlank() && !uiState.isChatGenerating,
                                            onClick = {
                                                showChatActionsMenu = false
                                                viewModel.sendWebSearchMessage(promptInput)
                                            },
                                            modifier = Modifier.testTag("btn_send_web_search"),
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = { Text("Starred messages (${starredMessages.size})") },
                                        leadingIcon = {
                                            Icon(Icons.Outlined.StarBorder, contentDescription = null)
                                        },
                                        enabled = starredMessages.isNotEmpty(),
                                        onClick = {
                                            showChatActionsMenu = false
                                            showStarredMessages = true
                                        },
                                        modifier = Modifier.testTag("btn_starred_messages"),
                                    )
                                    if (
                                        uiState.selectedChatProvider == AiProvider.GEMINI ||
                                        uiState.selectedChatProvider == AiProvider.CLAUDE ||
                                        uiState.selectedChatProvider == AiProvider.MISTRAL
                                    ) {
                                        val inputBudgetProvider = uiState.selectedChatProvider
                                        DropdownMenuItem(
                                            text = {
                                                Column {
                                                    Text(
                                                        if (uiState.isInputBudgetPreflightRunning) {
                                                            "Checking input budget…"
                                                        } else {
                                                            "Check input budget"
                                                        },
                                                    )
                                                    Text(
                                                        when (inputBudgetProvider) {
                                                            AiProvider.GEMINI -> "Gemini countTokens · exact"
                                                            AiProvider.CLAUDE -> "Claude messages/count_tokens · estimate"
                                                            AiProvider.MISTRAL -> "Mistral token estimate"
                                                            else -> ""
                                                        },
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    )
                                                }
                                            },
                                            leadingIcon = {
                                                if (uiState.isInputBudgetPreflightRunning) {
                                                    CircularProgressIndicator(
                                                        modifier = Modifier.size(18.dp),
                                                        strokeWidth = 2.dp,
                                                    )
                                                } else {
                                                    Icon(Icons.Outlined.Info, contentDescription = null)
                                                }
                                            },
                                            enabled = promptInput.isNotBlank() &&
                                                !uiState.isChatGenerating &&
                                                !uiState.isInputBudgetPreflightRunning,
                                            onClick = {
                                                showChatActionsMenu = false
                                                viewModel.checkInputBudget(promptInput)
                                            },
                                            modifier = Modifier.testTag(
                                                "btn_${inputBudgetProvider.id}_input_budget",
                                            ),
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = { Text("Hand off to assistant") },
                                        onClick = {
                                            showChatActionsMenu = false
                                            setHandoff(promptInput)
                                        },
                                        modifier = Modifier.testTag("btn_assistant_handoff"),
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Use Markdown draft as prompt") },
                                        leadingIcon = {
                                            Icon(Icons.Outlined.Description, contentDescription = null)
                                        },
                                        enabled = !uiState.isChatGenerating &&
                                            !markdownUiState.isBusy &&
                                            markdownUiState.text.isNotBlank(),
                                        onClick = {
                                            showChatActionsMenu = false
                                            useMarkdownDraftAsPrompt()
                                        },
                                        modifier = Modifier.testTag("btn_use_markdown_prompt"),
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Open chat as Markdown") },
                                        leadingIcon = {
                                            Icon(Icons.Outlined.Description, contentDescription = null)
                                        },
                                        enabled = canOpenChatAsMarkdown && !markdownUiState.isBusy,
                                        onClick = {
                                            showChatActionsMenu = false
                                            val snapshot = uiState.chatMessages.toList()
                                            isPreparingChatMarkdown = true
                                            scope.launch {
                                                try {
                                                    val markdown = withContext(Dispatchers.Default) {
                                                        renderChatMarkdown(
                                                            messages = snapshot,
                                                            maxUtf8Bytes = MarkdownDocumentFileAccess.MAX_DOCUMENT_BYTES,
                                                        )
                                                    }
                                                    if (markdown == null) {
                                                        viewModel.showSnackbar(
                                                            "Chat export is larger than the 8 MiB Markdown workspace limit.",
                                                        )
                                                    } else {
                                                        openMarkdownAsset(
                                                            asset = PendingMarkdownAsset(
                                                                text = markdown,
                                                                displayName = CHAT_MARKDOWN_EXPORT_NAME,
                                                                sourceDescription = "this chat snapshot",
                                                            ),
                                                            allowDiscardDirty = false,
                                                        )
                                                    }
                                                } finally {
                                                    isPreparingChatMarkdown = false
                                                }
                                            }
                                        },
                                        modifier = Modifier.testTag("btn_open_chat_markdown"),
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Import Aistee chat Markdown") },
                                        leadingIcon = {
                                            Icon(Icons.Outlined.FileOpen, contentDescription = null)
                                        },
                                        enabled = !uiState.isChatGenerating,
                                        onClick = {
                                            showChatActionsMenu = false
                                            chatMarkdownImportLauncher.launch(
                                                arrayOf("text/markdown", "text/plain", "application/octet-stream"),
                                            )
                                        },
                                        modifier = Modifier.testTag("btn_import_chat_markdown"),
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Save chat to Library") },
                                        leadingIcon = {
                                            Icon(Icons.Outlined.BookmarkAdd, contentDescription = null)
                                        },
                                        enabled = canOpenChatAsMarkdown && uiState.isProjectLibraryReady,
                                        onClick = {
                                            showChatActionsMenu = false
                                            scope.launch {
                                                val asset = viewModel.saveActiveChatToProjectLibrary()
                                                viewModel.showSnackbar(
                                                    if (asset != null) {
                                                        "Saved chat Markdown to Project Library."
                                                    } else {
                                                        "Could not save chat to Project Library."
                                                    },
                                                )
                                            }
                                        },
                                        modifier = Modifier.testTag("btn_save_chat_library"),
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Project Library") },
                                        leadingIcon = {
                                            Icon(Icons.Outlined.FolderOpen, contentDescription = null)
                                        },
                                        enabled = uiState.isProjectLibraryReady,
                                        onClick = {
                                            showChatActionsMenu = false
                                            showProjectLibrary = true
                                        },
                                        modifier = Modifier.testTag("btn_project_library"),
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.notification_settings_menu)) },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = if (notificationPreferences.enabled) {
                                                    Icons.Default.Notifications
                                                } else {
                                                    Icons.Outlined.Notifications
                                                },
                                                contentDescription = null,
                                            )
                                        },
                                        onClick = {
                                            showChatActionsMenu = false
                                            notificationPreferences = notificationPreferencesStore.load()
                                            showNotificationSettings = true
                                        },
                                        modifier = Modifier.testTag("btn_chat_notifications"),
                                    )
                                    if (!isIncognito) {
                                        DropdownMenuItem(
                                            text = { Text("Add to home screen") },
                                            leadingIcon = {
                                                Icon(Icons.Outlined.AddHome, contentDescription = null)
                                            },
                                            onClick = {
                                                showChatActionsMenu = false
                                                if (!viewModel.requestPinActiveNativeConversation()) {
                                                    viewModel.showSnackbar("This launcher cannot pin chats to the home screen.")
                                                }
                                            },
                                            modifier = Modifier.testTag("btn_pin_chat_home_screen"),
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = { Text("Clear conversation") },
                                        leadingIcon = {
                                            Icon(Icons.Outlined.DeleteSweep, contentDescription = null)
                                        },
                                        onClick = {
                                            showChatActionsMenu = false
                                            viewModel.clearChatHistory()
                                        },
                                        modifier = Modifier.testTag("btn_clear_chat_history"),
                                    )
                                }
                            }
                        }
                    }

                    if (showModelControls) {
                        Spacer(Modifier.height(8.dp))

                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("provider_selector_row"),
                        ) {
                            items(AiProvider.entries) { provider ->
                                val isSelected = uiState.selectedChatProvider == provider
                                val providerColor = getProviderColor(provider)

                                FilterChip(
                                    selected = isSelected,
                                    onClick = { viewModel.setChatProvider(provider) },
                                    label = {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            AiBrandIcon(
                                                mark = provider.brandMark(),
                                                tint = if (isSelected) providerColor else MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(14.dp),
                                            )
                                            Text(
                                                text = provider.shortName,
                                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                                fontSize = 12.sp,
                                            )
                                        }
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = providerColor.copy(alpha = 0.15f),
                                        selectedLabelColor = providerColor,
                                    ),
                                    border = FilterChipDefaults.filterChipBorder(
                                        enabled = true,
                                        selected = isSelected,
                                        selectedBorderColor = providerColor,
                                        borderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f),
                                    ),
                                    modifier = Modifier.testTag("chip_provider_${provider.id}"),
                                )
                            }
                        }

                        // ALL fans out to ChatGPT too: keep a bound plan visible there.
                        if (
                            uiState.selectedChatProvider == AiProvider.CHATGPT ||
                            (uiState.selectedChatProvider == AiProvider.ALL && uiState.chatGptPlanClientId != null)
                        ) {
                            Spacer(Modifier.height(4.dp))
                            ChatGptPlanRoutePicker(
                                accounts = uiState.chatGptPlanAccounts,
                                boundClientId = uiState.chatGptPlanClientId,
                                onRefresh = viewModel::refreshChatGptPlanAccounts,
                                onSelect = viewModel::setChatGptPlanAccount,
                            )
                        }

                        if (uiState.selectedChatProvider != AiProvider.ALL) {
                            val selectedProvider = uiState.selectedChatProvider
                            val modelOptions = uiState.chatModelOptions(selectedProvider)
                            // Plan route has no processing tiers.
                            val processingModes = if (selectedProvider == AiProvider.CHATGPT && uiState.chatGptPlanClientId != null) {
                                emptyList()
                            } else {
                                selectedProvider.supportedApiProcessingModes().filter { mode ->
                                    mode != ApiProcessingMode.FLEX || supportsOpenAiFlex(uiState.selectedChatModel)
                                }
                            }
                            val isRefreshingCatalog = selectedProvider in uiState.refreshingGatewayCatalogs
                            Spacer(Modifier.height(4.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier
                                    .clip(MaterialTheme.shapes.small)
                                    .clickable { showModelMenu = true }
                                    .padding(horizontal = 4.dp, vertical = 2.dp),
                            ) {
                                AiBrandIcon(
                                    mark = modelBrandMark(uiState.selectedChatModel),
                                    modifier = Modifier.size(14.dp),
                                )
                                Text(
                                    text = "Model: ${uiState.selectedChatModel.ifBlank { "No models" }}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                                if (isRefreshingCatalog) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(14.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Default.ArrowDropDown,
                                        contentDescription = "Change Model",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }

                                DropdownMenu(
                                    expanded = showModelMenu,
                                    onDismissRequest = { showModelMenu = false },
                                ) {
                                    modelOptions.forEach { model ->
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    text = model,
                                                    fontWeight = if (uiState.selectedChatModel == model) FontWeight.Bold else FontWeight.Normal,
                                                )
                                            },
                                            onClick = {
                                                viewModel.setChatModel(model)
                                                showModelMenu = false
                                            },
                                            leadingIcon = {
                                                AiBrandIcon(modelBrandMark(model), modifier = Modifier.size(20.dp))
                                            },
                                            trailingIcon = {
                                                if (uiState.selectedChatModel == model) {
                                                    Icon(
                                                        Icons.Default.Check,
                                                        contentDescription = null,
                                                        tint = getProviderColor(uiState.selectedChatProvider),
                                                        modifier = Modifier.size(16.dp),
                                                    )
                                                }
                                            },
                                        )
                                    }
                                }
                            }

                            if (
                                selectedProvider == AiProvider.DEEPSEEK &&
                                deepSeekSupportsReasoningEffort(uiState.selectedChatModel)
                            ) {
                                Spacer(Modifier.height(2.dp))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier
                                        .clip(MaterialTheme.shapes.small)
                                        .clickable { showDeepSeekEffortMenu = true }
                                        .padding(horizontal = 4.dp, vertical = 2.dp)
                                        .testTag("deepseek_thinking_menu"),
                                ) {
                                    Text(
                                        text = "Thinking: ${uiState.deepSeekReasoningEffort ?: "default"}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                    )
                                    Icon(
                                        imageVector = Icons.Default.ArrowDropDown,
                                        contentDescription = "Change thinking effort",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    DropdownMenu(
                                        expanded = showDeepSeekEffortMenu,
                                        onDismissRequest = { showDeepSeekEffortMenu = false },
                                    ) {
                                        (listOf<String?>(null) + deepSeekReasoningEfforts).forEach { effort ->
                                            val selected = uiState.deepSeekReasoningEffort == effort
                                            DropdownMenuItem(
                                                text = {
                                                    Column {
                                                        Text(
                                                            text = effort?.replaceFirstChar { it.uppercase() }
                                                                ?: "Provider default",
                                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                                        )
                                                        Text(
                                                            text = when (effort) {
                                                                null -> "Use the provider's default thinking behavior"
                                                                "none" -> "Disable thinking"
                                                                else -> "Enable thinking with $effort effort"
                                                            },
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        )
                                                    }
                                                },
                                                onClick = {
                                                    viewModel.setDeepSeekReasoningEffort(effort)
                                                    showDeepSeekEffortMenu = false
                                                },
                                                leadingIcon = {
                                                    if (selected) {
                                                        Icon(
                                                            Icons.Default.Check,
                                                            contentDescription = null,
                                                            tint = getProviderColor(selectedProvider),
                                                            modifier = Modifier.size(16.dp),
                                                        )
                                                    }
                                                },
                                                modifier = Modifier.testTag("deepseek_thinking_${effort ?: "default"}"),
                                            )
                                        }
                                    }
                                }
                            }

                            if (processingModes.size > 1) {
                                val flexUnavailable = requiresOpenAiFlexModeChange(
                                    selectedProvider, uiState.selectedChatModel,
                                    uiState.apiProcessingMode, uiState.chatGptPlanClientId != null,
                                )
                                Spacer(Modifier.height(2.dp))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier
                                        .clip(MaterialTheme.shapes.small)
                                        .clickable { showApiModeMenu = true }
                                        .padding(horizontal = 4.dp, vertical = 2.dp)
                                        .testTag("api_processing_mode_menu"),
                                ) {
                                    Text(
                                        text = "API mode: ${uiState.apiProcessingMode.displayName}" +
                                            if (flexUnavailable) " (unavailable)" else "",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (flexUnavailable) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                    )
                                    Icon(
                                        imageVector = Icons.Default.ArrowDropDown,
                                        contentDescription = "Change API processing mode",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    DropdownMenu(
                                        expanded = showApiModeMenu,
                                        onDismissRequest = { showApiModeMenu = false },
                                    ) {
                                        processingModes.forEach { mode ->
                                            DropdownMenuItem(
                                                text = {
                                                    Column {
                                                        Text(
                                                            text = mode.displayName,
                                                            fontWeight = if (uiState.apiProcessingMode == mode) {
                                                                FontWeight.Bold
                                                            } else {
                                                                FontWeight.Normal
                                                            },
                                                        )
                                                        Text(
                                                            text = mode.description,
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        )
                                                    }
                                                },
                                                onClick = {
                                                    viewModel.setApiProcessingMode(mode)
                                                    showApiModeMenu = false
                                                },
                                                leadingIcon = {
                                                    if (uiState.apiProcessingMode == mode) {
                                                        Icon(
                                                            Icons.Default.Check,
                                                            contentDescription = null,
                                                            tint = getProviderColor(selectedProvider),
                                                            modifier = Modifier.size(16.dp),
                                                        )
                                                    }
                                                },
                                                modifier = Modifier.testTag("api_processing_mode_${mode.name.lowercase()}"),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        bottomBar = {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 6.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.ime),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    if (nativeMcpChatEligible(uiState)) {
                        NativeMcpChatControls(viewModel.nativeMcpChatSession, uiState)
                    }
                    uiState.pendingActiveSkillPrompt
                        ?.takeIf { it.conversationId == uiState.nativeChat.activeConversationId }
                        ?.let { prompt ->
                            ActiveSkillChatPromptChip(prompt = prompt, onAnswer = viewModel::answerActiveSkillPrompt)
                        }
                    uiState.pendingChatContextWarning
                        ?.takeIf { it.conversationId == uiState.nativeChat.activeConversationId }
                        ?.let { pending ->
                            ChatContextWarningBanner(
                                message = pending.warning.message,
                                onSendAnyway = { viewModel.sendPendingChatDespiteContextWarning() },
                                onNewChat = viewModel::movePendingChatToNewConversation,
                                onDismiss = viewModel::dismissChatContextWarning,
                            )
                        }
                    uiState.nativeChat.activeConversation?.draftSourceAssetIds
                        ?.takeIf { promptInput.isNotBlank() && it.isNotEmpty() }
                        ?.let { sourceIds ->
                            ProjectLibrarySourceChips(
                                sourceIds = sourceIds,
                                archive = uiState.projectLibrary,
                                onOpenAsset = ::openLibrarySource,
                                modifier = Modifier.padding(bottom = 4.dp),
                            )
                        }
                    if (!compactHeight) {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 6.dp),
                        ) {
                            items(samplePrompts) { prompt ->
                                Surface(
                                    shape = MaterialTheme.shapes.medium,
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                                    modifier = Modifier
                                        .clickable {
                                            viewModel.sendChatMessage(prompt)
                                        }
                                        .testTag("sample_chat_prompt_${prompt.take(12)}"),
                                ) {
                                    Text(
                                        text = prompt,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    )
                                }
                            }
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        OutlinedTextField(
                            value = composerValue,
                            onValueChange = { changed ->
                                composerEdit = changed
                                viewModel.updateNativeConversationDraft(changed.text)
                            },
                            placeholder = {
                                val destination = when (uiState.selectedChatProvider) {
                                    AiProvider.ALL -> "Ask Gemini, ChatGPT, Claude, DeepSeek, Kimi & Mistral..."
                                    AiProvider.GEMINI -> "Ask Google Gemini..."
                                    AiProvider.CHATGPT -> "Ask OpenAI ChatGPT..."
                                    AiProvider.CLAUDE -> "Ask Anthropic Claude..."
                                    AiProvider.DEEPSEEK -> "Ask DeepSeek..."
                                    AiProvider.KIMI -> "Ask Moonshot Kimi..."
                                    AiProvider.MISTRAL -> "Ask Mistral AI..."
                                    AiProvider.OPENROUTER -> "Ask a free OpenRouter model..."
                                    AiProvider.AIHUBMIX -> "Ask a free AIHubMix model..."
                                    AiProvider.VERCEL -> "Ask via Vercel AI Gateway..."
                                    AiProvider.XAI -> "Ask xAI Grok..."
                                    AiProvider.CUSTOM -> "Ask your custom endpoint..."
                                }
                                Text(
                                    text = destination,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            maxLines = 4,
                            shape = MaterialTheme.shapes.extraLarge,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("chat_input_field"),
                        )

                        FloatingActionButton(
                            onClick = {
                                if (uiState.isChatGenerating) {
                                    viewModel.cancelChatGeneration()
                                } else if (promptInput.isNotBlank()) {
                                    viewModel.sendChatMessage(promptInput)
                                }
                            },
                            shape = CircleShape,
                            containerColor = getProviderColor(uiState.selectedChatProvider),
                            contentColor = Color.White,
                            elevation = FloatingActionButtonDefaults.elevation(0.dp),
                            modifier = Modifier
                                .size(48.dp)
                                .testTag(if (uiState.isChatGenerating) "stop_generation_button" else "send_prompt_button"),
                        ) {
                            Icon(
                                imageVector = if (uiState.isChatGenerating) Icons.Default.Stop else Icons.Default.Send,
                                contentDescription = if (uiState.isChatGenerating) "Stop generation" else "Send Prompt",
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }
        },
        modifier = modifier.fillMaxSize(),
    ) { innerPadding ->
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val maxBubbleWidth = chatBubbleMaxWidth(maxWidth)
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = innerPadding.calculateTopPadding() + 8.dp,
                    bottom = innerPadding.calculateBottomPadding() + 8.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("chat_message_list"),
            ) {
                items(
                    items = uiState.chatMessages,
                    key = { it.id },
                    contentType = ::chatMessageContentType,
                ) { message ->
                    ChatMessageItem(
                        message = message,
                        maxBubbleWidth = maxBubbleWidth,
                        canOpenMarkdown = !isIncognito && canOpenResponseAsMarkdown(
                            message = message,
                            isPreparingChatMarkdown = isPreparingChatMarkdown,
                            isWorkspaceBusy = markdownUiState.isBusy,
                        ),
                        onCopyText = { text ->
                            copyPlainTextToClipboard(
                                context = context,
                                label = "AI Message",
                                text = text,
                                sensitive = true,
                            )
                            viewModel.showSnackbar("Copied to clipboard")
                        },
                        sourceLibrary = uiState.projectLibrary,
                        onOpenLibraryAsset = ::openLibrarySource,
                        onOpenMarkdown = { response ->
                            openMarkdownAsset(
                                asset = PendingMarkdownAsset(
                                    text = response.text,
                                    displayName = "aistee-${(response.provider ?: AiProvider.GEMINI).id}-response.md",
                                    sourceDescription = "this AI response",
                                ),
                                allowDiscardDirty = false,
                            )
                        },
                        onRetryPrompt = { prompt -> viewModel.sendChatMessage(prompt) },
                        onEditQueued = { viewModel.cancelQueuedNativeMessage(message.id, moveToDraft = true) },
                        onCancelQueued = { viewModel.cancelQueuedNativeMessage(message.id, moveToDraft = false) },
                        onViewTable = { table -> viewingTable = table },
                        canBranch = canBranchNativeChat && message.canStartNativeChatFork(),
                        onBranch = { viewModel.forkActiveNativeConversation(message.id) },
                        onSelectText = if (message.isPartial || message.text.isBlank()) {
                            null
                        } else {
                            { selectingMessage = message }
                        },
                        isStarred = message.id in starredMessageIds,
                        onToggleStar = if (message.canBeStarred()) {
                            { viewModel.toggleNativeMessageStar(message.id) }
                        } else {
                            null
                        },
                        // Incognito chats keep nothing on disk, so they never offer a Library save. Like the other
                        // Library actions, it waits for the first Library load so that load cannot hide a new save.
                        onSaveToLibrary = if (uiState.isActiveConversationIncognito || !uiState.isProjectLibraryReady) {
                            null
                        } else {
                            {
                                scope.launch {
                                    val saved = viewModel.saveLongPromptToProjectLibrary(message.text)
                                    viewModel.showSnackbar(
                                        if (saved != null) "Saved prompt to Library." else "Could not save prompt to Library.",
                                    )
                                }
                            }
                        },
                    )
                }

                if (uiState.isChatGenerating) {
                    item(key = "generating_indicator", contentType = "status") {
                        GeneratingIndicator(activeProviders = uiState.activeGeneratingProviders)
                    }
                }
            }

            if (timelineMarkers.isNotEmpty() && timelineUserTurns >= NATIVE_CHAT_TIMELINE_MIN_TURNS) {
                NativeChatTimelineRail(
                    markers = timelineMarkers,
                    messageCount = uiState.chatMessages.size,
                    onJump = { marker -> scope.launch { listState.animateScrollToItem(marker.messageIndex) } },
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(
                            top = innerPadding.calculateTopPadding() + 24.dp,
                            bottom = innerPadding.calculateBottomPadding() + 72.dp,
                        ),
                )
            }

            AnimatedVisibility(
                visible = showJumpToLatest,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 20.dp, bottom = innerPadding.calculateBottomPadding() + 20.dp),
            ) {
                SmallFloatingActionButton(
                    onClick = {
                        scope.launch {
                            val lastIndex = listState.layoutInfo.totalItemsCount - 1
                            if (lastIndex >= 0) listState.animateScrollToItem(lastIndex)
                        }
                    },
                    modifier = Modifier.testTag("btn_jump_to_latest"),
                ) {
                    Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Jump to latest message")
                }
            }
        }
    }

    pendingMarkdownAsset?.let { asset ->
        AlertDialog(
            onDismissRequest = { pendingMarkdownAsset = null },
            title = { Text("Replace unsaved Markdown draft?") },
            text = {
                Text(
                    "${markdownUiState.displayName} has edits that have not been exported. Discard them and open ${asset.sourceDescription} as a new local Markdown draft?",
                )
            },
            confirmButton = {
                Button(
                    onClick = { openMarkdownAsset(asset, allowDiscardDirty = true) },
                    modifier = Modifier.testTag("btn_confirm_markdown_asset_replace"),
                ) {
                    Text("Discard and open")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingMarkdownAsset = null }) { Text("Cancel") }
            },
        )
    }

    pendingMarkdownPromptReplacement?.let { markdown ->
        AlertDialog(
            onDismissRequest = { pendingMarkdownPromptReplacement = null },
            title = { Text("Replace chat prompt?") },
            text = {
                Text(
                    "The composer already contains text. Replace it with the current Markdown draft? Nothing will be sent until you tap Send.",
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.updateNativeConversationDraft(markdown)
                        pendingMarkdownPromptReplacement = null
                    },
                    modifier = Modifier.testTag("btn_confirm_markdown_prompt_replace"),
                ) {
                    Text("Replace")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingMarkdownPromptReplacement = null }) { Text("Cancel") }
            },
        )
    }

    uiState.inputBudgetPreflight?.let { preflight ->
        val isEstimate = preflight.provider == AiProvider.CLAUDE || preflight.provider == AiProvider.MISTRAL
        val remainingLabel = if (isEstimate) "Estimated remaining" else "Remaining"
        val remainingLine = if (preflight.fits) {
            "$remainingLabel: ${preflight.remainingTokens} tokens"
        } else if (isEstimate) {
            "Estimated overage: ${-preflight.remainingTokens} tokens"
        } else {
            "Over limit by: ${-preflight.remainingTokens} tokens"
        }
        AlertDialog(
            onDismissRequest = viewModel::dismissInputBudgetPreflight,
            title = { Text("${preflight.provider.shortName} input budget") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Model: ${preflight.model}")
                    Text(
                        if (isEstimate) {
                            "Provider estimate: ${preflight.inputTokens} tokens"
                        } else {
                            "Exact input: ${preflight.inputTokens} tokens"
                        },
                    )
                    Text("Input limit: ${preflight.inputTokenLimit} tokens")
                    Text(
                        text = remainingLine,
                        color = if (preflight.fits) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                    )
                    Text(
                        when (preflight.provider) {
                            AiProvider.GEMINI ->
                                "Source: Gemini models.countTokens + model metadata. " +
                                    "The counted request includes bounded chat history, the active " +
                                    "system instruction, and enabled native tool declarations."
                            AiProvider.CLAUDE ->
                                "Source: Anthropic messages/count_tokens + model metadata. " +
                                    "Anthropic documents token counting as an estimate; the request " +
                                    "includes bounded chat history, the active system instruction, " +
                                    "reasoning settings, and enabled native tool declarations."
                            AiProvider.MISTRAL ->
                                "Source: Mistral token estimation. " +
                                    "The estimated request includes bounded chat history and the active " +
                                    "system instruction."
                            else -> "Source: provider token-count API."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = viewModel::dismissInputBudgetPreflight) {
                    Text("Done")
                }
            },
            modifier = Modifier.testTag("dialog_${preflight.provider.id}_input_budget"),
        )
    }

    if (uiState.showApiKeyDialog) {
        ApiKeySettingsDialog(
            currentKeys = uiState.apiKeyConfig,
            onDismiss = { viewModel.setShowApiKeyDialog(false) },
            onSave = { gemini, openAi, claude, deepseek, kimi, mistral, openRouter, aiHubMix, vercel, xai,
                customUrl, customKey, customModel ->
                viewModel.saveApiKeys(
                    gemini, openAi, claude, deepseek, kimi, openRouter, aiHubMix, vercel, xai,
                    customUrl, customKey, customModel, mistralKey = mistral,
                )
            },
        )
    }
}

@Composable
internal fun NativeConversationsPane(
    conversations: List<NativeChatConversation>,
    activeConversationId: String,
    incognitoConversationId: String?,
    onNew: () -> Unit,
    onNewIncognito: () -> Unit,
    onSelect: (String) -> Unit,
    onDelete: (String) -> Unit,
    search: MutableState<String> = remember { mutableStateOf("") },
    listState: LazyListState = rememberLazyListState(),
    projectNames: Map<String, String> = emptyMap(),
    showProjectNames: Boolean = true,
    onToggleLibrary: (() -> Unit)? = null,
    libraryVisible: Boolean = false,
) {
    var pendingDeleteId by remember { mutableStateOf<String?>(null) }
    val pendingDelete = conversations.firstOrNull { it.id == pendingDeleteId }
    var searchQuery by search
    val query = searchQuery.trim()
    val matchingConversations = remember(conversations, query, projectNames) {
        if (query.isEmpty()) conversations else conversations.filter { conversation ->
            conversation.title.contains(query, ignoreCase = true) ||
                conversation.selectedProvider.shortName.contains(query, ignoreCase = true) ||
                projectNames[conversation.projectId]?.contains(query, ignoreCase = true) == true
        }
    }

    fun updateSearch(value: String) {
        if (value.trim() != query) listState.requestScrollToItem(1) // Search follows the creation controls.
        searchQuery = value
    }

    Surface(
        tonalElevation = 1.dp,
        // The pane scaffold focuses the first target of an incoming pane. Without this one that is
        // the search field, and the keyboard opens over the list.
        modifier = Modifier.fillMaxSize().testTag("native_conversations_pane").focusTarget(),
    ) {
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxSize().statusBarsPadding().imePadding()
                .testTag("native_conversations_list"),
        ) {
            item(key = "create") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = if (onToggleLibrary == null) "Native conversations" else "Conversations",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f),
                        )
                        if (onToggleLibrary != null) {
                            IconToggleButton(
                                checked = libraryVisible, onCheckedChange = { onToggleLibrary() },
                                modifier = Modifier.testTag("native_library_toggle"),
                            ) {
                                Icon(Icons.Outlined.FolderOpen, contentDescription =
                                    if (libraryVisible) "Close Project Library pane" else "Open Project Library pane")
                            }
                        }
                    }
                    FilledTonalButton(
                        onClick = onNew,
                        modifier = Modifier.fillMaxWidth().testTag("btn_new_native_conversation"),
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("New conversation")
                    }
                    OutlinedButton(
                        onClick = onNewIncognito,
                        modifier = Modifier.fillMaxWidth().testTag("btn_new_incognito_conversation"),
                    ) {
                        Icon(Icons.Outlined.VisibilityOff, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("New incognito chat")
                    }
                }
            }
            item(key = "search") {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = ::updateSearch,
                    singleLine = true,
                    label = { Text(stringResource(R.string.native_conversations_search)) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { updateSearch("") }) {
                                Icon(Icons.Default.Close,
                                    contentDescription = stringResource(R.string.native_conversations_clear_search))
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().testTag("native_conversations_search"),
                )
            }
            if (query.isNotEmpty() && matchingConversations.isEmpty()) {
                item(key = "no-match") {
                    Text(stringResource(R.string.native_conversations_no_matches),
                        style = MaterialTheme.typography.bodyMedium)
                }
            }
            items(matchingConversations, key = { "chat:${it.id}" }) { conversation ->
                val isActive = conversation.id == activeConversationId
                val userTurns = conversation.messages.count { it.sender == CHAT_ROLE_USER }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = if (isActive) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .clickable { onSelect(conversation.id) }
                            .testTag("native_conversation_${conversation.id}"),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        ) {
                            if (isActive) {
                                Icon(
                                    Icons.Default.Check,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                if (conversation.id == incognitoConversationId) {
                                    IncognitoBadge()
                                }
                                Text(
                                    conversation.title,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                                )
                                if (showProjectNames) projectNames[conversation.projectId]?.let { name ->
                                    Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isActive) MaterialTheme.colorScheme.onSecondaryContainer
                                            else MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Text(
                                    "${conversation.selectedProvider.shortName} • $userTurns ${if (userTurns == 1) "turn" else "turns"}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    IconButton(
                        onClick = { pendingDeleteId = conversation.id },
                        modifier = Modifier.size(40.dp),
                    ) {
                        Icon(Icons.Outlined.Delete, contentDescription = "Delete conversation")
                    }
                }
            }
        }
    }

    pendingDelete?.let { conversation ->
        AlertDialog(
            onDismissRequest = { pendingDeleteId = null },
            title = { Text("Delete conversation?") },
            text = { Text("This removes '${conversation.title}' from local native chat history.") },
            confirmButton = {
                Button(
                    onClick = {
                        onDelete(conversation.id)
                        pendingDeleteId = null
                    },
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteId = null }) { Text("Cancel") }
            },
        )
    }
}

@Composable
fun ChatMessageItem(
    message: ModelChatMessage,
    maxBubbleWidth: Dp,
    canOpenMarkdown: Boolean,
    onCopyText: (String) -> Unit,
    onOpenMarkdown: (ModelChatMessage) -> Unit,
    onRetryPrompt: (String) -> Unit,
    onViewTable: (MarkdownTable) -> Unit = {},
    onEditQueued: () -> Unit = {},
    onCancelQueued: () -> Unit = {},
    canBranch: Boolean = false,
    onBranch: () -> Unit = {},
    isStarred: Boolean = false,
    onToggleStar: (() -> Unit)? = null,
    onSelectText: (() -> Unit)? = null,
    onSaveToLibrary: (() -> Unit)? = null,
    sourceLibrary: ProjectLibraryArchive = ProjectLibraryArchive(),
    onOpenLibraryAsset: (ProjectLibraryAsset) -> Unit = {},
) {
    val isUser = message.sender == "user"
    val tables = remember(message.id, message.text, message.isPartial, message.isError) {
        markdownTablesForMessageActions(message)
    }
    var showTableMenu by remember { mutableStateOf(false) }
    val provider = message.provider ?: AiProvider.GEMINI
    val providerColor = getProviderColor(provider)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(if (isUser) "user_message_bubble" else "assistant_message_bubble_${provider.id}"),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(bottom = 4.dp, start = 4.dp, end = 4.dp),
        ) {
            if (!isUser) {
                Box(
                    modifier = Modifier
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(providerColor.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center,
                ) {
                    AiBrandIcon(
                        mark = provider.brandMark(),
                        tint = providerColor,
                        modifier = Modifier.size(12.dp),
                    )
                }
                Text(
                    text = provider.displayName,
                    style = MaterialTheme.typography.labelSmall,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = providerColor,
                )
                message.modelName?.let { model ->
                    Text(
                        text = "• $model",
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        // Long gateway model ids must not squeeze the star button off the row.
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
                if (message.isSimulated) {
                    Surface(
                        shape = MaterialTheme.shapes.extraSmall,
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        modifier = Modifier.testTag("badge_simulated_${message.id}"),
                    ) {
                        Text(
                            text = "SIMULATED",
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                        )
                    }
                }
            } else {
                Text(
                    text = "You",
                    style = MaterialTheme.typography.labelSmall,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
                Icon(
                    imageVector = Icons.Default.Person,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(14.dp),
                )
            }
            if (onToggleStar != null) {
                IconButton(
                    onClick = onToggleStar,
                    modifier = Modifier
                        .size(24.dp)
                        .testTag("btn_star_${message.id}"),
                ) {
                    Icon(
                        imageVector = if (isStarred) Icons.Filled.Star else Icons.Outlined.StarBorder,
                        contentDescription = if (isStarred) "Unstar message" else "Star message",
                        tint = if (isStarred) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }

        if (isUser && message.sourceAssetIds.isNotEmpty()) {
            ProjectLibrarySourceChips(
                sourceIds = message.sourceAssetIds,
                archive = sourceLibrary,
                onOpenAsset = onOpenLibraryAsset,
                modifier = Modifier.padding(bottom = 4.dp),
            )
        }

        Card(
            shape = RoundedCornerShape(
                topStart = 16.dp,
                topEnd = 16.dp,
                bottomStart = if (isUser) 16.dp else 4.dp,
                bottomEnd = if (isUser) 4.dp else 16.dp,
            ),
            colors = CardDefaults.cardColors(
                containerColor = if (isUser) {
                    MaterialTheme.colorScheme.primary
                } else if (message.isError) {
                    MaterialTheme.colorScheme.errorContainer
                } else {
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                },
            ),
            border = if (!isUser) {
                BorderStroke(1.dp, providerColor.copy(alpha = 0.25f))
            } else {
                null
            },
            modifier = Modifier.widthIn(max = maxBubbleWidth),
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                val textColor = if (isUser) {
                    MaterialTheme.colorScheme.onPrimary
                } else if (message.isError) {
                    MaterialTheme.colorScheme.onErrorContainer
                } else {
                    MaterialTheme.colorScheme.onSurface
                }
                val sourceLinks = remember(message.text, message.openAiCitations, message.provider, message.sender, message.isError, message.isPartial, message.isSimulated) {
                    if (message.provider == AiProvider.CHATGPT && message.isCompletedAssistantResponse()) {
                        openAiCitationLinks(message.text, message.openAiCitations)
                    } else emptyList()
                }
                val markdownBlocks = if (shouldRenderChatMarkdown(message)) {
                    rememberChatMarkdown(message.id, message.text, sourceLinks)
                } else {
                    null
                }
                // Long pasted prompts collapse to a preview; the full text stays in the archive and copy/export.
                var isExpanded by rememberSaveable(message.id) { mutableStateOf(false) }
                var overflowsPreview by remember(message.id, message.text) { mutableStateOf(false) }
                var previewEnd by remember(message.id, message.text) { mutableStateOf(message.text.length) }
                val collapseLongText = isUser && !isExpanded
                val promptActions: @Composable () -> Unit = {
                    Row(modifier = Modifier.align(Alignment.End)) {
                        // Oversized prompts can move into the Library instead of living only in the bubble.
                        if (onSaveToLibrary != null) {
                            TextButton(
                                onClick = onSaveToLibrary,
                                colors = ButtonDefaults.textButtonColors(contentColor = textColor),
                                modifier = Modifier.testTag("btn_save_prompt_${message.id}"),
                            ) {
                                Text("Save to Library")
                            }
                        }
                        TextButton(
                            onClick = { isExpanded = !isExpanded },
                            colors = ButtonDefaults.textButtonColors(contentColor = textColor),
                            modifier = Modifier.testTag("btn_expand_message_${message.id}"),
                        ) {
                            Text(if (isExpanded) "Show less" else "Show more")
                        }
                    }
                }
                // Expanded prompts can span screens, so the collapse control sits above the text.
                if (isUser && isExpanded) promptActions()
                SelectionContainer {
                    val citationText = if (markdownBlocks == null && sourceLinks.isNotEmpty()) {
                        remember(message.text, message.openAiCitations, textColor) {
                            openAiCitedText(message.text, message.openAiCitations, textColor)
                        }
                    } else if (message.isImported && !isUser && !message.isError && !message.isPartial &&
                        message.importedSourceUrls.isNotEmpty()) {
                        remember(message.text, message.importedSourceUrls, textColor) {
                            importedOpenAiCitedText(message.text, message.importedSourceUrls, textColor)
                        }
                    } else null
                    if (markdownBlocks != null) {
                        ChatMarkdownContent(
                            markdown = markdownBlocks,
                            color = textColor,
                            // Same sensitive-clip copy as the message action, for one code or math block.
                            onCopySource = onCopyText,
                        )
                    } else if (citationText != null) {
                        Text(citationText, style = MaterialTheme.typography.bodyMedium, color = textColor, lineHeight = 21.sp)
                    } else {
                        // Screen readers get the same preview as the eye while collapsed, not the full prompt.
                        val previewSemantics = if (collapseLongText && overflowsPreview) {
                            Modifier.clearAndSetSemantics {
                                text = AnnotatedString(message.text.take(previewEnd).trimEnd() + "…")
                            }
                        } else {
                            Modifier
                        }
                        Box(modifier = previewSemantics) {
                            Text(
                                text = message.text,
                                style = MaterialTheme.typography.bodyMedium,
                                color = textColor,
                                lineHeight = 21.sp,
                                maxLines = if (collapseLongText) LONG_USER_MESSAGE_PREVIEW_LINES else Int.MAX_VALUE,
                                overflow = TextOverflow.Ellipsis,
                                onTextLayout = { layout ->
                                    if (collapseLongText) {
                                        overflowsPreview = layout.hasVisualOverflow
                                        previewEnd = layout.getLineEnd(layout.lineCount - 1, visibleEnd = true)
                                    }
                                },
                            )
                        }
                    }
                }
                if (isUser && overflowsPreview && !isExpanded) promptActions()

                if (message.provider == AiProvider.CLAUDE && message.isCompletedAssistantResponse()) {
                    message.claudeDocumentAnswer?.let { ClaudeDocumentCitations(it) }
                }

                if (!isUser) {
                    formatChatResponseDiagnostics(message)?.let { diagnostics ->
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = diagnostics,
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                            lineHeight = 14.sp,
                        )
                    }
                }

                if (!isUser && message.toolReceipts.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Column(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .background(MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.35f))
                            .padding(8.dp)
                            .testTag("tool_receipts_${message.id}"),
                    ) {
                        Text(
                            text = "Tool activity",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                        )
                        message.toolReceipts.forEachIndexed { index, receipt ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .semantics(mergeDescendants = true) {}
                                    .testTag("tool_receipt_${message.id}_$index"),
                            ) {
                                Text(
                                    text = "${receipt.toolName} · ${receipt.decision.toolReceiptLabel()}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                )
                                Text(
                                    text = "${receipt.inputScope} → ${receipt.destination} · ${receipt.outcome}",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontSize = 10.sp,
                                    lineHeight = 14.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }

                if (!isUser && message.activeProfileNotes.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.5f))
                            .padding(8.dp),
                    ) {
                        message.activeProfileNotes.forEach { note ->
                            Text(
                                text = "• $note",
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                lineHeight = 14.sp,
                            )
                        }
                    }
                }

                if (!isUser && message.skillCards.isNotEmpty()) {
                    val context = LocalContext.current
                    message.skillCards.forEachIndexed { index, card ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 6.dp)
                                .clip(MaterialTheme.shapes.small)
                                .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f))
                                .padding(start = 10.dp)
                                .testTag("skill_card_$index"),
                        ) {
                            Text(
                                text = card.title,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { ActiveSkillCardActivity.open(context, card) }) {
                                Text("Open")
                            }
                        }
                    }
                }

                if (!isUser) {
                    Spacer(Modifier.height(8.dp))
                    Row(
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (tables.isNotEmpty()) {
                            Box {
                                IconButton(
                                    onClick = {
                                        if (tables.size == 1) onViewTable(tables.single()) else showTableMenu = true
                                    },
                                    modifier = Modifier
                                        .size(28.dp)
                                        .testTag("btn_view_table_${message.id}"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.TableChart,
                                        contentDescription = markdownTableActionLabel(tables.first(), 0, tables.size)
                                            .takeIf { tables.size == 1 } ?: "View tables",
                                        modifier = Modifier.size(15.dp),
                                    )
                                }
                                DropdownMenu(expanded = showTableMenu, onDismissRequest = { showTableMenu = false }) {
                                    tables.forEachIndexed { index, table ->
                                        DropdownMenuItem(
                                            text = { Text(markdownTableActionLabel(table, index, tables.size)) },
                                            onClick = {
                                                showTableMenu = false
                                                onViewTable(table)
                                            },
                                            modifier = Modifier.testTag("btn_view_table_${message.id}_$index"),
                                        )
                                    }
                                }
                            }
                        }
                        IconButton(
                            onClick = { onOpenMarkdown(message) },
                            enabled = canOpenMarkdown,
                            modifier = Modifier
                                .size(28.dp)
                                .testTag("btn_open_response_markdown_${message.id}"),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Description,
                                contentDescription = "Open response as Markdown",
                                modifier = Modifier.size(15.dp),
                            )
                        }
                        if (canBranch) {
                            IconButton(
                                onClick = onBranch,
                                modifier = Modifier
                                    .size(28.dp)
                                    .testTag("btn_branch_from_${message.id}"),
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Outlined.CallSplit,
                                    contentDescription = "Branch from this reply",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(15.dp),
                                )
                            }
                        }
                        if (onSelectText != null) {
                            IconButton(
                                onClick = onSelectText,
                                modifier = Modifier
                                    .size(28.dp)
                                    .testTag("btn_select_text_${message.id}"),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.FormatQuote,
                                    contentDescription = "Select text or quote",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(15.dp),
                                )
                            }
                        }
                        IconButton(
                            onClick = { onCopyText(message.text) },
                            modifier = Modifier.size(28.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ContentCopy,
                                contentDescription = "Copy message",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(15.dp),
                            )
                        }
                    }
                }
            }
        }

        if (isUser && message.isQueued) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .padding(top = 2.dp, end = 4.dp)
                    .testTag("queued_message_${message.id}"),
            ) {
                Icon(
                    Icons.Outlined.CloudOff,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = "Will send when you're back online",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(
                    onClick = onEditQueued,
                    modifier = Modifier.testTag("btn_edit_queued_${message.id}"),
                ) { Text("Edit") }
                TextButton(
                    onClick = onCancelQueued,
                    modifier = Modifier.testTag("btn_cancel_queued_${message.id}"),
                ) { Text("Cancel") }
            }
        }
    }
}

@Composable
fun GeneratingIndicator(activeProviders: Set<AiProvider>) {
    val infiniteTransition = rememberInfiniteTransition(label = "dots")
    val alpha by infiniteTransition.animateFloat(
        initialValue = 0.3f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(600, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "alpha",
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(8.dp),
        horizontalAlignment = Alignment.Start,
    ) {
        Card(
            shape = MaterialTheme.shapes.medium,
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
            ),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = AccentCyan,
                )
                val providerNames = if (activeProviders.isEmpty()) {
                    "AI Assistant"
                } else {
                    activeProviders.joinToString(", ") { it.shortName }
                }
                Text(
                    text = "Generating response from $providerNames...",
                    style = MaterialTheme.typography.bodySmall,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.graphicsLayer { this.alpha = alpha },
                )
            }
        }
    }
}

@Composable
fun ApiKeySettingsDialog(
    currentKeys: ais.tee.data.model.ApiKeyConfig,
    onDismiss: () -> Unit,
    onSave: (
        gemini: String,
        openAi: String,
        claude: String,
        deepseek: String,
        kimi: String,
        mistral: String,
        openRouter: String,
        aiHubMix: String,
        vercel: String,
        xai: String,
        customEndpointUrl: String,
        customEndpointKey: String,
        customEndpointModel: String,
    ) -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    val context = LocalContext.current
    var geminiKey by remember { mutableStateOf(currentKeys.geminiKey) }
    var openAiKey by remember { mutableStateOf(currentKeys.openAiKey) }
    var claudeKey by remember { mutableStateOf(currentKeys.claudeKey) }
    var deepseekKey by remember { mutableStateOf(currentKeys.deepseekKey) }
    var kimiKey by remember { mutableStateOf(currentKeys.kimiKey) }
    var mistralKey by remember { mutableStateOf(currentKeys.mistralKey) }
    var openRouterKey by remember { mutableStateOf(currentKeys.openRouterKey) }
    var aiHubMixKey by remember { mutableStateOf(currentKeys.aiHubMixKey) }
    var vercelAiGatewayKey by remember { mutableStateOf(currentKeys.vercelAiGatewayKey) }
    var xaiKey by remember { mutableStateOf(currentKeys.xaiKey) }
    var customEndpointUrl by remember { mutableStateOf(currentKeys.customEndpointUrl) }
    var customEndpointKey by remember { mutableStateOf(currentKeys.customEndpointKey) }
    var customEndpointModel by remember { mutableStateOf(currentKeys.customEndpointModel) }
    val customEndpointUrlIsValid = customEndpointUrl.isBlank() ||
        customEndpointBaseUrlFromInput(customEndpointUrl) != null

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Default.Key, contentDescription = null, tint = AccentEmerald)
                Text("AI Provider API Keys", fontWeight = FontWeight.Bold)
            }
        },
        text = {
            Column(
                modifier = Modifier
                    // Android 15+: hidden from screen sharing even when Screen privacy is off.
                    .sensitiveContent()
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "Enter API keys for direct providers and optional gateways. Keys are stored locally on device.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                OutlinedTextField(
                    value = geminiKey,
                    onValueChange = { geminiKey = it },
                    label = { Text("Google Gemini API Key") },
                    placeholder = { Text("AIzaSy...") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    leadingIcon = {
                        Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = AccentCyan)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_gemini_api_key"),
                )

                OutlinedTextField(
                    value = openAiKey,
                    onValueChange = { openAiKey = it },
                    label = { Text("OpenAI API Key (ChatGPT)") },
                    placeholder = { Text("sk-...") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    leadingIcon = {
                        Icon(Icons.Default.SmartToy, contentDescription = null, tint = AccentEmerald)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_openai_api_key"),
                )

                Text(
                    text = "Eligible ChatGPT Pro and Business subscribers can claim API credits for a linked API organization. Plus is not eligible. Use a project API key from the linked organization; credits are separate from sign-in plan usage, expire at renewal and may be followed by paid usage.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = {
                    try {
                        uriHandler.openUri("https://developers.openai.com/api/docs/guides/chatgpt-api-credits")
                    } catch (_: IllegalArgumentException) {
                        Toast.makeText(context, "No browser is available.", Toast.LENGTH_SHORT).show()
                    } catch (_: ActivityNotFoundException) {
                        Toast.makeText(context, "No browser is available.", Toast.LENGTH_SHORT).show()
                    }
                }) { Text("API credit eligibility and claim") }
                TextButton(onClick = {
                    try {
                        uriHandler.openUri("https://platform.openai.com/settings/organization/billing/credit-grants")
                    } catch (_: IllegalArgumentException) {
                        Toast.makeText(context, "No browser is available.", Toast.LENGTH_SHORT).show()
                    } catch (_: ActivityNotFoundException) {
                        Toast.makeText(context, "No browser is available.", Toast.LENGTH_SHORT).show()
                    }
                }) { Text("View API credit grants") }

                ChatGptPlanSection()

                OutlinedTextField(
                    value = claudeKey,
                    onValueChange = { claudeKey = it },
                    label = { Text("Anthropic Claude API Key") },
                    placeholder = { Text("sk-ant-...") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    leadingIcon = {
                        Icon(Icons.Default.Flare, contentDescription = null, tint = AccentAmber)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_claude_api_key"),
                )

                OutlinedTextField(
                    value = deepseekKey,
                    onValueChange = { deepseekKey = it },
                    label = { Text("DeepSeek API Key") },
                    placeholder = { Text("sk-...") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    leadingIcon = {
                        Icon(Icons.Default.Psychology, contentDescription = null, tint = Color(0xFF2563EB))
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_deepseek_api_key"),
                )

                OutlinedTextField(
                    value = kimiKey,
                    onValueChange = { kimiKey = it },
                    label = { Text("Moonshot Kimi API Key") },
                    placeholder = { Text("sk-...") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    leadingIcon = {
                        Icon(Icons.Default.ElectricBolt, contentDescription = null, tint = Color(0xFF8B5CF6))
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_kimi_api_key"),
                )

                OutlinedTextField(
                    value = mistralKey,
                    onValueChange = { mistralKey = it },
                    label = { Text("Mistral API Key") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    leadingIcon = {
                        Icon(Icons.Default.FlashOn, contentDescription = null, tint = Color(0xFFFF7000))
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_mistral_api_key"),
                )

                OutlinedTextField(
                    value = openRouterKey,
                    onValueChange = { openRouterKey = it },
                    label = { Text("OpenRouter API Key") },
                    placeholder = { Text("sk-or-v1-...") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    leadingIcon = {
                        Icon(Icons.Default.Route, contentDescription = null, tint = Color(0xFF6366F1))
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_openrouter_api_key"),
                )

                OutlinedTextField(
                    value = aiHubMixKey,
                    onValueChange = { aiHubMixKey = it },
                    label = { Text("AIHubMix API Key") },
                    placeholder = { Text("sk-...") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    leadingIcon = {
                        Icon(Icons.Default.Cloud, contentDescription = null, tint = Color(0xFF14B8A6))
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_aihubmix_api_key"),
                )

                OutlinedTextField(
                    value = vercelAiGatewayKey,
                    onValueChange = { vercelAiGatewayKey = it },
                    label = { Text("Vercel AI Gateway Key") },
                    placeholder = { Text("AI Gateway key") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    leadingIcon = {
                        Icon(Icons.Default.Cloud, contentDescription = null, tint = Color(0xFF334155))
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_vercel_ai_gateway_key"),
                )

                OutlinedTextField(
                    value = xaiKey,
                    onValueChange = { xaiKey = it },
                    label = { Text("xAI API Key (Grok)") },
                    placeholder = { Text("xai-...") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    leadingIcon = {
                        Icon(Icons.Default.Bolt, contentDescription = null, tint = Color(0xFF111827))
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_xai_api_key"),
                )

                Text(
                    text = "Custom OpenAI-compatible endpoint. HTTPS only; for a local server " +
                        "(Ollama, LM Studio, llama.cpp) put it behind an HTTPS tunnel or proxy.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                OutlinedTextField(
                    value = customEndpointUrl,
                    onValueChange = { customEndpointUrl = it },
                    label = { Text("Custom endpoint base URL") },
                    placeholder = { Text("https://host/v1") },
                    singleLine = true,
                    isError = !customEndpointUrlIsValid,
                    supportingText = if (customEndpointUrlIsValid) {
                        null
                    } else {
                        { Text("Use an https:// base URL without query, fragment or credentials.") }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    leadingIcon = {
                        Icon(Icons.Default.Dns, contentDescription = null, tint = Color(0xFF0F766E))
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_custom_endpoint_url"),
                )

                OutlinedTextField(
                    value = customEndpointKey,
                    onValueChange = { customEndpointKey = it },
                    label = { Text("Custom endpoint key (optional)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    leadingIcon = {
                        Icon(Icons.Default.Key, contentDescription = null, tint = Color(0xFF0F766E))
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_custom_endpoint_key"),
                )

                OutlinedTextField(
                    value = customEndpointModel,
                    onValueChange = { customEndpointModel = it },
                    label = { Text("Custom endpoint model (optional)") },
                    placeholder = { Text("Needed only if the endpoint lists no models") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_custom_endpoint_model"),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        geminiKey, openAiKey, claudeKey, deepseekKey, kimiKey, mistralKey,
                        openRouterKey, aiHubMixKey,
                        vercelAiGatewayKey, xaiKey, customEndpointUrl, customEndpointKey, customEndpointModel,
                    )
                },
                enabled = customEndpointUrlIsValid,
                colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald),
                modifier = Modifier.testTag("btn_save_api_keys"),
            ) {
                Text("Save Keys")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("btn_cancel_api_keys"),
            ) {
                Text("Cancel")
            }
        },
        properties = DialogProperties(
            securePolicy = SecureFlagPolicy.SecureOn,
        ),
    )
}

fun getProviderColor(provider: AiProvider): Color {
    return when (provider) {
        AiProvider.GEMINI -> Color(0xFF0EA5E9)
        AiProvider.CHATGPT -> Color(0xFF10B981)
        AiProvider.CLAUDE -> Color(0xFFF59E0B)
        AiProvider.DEEPSEEK -> Color(0xFF2563EB)
        AiProvider.KIMI -> Color(0xFF8B5CF6)
        AiProvider.MISTRAL -> Color(0xFFFF7000)
        AiProvider.OPENROUTER -> Color(0xFF6366F1)
        AiProvider.AIHUBMIX -> Color(0xFF14B8A6)
        AiProvider.VERCEL -> Color(0xFF334155)
        AiProvider.XAI -> Color(0xFF111827)
        AiProvider.CUSTOM -> Color(0xFF0F766E)
        AiProvider.ALL -> Color(0xFF8B5CF6)
    }
}

@Composable
private fun ProjectLibraryDialog(
    archive: ProjectLibraryArchive,
    activeProjectId: String?,
    onSelectProject: (String) -> Unit,
    onCreateProject: (String) -> Unit,
    onOpenAsset: (ProjectLibraryAsset) -> Unit,
    onInsertAsset: ((ProjectLibraryAsset) -> Unit)?,
    onAskClaude: ((ProjectLibraryAsset) -> Unit)?,
    onDeleteAsset: (ProjectLibraryAsset) -> Unit,
    onDismiss: () -> Unit,
) {
    var newProjectName by remember { mutableStateOf("") }
    val selectedProjectId = activeProjectId
        ?.takeIf { id -> archive.projects.any { it.id == id } }
        ?: archive.projects.firstOrNull()?.id
    val assets = archive.assets
        .filter { it.projectId == selectedProjectId }
        .sortedByDescending { it.createdAtEpochMs }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Project Library") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(
                    "Conversation project",
                    style = MaterialTheme.typography.labelLarge,
                )
                archive.projects.forEach { project ->
                    FilterChip(
                        selected = project.id == selectedProjectId,
                        onClick = { onSelectProject(project.id) },
                        label = { Text(project.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = newProjectName,
                        onValueChange = { newProjectName = it.take(80) },
                        label = { Text("New project") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    FilledTonalButton(
                        onClick = {
                            val name = newProjectName.trim()
                            if (name.isNotEmpty()) {
                                onCreateProject(name)
                                newProjectName = ""
                            }
                        },
                        enabled = newProjectName.isNotBlank(),
                    ) {
                        Text("Add")
                    }
                }
                HorizontalDivider()
                Text(
                    "Assets",
                    style = MaterialTheme.typography.labelLarge,
                )
                if (assets.isEmpty()) {
                    Text(
                        "No assets in this project yet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    assets.forEach { asset ->
                        ListItem(
                            headlineContent = {
                                Text(asset.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            },
                            supportingContent = {
                                Column {
                                    Text("${asset.mediaType} · ${asset.sizeBytes} B · rev ${asset.revision}")
                                    if (onAskClaude != null && asset.canCiteInClaude()) {
                                        TextButton(onClick = { onAskClaude(asset) }) { Text("Ask Claude…") }
                                    }
                                }
                            },
                            trailingContent = {
                                Row {
                                    IconButton(onClick = { onOpenAsset(asset) }) {
                                        Icon(Icons.Outlined.OpenInNew, contentDescription = "Open asset")
                                    }
                                    if (onInsertAsset != null && asset.canInsertIntoDraft()) {
                                        IconButton(
                                            onClick = { onInsertAsset(asset) },
                                            modifier = Modifier.testTag("btn_insert_asset_${asset.id}"),
                                        ) {
                                            Icon(Icons.Outlined.PostAdd, contentDescription = "Insert into prompt")
                                        }
                                    }
                                    IconButton(onClick = { onDeleteAsset(asset) }) {
                                        Icon(Icons.Outlined.Delete, contentDescription = "Delete asset")
                                    }
                                }
                            },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}

@Composable
private fun IncognitoBadge() {
    Surface(
        shape = MaterialTheme.shapes.extraSmall,
        color = MaterialTheme.colorScheme.inverseSurface,
        modifier = Modifier.testTag("badge_incognito"),
    ) {
        Text(
            text = "INCOGNITO",
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
            style = MaterialTheme.typography.labelSmall,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.inverseOnSurface,
        )
    }
}

@Composable
internal fun IncognitoChatBanner(onSaveAsNormal: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        color = MaterialTheme.colorScheme.inverseSurface,
        modifier = modifier
            .fillMaxWidth()
            .testTag("banner_incognito_chat"),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        ) {
            Icon(
                Icons.Outlined.VisibilityOff,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.inverseOnSurface,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = "Incognito: not saved, no notifications or widgets. Leaving discards it.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.inverseOnSurface,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 10.dp),
            )
            TextButton(
                onClick = onSaveAsNormal,
                modifier = Modifier.testTag("btn_save_incognito_as_normal"),
            ) {
                Text("Save as normal chat", color = MaterialTheme.colorScheme.inversePrimary)
            }
        }
    }
}

@Composable
internal fun ChatContextWarningBanner(
    message: String,
    onSendAnyway: () -> Unit,
    onNewChat: () -> Unit,
    onDismiss: () -> Unit,
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 6.dp)
            .testTag("chat_context_warning"),
    ) {
        Column(modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp)) {
            Text(text = message, style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                TextButton(onClick = onDismiss, modifier = Modifier.testTag("btn_chat_context_dismiss")) {
                    Text("Dismiss")
                }
                TextButton(onClick = onNewChat, modifier = Modifier.testTag("btn_chat_context_new_chat")) {
                    Text("New chat")
                }
                TextButton(onClick = onSendAnyway, modifier = Modifier.testTag("btn_chat_context_send_anyway")) {
                    Text("Send anyway")
                }
            }
        }
    }
}

@Composable
private fun StarredMessagesDialog(
    messages: List<ModelChatMessage>,
    notes: Map<String, String>,
    onEditNote: (ModelChatMessage) -> Unit,
    onJump: (ModelChatMessage) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Starred messages") },
        text = {
            if (messages.isEmpty()) {
                Text("No starred messages in this chat.")
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.testTag("starred_messages_list"),
                ) {
                    items(messages, key = { it.id }) { message ->
                        val note = notes[message.id]
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(MaterialTheme.shapes.small)
                                    .clickable { onJump(message) }
                                    .padding(8.dp)
                                    .testTag("starred_message_${message.id}"),
                            ) {
                                Text(
                                    text = if (message.sender == CHAT_ROLE_USER) {
                                        "You"
                                    } else {
                                        message.provider?.shortName ?: "Assistant"
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Text(
                                    text = message.text.trim(),
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (note != null) {
                                    Text(
                                        text = "Note: $note",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontStyle = FontStyle.Italic,
                                        color = MaterialTheme.colorScheme.tertiary,
                                        modifier = Modifier.testTag("star_note_${message.id}"),
                                    )
                                }
                            }
                            IconButton(
                                onClick = { onEditNote(message) },
                                modifier = Modifier.testTag("btn_star_note_${message.id}"),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Edit,
                                    contentDescription = if (note == null) "Add note" else "Edit note",
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}

/** Edits the one-line local note on a starred message; saving an empty note removes it. */
@Composable
private fun StarNoteDialog(
    initialNote: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var note by rememberSaveable { mutableStateOf(initialNote) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initialNote.isEmpty()) "Add note" else "Edit note") },
        text = {
            OutlinedTextField(
                value = note,
                onValueChange = { note = clipNativeStarNote(it.replace('\n', ' ')) },
                singleLine = true,
                placeholder = { Text("Why this message matters") },
                supportingText = { Text("${note.length}/$MAX_NATIVE_STAR_NOTE_CHARS · stays on this device") },
                modifier = Modifier.fillMaxWidth().testTag("input_star_note"),
            )
        },
        confirmButton = {
            TextButton(onClick = { onSave(note) }, modifier = Modifier.testTag("btn_save_star_note")) {
                Text(if (note.isBlank() && initialNote.isNotEmpty()) "Remove" else "Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

private const val NATIVE_CHAT_TIMELINE_MIN_TURNS = 4
private const val LONG_USER_MESSAGE_PREVIEW_LINES = 8
private val NATIVE_CHAT_TIMELINE_TARGET_WIDTH = 48.dp

/** A thin rail of jump targets for long native chats: user turns as dots, starred messages as stars. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NativeChatTimelineRail(
    markers: List<NativeChatTimelineMarker>,
    messageCount: Int,
    onJump: (NativeChatTimelineMarker) -> Unit,
    modifier: Modifier = Modifier,
) {
    val lastIndex = (messageCount - 1).coerceAtLeast(1)
    BoxWithConstraints(
        modifier = modifier
            .fillMaxHeight()
            .width(NATIVE_CHAT_TIMELINE_TARGET_WIDTH)
            .testTag("native_chat_timeline"),
    ) {
        // Each marker owns a 48x48dp, non-overlapping tap target; only marker rows take touches,
        // so the rest of the rail leaves the message bubbles underneath tappable.
        val markerSize = 48.dp
        val density = LocalDensity.current
        val railPx = with(density) { maxHeight.toPx() }
        val markerPx = with(density) { markerSize.toPx() }
        // Never more markers than fit without overlapping, so each keeps a full-height tap target.
        val capacity = (railPx / markerPx).toInt().coerceAtLeast(1)
        val shown = remember(markers, capacity) { thinNativeChatTimeline(markers, capacity) }
        val offsets = remember(shown, lastIndex, railPx, markerPx) {
            spreadTimelineOffsets(
                ideal = shown.map { (railPx - markerPx) * it.messageIndex / lastIndex },
                minGap = markerPx,
                extent = railPx,
            )
        }
        shown.forEachIndexed { position, marker ->
            val offsetY = with(density) { offsets[position].toDp() }
            val description = when {
                marker.isStarred && marker.isUserTurn -> "Jump to starred turn ${marker.turnNumber}"
                marker.isStarred -> "Jump to starred reply in turn ${marker.turnNumber}"
                else -> "Jump to turn ${marker.turnNumber}"
            }
            // Long-press (or hover with a pointer) previews the turn without jumping.
            TooltipBox(
                positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
                tooltip = {
                    PlainTooltip(modifier = Modifier.testTag("timeline_preview_${marker.messageId}")) {
                        Text(marker.preview, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                },
                state = rememberTooltipState(),
                enableUserInput = marker.preview.isNotBlank(),
                modifier = Modifier.offset(y = offsetY),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(width = NATIVE_CHAT_TIMELINE_TARGET_WIDTH, height = markerSize)
                        .clickable(onClickLabel = description) { onJump(marker) }
                        .semantics { contentDescription = description }
                        .testTag("timeline_marker_${marker.messageId}"),
                ) {
                    if (marker.isStarred) {
                        Icon(
                            imageVector = Icons.Filled.Star,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(12.dp),
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)),
                        )
                    }
                }
            }
        }
    }
}

private fun KeyEvent.isCopyShortcut(): Boolean =
    key == Key.Copy || (isCtrlPressed && (key == Key.C || key == Key.Insert))

/** Toolbar that never shows, so selected chat text can only leave through the sensitive-clip Copy button. */
private object NoTextToolbar : TextToolbar {
    override val status: TextToolbarStatus = TextToolbarStatus.Hidden
    override fun hide() = Unit
    override fun showMenu(
        rect: Rect,
        onCopyRequested: (() -> Unit)?,
        onPasteRequested: (() -> Unit)?,
        onCutRequested: (() -> Unit)?,
        onSelectAllRequested: (() -> Unit)?,
    ) = Unit
}

/**
 * Shows a message's Markdown source for precise selection. Copy and Quote act on the selection, or
 * on the whole message when nothing is selected. Quoting only stages text in the composer.
 */
@Composable
internal fun SelectMessageTextDialog(
    messageId: String,
    text: String,
    onDismiss: () -> Unit,
    onCopy: (String) -> Unit,
    onQuote: (String) -> Unit,
    onHandOff: ((String) -> Unit)? = null,
) {
    var value by remember(messageId) { mutableStateOf(TextFieldValue(text)) }
    val selection = value.selection
    val hasSelection = !selection.collapsed
    val excerpt = if (hasSelection) value.text.substring(selection.min, selection.max) else value.text
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Select text") },
        text = {
            CompositionLocalProvider(LocalTextToolbar provides NoTextToolbar) {
                OutlinedTextField(
                    value = value,
                    // Read-only: keep the snapshot text and accept selection changes only.
                    onValueChange = { changed -> value = value.copy(selection = changed.selection) },
                    readOnly = true,
                    textStyle = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        // Hardware-keyboard copy bypasses the toolbar; send it through the sensitive clip.
                        .onPreviewKeyEvent { event ->
                            if (event.type == KeyEventType.KeyDown && event.isCopyShortcut()) {
                                if (excerpt.isNotEmpty()) onCopy(excerpt)
                                true
                            } else {
                                false
                            }
                        }
                        .testTag("select_text_field"),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onQuote(excerpt) },
                enabled = excerpt.isNotBlank(),
                modifier = Modifier.testTag("btn_quote_selection"),
            ) {
                Text(if (hasSelection) "Quote selection" else "Quote all")
            }
        },
        dismissButton = {
            FlowRow {
                if (onHandOff != null) {
                    TextButton(
                        onClick = { onHandOff(excerpt) },
                        enabled = excerpt.isNotBlank(),
                        modifier = Modifier.testTag("btn_handoff_selection"),
                    ) {
                        Text("Hand off")
                    }
                }
                TextButton(
                    onClick = { onCopy(excerpt) },
                    enabled = excerpt.isNotEmpty(),
                    modifier = Modifier.testTag("btn_copy_selection"),
                ) {
                    Text(if (hasSelection) "Copy selection" else "Copy all")
                }
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        },
    )
}
