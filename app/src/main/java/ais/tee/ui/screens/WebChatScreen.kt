package ais.tee.ui.screens

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ComponentCallbacks2
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.webkit.*
import androidx.activity.compose.BackHandler
import androidx.activity.result.ActivityResult
import androidx.compose.animation.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffoldDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import ais.tee.share.copyPlainTextToClipboard
import ais.tee.data.model.WebAiService
import ais.tee.data.model.WebProviderLayout
import ais.tee.data.model.onboardingCapabilities
import ais.tee.data.preferences.WebChatPreferencesStore
import ais.tee.data.preferences.webTextZoomOptions
import ais.tee.data.preferences.WebChatDraftJournal
import ais.tee.R
import ais.tee.data.model.webChatSections
import ais.tee.data.model.filterWebChatSections
import ais.tee.data.model.WebChatActivityStatus
import ais.tee.data.model.WebChatGenerationObservation
import ais.tee.data.model.markWebChatActivityRead
import ais.tee.data.model.webChatActivityStatusAfterEviction
import ais.tee.share.IncomingSharePayload
import ais.tee.ui.theme.*
import ais.tee.data.model.brandMark
import ais.tee.ui.components.AiBrandIcon
import ais.tee.ui.components.brandMarkDrawable
import ais.tee.ui.viewmodel.StudioUiState
import ais.tee.ui.viewmodel.StudioViewModel
import ais.tee.web.ProviderDiagnosticEvent
import ais.tee.web.ProviderDiagnosticLogStore
import ais.tee.web.ProviderDiagnosticsProbeResult
import ais.tee.web.ProviderWebRegistry
import ais.tee.web.WebTrackerBlocking
import ais.tee.web.WebUserTurnDirection
import ais.tee.web.WebUserTurnJumpResult
import ais.tee.web.jumpToWebUserTurn
import ais.tee.web.webUserTurnNavigationEnabled
import ais.tee.web.StudioPromptApplyResult
import ais.tee.web.probeProviderDiagnostics
import ais.tee.web.providerDiagnosticsHost
import ais.tee.web.providerDiagnosticsPageHost
import ais.tee.web.providerDiagnosticsDocumentMatches
import ais.tee.web.acknowledgeProviderGenerationCompletion
import ais.tee.web.applyProviderWebTweaks
import ais.tee.web.applyStudioPromptToFocusedEditor
import ais.tee.web.installProviderGenerationTracker
import ais.tee.web.installStudioPromptTargetTracker
import ais.tee.web.probeProviderGenerationActivity
import ais.tee.web.probeProviderGenerationActivityWithToken
import ais.tee.web.providerUrlMatches
import ais.tee.web.providerGenerationTrackingSupported
import ais.tee.web.sanitizeProviderAcceptTypes
import ais.tee.web.setProviderGenerationTrackerSelected
import ais.tee.web.stopProviderGenerationTracker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

private val comfortableWebWidth = 720.dp
private const val WEB_ACTIVITY_POLL_MS = 1_200L
private const val LRU_GENERATION_PROBE_TIMEOUT_MS = 500L
private const val ROUTINE_ACTIVITY_PROBE_TIMEOUT_MS = 5_000L
private const val RENDERER_INACTIVITY_CONFIRM_DELAY_MS = 500L

internal fun studioPromptForWebChat(renderedInstructions: String): String? =
    renderedInstructions.takeUnless(String::isBlank)

internal fun webProviderNavigationIsPersistent(type: NavigationSuiteType): Boolean =
    type == NavigationSuiteType.NavigationRail ||
        type == NavigationSuiteType.WideNavigationRailCollapsed ||
        type == NavigationSuiteType.WideNavigationRailExpanded

internal enum class WebViewEvictionMode {
    NONE,
    PRESERVE_GENERATING,
    SELECTED_ONLY
}

@Suppress("DEPRECATION")
internal fun webViewEvictionModeForTrimMemory(level: Int): WebViewEvictionMode = when {
    level == ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> WebViewEvictionMode.NONE
    level >= ComponentCallbacks2.TRIM_MEMORY_MODERATE -> WebViewEvictionMode.SELECTED_ONLY
    level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND -> WebViewEvictionMode.PRESERVE_GENERATING
    level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> WebViewEvictionMode.SELECTED_ONLY
    level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> WebViewEvictionMode.PRESERVE_GENERATING
    else -> WebViewEvictionMode.NONE
}

internal fun webServicesToKeepAfterMemoryPressure(
    liveServices: List<WebAiService>,
    selectedService: WebAiService,
    generatingServices: Set<WebAiService>,
    webChatActive: Boolean,
    mode: WebViewEvictionMode
): List<WebAiService> = when (mode) {
    WebViewEvictionMode.NONE -> liveServices
    WebViewEvictionMode.PRESERVE_GENERATING -> liveServices.filter { service ->
        service == selectedService || service in generatingServices
    }
    WebViewEvictionMode.SELECTED_ONLY -> if (webChatActive) {
        nextWebViewLru(emptyList(), selectedService)
    } else emptyList()
}

internal data class PendingFileChooser(
    val service: WebAiService,
    val requestId: Int,
    val callback: ValueCallback<Array<Uri>>
)

private data class PendingSharedUploadConfirmation(
    val service: WebAiService,
    val shareId: Long,
    val uris: List<Uri>,
    val callback: ValueCallback<Array<Uri>>,
    val requestId: Int
)

private data class PendingSharedTextInsertion(
    val service: WebAiService,
    val shareId: Long,
    val webView: WebView
)

private data class PendingDraftTextInsertion(
    val service: WebAiService,
    val draftId: String,
    val webView: WebView
)

private data class WebGenerationProbeTarget(
    val service: WebAiService,
    val webView: WebView,
    val documentRevision: Int,
    val url: String?
)

/** Hosts account-backed AI services with mobile-first WebView controls. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WebChatScreen(
    viewModel: StudioViewModel,
    uiState: StudioUiState,
    filePickerSlot: WebFilePickerSlot<PendingFileChooser>,
    onOpenNativeCompare: () -> Unit,
    onOpenStudio: () -> Unit,
    isActive: Boolean,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    var findSession by remember { mutableStateOf<WebFindInPageSession?>(null) }

    fun closeFindInPage(rendererGone: Boolean = false) {
        val session = findSession ?: return
        findSession = null
        session.close(rendererGone)
        focusManager.clearFocus()
        keyboard?.hide()
    }
    // SPA pushState/replaceState may not trigger WebViewClient navigation callbacks.
    // Compare successive JS locations only while Find is active, never the two JSON encodings.
    val webChatActive by rememberUpdatedState(isActive)
    LaunchedEffect(findSession, isActive) {
        if (!isActive) return@LaunchedEffect
        val activeSearch = findSession ?: return@LaunchedEffect
        var stableLocation: String? = null
        var candidateLocation: String? = null
        var candidateReads = 0
        while (findSession === activeSearch && webChatActive) {
            activeSearch.webView.evaluateJavascript("window.location.href") { observed ->
                if (webChatActive && findSession === activeSearch) {
                    val location = runCatching {
                        org.json.JSONTokener(observed).nextValue() as? String
                    }.getOrNull()
                    if (location != null) {
                        if (stableLocation == null || activeSearch.query.isBlank()) {
                            stableLocation = location
                            candidateLocation = null
                            candidateReads = 0
                        } else if (location != stableLocation) {
                            candidateReads = if (candidateLocation == location) candidateReads + 1 else 1
                            candidateLocation = location
                            if (candidateReads >= 2) closeFindInPage()
                        } else {
                            candidateLocation = null
                            candidateReads = 0
                        }
                    }
                }
            }
            delay(300L)
        }
    }
    val navigationSuiteType = NavigationSuiteScaffoldDefaults.navigationSuiteType(
        currentWindowAdaptiveInfoV2()
    )
    val persistentProviderNavigation = webProviderNavigationIsPersistent(navigationSuiteType)
    var providerPanelExpanded by rememberSaveable { mutableStateOf(true) }
    var editingProviders by rememberSaveable { mutableStateOf(false) }
    val providerSearchQuery = rememberSaveable { mutableStateOf("") }
    val providerListScroll = rememberScrollState()
    val providerRecentScroll = rememberScrollState()
    val selectedService by rememberUpdatedState(uiState.selectedWebService)
    var showSignInHelp by remember(selectedService, isActive) { mutableStateOf(false) }
    val webPreferences = remember(context.applicationContext) {
        WebChatPreferencesStore(context.applicationContext)
    }
    val recentWebServices = remember(selectedService) { webPreferences.loadRecentWebServices() }
    var webSettingsRevision by remember { mutableIntStateOf(0) }
    // One stable holder: long-lived WebView callbacks must see later changes.
    val disabledActivityTracking = remember {
        mutableStateOf(webPreferences.loadDisabledActivityTrackingServices())
    }
    fun tracksActivity(service: WebAiService): Boolean =
        providerGenerationTrackingSupported(service) && service !in disabledActivityTracking.value
    var preferredIdentityMethod by remember(webSettingsRevision) {
        mutableStateOf(webPreferences.loadPreferredIdentityMethod())
    }
    var comfortableWidth by remember(selectedService, webSettingsRevision) {
        mutableStateOf(webPreferences.loadComfortableWidth(selectedService))
    }
    var webTextZoom by remember(selectedService, webSettingsRevision) {
        mutableStateOf(webPreferences.loadTextZoom(selectedService))
    }
    var trackerBlockingEnabled by remember(selectedService, webSettingsRevision) {
        mutableStateOf(webPreferences.loadTrackerBlocking(selectedService))
    }
    val browserLaunchFailure = stringResource(R.string.web_sign_in_browser_failure)
    val currentPendingWebShare by rememberUpdatedState(uiState.pendingWebShare)
    val currentPendingWebDraft by rememberUpdatedState(uiState.pendingWebDraft)
    var currentUrl by remember { mutableStateOf(selectedService.url) }
    var loadingProgress by remember { mutableIntStateOf(0) }
    var isLoading by remember { mutableStateOf(false) }
    var canGoBack by remember { mutableStateOf(false) }
    var canGoForward by remember { mutableStateOf(false) }
    var showPromptHelperDialog by remember(selectedService) { mutableStateOf(false) }
    var showPromptVaultDialog by remember(selectedService, isActive) { mutableStateOf(false) }
    var draftVaultServiceId by rememberSaveable { mutableStateOf<String?>(null) }
    var showDraftVault by rememberSaveable(selectedService, isActive) { mutableStateOf(false) }
    var bookmarksServiceId by rememberSaveable { mutableStateOf<String?>(null) }
    val bookmarkBackup = rememberWebChatBookmarkBackupActions(viewModel::showSnackbar)
    val settingsBackup = rememberWebChatSettingsBackupActions(
        onMessage = viewModel::showSnackbar,
        onRestored = {
            webSettingsRevision++
            viewModel.saveWebProviderLayout(webPreferences.loadProviderLayout())
        },
    )
    val promptVaultTransfer = rememberWebPromptVaultTransfer(viewModel)
    var showProviderDiagnosticsDialog by remember { mutableStateOf(false) }
    var diagnosticLogEnabled by remember { mutableStateOf(webPreferences.loadDiagnosticLogEnabled()) }
    // Sync synchronously during composition: WebView creation and loadUrl run in the same
    // composition pass, so a LaunchedEffect would drop the first page events.
    ProviderDiagnosticLogStore.syncEnabled(diagnosticLogEnabled)
    var showClearProviderSessionsDialog by remember { mutableStateOf(false) }
    var diagnosticsProbeResult by remember { mutableStateOf<ProviderDiagnosticsProbeResult?>(null) }
    var diagnosticsProbeRequestId by remember { mutableIntStateOf(0) }
    var pendingExternalIntentUri by remember { mutableStateOf<Uri?>(null) }
    var pendingSharedUploadConfirmation by remember {
        mutableStateOf<PendingSharedUploadConfirmation?>(null)
    }
    val pendingSharedTextInsertion = remember {
        mutableStateOf<PendingSharedTextInsertion?>(null)
    }
    val pendingDraftTextInsertion = remember {
        mutableStateOf<PendingDraftTextInsertion?>(null)
    }
    var nextFileChooserRequestId by remember { mutableIntStateOf(0) }
    val fileChooserLatestRequestIds = remember { mutableStateMapOf<WebAiService, Int>() }
    val fileChooserRequestCounts = remember { mutableStateMapOf<WebAiService, Int>() }
    val fileChooserAcceptTypes = remember { mutableStateMapOf<WebAiService, String>() }
    val fileChooserModes = remember { mutableStateMapOf<WebAiService, String>() }
    val fileChooserHosts = remember { mutableStateMapOf<WebAiService, String>() }
    val fileChooserOutcomes = remember { mutableStateMapOf<WebAiService, String>() }
    val documentRevisions = remember { mutableStateMapOf<WebAiService, Int>() }

    fun recordFileChooserRequest(
        service: WebAiService,
        params: WebChromeClient.FileChooserParams,
        pageUrl: String?,
        outcome: String
    ): Int {
        val requestId = nextFileChooserRequestId + 1
        nextFileChooserRequestId = requestId
        fileChooserLatestRequestIds[service] = requestId
        fileChooserRequestCounts[service] = (fileChooserRequestCounts[service] ?: 0) + 1
        fileChooserHosts[service] = providerDiagnosticsPageHost(service, pageUrl)
        fileChooserModes[service] = when (params.mode) {
            WebChromeClient.FileChooserParams.MODE_OPEN -> "single"
            WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE -> "multiple"
            WebChromeClient.FileChooserParams.MODE_SAVE -> "save"
            else -> "other (${params.mode})"
        }
        fileChooserAcceptTypes[service] = sanitizeProviderAcceptTypes(params.acceptTypes)
        fileChooserOutcomes[service] = outcome
        return requestId
    }

    fun updateFileChooserOutcome(service: WebAiService, requestId: Int, outcome: String) {
        if (fileChooserLatestRequestIds[service] == requestId) {
            fileChooserOutcomes[service] = outcome
        }
    }

    LaunchedEffect(uiState.pendingWebShare?.id, uiState.pendingWebShare?.service) {
        val confirmation = pendingSharedUploadConfirmation ?: return@LaunchedEffect
        val pending = uiState.pendingWebShare
        if (pending == null || pending.id != confirmation.shareId || pending.service != confirmation.service) {
            pendingSharedUploadConfirmation = null
            updateFileChooserOutcome(
                confirmation.service,
                confirmation.requestId,
                "shared upload stale / cancelled"
            )
            confirmation.callback.onReceiveValue(null)
        }
    }

    fun deliverFileChooserResult(request: PendingFileChooser, result: ActivityResult) {
        val resultData = result.data
        val selectedUris = if (result.resultCode == Activity.RESULT_OK && resultData != null) {
            WebChromeClient.FileChooserParams.parseResult(result.resultCode, resultData)
                ?.filter { isAllowedUploadUri(context, it) }
                ?.toTypedArray()
                ?.takeIf { it.isNotEmpty() }
        } else null
        updateFileChooserOutcome(
            request.service,
            request.requestId,
            selectedUris?.let { uris -> "selected (${uris.size})" }
                ?: "cancelled / no accepted file"
        )
        request.callback.onReceiveValue(selectedUris)
    }

    var liveServices by remember { mutableStateOf(nextWebViewLru(emptyList(), selectedService)) }
    val webViewMap = remember { mutableStateMapOf<WebAiService, WebView>() }
    val activityPollGate = remember { WebActivityPollGate<WebView>() }
    val lastKnownUrls = remember { mutableStateMapOf<WebAiService, String>() }
    val activityStatuses = remember { mutableStateMapOf<WebAiService, WebChatActivityStatus>() }
    val desktopModes = remember { mutableStateMapOf<WebAiService, Boolean>() }
    val pendingDesktopModes = remember { mutableStateMapOf<WebAiService, Boolean>() }
    val providerFavicons = remember { mutableStateMapOf<WebAiService, Bitmap>() }
    val webViewInstanceRevisions = remember { mutableStateMapOf<WebAiService, Int>() }
    val rendererCrashServices = remember { mutableStateMapOf<WebAiService, Boolean>() }
    val deferredRendererRecoveryServices = remember { mutableStateMapOf<WebAiService, Boolean>() }
    val rendererInactivityConfirmed = remember { mutableStateMapOf<WebAiService, Boolean>() }
    val rendererPriorityProbeRequestIds = remember { mutableMapOf<WebAiService, Int>() }
    val currentSelectedService by rememberUpdatedState(selectedService)
    val currentIsActive by rememberUpdatedState(isActive)
    var livePoolDecisionRequestId by remember { mutableIntStateOf(0) }

    fun releasePendingTextClaimsFor(webView: WebView) {
        pendingSharedTextInsertion.value
            ?.takeIf { it.webView === webView }
            ?.let { insertion ->
                pendingSharedTextInsertion.value = null
                viewModel.releasePendingWebShareTextClaim(insertion.service, insertion.shareId)
            }
        pendingDraftTextInsertion.value
            ?.takeIf { it.webView === webView }
            ?.let { insertion ->
                pendingDraftTextInsertion.value = null
                viewModel.releasePendingWebDraftClaim(insertion.service, insertion.draftId)
            }
    }
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val drawerScope = rememberCoroutineScope()
    // Defer store initialization until navigation actually needs it, off the UI thread.
    val draftJournal = remember(context.applicationContext) {
        lazy { WebChatDraftJournal(context.applicationContext) }
    }
    var draftPresenceRefresh by remember { mutableIntStateOf(0) }
    var providersWithDrafts by remember { mutableStateOf<Set<WebAiService>>(emptySet()) }
    val showDraftPresence = isActive && if (persistentProviderNavigation) {
        providerPanelExpanded
    } else drawerState.targetValue == DrawerValue.Open
    LaunchedEffect(showDraftPresence, draftPresenceRefresh, draftJournal) {
        if (showDraftPresence) {
            providersWithDrafts = withContext(Dispatchers.IO) {
                draftJournal.value.providersWithDrafts()
            }
        } else {
            providersWithDrafts = emptySet()
        }
    }

    LaunchedEffect(isActive) {
        if (!isActive) drawerState.close()
    }

    fun bumpWebViewInstance(service: WebAiService) {
        webViewInstanceRevisions[service] = (webViewInstanceRevisions[service] ?: 0) + 1
    }

    LaunchedEffect(isActive, selectedService) {
        if (!isActive || selectedService.browserOnly) return@LaunchedEffect
        if (selectedService !in liveServices) {
            liveServices = nextWebViewLru(liveServices, selectedService)
        }
        if (deferredRendererRecoveryServices.remove(selectedService) == true) {
            bumpWebViewInstance(selectedService)
        }
    }

    fun cancelPendingUploadFor(service: WebAiService, outcome: String) {
        filePickerSlot.cancelIf { it.service == service }?.let { request ->
            updateFileChooserOutcome(service, request.requestId, outcome)
            request.callback.onReceiveValue(null)
        }
        pendingSharedUploadConfirmation
            ?.takeIf { it.service == service }
            ?.let { confirmation ->
                pendingSharedUploadConfirmation = null
                updateFileChooserOutcome(service, confirmation.requestId, outcome)
                confirmation.callback.onReceiveValue(null)
            }
    }

    fun invalidateRendererWaiveEligibility(service: WebAiService): Int {
        rendererInactivityConfirmed[service] = false
        val requestId = (rendererPriorityProbeRequestIds[service] ?: 0) + 1
        rendererPriorityProbeRequestIds[service] = requestId
        return requestId
    }

    fun applyActivityTracking(disabled: Set<WebAiService>) {
        val reenabled = disabledActivityTracking.value - disabled
        disabledActivityTracking.value = disabled
        // A loaded page needs its observer back, with the real selection, before the next poll.
        reenabled.forEach { service ->
            val webView = webViewMap[service] ?: return@forEach
            val isSelected = service == currentSelectedService
            installProviderGenerationTracker(webView, service, isSelected)
            setProviderGenerationTrackerSelected(webView, service, isSelected)
        }
        // An untracked provider has unknown state: stop watching the page, cancel delayed probes
        // and drop its badges.
        disabled.forEach { service ->
            invalidateRendererWaiveEligibility(service)
            webViewMap[service]?.let { stopProviderGenerationTracker(it, service) }
            activityStatuses.remove(service)
        }
    }

    LaunchedEffect(webSettingsRevision) {
        applyActivityTracking(webPreferences.loadDisabledActivityTrackingServices())
    }

    fun protectRendererUntilFreshInactivity(service: WebAiService) {
        val requestId = invalidateRendererWaiveEligibility(service)
        val webView = webViewMap[service] ?: return
        if (!tracksActivity(service)) return
        val expectedRevision = documentRevisions[service] ?: 0
        val expectedUrl = webView.url
        drawerScope.launch {
            delay(RENDERER_INACTIVITY_CONFIRM_DELAY_MS)
            if (rendererPriorityProbeRequestIds[service] != requestId || webViewMap[service] !== webView) return@launch
            probeProviderGenerationActivity(webView, service, consumeCompletion = false) { observation ->
                if (rendererPriorityProbeRequestIds[service] != requestId || webViewMap[service] !== webView) return@probeProviderGenerationActivity
                val sameDocument = webGenerationProbeDocumentMatches(
                    expectedRevision, documentRevisions[service] ?: 0, expectedUrl, webView.url
                )
                rendererInactivityConfirmed[service] = sameDocument && rendererInactivityConfirmedByObservation(observation)
            }
        }
    }

    fun handleRendererGone(service: WebAiService, deadView: WebView, didCrash: Boolean) {
        if (findSession?.webView === deadView) closeFindInPage(rendererGone = true)
        val isCurrentInstance = webViewMap[service] === deadView
        releasePendingTextClaimsFor(deadView)
        activityPollGate.forget(deadView)
        if (isCurrentInstance) {
            invalidateRendererWaiveEligibility(service)
            // Renderer loss must not cancel an in-flight provider selection. Existing
            // probe callbacks/timeouts will settle this dead target as UNKNOWN via
            // the document-revision and WebView-identity guards below.
            documentRevisions[service] = (documentRevisions[service] ?: 0) + 1
            cancelPendingUploadFor(service, "renderer terminated")
            activityStatuses[service]?.let { status ->
                activityStatuses[service] = webChatActivityStatusAfterEviction(status)
            }
            webViewMap.remove(service)
            if (currentSelectedService == service) {
                canGoBack = false
                canGoForward = false
                loadingProgress = 0
                isLoading = false
                currentUrl = lastKnownUrls[service] ?: service.url
            }
            val isSelectedService = currentSelectedService == service
            when (
                webRendererRecoveryAction(
                    didCrash = didCrash,
                    isSelected = isSelectedService,
                    isWebChatActive = currentIsActive
                )
            ) {
                WebRendererRecoveryAction.RECREATE_LAST_URL -> {
                    rendererCrashServices.remove(service)
                    deferredRendererRecoveryServices.remove(service)
                    bumpWebViewInstance(service)
                }
                WebRendererRecoveryAction.DEFER_UNTIL_ACTIVE -> {
                    rendererCrashServices.remove(service)
                    deferredRendererRecoveryServices[service] = true
                    liveServices = liveServices.filterNot { it == service }
                }
                WebRendererRecoveryAction.EVICT_UNTIL_SELECTED -> {
                    rendererCrashServices.remove(service)
                    deferredRendererRecoveryServices.remove(service)
                    liveServices = liveServices.filterNot { it == service }
                }
                WebRendererRecoveryAction.REQUIRE_USER_RETRY -> {
                    deferredRendererRecoveryServices.remove(service)
                    rendererCrashServices[service] = true
                    if (!isSelectedService) {
                        liveServices = liveServices.filterNot { it == service }
                    }
                    viewModel.showSnackbar("${service.shortName} web renderer crashed")
                }
            }
        }
        releaseTerminatedWebView(deadView)
    }

    fun retryRendererAfterCrash(service: WebAiService, reopenConversation: Boolean = false) {
        if (rendererCrashServices.remove(service) != true) return
        deferredRendererRecoveryServices.remove(service)
        val targetUrl = if (reopenConversation) {
            webRendererCrashConversationUrl(service, lastKnownUrls[service]) ?: service.url
        } else service.url
        lastKnownUrls[service] = targetUrl
        if (selectedService == service) currentUrl = targetUrl
        bumpWebViewInstance(service)
    }

    fun updateLiveServices(nextServices: List<WebAiService>) {
        val evictedServices = liveServices.filterNot(nextServices.toSet()::contains)
        evictedServices.forEach { service ->
            invalidateRendererWaiveEligibility(service)
            activityStatuses[service]?.let { status ->
                activityStatuses[service] = webChatActivityStatusAfterEviction(status)
            }
        }
        liveServices = nextServices
    }

    fun applyPendingDesktopModeIfSafe(
        service: WebAiService,
        observation: WebChatGenerationObservation
    ) {
        if (service != currentSelectedService) return
        val nextDesktopMode = pendingDesktopModes[service] ?: return
        val webView = webViewMap[service] ?: return
        val pageUrl = webView.url
        val isStableOffProviderPage = pageUrl != null &&
            !providerUrlMatches(service, pageUrl) &&
            webView.progress >= 100
        if (!shouldApplyPendingDesktopMode(
                observation = observation,
                trackingSupported = tracksActivity(service),
                isStableOffProviderPage = isStableOffProviderPage
            )
        ) return
        pendingDesktopModes.remove(service)
        desktopModes[service] = nextDesktopMode
        applyUserAgent(webView, nextDesktopMode)
        webView.reload()
    }

    fun probeServiceActivity(service: WebAiService) {
        if (!tracksActivity(service)) return
        val webView = webViewMap[service] ?: return
        val ticket = activityPollGate.begin(webView) ?: return
        drawerScope.launch {
            delay(ROUTINE_ACTIVITY_PROBE_TIMEOUT_MS)
            activityPollGate.abandon(webView, ticket)
        }
        val expectedRevision = documentRevisions[service] ?: 0
        val expectedUrl = webView.url
        probeProviderGenerationActivityWithToken(webView, service, consumeCompletion = false) { result ->
            if (!activityPollGate.finish(webView, ticket)) return@probeProviderGenerationActivityWithToken
            val observation = result.observation
            val completionSeq = result.completionSeq
            val mappedWebView = webViewMap[service]
            // Reject stale results: navigation bumps the revision; eviction keeps it but skips the URL check.
            if (!routineActivityResultIsCurrent(
                    expectedRevision,
                    documentRevisions[service] ?: 0,
                    mappedWebView === webView,
                    expectedUrl,
                    webView.url
                )
            ) return@probeProviderGenerationActivityWithToken
            // Evicted views are destroyed: nothing left to acknowledge. The token guards against
            // erasing a newer completion that landed between the probe and this ack.
            if (mappedWebView === webView && completionSeq != null && (
                    observation == WebChatGenerationObservation.COMPLETED ||
                        observation == WebChatGenerationObservation.COMPLETED_WHILE_SELECTED
                    )
            ) {
                acknowledgeProviderGenerationCompletion(webView, service, completionSeq)
            }
            val shouldApply = shouldApplyWebChatObservation(
                observation = observation,
                isLiveService = service in liveServices,
                isSameWebView = mappedWebView === webView,
                hasCurrentWebView = mappedWebView != null
            )
            if (!shouldApply || !tracksActivity(service)) return@probeProviderGenerationActivityWithToken
            rendererInactivityConfirmed[service] = rendererInactivityConfirmedAfterObservation(
                wasConfirmed = rendererInactivityConfirmed[service] == true,
                observation = observation
            )
            val previous = activityStatuses[service] ?: WebChatActivityStatus.IDLE
            activityStatuses[service] = nextObservedWebChatActivityStatus(
                previous = previous,
                observation = observation,
                isSelected = currentSelectedService == service,
                isLiveService = service in liveServices
            )
            applyPendingDesktopModeIfSafe(service, observation)
        }
    }

    fun finishActivateService(
        service: WebAiService,
        protectedServices: Set<WebAiService>
    ) {
        val previousService = currentSelectedService
        if (previousService != service) {
            closeFindInPage()
            webViewMap[previousService]?.let { webView ->
                setProviderGenerationTrackerSelected(webView, previousService, isSelected = false)
            }
            protectRendererUntilFreshInactivity(previousService)
            invalidateRendererWaiveEligibility(service)
            webViewMap[service]?.let { webView ->
                setProviderGenerationTrackerSelected(webView, service, isSelected = true)
            }
        }
        val nextWebView = webViewMap[service]
        currentUrl = nextWebView?.url ?: lastKnownUrls[service] ?: service.url
        canGoBack = nextWebView?.canGoBack() ?: false
        canGoForward = nextWebView?.canGoForward() ?: false
        loadingProgress = nextWebView?.progress ?: 0
        isLoading = nextWebView?.let { it.progress < 100 } ?: false
        viewModel.selectWebService(service)
        activityStatuses[service]?.let { status ->
            activityStatuses[service] = markWebChatActivityRead(status)
        }
        val crashedServices = rendererCrashServices.filterValues { it }.keys.toSet()
        val eligibleLiveServices = webServicesForActivation(
            current = liveServices,
            activationTarget = service,
            crashedServices = crashedServices
        )
        updateLiveServices(nextWebViewLru(eligibleLiveServices, service, protectedServices))
    }

    fun currentGeneratingServices(): Set<WebAiService> = activityStatuses
        .filterValues { it == WebChatActivityStatus.GENERATING }
        .keys
        .toSet()

    fun generationProbeTargets(services: List<WebAiService>): List<WebGenerationProbeTarget> =
        services.mapNotNull { candidate ->
            val webView = webViewMap[candidate] ?: return@mapNotNull null
            if (!tracksActivity(candidate)) return@mapNotNull null
            WebGenerationProbeTarget(
                service = candidate,
                webView = webView,
                documentRevision = documentRevisions[candidate] ?: 0,
                url = webView.url
            )
        }

    fun activateWithoutProbe(
        service: WebAiService,
        knownGenerating: Set<WebAiService>
    ) {
        livePoolDecisionRequestId++
        finishActivateService(service, knownGenerating)
    }

    fun probeBeforeActivatingService(
        service: WebAiService,
        knownGenerating: Set<WebAiService>,
        probeTargets: List<WebGenerationProbeTarget>
    ) {
        val requestId = ++livePoolDecisionRequestId
        val observations = mutableMapOf<WebAiService, WebChatGenerationObservation>()
        val probeTargetsByService = probeTargets.associateBy(WebGenerationProbeTarget::service)
        var remaining = probeTargets.size

        fun finishProbeDecisionIfReady() {
            if (remaining != 0 || requestId != livePoolDecisionRequestId) return
            val invalidatedServices = mutableSetOf<WebAiService>()
            val validatedObservations = observations.mapValues { (observedService, freshObservation) ->
                val target = probeTargetsByService[observedService]
                if (target == null || webViewMap[observedService] !== target.webView) {
                    invalidatedServices += observedService
                    WebChatGenerationObservation.UNKNOWN
                } else {
                    val sameDocument = webGenerationProbeDocumentMatches(
                        expectedRevision = target.documentRevision,
                        currentRevision = documentRevisions[observedService] ?: 0,
                        expectedUrl = target.url,
                        currentUrl = target.webView.url
                    )
                    if (sameDocument) freshObservation else {
                        invalidatedServices += observedService
                        WebChatGenerationObservation.UNKNOWN
                    }
                }
            }
            // Tracking may have been turned off while these probes were in flight.
            val trackedObservations = validatedObservations.filterKeys { tracksActivity(it) }
            trackedObservations.forEach { (observedService, freshObservation) ->
                val previous = activityStatuses[observedService] ?: WebChatActivityStatus.IDLE
                activityStatuses[observedService] = webChatActivityStatusAfterFreshLruProbe(
                    previous = previous,
                    observation = freshObservation,
                    observedService = observedService,
                    activationTarget = service
                )
            }
            finishActivateService(
                service,
                protectedWebServicesForLru(
                    knownGenerating = knownGenerating.filterTo(mutableSetOf()) { tracksActivity(it) },
                    freshObservations = trackedObservations,
                    invalidatedServices = invalidatedServices
                )
            )
        }

        probeTargets.forEach { target ->
            val candidate = target.service
            val webView = target.webView
            var settled = false

            fun settleProbe(observation: WebChatGenerationObservation) {
                if (requestId != livePoolDecisionRequestId || settled) return
                settled = true
                val sameDocument = webGenerationProbeDocumentMatches(
                    expectedRevision = target.documentRevision,
                    currentRevision = documentRevisions[candidate] ?: 0,
                    expectedUrl = target.url,
                    currentUrl = webView.url
                )
                observations[candidate] = if (webViewMap[candidate] === webView && sameDocument) {
                    observation
                } else {
                    WebChatGenerationObservation.UNKNOWN
                }
                remaining--
                finishProbeDecisionIfReady()
            }

            drawerScope.launch {
                delay(LRU_GENERATION_PROBE_TIMEOUT_MS)
                settleProbe(WebChatGenerationObservation.UNKNOWN)
            }
            probeProviderGenerationActivity(
                webView = webView,
                service = candidate,
                consumeCompletion = false,
                onResult = ::settleProbe
            )
        }
    }

    fun activateService(service: WebAiService) {
        val crashedServices = rendererCrashServices.filterValues { it }.keys.toSet()
        val currentServices = webServicesForActivation(liveServices, service, crashedServices)
        if (currentServices != liveServices) liveServices = currentServices
        val knownGenerating = currentGeneratingServices()
        if (service.browserOnly || service in currentServices || currentServices.size < MAX_LIVE_WEBVIEWS) {
            activateWithoutProbe(service, knownGenerating)
            return
        }

        val probeTargets = generationProbeTargets(currentServices)
        if (probeTargets.isEmpty()) {
            activateWithoutProbe(service, knownGenerating)
            return
        }

        probeBeforeActivatingService(service, knownGenerating, probeTargets)
    }

    fun evictInactiveWebViews(mode: WebViewEvictionMode) {
        if (mode == WebViewEvictionMode.NONE) return
        livePoolDecisionRequestId++
        updateLiveServices(
            webServicesToKeepAfterMemoryPressure(
                liveServices = liveServices,
                selectedService = currentSelectedService,
                generatingServices = currentGeneratingServices(),
                webChatActive = currentIsActive,
                mode = mode
            )
        )
    }

    val appContext = context.applicationContext
    DisposableEffect(appContext) {
        val callbacks = object : ComponentCallbacks2 {
            @Suppress("DEPRECATION")
            override fun onTrimMemory(level: Int) {
                evictInactiveWebViews(webViewEvictionModeForTrimMemory(level))
            }

            @Suppress("DEPRECATION")
            override fun onLowMemory() =
                evictInactiveWebViews(WebViewEvictionMode.SELECTED_ONLY)
            override fun onConfigurationChanged(newConfig: Configuration) = Unit
        }
        appContext.registerComponentCallbacks(callbacks)
        onDispose { appContext.unregisterComponentCallbacks(callbacks) }
    }

    val lifecycleStarted = rememberWebViewLifecycleStarted(
        webViewMap = webViewMap,
        selectedService = currentSelectedService,
        isActive = isActive
    )

    LaunchedEffect(lifecycleStarted, isActive, liveServices) {
        if (!lifecycleStarted || !isActive) return@LaunchedEffect
        var pollTick = 0
        while (true) {
            liveServices.forEach { service ->
                if (shouldProbeWebChatActivity(
                        trackingSupported = tracksActivity(service),
                        isSelected = service == selectedService,
                        pollTick = pollTick
                    )
                ) {
                    probeServiceActivity(service)
                }
            }
            pollTick = (pollTick + 1) % INACTIVE_WEB_ACTIVITY_POLL_EVERY
            delay(WEB_ACTIVITY_POLL_MS)
        }
    }

    DisposableEffect(webViewMap) {
        onDispose {
            closeFindInPage()
            filePickerSlot.cancelIf { true }?.callback?.onReceiveValue(null)
            pendingSharedUploadConfirmation?.callback?.onReceiveValue(null)
            pendingSharedUploadConfirmation = null
            pendingSharedTextInsertion.value?.let { insertion ->
                viewModel.releasePendingWebShareTextClaim(insertion.service, insertion.shareId)
                pendingSharedTextInsertion.value = null
            }
            val webViews = webViewMap.values.toList()
            activityPollGate.clear()
            webViewMap.clear()
            webViews.forEach(::releaseWebView)
        }
    }

    val activeWebView = webViewMap[selectedService]
    LaunchedEffect(isActive, selectedService) {
        if (!isActive || bookmarksServiceId != selectedService.id) bookmarksServiceId = null
    }
    LaunchedEffect(isActive, activeWebView) {
        if (findSession?.webView !== activeWebView) closeFindInPage()
        if (!isActive) {
            closeFindInPage()
            activeWebView?.let { webView ->
                webView.clearFocus()
                val inputMethodManager = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                inputMethodManager.hideSoftInputFromWindow(webView.windowToken, 0)
            }
        }
    }
    val isDesktopMode = desktopModes[selectedService] ?: selectedService.desktopByDefault
    val studioPrompt = studioPromptForWebChat(uiState.renderedInstructions)

    fun clearAllProviderWebSessions() {
        val serviceToReopen = selectedService
        showClearProviderSessionsDialog = false
        closeFindInPage()
        livePoolDecisionRequestId++
        liveServices.forEach { service ->
            cancelPendingUploadFor(service, "provider sessions cleared")
            invalidateRendererWaiveEligibility(service)
            documentRevisions[service] = (documentRevisions[service] ?: 0) + 1
        }

        // Drop every live renderer before clearing shared WebView session state.
        // Keeping the old instances around would let a later provider selection
        // reuse a renderer created with the session we just signed out.
        val webViewsToRelease = webViewMap.values.toList()
        activityPollGate.clear()
        webViewMap.clear()
        webViewInstanceRevisions.clear()
        liveServices = emptyList()
        webViewsToRelease.forEach { webView ->
            releasePendingTextClaimsFor(webView)
            webView.clearCache(true)
            releaseWebView(webView)
        }

        lastKnownUrls.clear()
        activityStatuses.clear()
        rendererCrashServices.clear()
        deferredRendererRecoveryServices.clear()
        rendererInactivityConfirmed.clear()
        pendingDesktopModes.clear()
        pendingExternalIntentUri = null
        showSignInHelp = false
        showPromptHelperDialog = false
        showProviderDiagnosticsDialog = false
        diagnosticsProbeResult = null
        canGoBack = false
        canGoForward = false
        currentUrl = serviceToReopen.url
        loadingProgress = 0
        isLoading = false

        CookieManager.getInstance().removeAllCookies {
            CookieManager.getInstance().flush()
            WebStorage.getInstance().deleteAllData()
            WebViewDatabase.getInstance(context.applicationContext).apply {
                clearHttpAuthUsernamePassword()
                clearFormData()
            }

            // Recreate only after the shared browser state is gone. If this screen
            // became inactive meanwhile, its normal activation effect will create
            // a fresh renderer when the user returns.
            if (currentIsActive) {
                val service = currentSelectedService
                liveServices = nextWebViewLru(emptyList(), service)
                if (!service.browserOnly) bumpWebViewInstance(service)
                viewModel.showSnackbar("Provider web sessions cleared. Sign in again where needed.")
            }
        }
    }

    fun copyStudioPrompt(message: String) {
        val prompt = studioPrompt ?: run {
            viewModel.showSnackbar("No Studio instructions are active.")
            return
        }
        val copied = copyPlainTextToClipboard(
            context = context,
            label = "AI Profile Instructions",
            text = prompt,
            sensitive = true,
        )
        viewModel.showSnackbar(if (copied) message else "Could not copy Studio instructions.")
    }

    fun openBrowserChat() {
        val uri = Uri.parse(selectedService.url)
        openProviderBrowserTab(context, uri) { result ->
            when (result) {
                BrowserTabResult.UNAVAILABLE, BrowserTabResult.FAILED -> {
                    if (!openExternalUri(context, uri)) {
                        viewModel.showSnackbar("Could not open the browser.")
                    }
                }
                BrowserTabResult.LAUNCHED, BrowserTabResult.CANCELLED -> Unit
            }
        }
    }

    fun openPromptVault() {
        if (!selectedService.browserOnly && uiState.pendingWebDraft?.service != selectedService) {
            viewModel.openStagedWebDraft(selectedService)
        }
        showPromptVaultDialog = true
    }

    fun openDraftVault() {
        if (draftVaultServiceId == null) draftVaultServiceId = selectedService.id
        showDraftVault = true
    }

    fun refreshProviderDiagnostics() {
        val service = selectedService
        val webView = webViewMap[service]
        val requestedUrl = webView?.url
        val requestedDocumentRevision = documentRevisions[service] ?: 0
        val requestId = diagnosticsProbeRequestId + 1
        diagnosticsProbeRequestId = requestId
        diagnosticsProbeResult = null
        if (webView == null || requestedUrl == null) {
            diagnosticsProbeResult = ProviderDiagnosticsProbeResult.Failed
            return
        }
        probeProviderDiagnostics(webView, service) { result ->
            val stillCurrent = diagnosticsProbeRequestId == requestId &&
                selectedService == service &&
                webViewMap[service] === webView &&
                (documentRevisions[service] ?: 0) == requestedDocumentRevision &&
                providerDiagnosticsDocumentMatches(requestedUrl, webView.url)
            if (stillCurrent) diagnosticsProbeResult = result
        }
    }

    fun openProviderDiagnostics() {
        showProviderDiagnosticsDialog = true
        refreshProviderDiagnostics()
    }

    fun jumpWebUserTurn(direction: WebUserTurnDirection) {
        val service = selectedService
        if (!webUserTurnNavigationEnabled(
            service, webPreferences.loadDisabledTurnNavigationServices()
        )) return
        val webView = activeWebView ?: return
        // Reassert the least-privilege invariant at this sensitive WebView entry point.
        // The renderer is already initialized with these settings disabled.
        webView.settings.allowContentAccess = false
        webView.settings.allowFileAccess = false
        val requestedUrl = webView.url
        val requestedRevision = documentRevisions[service] ?: 0
        closeFindInPage()
        val stillCurrent = {
            currentIsActive && selectedService == service &&
                webViewMap[service] === webView &&
                (documentRevisions[service] ?: 0) == requestedRevision
        }
        jumpToWebUserTurn(webView, service, direction, isCurrent = stillCurrent) { result ->
            // Ownership first: a destroyed WebView must never be queried.
            if (!stillCurrent() || requestedUrl == null || requestedUrl != webView.url
            ) return@jumpToWebUserTurn

            val message = when (result) {
                WebUserTurnJumpResult.MOVED, WebUserTurnJumpResult.STALE -> null
                WebUserTurnJumpResult.NO_TURNS ->
                    "No user turns detected in this provider page."
                WebUserTurnJumpResult.BOUNDARY -> if (direction == WebUserTurnDirection.PREVIOUS) {
                    "No earlier user turn in this conversation."
                } else {
                    "No later user turn in this conversation."
                }
                WebUserTurnJumpResult.OFF_PROVIDER ->
                    "Open a supported provider conversation first."
                WebUserTurnJumpResult.FAILED ->
                    "Conversation navigation is not supported on this page."
            }
            if (message != null) viewModel.showSnackbar(message)
        }
    }

    fun applyStudioPrompt() {
        val prompt = studioPrompt ?: run {
            viewModel.showSnackbar("No Studio instructions are active.")
            return
        }
        val webView = activeWebView
        if (webView == null) {
            copyStudioPrompt("Provider is not ready yet; Studio instructions copied instead.")
            return
        }
        applyStudioPromptToFocusedEditor(webView, selectedService, prompt) { result ->
            when (result) {
                StudioPromptApplyResult.INSERTED ->
                    viewModel.showSnackbar("Studio instructions inserted into ${selectedService.shortName}.")
                StudioPromptApplyResult.NOT_EMPTY ->
                    copyStudioPrompt("Composer already has text; Studio instructions copied instead.")
                StudioPromptApplyResult.NO_EDITOR ->
                    copyStudioPrompt("Tap the provider composer first; Studio instructions copied too.")
                StudioPromptApplyResult.REJECTED ->
                    copyStudioPrompt("The provider rejected insertion; Studio instructions copied instead.")
                StudioPromptApplyResult.OFF_PROVIDER ->
                    copyStudioPrompt("Return to the provider chat; Studio instructions copied instead.")
                StudioPromptApplyResult.FAILED ->
                    copyStudioPrompt("Could not insert Studio instructions; copied them instead.")
            }
        }
    }

    fun copyClaimedSharedText(
        service: WebAiService,
        shareId: Long,
        text: String,
        successMessage: String
    ) {
        val copied = copyPlainTextToClipboard(
            context = context,
            label = "Shared text",
            text = text,
            sensitive = true,
        )
        if (!copied) {
            viewModel.releasePendingWebShareTextClaim(service, shareId)
            viewModel.showSnackbar("Could not insert or copy shared text.")
            return
        }
        if (viewModel.completePendingWebShareText(service, shareId)) {
            viewModel.showSnackbar(successMessage)
        }
    }

    fun hasSharedTextClaim(service: WebAiService, shareId: Long): Boolean =
        currentPendingWebShare?.let { pending ->
            pending.service == service && pending.id == shareId && pending.isTextClaimed
        } == true

    fun finishSharedTextInsertion(
        insertion: PendingSharedTextInsertion,
        text: String,
        result: StudioPromptApplyResult
    ) {
        if (pendingSharedTextInsertion.value != insertion) return
        pendingSharedTextInsertion.value = null
        if (result == StudioPromptApplyResult.INSERTED) {
            if (viewModel.completePendingWebShareText(insertion.service, insertion.shareId)) {
                viewModel.showSnackbar("Shared text inserted into ${insertion.service.shortName}.")
            }
            return
        }
        if (hasSharedTextClaim(insertion.service, insertion.shareId)) {
            copyClaimedSharedText(
                insertion.service,
                insertion.shareId,
                text,
                "Could not insert shared text; copied it instead."
            )
        }
    }

    fun applySharedText() {
        val service = selectedService
        val pending = currentPendingWebShare?.takeIf { it.service == service } ?: return
        val text = viewModel.claimPendingWebShareText(service, pending.id) ?: return
        val webView = webViewMap[service]
        if (webView == null) {
            copyClaimedSharedText(
                service,
                pending.id,
                text,
                "Provider is not ready yet; shared text copied instead."
            )
            return
        }

        val insertion = PendingSharedTextInsertion(service, pending.id, webView)
        pendingSharedTextInsertion.value = insertion
        val insertionError = runCatching {
            applyStudioPromptToFocusedEditor(webView, service, text) { result ->
                finishSharedTextInsertion(insertion, text, result)
            }
        }.exceptionOrNull()
        if (insertionError == null || pendingSharedTextInsertion.value != insertion) return
        pendingSharedTextInsertion.value = null
        copyClaimedSharedText(
            service,
            pending.id,
            text,
            "Could not insert shared text; copied it instead."
        )
    }

    fun copyClaimedDraftText(
        service: WebAiService,
        draftId: String,
        text: String,
        successMessage: String
    ) {
        val copied = copyPlainTextToClipboard(
            context = context,
            label = "Draft reply",
            text = text,
            sensitive = true,
        )
        if (!copied) {
            viewModel.releasePendingWebDraftClaim(service, draftId)
            viewModel.showSnackbar("Could not insert or copy draft reply.")
            return
        }
        if (viewModel.completePendingWebDraft(service, draftId)) {
            viewModel.showSnackbar(successMessage)
        }
    }

    fun hasDraftTextClaim(service: WebAiService, draftId: String): Boolean =
        currentPendingWebDraft?.let { pending ->
            pending.service == service && pending.id == draftId && pending.isClaimed
        } == true

    fun finishDraftTextInsertion(
        insertion: PendingDraftTextInsertion,
        text: String,
        result: StudioPromptApplyResult
    ) {
        if (pendingDraftTextInsertion.value != insertion) return
        pendingDraftTextInsertion.value = null
        if (result == StudioPromptApplyResult.INSERTED) {
            if (viewModel.completePendingWebDraft(insertion.service, insertion.draftId)) {
                viewModel.showSnackbar("Draft inserted into ${insertion.service.shortName}; review and send it yourself.")
            }
            return
        }
        if (hasDraftTextClaim(insertion.service, insertion.draftId)) {
            copyClaimedDraftText(
                insertion.service,
                insertion.draftId,
                text,
                "Could not insert draft reply; copied it instead."
            )
        }
    }

    fun applyDraftText() {
        val service = selectedService
        val pending = currentPendingWebDraft?.takeIf { it.service == service } ?: return
        val text = viewModel.claimPendingWebDraft(service, pending.id) ?: return
        val webView = webViewMap[service]
        if (webView == null) {
            copyClaimedDraftText(
                service,
                pending.id,
                text,
                "Provider is not ready yet; draft reply copied instead."
            )
            return
        }

        val insertion = PendingDraftTextInsertion(service, pending.id, webView)
        pendingDraftTextInsertion.value = insertion
        val insertionError = runCatching {
            applyStudioPromptToFocusedEditor(webView, service, text) { result ->
                finishDraftTextInsertion(insertion, text, result)
            }
        }.exceptionOrNull()
        if (insertionError == null || pendingDraftTextInsertion.value != insertion) return
        pendingDraftTextInsertion.value = null
        copyClaimedDraftText(
            service,
            pending.id,
            text,
            "Could not insert draft reply; copied it instead."
        )
    }

    BackHandler(enabled = isActive && findSession == null && canGoBack && drawerState.currentValue == DrawerValue.Closed) {
        activeWebView?.let {
            if (it.canGoBack()) {
                it.goBack()
            }
        }
    }

    BackHandler(enabled = isActive && findSession != null && drawerState.currentValue == DrawerValue.Closed) {
        closeFindInPage()
    }

    val providerDrawerContent: @Composable (Boolean) -> Unit = { persistent ->
        WebProviderDrawer(
            persistent = persistent,
            modalDrawerState = drawerState.takeUnless { persistent },
            selectedService = selectedService,
            activityStatuses = activityStatuses,
            providerFavicons = providerFavicons,
            providerLayout = uiState.webProviderLayout,
            recentServices = recentWebServices,
            providersWithDrafts = providersWithDrafts,
            searchQuery = providerSearchQuery,
            listScroll = providerListScroll,
            recentScroll = providerRecentScroll,
            onToggleFavorite = viewModel::toggleFavoriteWebService,
            onEditProviders = { editingProviders = true },
            onSelectService = { service ->
                activateService(service)
                if (!persistent) drawerScope.launch { drawerState.close() }
            },
            onOpenNativeCompare = {
                if (persistent) {
                    onOpenNativeCompare()
                } else {
                    drawerScope.launch {
                        drawerState.close()
                        onOpenNativeCompare()
                    }
                }
            },
            onOpenStudio = {
                if (persistent) {
                    onOpenStudio()
                } else {
                    drawerScope.launch {
                        drawerState.close()
                        onOpenStudio()
                    }
                }
            }
        )
    }

    val webChatContent: @Composable () -> Unit = {
        Scaffold(
            topBar = {
                if (isActive) {
                    Column {
                        WebChatToolbar(
                            activeWebView = activeWebView,
                            isCurrentWebView = { view ->
                                currentIsActive && webViewMap[selectedService] === view
                            },
                            isRetainedWebView = { view ->
                                webViewMap.values.any { it === view }
                            },
                            selectedService = selectedService,
                            activityStatus = activityStatuses[selectedService] ?: WebChatActivityStatus.IDLE,
                            providerFavicon = providerFavicons[selectedService],
                            currentUrl = currentUrl,
                            canGoBack = canGoBack,
                            canGoForward = canGoForward,
                            isDesktopMode = isDesktopMode,
                            activityTracked = tracksActivity(selectedService),
                            isLoading = isLoading,
                            loadingProgress = loadingProgress,
                            persistentPanelExpanded = providerPanelExpanded.takeIf { persistentProviderNavigation },
                            onOpenDrawer = {
                                if (persistentProviderNavigation) {
                                    providerPanelExpanded = !providerPanelExpanded
                                } else drawerScope.launch { drawerState.open() }
                            },
                            onApplyStudio = ::applyStudioPrompt,
                            onShowPromptHelper = { showPromptHelperDialog = true },
                            onShowPromptVault = ::openPromptVault,
                            onShowDraftVault = ::openDraftVault,
                            onShowBookmarks = { bookmarksServiceId = selectedService.id },
                            onShowDiagnostics = ::openProviderDiagnostics,
                            onShowSignInHelp = {
                                preferredIdentityMethod = webPreferences.loadPreferredIdentityMethod()
                                showSignInHelp = true
                            },
                            onClearProviderSessions = {
                                showClearProviderSessionsDialog = true
                            },
                            onFindInPage = {
                                closeFindInPage()
                                activeWebView?.let { findSession = WebFindInPageSession(it) }
                            },
                            onPreviousUserTurn = { jumpWebUserTurn(WebUserTurnDirection.PREVIOUS) },
                            onNextUserTurn = { jumpWebUserTurn(WebUserTurnDirection.NEXT) },
                            onToggleDesktopMode = {
                                val service = selectedService
                                val currentMode = pendingDesktopModes[service] ?: isDesktopMode
                                val nextDesktopMode = !currentMode
                                if (webViewMap[service] == null) {
                                    pendingDesktopModes.remove(service)
                                    desktopModes[service] = nextDesktopMode
                                } else {
                                    pendingDesktopModes[service] = nextDesktopMode
                                    probeServiceActivity(service)
                                }
                            },
                            comfortableWidth = comfortableWidth,
                            onToggleComfortableWidth = {
                                val enabled = !comfortableWidth
                                webPreferences.saveComfortableWidth(selectedService, enabled)
                                comfortableWidth = enabled
                            },
                            webTextZoom = webTextZoom,
                            webSettingsRevision = webSettingsRevision,
                            onTextZoomChanged = { percent ->
                                webPreferences.saveTextZoom(selectedService, percent)
                                webTextZoom = percent
                            },
                            trackerBlockingEnabled = trackerBlockingEnabled,
                            onTrackerBlockingChanged = { enabled ->
                                webPreferences.saveTrackerBlocking(selectedService, enabled)
                                trackerBlockingEnabled = enabled
                            },
                            onBackupWebSettings = { settingsBackup.export() },
                            onRestoreWebSettings = { settingsBackup.importBackup() },
                            onShowSnackbar = viewModel::showSnackbar
                        )
                        findSession?.takeIf { it.webView === activeWebView }?.let {
                            WebFindInPageBar(it, onClose = { closeFindInPage() })
                        }
                    }
                }
            },
            modifier = Modifier.fillMaxSize()
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
            if (selectedService.browserOnly) {
                BrowserChatContent(
                    service = selectedService,
                    onOpenBrowser = ::openBrowserChat,
                    onShowDraftVault = ::openDraftVault,
                    onShowPromptVault = ::openPromptVault,
                    onShowStudioInstructions = { showPromptHelperDialog = true },
                    modifier = Modifier.align(Alignment.TopCenter),
                )
            }
            // Keep only a tiny MRU set of provider WebViews alive. Cookies and storage remain provider-owned.
            liveServices.forEach { service ->
                key(service, webViewInstanceRevisions[service] ?: 0) {
                    val isCurrentService = selectedService == service
                    val isRendererInactivityConfirmed = rendererInactivityConfirmed[service] == true
                    val pageLoadState = remember { WebPageLoadState(service) }
                    val trackerBlocking = remember {
                        WebTrackerBlocking(service, webPreferences.loadTrackerBlocking(service))
                    }
                    // Preserve the renderer's original default, including platform accessibility scaling.
                    val originalTextZoom = remember { intArrayOf(100) }

                    Box(
                        modifier = if (isCurrentService) {
                            if (comfortableWidth) {
                                Modifier.align(Alignment.TopCenter).widthIn(max = comfortableWebWidth).fillMaxSize()
                            } else {
                                Modifier.fillMaxSize()
                            }
                        } else {
                            // Do not chain size(0.dp) after fillMaxSize(): the exact full-size
                            // constraints win, leaving the inactive WebView visible on top.
                            Modifier.size(0.dp)
                        }
                    ) {
                        if (rendererCrashServices[service] == true) {
                            if (isCurrentService) {
                                val reopenUrl = webRendererCrashConversationUrl(service, lastKnownUrls[service])
                                WebRendererCrashFallback(
                                    service = service,
                                    onOpenHome = { retryRendererAfterCrash(service) },
                                    onReopenConversation = if (reopenUrl != null) {
                                        { retryRendererAfterCrash(service, reopenConversation = true) }
                                    } else null
                                )
                            }
                        } else {
                            AndroidView(
                        factory = { ctx ->
                            val pendingDesktopMode = pendingDesktopModes[service]
                            val initialDesktopMode = pendingDesktopMode ?: (desktopModes[service] ?: service.desktopByDefault)
                            createConfiguredWebView(
                                context = ctx,
                                service = service,
                                initialUrl = lastKnownUrls[service] ?: service.url,
                                isDesktop = initialDesktopMode,
                                pageLoadState = pageLoadState,
                                trackerBlocking = trackerBlocking,
                                isServiceSelected = { viewModel.uiState.value.selectedWebService == service },
                                isRendererInactivityConfirmed = {
                                    rendererInactivityConfirmed[service] == true
                                },
                                isActivityTracked = { tracksActivity(service) },
                                onDocumentStarted = {
                                    if (findSession?.webView === webViewMap[service]) closeFindInPage()
                                    invalidateRendererWaiveEligibility(service)
                                    documentRevisions[service] = (documentRevisions[service] ?: 0) + 1
                                    if (selectedService == service && showProviderDiagnosticsDialog) {
                                        diagnosticsProbeResult = ProviderDiagnosticsProbeResult.Failed
                                    }
                                },
                                onUrlChanged = { url ->
                                    // SPA route changes may skip onPageStarted.
                                    if (lastKnownUrls[service] != null &&
                                        lastKnownUrls[service] != url
                                    ) {
                                        documentRevisions[service] =
                                            (documentRevisions[service] ?: 0) + 1
                                    }
                                    lastKnownUrls[service] = url
                                    if (selectedService == service) {
                                        findSession?.takeIf { it.webView === webViewMap[service] }?.let {
                                            if (it.pageUrl != url) closeFindInPage()
                                        }
                                        currentUrl = url
                                    }
                                },
                                onTitleChanged = {},
                                onFaviconChanged = { favicon ->
                                    if (brandMarkDrawable(service.brandMark()) == null) {
                                        providerFavicons[service] = favicon
                                    }
                                },
                                onProgressChanged = { progress ->
                                    if (selectedService == service) {
                                        loadingProgress = progress
                                        isLoading = progress < 100
                                    }
                                },
                                onNavStateChanged = { back, fwd ->
                                    if (selectedService == service) {
                                        canGoBack = back
                                        canGoForward = fwd
                                    }
                                },
                                onExternalIntentRequested = { uri ->
                                    pendingExternalIntentUri = uri
                                },
                                onExternalNavigationFailed = {
                                    viewModel.showSnackbar("Could not open external link")
                                },
                                onRendererGone = { deadView, didCrash ->
                                    handleRendererGone(service, deadView, didCrash)
                                },
                                onFileChooserRequested = { callback, params, pageUrl ->
                                    if (service != currentSelectedService || !currentIsActive ||
                                        pendingSharedUploadConfirmation != null
                                    ) {
                                        recordFileChooserRequest(
                                            service,
                                            params,
                                            pageUrl,
                                            "rejected: inactive provider or shared upload pending"
                                        )
                                        callback.onReceiveValue(null)
                                        true
                                    } else {
                                        // A new foreground request supersedes a missing or abandoned result.
                                        filePickerSlot.cancelIf { true }?.let { previous ->
                                            updateFileChooserOutcome(previous.service, previous.requestId, "superseded")
                                            previous.callback.onReceiveValue(null)
                                        }
                                        val stagedShare = currentPendingWebShare
                                            ?.takeIf { it.service == service }
                                        val sharedUris = sharedUrisForFileChooser(
                                            context = context,
                                            params = params,
                                            uriStrings = stagedShare?.payload?.uriStrings.orEmpty(),
                                            mimeTypeHint = stagedShare?.payload?.mimeTypeHint
                                        )
                                        if (stagedShare != null && sharedUris.isNotEmpty()) {
                                            val requestId = recordFileChooserRequest(
                                                service,
                                                params,
                                                pageUrl,
                                                "awaiting shared upload confirmation"
                                            )
                                            pendingSharedUploadConfirmation = PendingSharedUploadConfirmation(
                                                service = service,
                                                shareId = stagedShare.id,
                                                uris = sharedUris,
                                                callback = callback,
                                                requestId = requestId
                                            )
                                            true
                                        } else {
                                            val requestId = recordFileChooserRequest(
                                                service,
                                                params,
                                                pageUrl,
                                                "picker launched"
                                            )
                                            val launchError = runCatching {
                                                filePickerSlot.launch(
                                                    params.createIntent(),
                                                    PendingFileChooser(service, requestId, callback),
                                                    ::deliverFileChooserResult
                                                )
                                            }.exceptionOrNull()
                                            if (launchError == null) {
                                                true
                                            } else {
                                                val outcome = when (launchError) {
                                                    is ActivityNotFoundException -> {
                                                        Log.w(WEBVIEW_LOG_TAG, "No file picker available", launchError)
                                                        viewModel.showSnackbar("No file picker available")
                                                        "no picker available"
                                                    }
                                                    is SecurityException -> {
                                                        Log.w(WEBVIEW_LOG_TAG, "File picker launch blocked", launchError)
                                                        viewModel.showSnackbar("File picker was blocked")
                                                        "picker blocked"
                                                    }
                                                    is IllegalStateException -> {
                                                        Log.w(WEBVIEW_LOG_TAG, "File picker already active", launchError)
                                                        "picker already active"
                                                    }
                                                    else -> {
                                                        callback.onReceiveValue(null)
                                                        throw launchError
                                                    }
                                                }
                                                updateFileChooserOutcome(service, requestId, outcome)
                                                callback.onReceiveValue(null)
                                                true
                                            }
                                        }
                                    }
                                }
                            ).also { wv ->
                                originalTextZoom[0] = wv.settings.textZoom
                                wv.visibility = providerWebViewVisibility(isCurrentService)
                                webViewMap[service] = wv
                                if (pendingDesktopMode != null &&
                                    pendingDesktopModes[service] == pendingDesktopMode
                                ) {
                                    desktopModes[service] = pendingDesktopMode
                                    pendingDesktopModes.remove(service)
                                }
                            }
                        },
                        update = { wv ->
                            if (isCurrentService && isActive) {
                                trackerBlocking.enabled = trackerBlockingEnabled
                                val zoom = webTextZoom ?: originalTextZoom[0]
                                if (wv.settings.textZoom != zoom) wv.settings.textZoom = zoom
                            }
                            wv.visibility = providerWebViewVisibility(isCurrentService)
                            wv.importantForAccessibility = if (pageLoadState.failure == null) {
                                View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                            } else {
                                View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                            }
                            wv.setRendererPriorityPolicy(
                                WebView.RENDERER_PRIORITY_IMPORTANT,
                                rendererPriorityWaivedWhenNotVisible(
                                    isSelected = isCurrentService,
                                    trackingSupported = tracksActivity(service),
                                    inactivityConfirmed = isRendererInactivityConfirmed
                                )
                            )
                            if (isCurrentService && lifecycleStarted && isActive) {
                                wv.onResume()
                            } else {
                                wv.onPause()
                            }
                            if (isCurrentService) {
                                canGoBack = wv.canGoBack()
                                canGoForward = wv.canGoForward()
                                wv.url?.let { currentUrl = it }
                            }
                        },
                        onRelease = { wv ->
                            releasePendingTextClaimsFor(wv)
                            activityPollGate.detach(wv)
                            if (webViewMap.remove(service, wv)) {
                                cancelPendingUploadFor(service, "WebView released")
                                if (findSession?.webView === wv) closeFindInPage()
                                releaseWebView(wv)
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                            )
                            if (isCurrentService) {
                                pageLoadState.failure?.let { failure ->
                                    WebPageLoadFailureContent(
                                        service = service,
                                        failure = failure,
                                        canRetry = pageLoadState.retryUrl != null,
                                        onRetry = {
                                            pageLoadState.retryUrl?.let { webViewMap[service]?.loadUrl(it) }
                                        },
                                        onOpenHome = { webViewMap[service]?.loadUrl(service.url) }
                                    )
                                }
                            }
                        }
                    }
                }

                Column(
                    modifier = Modifier.align(Alignment.TopCenter)
                ) {
                    currentPendingWebDraft
                        ?.takeIf { it.service == selectedService }
                        ?.let { pending ->
                            DraftReplyBanner(
                                service = pending.service,
                                text = pending.text,
                                isClaimed = pending.isClaimed,
                                onInsertText = ::applyDraftText,
                                onDismiss = {
                                    viewModel.dismissPendingWebDraft(pending.service, pending.id)
                                }
                            )
                        }
                    currentPendingWebShare
                        ?.takeIf { it.service == selectedService }
                        ?.let { pending ->
                            SharedContentBanner(
                                service = pending.service,
                                payload = pending.payload,
                                isTextClaimed = pending.isTextClaimed,
                                onInsertText = ::applySharedText,
                                onDismiss = {
                                    viewModel.dismissPendingWebShare(pending.service, pending.id)
                                }
                            )
                        }
                }
            }
        }
        }

    }

    if (persistentProviderNavigation) {
        PermanentNavigationDrawer(
            // Keep the content slot mounted; only the provider panel changes width.
            drawerContent = { if (providerPanelExpanded) providerDrawerContent(true) },
            modifier = modifier.fillMaxSize()
        ) {
            webChatContent()
        }
    } else {
        ModalNavigationDrawer(
            drawerState = drawerState,
            gesturesEnabled = false,
            drawerContent = { providerDrawerContent(false) },
            modifier = modifier.fillMaxSize()
        ) {
            webChatContent()
        }
    }

    if (editingProviders && isActive) {
        WebProviderLayoutDialog(
            layout = uiState.webProviderLayout,
            onSave = {
                viewModel.saveWebProviderLayout(it)
                editingProviders = false
            },
            onDismiss = { editingProviders = false },
        )
    }

    if (showClearProviderSessionsDialog && isActive) {
        AlertDialog(
            onDismissRequest = { showClearProviderSessionsDialog = false },
            title = { Text("Clear provider web sessions?") },
            text = {
                Text(
                    "This signs out embedded Web chats in Aistee by clearing their cookies, site storage and WebView cache. " +
                        "Native/API chats, Project Library files and API keys are not deleted."
                )
            },
            dismissButton = {
                TextButton(onClick = { showClearProviderSessionsDialog = false }) {
                    Text("Cancel")
                }
            },
            confirmButton = {
                TextButton(
                    onClick = ::clearAllProviderWebSessions,
                    modifier = Modifier.testTag("btn_confirm_clear_provider_sessions"),
                ) {
                    Text("Clear sessions")
                }
            },
        )
    }

    // Quick Prompt / Profile Copier Dialog
    ExternalIntentConfirmationDialog(
        uri = pendingExternalIntentUri.takeIf { isActive },
        onDismiss = { pendingExternalIntentUri = null },
        onConfirm = { pendingUri ->
            pendingExternalIntentUri = null
            openExternalIntentUri(context, pendingUri)
        }
    )

    pendingSharedUploadConfirmation?.takeIf { isActive }?.let { confirmation ->
        SharedUploadConfirmationDialog(
            service = confirmation.service,
            attachmentCount = confirmation.uris.size,
            onDismiss = {
                if (pendingSharedUploadConfirmation == confirmation) {
                    pendingSharedUploadConfirmation = null
                    updateFileChooserOutcome(
                        confirmation.service,
                        confirmation.requestId,
                        "shared upload cancelled"
                    )
                    confirmation.callback.onReceiveValue(null)
                }
            },
            onConfirm = {
                if (pendingSharedUploadConfirmation == confirmation) {
                    pendingSharedUploadConfirmation = null
                    val consumed = viewModel.consumePendingWebShareUris(
                        service = confirmation.service,
                        shareId = confirmation.shareId,
                        uriStrings = confirmation.uris.map(Uri::toString)
                    )
                    if (consumed) {
                        updateFileChooserOutcome(
                            confirmation.service,
                            confirmation.requestId,
                            "shared upload confirmed (${confirmation.uris.size})"
                        )
                        confirmation.callback.onReceiveValue(confirmation.uris.toTypedArray())
                    } else {
                        updateFileChooserOutcome(
                            confirmation.service,
                            confirmation.requestId,
                            "shared upload stale / cancelled"
                        )
                        confirmation.callback.onReceiveValue(null)
                        viewModel.showSnackbar("Shared content changed; upload cancelled.")
                    }
                }
            }
        )
    }

    val signInUrl = selectedService.onboardingCapabilities().signInUrl
    if (isActive && showSignInHelp && signInUrl != null) {
        WebProviderSignInDialog(
            service = selectedService,
            preferredMethod = preferredIdentityMethod,
            canOpenInApp = activeWebView != null &&
                ProviderWebRegistry.hasVerifiedTopLevelNavigationPolicy(selectedService),
            onChooseMethod = { method ->
                webPreferences.savePreferredIdentityMethod(method)
                preferredIdentityMethod = method
            },
            onOpenInApp = {
                if (ProviderWebRegistry.hasVerifiedTopLevelNavigationPolicy(selectedService)) {
                    activeWebView?.loadUrl(signInUrl)
                    showSignInHelp = false
                }
            },
            onOpenInBrowser = {
                val serviceAtLaunch = selectedService
                val uri = Uri.parse(signInUrl)
                openProviderBrowserTab(context, uri) { result ->
                    if (currentIsActive && viewModel.uiState.value.selectedWebService == serviceAtLaunch) {
                        when (result) {
                            BrowserTabResult.LAUNCHED -> showSignInHelp = false
                            BrowserTabResult.UNAVAILABLE, BrowserTabResult.FAILED -> {
                                if (isBrowserTabEntry(uri) && openExternalUri(context, uri)) {
                                    showSignInHelp = false
                                } else {
                                    viewModel.showSnackbar(browserLaunchFailure)
                                }
                            }
                            BrowserTabResult.CANCELLED -> Unit
                        }
                    }
                }
            },
            onDismiss = { showSignInHelp = false },
        )
    }

    if (isActive && showProviderDiagnosticsDialog) {
        val webViewPackage = WebView.getCurrentWebViewPackage()?.let { packageInfo ->
            listOfNotNull(packageInfo.packageName, packageInfo.versionName).joinToString(" ")
        } ?: "Unavailable"
        ProviderDiagnosticsDialog(
            service = selectedService,
            host = providerDiagnosticsHost(currentUrl) ?: "Unavailable",
            providerOwned = providerUrlMatches(selectedService, currentUrl),
            webViewPackage = webViewPackage,
            isDesktopMode = isDesktopMode,
            activityTrackingSupported = providerGenerationTrackingSupported(selectedService),
            activityTrackingEnabled = selectedService !in disabledActivityTracking.value,
            onToggleActivityTracking = { enabled ->
                val disabled = disabledActivityTracking.value.let {
                    if (enabled) it - selectedService else it + selectedService
                }
                webPreferences.saveDisabledActivityTrackingServices(disabled)
                applyActivityTracking(disabled)
            },
            activityStatus = activityStatuses[selectedService] ?: WebChatActivityStatus.IDLE,
            fileChooserRequests = fileChooserRequestCounts[selectedService] ?: 0,
            fileChooserMode = fileChooserModes[selectedService],
            fileChooserHost = fileChooserHosts[selectedService],
            fileChooserAcceptTypes = fileChooserAcceptTypes[selectedService],
            fileChooserOutcome = fileChooserOutcomes[selectedService],
            probeResult = diagnosticsProbeResult,
            diagnosticLogEnabled = diagnosticLogEnabled,
            onToggleDiagnosticLog = { enabled ->
                diagnosticLogEnabled = enabled
                webPreferences.saveDiagnosticLogEnabled(enabled)
                ProviderDiagnosticLogStore.syncEnabled(enabled)
                if (!enabled) ProviderDiagnosticLogStore.log.clear()
            },
            diagnosticLog = ProviderDiagnosticLogStore.log,
            onCopyLog = { report ->
                copyPlainTextToClipboard(
                    context = context,
                    label = "Aistee provider diagnostic log",
                    text = report,
                    sensitive = false,
                )
                viewModel.showSnackbar("Copied privacy-safe provider diagnostic log.")
            },
            onRefresh = ::refreshProviderDiagnostics,
            onDismiss = { showProviderDiagnosticsDialog = false },
            onCopyReport = { report ->
                copyPlainTextToClipboard(
                    context = context,
                    label = "Aistee provider diagnostics",
                    text = report,
                    sensitive = false,
                )
                viewModel.showSnackbar("Copied privacy-safe provider diagnostics.")
            }
        )
    }

    if (isActive && bookmarksServiceId == selectedService.id && activeWebView != null) {
        key(activeWebView) {
            val bookmarkPageUrl = remember(activeWebView, currentUrl) { activeWebView.url }
            WebChatBookmarksDialog(
                service = selectedService,
                currentUrl = bookmarkPageUrl,
                onOpen = { url ->
                    if (webViewMap[selectedService] === activeWebView) activeWebView.loadUrl(url)
                },
                onDismiss = { bookmarksServiceId = null },
                backup = bookmarkBackup,
            )
        }
    }

    if (isActive && showPromptVaultDialog) {
        WebPromptVaultDialog(
            service = selectedService,
            archive = uiState.projectLibrary,
            libraryReady = uiState.isProjectLibraryReady,
            pendingDraft = uiState.pendingWebDraft?.service == selectedService,
            draftBusy = uiState.pendingWebDraft?.let {
                it.service == selectedService && it.isClaimed
            } == true,
            loadText = viewModel::loadProjectLibraryAsset,
            onStage = { text -> viewModel.stageWebDraftReply(selectedService, text) },
            onCopy = { text ->
                val copied = copyPlainTextToClipboard(
                    context = context, label = "Saved prompt", text = text, sensitive = true,
                )
                if (copied) {
                    viewModel.showSnackbar(
                        if (selectedService.browserOnly) "Saved prompt copied. Paste it in ${selectedService.shortName}."
                        else "Saved prompt copied. Review it before sending."
                    )
                }
                copied
            },
            onImport = promptVaultTransfer.importPrompt,
            onExport = promptVaultTransfer.exportPrompt,
            onExportAll = promptVaultTransfer.exportAllPrompts,
            transferBusy = promptVaultTransfer.busy,
            onDismiss = { showPromptVaultDialog = false },
        )
    }

    val openDraftVaultServiceId = draftVaultServiceId
    WebChatDraftVaultHost(
        serviceId = openDraftVaultServiceId,
        visible = isActive && showDraftVault,
        onStageDraft = viewModel::stageVaultWebDraftReply,
        onDismiss = {
            if (draftVaultServiceId == openDraftVaultServiceId) {
                draftVaultServiceId = null
                showDraftVault = false
                draftPresenceRefresh++
            }
        },
        onMessage = viewModel::showSnackbar,
    )

    if (isActive && showPromptHelperDialog) {
        AlertDialog(
            onDismissRequest = { showPromptHelperDialog = false },
            title = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.ContentPaste, contentDescription = null, tint = AccentCyan)
                    Text(
                        if (selectedService.browserOnly) "Studio instructions" else "Quick Prompt & Profile",
                        fontWeight = FontWeight.Bold,
                    )
                }
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = if (selectedService.browserOnly) {
                            if (selectedService == WebAiService.NOTEBOOKLM) {
                                "Copy the current Aistee profile for manual use as a notebook prompt or note."
                            } else {
                                "Copy the current Aistee profile and paste it into System instructions in ${selectedService.shortName}."
                            }
                        } else {
                            "Tap ${selectedService.shortName}'s composer, then apply the current Studio profile. Aistee only inserts into an empty focused editor."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    OutlinedCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 180.dp)
                    ) {
                        Text(
                            text = studioPrompt ?: "No Studio instructions are active. Configure a profile in Studio first.",
                            style = MaterialTheme.typography.bodySmall,
                            fontSize = 11.sp,
                            modifier = Modifier.verticalScroll(rememberScrollState()).padding(10.dp)
                        )
                    }

                    if (!selectedService.browserOnly) {
                        Button(
                            onClick = {
                                applyStudioPrompt()
                                showPromptHelperDialog = false
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = AccentCyan),
                            enabled = studioPrompt != null,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Apply Studio to focused composer")
                        }
                    }

                    OutlinedButton(
                        onClick = {
                            copyStudioPrompt("Copied Studio instructions to clipboard.")
                            showPromptHelperDialog = false
                        },
                        enabled = studioPrompt != null,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Copy Studio Instructions")
                    }
                    if (selectedService.browserOnly) {
                        TextButton(onClick = {
                            showPromptHelperDialog = false
                            onOpenStudio()
                        }) { Text("Open Aistee Studio") }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showPromptHelperDialog = false }) {
                    Text("Close")
                }
            }
        )
    }
}

@Composable
internal fun BrowserChatContent(
    service: WebAiService,
    onOpenBrowser: () -> Unit,
    onShowDraftVault: () -> Unit,
    onShowPromptVault: () -> Unit,
    onShowStudioInstructions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.widthIn(max = 440.dp).fillMaxWidth()
            .verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Button(onClick = onOpenBrowser, modifier = Modifier.fillMaxWidth().testTag("btn_open_browser_chat")) {
            Icon(Icons.Default.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Open ${service.displayName}")
        }
        Text(
            if (service == WebAiService.NOTEBOOKLM) {
                "Write and save drafts here, then copy selected text into a notebook source, note or question. Notebook access stays in your browser."
            } else {
                "Write and save drafts here. Copy a prompt or your Studio instructions, then paste it in the browser."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedButton(onClick = onShowDraftVault, modifier = Modifier.fillMaxWidth().testTag("btn_web_draft_vault")) {
            Text("Draft Vault")
        }
        OutlinedButton(onClick = onShowPromptVault, modifier = Modifier.fillMaxWidth().testTag("btn_web_prompt_vault")) {
            Text("Prompt Vault")
        }
        OutlinedButton(
            onClick = onShowStudioInstructions,
            modifier = Modifier.fillMaxWidth().testTag("btn_browser_studio_instructions"),
        ) {
            Text("Studio instructions")
        }
    }
}

@Composable
private fun WebChatDraftVaultHost(
    serviceId: String?,
    visible: Boolean,
    onStageDraft: (WebAiService, String) -> Boolean,
    onDismiss: () -> Unit,
    onMessage: (String) -> Unit,
) {
    val service = WebAiService.entries.firstOrNull { it.id == serviceId } ?: return
    WebChatDraftJournalDialog(
        service = service,
        onStage = { text -> onStageDraft(service, text) },
        onDismiss = onDismiss,
        onMessage = onMessage,
        visible = visible,
    )
}

@Composable
private fun WebChatToolbar(
    activeWebView: WebView?,
    isCurrentWebView: (WebView) -> Boolean,
    isRetainedWebView: (WebView) -> Boolean,
    selectedService: WebAiService,
    activityStatus: WebChatActivityStatus,
    providerFavicon: Bitmap?,
    currentUrl: String,
    canGoBack: Boolean,
    canGoForward: Boolean,
    isDesktopMode: Boolean,
    activityTracked: Boolean,
    isLoading: Boolean,
    loadingProgress: Int,
    persistentPanelExpanded: Boolean?,
    onOpenDrawer: () -> Unit,
    onApplyStudio: () -> Unit,
    onShowPromptHelper: () -> Unit,
    onShowPromptVault: () -> Unit,
    onShowBookmarks: () -> Unit,
    onShowDraftVault: () -> Unit,
    onShowDiagnostics: () -> Unit,
    onShowSignInHelp: () -> Unit,
    onClearProviderSessions: () -> Unit,
    onFindInPage: () -> Unit,
    onPreviousUserTurn: () -> Unit,
    onNextUserTurn: () -> Unit,
    onToggleDesktopMode: () -> Unit,
    comfortableWidth: Boolean,
    onToggleComfortableWidth: () -> Unit,
    webTextZoom: Int?,
    webSettingsRevision: Int,
    onTextZoomChanged: (Int?) -> Unit,
    trackerBlockingEnabled: Boolean,
    onTrackerBlockingChanged: (Boolean) -> Unit,
    onBackupWebSettings: () -> Unit,
    onRestoreWebSettings: () -> Unit,
    onShowSnackbar: (String) -> Unit
) {
    val context = LocalContext.current
    val brandColor = Color(selectedService.brandHexColor)
    var menuExpanded by remember { mutableStateOf(false) }
    var showWebTools by remember(selectedService) { mutableStateOf(false) }
    var showTextZoom by remember(selectedService) { mutableStateOf(false) }
    if (showWebTools) {
        WebChatToolsDialog(
            providerLabel = selectedService.shortName,
            trackerBlockingEnabled = trackerBlockingEnabled,
            onTrackerBlockingChanged = onTrackerBlockingChanged,
            comfortableWidth = comfortableWidth,
            onToggleComfortableWidth = onToggleComfortableWidth,
            textZoomLabel = stringResource(R.string.web_text_zoom_menu, webTextZoomLabel(webTextZoom)),
            onShowTextZoom = {
                showWebTools = false
                showTextZoom = true
            },
            onShowPromptVault = {
                showWebTools = false
                onShowPromptVault()
            },
            onShowDraftVault = {
                showWebTools = false
                onShowDraftVault()
            },
            onBackupSettings = onBackupWebSettings,
            onRestoreSettings = onRestoreWebSettings,
            onDismiss = { showWebTools = false },
        )
    }
    if (showTextZoom) {
        WebTextZoomDialog(
            selectedService = selectedService,
            percent = webTextZoom,
            onSelect = { value ->
                onTextZoomChanged(value)
                showTextZoom = false
            },
            onDismiss = { showTextZoom = false },
        )
    }
    val turnPreferences = remember(context.applicationContext) {
        WebChatPreferencesStore(context.applicationContext)
    }
    var disabledTurnNavigationServices by remember(webSettingsRevision) {
        mutableStateOf(turnPreferences.loadDisabledTurnNavigationServices())
    }
    var showTimeline by remember(selectedService, activeWebView, currentUrl) { mutableStateOf(false) }
    val turnNavigationEnabled = webUserTurnNavigationEnabled(
        selectedService, disabledTurnNavigationServices
    )
    var reading by remember(selectedService, activeWebView, currentUrl, isLoading, webSettingsRevision) {
        mutableStateOf(false)
    }
    val canRead = turnNavigationEnabled && activeWebView != null && !isLoading &&
        providerUrlMatches(selectedService, currentUrl)

    if (showTimeline && turnNavigationEnabled && activeWebView != null) {
        WebUserTurnTimelineDialog(
            webView = activeWebView,
            service = selectedService,
            isCurrentWebView = { isCurrentWebView(activeWebView) },
            isRetainedWebView = { isRetainedWebView(activeWebView) },
            onDismiss = { showTimeline = false },
            onShowSnackbar = onShowSnackbar
        )
    }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
        ) {
            if (reading && canRead) {
                BackHandler(enabled = !showTimeline && !showTextZoom) { reading = false }
                WebReadingBar(
                    service = selectedService,
                    onPrevious = onPreviousUserTurn,
                    onNext = onNextUserTurn,
                    onTimeline = { showTimeline = true },
                    onTextZoom = { showTextZoom = true },
                    onClose = { reading = false },
                )
            } else Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onOpenDrawer,
                    modifier = Modifier
                        .size(40.dp)
                        .testTag(if (persistentPanelExpanded == null) "btn_web_provider_drawer" else "btn_web_provider_panel"),
                ) {
                    Icon(
                        imageVector = if (persistentPanelExpanded == true) Icons.AutoMirrored.Filled.ArrowBack else Icons.Default.Menu,
                        contentDescription = when (persistentPanelExpanded) {
                            true -> stringResource(R.string.web_provider_panel_collapse)
                            false -> stringResource(R.string.web_provider_panel_expand)
                            null -> "Switch AI service"
                        },
                    )
                }

                WebProviderIdentityIcon(
                    service = selectedService,
                    favicon = providerFavicon,
                    fallbackTint = brandColor,
                    size = 20.dp
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = selectedService.shortName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.width(8.dp))
                if (!selectedService.browserOnly) {
                    WebProviderActivityIndicator(selectedService, activityStatus, brandColor)
                }
                Spacer(Modifier.weight(1f))

                ProviderWebRegistry.toolbarShortcut(selectedService)?.let { shortcut ->
                    IconButton(
                        onClick = { activeWebView?.loadUrl(shortcut.url) },
                        enabled = activeWebView != null,
                        modifier = Modifier
                            .size(40.dp)
                            .testTag("btn_web_shortcut_" + shortcut.id),
                    ) {
                        Icon(
                            Icons.Default.Terminal,
                            contentDescription = "Open " + shortcut.label,
                        )
                    }
                }

                if (!selectedService.browserOnly) {
                    IconButton(
                        onClick = onApplyStudio,
                        modifier = Modifier
                            .size(40.dp)
                            .testTag("btn_web_apply_studio")
                    ) {
                        Icon(Icons.Default.Tune, contentDescription = "Apply Studio profile")
                    }
                }

                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier
                            .size(40.dp)
                            .testTag("btn_web_more")
                    ) {
                        Icon(Icons.Default.MoreVert, contentDescription = "Web chat options")
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false }
                    ) {
                        if (selectedService.browserOnly) {
                            ClearWebSessionsMenuItem {
                                menuExpanded = false
                                onClearProviderSessions()
                            }
                            return@DropdownMenu
                        }
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.web_tools_menu)) },
                            leadingIcon = { Icon(Icons.Default.Tune, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                showWebTools = true
                            },
                            modifier = Modifier.testTag("btn_web_tools")
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.web_find_title)) },
                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                            enabled = activeWebView != null,
                            onClick = {
                                menuExpanded = false
                                onFindInPage()
                            },
                            modifier = Modifier.testTag("btn_web_find")
                        )
                        if (ProviderWebRegistry.turnAnchors(selectedService) != null) {
                            DropdownMenuItem(
                                text = { Text("Turn navigation (beta)") },
                                trailingIcon = {
                                    Checkbox(
                                        checked = turnNavigationEnabled,
                                        onCheckedChange = null
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    disabledTurnNavigationServices =
                                        if (selectedService in disabledTurnNavigationServices) {
                                            disabledTurnNavigationServices - selectedService
                                        } else {
                                            disabledTurnNavigationServices + selectedService
                                        }
                                    turnPreferences.saveDisabledTurnNavigationServices(
                                        disabledTurnNavigationServices
                                    )
                                },
                                modifier = Modifier.testTag("toggle_web_turn_navigation")
                            )
                        }
                        if (turnNavigationEnabled) {
                            DropdownMenuItem(
                                text = { Text("Reading bar (beta)") },
                                leadingIcon = { Icon(Icons.Default.MenuBook, contentDescription = null) },
                                enabled = canRead,
                                onClick = {
                                    menuExpanded = false
                                    reading = true
                                },
                                modifier = Modifier.testTag("btn_web_reading_bar")
                            )
                            DropdownMenuItem(
                                text = { Text("Conversation timeline (beta)") },
                                leadingIcon = { Icon(Icons.Default.List, contentDescription = null) },
                                enabled = activeWebView != null,
                                onClick = {
                                    menuExpanded = false
                                    showTimeline = true
                                },
                                modifier = Modifier.testTag("btn_web_timeline")
                            )
                            DropdownMenuItem(
                                text = { Text("Previous user turn (beta)") },
                                leadingIcon = {
                                    Icon(Icons.Default.KeyboardArrowUp, contentDescription = null)
                                },
                                enabled = activeWebView != null,
                                onClick = {
                                    menuExpanded = false
                                    onPreviousUserTurn()
                                },
                                modifier = Modifier.testTag("btn_web_turn_previous")
                            )
                            DropdownMenuItem(
                                text = { Text("Next user turn (beta)") },
                                leadingIcon = {
                                    Icon(Icons.Default.KeyboardArrowDown, contentDescription = null)
                                },
                                enabled = activeWebView != null,
                                onClick = {
                                    menuExpanded = false
                                    onNextUserTurn()
                                },
                                modifier = Modifier.testTag("btn_web_turn_next")
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Back") },
                            leadingIcon = { Icon(Icons.Default.ArrowBack, contentDescription = null) },
                            enabled = canGoBack,
                            onClick = {
                                activeWebView?.goBack()
                                menuExpanded = false
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Forward") },
                            leadingIcon = { Icon(Icons.Default.ArrowForward, contentDescription = null) },
                            enabled = canGoForward,
                            onClick = {
                                activeWebView?.goForward()
                                menuExpanded = false
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Reload") },
                            leadingIcon = { Icon(Icons.Default.Refresh, contentDescription = null) },
                            onClick = {
                                activeWebView?.reload()
                                menuExpanded = false
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Provider home") },
                            leadingIcon = { Icon(Icons.Default.Home, contentDescription = null) },
                            onClick = {
                                activeWebView?.loadUrl(selectedService.url)
                                menuExpanded = false
                            }
                        )
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text("Local chat bookmarks") },
                            leadingIcon = { Icon(Icons.Default.Bookmark, contentDescription = null) },
                            enabled = activeWebView != null,
                            onClick = {
                                menuExpanded = false
                                onShowBookmarks()
                            },
                            modifier = Modifier.testTag("btn_web_bookmarks")
                        )
                        DropdownMenuItem(
                            text = { Text("Copy address") },
                            leadingIcon = { Icon(Icons.Default.Link, contentDescription = null) },
                            onClick = {
                                copyPlainTextToClipboard(
                                    context = context,
                                    label = "URL",
                                    text = currentUrl,
                                    sensitive = false,
                                )
                                onShowSnackbar("Copied address")
                                menuExpanded = false
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Quick prompt / profile") },
                            leadingIcon = { Icon(Icons.Default.ContentPaste, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onShowPromptHelper()
                            }
                        )
                        if (selectedService.onboardingCapabilities().signInUrl != null) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.web_sign_in_help)) },
                                leadingIcon = { Icon(Icons.Default.AccountCircle, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    onShowSignInHelp()
                                },
                                modifier = Modifier.testTag("btn_web_sign_in_help"),
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Provider diagnostics") },
                            leadingIcon = { Icon(Icons.Default.BugReport, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onShowDiagnostics()
                            }
                        )
                        if (!selectedService.desktopByDefault) {
                            DropdownMenuItem(
                                text = { Text(if (isDesktopMode) "Use mobile site" else "Use desktop site") },
                                leadingIcon = {
                                    Icon(
                                        if (isDesktopMode) Icons.Default.Smartphone else Icons.Default.Laptop,
                                        contentDescription = null
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    if (activityTracked) {
                                        onToggleDesktopMode()
                                    } else {
                                        onShowSnackbar(
                                            "Display mode switching is disabled until ${selectedService.shortName} activity tracking is on and verified."
                                        )
                                    }
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Open provider in browser tab") },
                            leadingIcon = { Icon(Icons.Default.Language, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                openProviderBrowserTab(context, Uri.parse(selectedService.url)) { result ->
                                    when (result) {
                                        BrowserTabResult.UNAVAILABLE ->
                                            onShowSnackbar("No compatible browser tab. Try Open page externally.")
                                        BrowserTabResult.FAILED -> onShowSnackbar("Could not open browser tab")
                                        BrowserTabResult.LAUNCHED, BrowserTabResult.CANCELLED -> Unit
                                    }
                                }
                            },
                            modifier = Modifier.testTag("btn_web_browser_tab"),
                        )
                        DropdownMenuItem(
                            text = { Text("Open page externally") },
                            leadingIcon = { Icon(Icons.Default.OpenInNew, contentDescription = null) },
                            onClick = {
                                if (!openExternalUri(context, Uri.parse(currentUrl))) {
                                    onShowSnackbar("Could not launch external browser or app")
                                }
                                menuExpanded = false
                            }
                        )
                        HorizontalDivider()
                        ClearWebSessionsMenuItem {
                            menuExpanded = false
                            onClearProviderSessions()
                        }
                    }
                }
            }

            if (isLoading) {
                LinearProgressIndicator(
                    progress = { loadingProgress / 100f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp),
                    color = brandColor,
                    trackColor = Color.Transparent
                )
            }
        }
    }
}

@Composable
internal fun WebReadingBar(
    service: WebAiService,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onTimeline: () -> Unit,
    onTextZoom: () -> Unit,
    onClose: () -> Unit,
) {
    // Replace the toolbar in place. No renderer resize, persistent listeners or idle DOM scans.
    Row(
        Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 6.dp).testTag("web_reading_bar"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BoxWithConstraints(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (maxWidth < 76.dp * LocalDensity.current.fontScale) {
                Box(Modifier.padding(start = 8.dp).semantics { contentDescription = service.shortName }) {
                    WebProviderIdentityIcon(service, favicon = null, fallbackTint = Color(service.brandHexColor), size = 22.dp)
                }
            } else {
                Text(service.shortName, style = MaterialTheme.typography.titleSmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        IconButton(onClick = onTextZoom, modifier = Modifier.testTag("web_reading_zoom")) {
            Icon(Icons.Default.FormatSize, contentDescription = "Text size")
        }
        IconButton(onClick = onPrevious, modifier = Modifier.testTag("web_reading_previous")) {
            Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Previous user turn")
        }
        IconButton(onClick = onTimeline, modifier = Modifier.testTag("web_reading_timeline")) {
            Icon(Icons.Default.FormatListNumbered, contentDescription = "Conversation timeline")
        }
        IconButton(onClick = onNext, modifier = Modifier.testTag("web_reading_next")) {
            Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Next user turn")
        }
        IconButton(onClick = onClose, modifier = Modifier.testTag("web_reading_close")) {
            Icon(Icons.Default.Close, contentDescription = "Close reading bar")
        }
    }
}

@Composable
private fun ClearWebSessionsMenuItem(onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text("Clear provider web sessions") },
        leadingIcon = { Icon(Icons.Default.DeleteSweep, contentDescription = null) },
        onClick = onClick,
        modifier = Modifier.testTag("btn_clear_provider_sessions"),
    )
}

@Composable
private fun webTextZoomLabel(percent: Int?): String =
    if (percent == null) stringResource(R.string.web_text_zoom_default)
    else stringResource(R.string.web_text_zoom_percent, percent)

@Composable
private fun WebTextZoomDialog(
    selectedService: WebAiService,
    percent: Int?,
    onSelect: (Int?) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.web_text_zoom_title, selectedService.shortName)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
                Text(stringResource(R.string.web_text_zoom_hint))
                (listOf<Int?>(null) + webTextZoomOptions).forEach { option ->
                    val label = webTextZoomLabel(option)
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .selectable(
                                selected = percent == option,
                                onClick = { onSelect(option) },
                                role = Role.RadioButton,
                            ).testTag("web_text_zoom_${option ?: "default"}"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        RadioButton(selected = percent == option, onClick = null)
                        Text(label)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.web_text_zoom_close)) } },
    )
}

@Composable
internal fun WebProviderDrawer(
    persistent: Boolean,
    selectedService: WebAiService,
    activityStatuses: Map<WebAiService, WebChatActivityStatus>,
    providerFavicons: Map<WebAiService, Bitmap>,
    providerLayout: WebProviderLayout,
    recentServices: List<WebAiService> = emptyList(),
    providersWithDrafts: Set<WebAiService> = emptySet(),
    onToggleFavorite: (WebAiService) -> Unit,
    onEditProviders: () -> Unit,
    onSelectService: (WebAiService) -> Unit,
    onOpenNativeCompare: () -> Unit,
    onOpenStudio: () -> Unit,
    searchQuery: MutableState<String> = rememberSaveable { mutableStateOf("") },
    listScroll: ScrollState = rememberScrollState(),
    recentScroll: ScrollState = rememberScrollState(),
    modalDrawerState: DrawerState? = null,
) {
    var query by searchQuery
    val sections = remember(providerLayout, query) {
        filterWebChatSections(webChatSections(providerLayout), query)
    }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val recentShortcuts = if (query.isBlank()) {
        recentServices.distinct().filter {
            it != selectedService && it !in providerLayout.favorites && it !in providerLayout.hidden
        }.take(3)
    } else emptyList()
    fun chooseProvider(service: WebAiService) {
        focusManager.clearFocus()
        keyboard?.hide()
        query = ""
        onSelectService(service)
    }
    val drawerContent: @Composable () -> Unit = {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                // Material3 focuses the first target in a modal drawer when it opens. Without this
                // one that is the search field, and the keyboard covers half the list. Outside the
                // scroll, so taking focus does not move the list.
                .then(if (persistent) Modifier else Modifier.focusTarget())
                .verticalScroll(listScroll)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 16.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Chats", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                TextButton(
                    onClick = {
                        focusManager.clearFocus()
                        keyboard?.hide()
                        onEditProviders()
                    },
                    modifier = Modifier.testTag("btn_edit_web_providers"),
                ) { Text(stringResource(R.string.web_provider_edit)) }
            }

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text(stringResource(R.string.web_provider_search)) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = if (query.isNotEmpty()) {
                    {
                        IconButton(onClick = { query = "" }, modifier = Modifier.testTag("btn_clear_web_provider_search")) {
                            Icon(Icons.Default.Close, contentDescription = stringResource(R.string.web_provider_search_clear))
                        }
                    }
                } else null,
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
                    .testTag("web_provider_search")
            )

            if (recentShortcuts.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.web_recent_providers),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 4.dp)
                )
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .horizontalScroll(recentScroll)
                        .padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    recentShortcuts.forEach { service ->
                        AssistChip(
                            onClick = { chooseProvider(service) },
                            label = { Text(service.shortName) },
                            leadingIcon = {
                                WebProviderIdentityIcon(
                                    service = service,
                                    favicon = providerFavicons[service],
                                    fallbackTint = Color(service.brandHexColor),
                                    size = 18.dp
                                )
                            },
                            trailingIcon = if (service in providersWithDrafts) {
                                { WebProviderDraftIndicator(service) }
                            } else null,
                            modifier = Modifier.testTag("btn_recent_web_service_${service.id}")
                        )
                    }
                }
            }

            if (sections.all.isEmpty()) {
                Text(
                    text = stringResource(
                        if (query.isBlank()) R.string.web_providers_all_hidden else R.string.web_provider_search_empty,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)
                )
            }

            if (sections.favorites.isNotEmpty()) {
                Text(
                    text = "Favorites",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 2.dp, bottom = 4.dp)
                )
                sections.favorites.forEach { service ->
                    WebProviderDrawerItem(
                        service = service,
                        isSelected = selectedService == service,
                        isFavorite = true,
                        activityStatus = activityStatuses[service] ?: WebChatActivityStatus.IDLE,
                        hasDraft = service in providersWithDrafts,
                        favicon = providerFavicons[service],
                        onToggleFavorite = { onToggleFavorite(service) },
                        onSelect = { chooseProvider(service) }
                    )
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
            }

            sections.primary.forEach { service ->
                WebProviderDrawerItem(
                    service = service,
                    isSelected = selectedService == service,
                    isFavorite = false,
                    activityStatus = activityStatuses[service] ?: WebChatActivityStatus.IDLE,
                    hasDraft = service in providersWithDrafts,
                    favicon = providerFavicons[service],
                    onToggleFavorite = { onToggleFavorite(service) },
                    onSelect = { chooseProvider(service) }
                )
            }

            if (sections.additional.isNotEmpty()) {
                Text(
                    text = "More chats",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 4.dp)
                )
                sections.additional.forEach { service ->
                    WebProviderDrawerItem(
                        service = service,
                        isSelected = selectedService == service,
                        isFavorite = false,
                        activityStatus = activityStatuses[service] ?: WebChatActivityStatus.IDLE,
                        hasDraft = service in providersWithDrafts,
                        favicon = providerFavicons[service],
                        onToggleFavorite = { onToggleFavorite(service) },
                        onSelect = { chooseProvider(service) }
                    )
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
            NavigationDrawerItem(
                label = { Text("Compare Hub") },
                selected = false,
                onClick = onOpenNativeCompare,
                shape = MaterialTheme.shapes.medium,
                icon = {
                    Icon(
                        Icons.Default.CompareArrows,
                        contentDescription = null,
                        tint = AccentCyan
                    )
                },
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .testTag("btn_switch_to_native_hub")
            )
            NavigationDrawerItem(
                label = { Text("Studio") },
                selected = false,
                onClick = onOpenStudio,
                shape = MaterialTheme.shapes.medium,
                icon = {
                    Icon(Icons.Default.Tune, contentDescription = null)
                },
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .testTag("btn_switch_to_studio")
            )
        }
    }
    if (persistent) {
        PermanentDrawerSheet(modifier = Modifier.width(292.dp)) {
            drawerContent()
        }
    } else if (modalDrawerState != null) {
        // Only the overload with the drawer state closes on Back; without it Back leaves the app.
        ModalDrawerSheet(drawerState = modalDrawerState, modifier = Modifier.width(292.dp)) {
            drawerContent()
        }
    } else {
        ModalDrawerSheet(modifier = Modifier.width(292.dp)) {
            drawerContent()
        }
    }
}

@Composable
private fun WebProviderDrawerItem(
    service: WebAiService,
    isSelected: Boolean,
    isFavorite: Boolean,
    activityStatus: WebChatActivityStatus,
    hasDraft: Boolean,
    favicon: Bitmap?,
    onToggleFavorite: () -> Unit,
    onSelect: () -> Unit
) {
    val brandColor = Color(service.brandHexColor)
    NavigationDrawerItem(
        label = {
            Text(
                text = service.shortName,
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
            )
        },
        selected = isSelected,
        onClick = onSelect,
        shape = MaterialTheme.shapes.medium,
        icon = {
            WebProviderIdentityIcon(
                service = service,
                favicon = favicon,
                fallbackTint = if (isSelected) brandColor else MaterialTheme.colorScheme.onSurfaceVariant,
                size = 24.dp
            )
        },
        badge = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                WebProviderActivityIndicator(service, activityStatus, brandColor)
                if (hasDraft) WebProviderDraftIndicator(service)
                IconButton(
                    onClick = onToggleFavorite,
                    modifier = Modifier
                        .size(32.dp)
                        .testTag("btn_favorite_web_service_${service.id}")
                ) {
                    Icon(
                        imageVector = if (isFavorite) Icons.Default.Star else Icons.Outlined.StarBorder,
                        contentDescription = if (isFavorite) {
                            "Remove ${service.shortName} from favorites"
                        } else {
                            "Add ${service.shortName} to favorites"
                        },
                        tint = if (isFavorite) brandColor else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        },
        colors = NavigationDrawerItemDefaults.colors(
            selectedContainerColor = brandColor.copy(alpha = 0.12f),
            selectedIconColor = brandColor
        ),
        modifier = Modifier
            .padding(horizontal = 12.dp)
            .semantics {
                contentDescription = "Switch to ${service.shortName}"
                when (activityStatus) {
                    WebChatActivityStatus.GENERATING -> stateDescription = "Generating response"
                    WebChatActivityStatus.UNREAD -> stateDescription = "Unread response"
                    WebChatActivityStatus.PENDING ->
                        stateDescription = "Response status pending after tab eviction"
                    WebChatActivityStatus.IDLE -> Unit
                }
            }
            .testTag("tab_web_service_${service.id}")
    )
}

@Composable
private fun WebProviderIdentityIcon(
    service: WebAiService,
    favicon: Bitmap?,
    fallbackTint: Color,
    size: androidx.compose.ui.unit.Dp
) {
    val mark = service.brandMark()
    if (brandMarkDrawable(mark) != null) {
        AiBrandIcon(mark, tint = fallbackTint, modifier = Modifier.size(size))
    } else if (favicon != null) {
        Image(
            bitmap = favicon.asImageBitmap(),
            contentDescription = null,
            modifier = Modifier
                .size(size)
                .clip(MaterialTheme.shapes.extraSmall)
        )
    } else {
        AiBrandIcon(mark, tint = fallbackTint, modifier = Modifier.size(size))
    }
}

@Composable
private fun WebProviderDraftIndicator(service: WebAiService) {
    Icon(
        imageVector = Icons.Default.EditNote,
        contentDescription = stringResource(R.string.web_local_draft_saved),
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(18.dp).testTag("status_web_service_${service.id}_draft"),
    )
}

@Composable
private fun WebProviderActivityIndicator(
    service: WebAiService,
    activityStatus: WebChatActivityStatus,
    brandColor: Color
) {
    when (activityStatus) {
        WebChatActivityStatus.GENERATING -> CircularProgressIndicator(
            modifier = Modifier
                .size(10.dp)
                .testTag("status_web_service_${service.id}_generating"),
            strokeWidth = 1.5.dp,
            color = brandColor
        )
        WebChatActivityStatus.UNREAD -> Box(
            modifier = Modifier
                .size(8.dp)
                .background(brandColor, CircleShape)
                .testTag("status_web_service_${service.id}_unread")
        )
        WebChatActivityStatus.PENDING -> Box(
            modifier = Modifier
                .size(8.dp)
                .border(1.dp, brandColor, CircleShape)
                .testTag("status_web_service_${service.id}_pending")
        )
        WebChatActivityStatus.IDLE -> Unit
    }
}

private fun releaseTerminatedWebView(webView: WebView) {
    (webView.parent as? ViewGroup)?.removeView(webView)
    webView.destroy()
}

private fun releaseWebView(webView: WebView) {
    (webView.parent as? ViewGroup)?.removeView(webView)
    webView.onPause()
    webView.stopLoading()
    webView.webChromeClient = null
    webView.webViewClient = WebViewClient()
    webView.destroy()
}

/** Builds the least-privileged WebView needed by account-backed providers. */
@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
private fun createConfiguredWebView(
    context: Context,
    service: WebAiService,
    initialUrl: String,
    isDesktop: Boolean,
    pageLoadState: WebPageLoadState,
    trackerBlocking: WebTrackerBlocking,
    isServiceSelected: () -> Boolean,
    isRendererInactivityConfirmed: () -> Boolean,
    isActivityTracked: () -> Boolean,
    onDocumentStarted: () -> Unit,
    onUrlChanged: (String) -> Unit,
    onTitleChanged: (String) -> Unit,
    onFaviconChanged: (Bitmap) -> Unit,
    onProgressChanged: (Int) -> Unit,
    onNavStateChanged: (canGoBack: Boolean, canGoForward: Boolean) -> Unit,
    onExternalIntentRequested: (Uri) -> Unit,
    onExternalNavigationFailed: () -> Unit,
    onRendererGone: (WebView, Boolean) -> Unit,
    onFileChooserRequested: (
        ValueCallback<Array<Uri>>,
        WebChromeClient.FileChooserParams,
        pageUrl: String?
    ) -> Boolean
): WebView {
    val webView = WebView(context).apply {
        layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        // Only hidden tracked chats with freshly confirmed inactivity may waive priority.
        setRendererPriorityPolicy(
            WebView.RENDERER_PRIORITY_IMPORTANT,
            rendererPriorityWaivedWhenNotVisible(
                isSelected = isServiceSelected(),
                trackingSupported = isActivityTracked(),
                inactivityConfirmed = isRendererInactivityConfirmed()
            )
        )
        isClickable = true
        isFocusable = true
        isFocusableInTouchMode = true
        setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    view.requestFocusFromTouch()
                    view.parent?.requestDisallowInterceptTouchEvent(true)
                }
                MotionEvent.ACTION_MOVE ->
                    view.parent?.requestDisallowInterceptTouchEvent(true)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    view.parent?.requestDisallowInterceptTouchEvent(false)
            }
            false
        }

        // Web Settings configured for modern SPA web applications (ChatGPT, Claude, Gemini, DeepSeek, Kimi, Vibe)
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            mediaPlaybackRequiresUserGesture = true
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            allowContentAccess = false
            allowFileAccess = false
            @Suppress("DEPRECATION")
            allowFileAccessFromFileURLs = false
            @Suppress("DEPRECATION")
            allowUniversalAccessFromFileURLs = false
            javaScriptCanOpenWindowsAutomatically = false
            setGeolocationEnabled(false)
        }

        // Enable Cookies and 3rd-party cookies for OAuth logins (Google, Apple, Microsoft, Auth0)
        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(this, true)

        applyUserAgent(this, isDesktop)

        webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                onProgressChanged(if (pageLoadState.failure == null) newProgress else 100)
                onNavStateChanged(view?.canGoBack() ?: false, view?.canGoForward() ?: false)
            }

            override fun onReceivedTitle(view: WebView?, title: String?) {
                title?.let { onTitleChanged(it) }
            }

            override fun onReceivedIcon(view: WebView?, icon: Bitmap?) {
                val pageUrl = view?.url ?: return
                if (icon != null && providerUrlMatches(service, pageUrl)) {
                    onFaviconChanged(icon)
                }
            }

            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                val callback = filePathCallback ?: return false
                val params = fileChooserParams ?: return false
                return onFileChooserRequested(callback, params, webView?.url)
            }
        }

        webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? =
                trackerBlocking.intercept(request)

            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                url?.let(onUrlChanged)
                onNavStateChanged(view?.canGoBack() ?: false, view?.canGoForward() ?: false)
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                trackerBlocking.updateMainFrame(url)
                pageLoadState.onPageStarted(url)
                onDocumentStarted()
                url?.let { pageUrl ->
                    ProviderDiagnosticLogStore.log.record(service, ProviderDiagnosticEvent.PAGE_STARTED, pageUrl)
                    ProviderDiagnosticLogStore.log.record(
                        service,
                        if (providerUrlMatches(service, pageUrl)) {
                            ProviderDiagnosticEvent.PROVIDER_PAGE
                        } else {
                            ProviderDiagnosticEvent.OFF_PROVIDER_PAGE
                        },
                        pageUrl
                    )
                    onUrlChanged(pageUrl)
                    if (favicon != null && providerUrlMatches(service, pageUrl)) {
                        onFaviconChanged(favicon)
                    }
                }
                onNavStateChanged(view?.canGoBack() ?: false, view?.canGoForward() ?: false)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                url?.let { pageUrl ->
                    ProviderDiagnosticLogStore.log.record(service, ProviderDiagnosticEvent.PAGE_FINISHED, pageUrl)
                    onUrlChanged(pageUrl)
                    view?.takeIf { pageLoadState.failure == null }?.let { webView ->
                        applyProviderWebTweaks(webView, service, pageUrl)
                        if (providerUrlMatches(service, pageUrl)) {
                            ProviderDiagnosticLogStore.log.record(
                                service,
                                ProviderDiagnosticEvent.PROVIDER_TWEAKS_APPLIED,
                                pageUrl
                            )
                        }
                        installStudioPromptTargetTracker(webView, service, pageUrl)
                        if (isActivityTracked()) {
                            installProviderGenerationTracker(
                                webView,
                                service,
                                isSelected = isServiceSelected()
                            )
                        }
                    }
                }
                onNavStateChanged(view?.canGoBack() ?: false, view?.canGoForward() ?: false)
                CookieManager.getInstance().flush()
            }

            override fun onPageCommitVisible(view: WebView?, url: String?) {
                trackerBlocking.updateMainFrame(url)
                pageLoadState.onPageCommitVisible(url)
                if (url != null) {
                    ProviderDiagnosticLogStore.log.record(service, ProviderDiagnosticEvent.PAGE_COMMITTED, url)
                }
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                if (pageLoadState.onReceivedError(request, error?.errorCode)) {
                    ProviderDiagnosticLogStore.log.record(
                        service,
                        ProviderDiagnosticEvent.LOAD_FAILED,
                        "kind=${pageLoadState.failure?.name?.lowercase()}"
                    )
                    if (pageLoadState.retryUrl != null) {
                        ProviderDiagnosticLogStore.log.record(service, ProviderDiagnosticEvent.GET_RETRY_OFFERED)
                    }
                    onProgressChanged(100)
                }
            }

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val navigation = request ?: return true
                val handled = handleMainFrameNavigation(
                    context,
                    service,
                    navigation,
                    onExternalIntentRequested,
                    onExternalNavigationFailed
                )
                if (!handled) pageLoadState.onRedirect(navigation)
                return handled
            }

            override fun onRenderProcessGone(
                view: WebView,
                detail: RenderProcessGoneDetail
            ): Boolean {
                ProviderDiagnosticLogStore.log.record(
                    service,
                    ProviderDiagnosticEvent.RENDERER_GONE,
                    "crashed=${detail.didCrash()}"
                )
                onRendererGone(view, detail.didCrash())
                return true
            }

            override fun onReceivedSslError(
                view: WebView?,
                handler: SslErrorHandler?,
                error: SslError?
            ) {
                handler?.cancel()
                if (pageLoadState.onReceivedSslError(error?.url)) {
                    ProviderDiagnosticLogStore.log.record(
                        service,
                        ProviderDiagnosticEvent.SSL_ERROR_BLOCKED,
                        error?.url
                    )
                    onProgressChanged(100)
                }
            }
        }

        ProviderDiagnosticLogStore.log.record(
            service,
            ProviderDiagnosticEvent.WEBVIEW_CREATED,
            "desktop=$isDesktop"
        )
        loadUrl(initialUrl)
    }

    return webView
}

/** Switches between the installed WebView mobile UA and a desktop-shaped variant. */
private fun applyUserAgent(webView: WebView, isDesktop: Boolean) {
    val defaultUserAgent = WebSettings.getDefaultUserAgent(webView.context)
    webView.settings.userAgentString = if (isDesktop) {
        defaultUserAgent
            .replace(Regex("\\([^)]*Android[^)]*\\)"), "(X11; Linux x86_64)")
            .replace(" Version/4.0", "")
            .replace(Regex("\\s+Mobile(?=\\s|$)"), "")
    } else {
        defaultUserAgent
    }
}

