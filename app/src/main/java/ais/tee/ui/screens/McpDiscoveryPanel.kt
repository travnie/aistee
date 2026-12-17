package ais.tee.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ais.tee.data.engine.McpAuthorizationChallenge
import ais.tee.data.engine.withPrevious
import ais.tee.data.engine.McpAuthorizationInspection
import ais.tee.data.engine.McpAuthorizationInspector
import ais.tee.data.model.McpProtectedResourceMetadata
import ais.tee.data.model.McpAuthorizationServerMetadata
import ais.tee.data.engine.McpDiscoveryFailure
import ais.tee.data.engine.McpDiscoveryOutcome
import ais.tee.data.model.McpServerConfiguration
import ais.tee.data.model.McpToolCatalog
import ais.tee.data.model.McpToolSummary
import ais.tee.data.model.McpToolHints
import ais.tee.data.model.MAX_MCP_ARGUMENT_CHARS
import ais.tee.data.model.parseMcpArguments
import ais.tee.data.engine.McpServerStore
import ais.tee.data.engine.McpHttpDiscovery
import ais.tee.data.engine.McpOAuthGrant
import ais.tee.data.engine.McpOAuthSignIn
import ais.tee.data.engine.validatedMcpEndpoint
import ais.tee.data.engine.McpToolCallReview
import ais.tee.data.engine.McpToolCallOutcome
import ais.tee.data.engine.McpToolCallFailure
import ais.tee.share.copyPlainTextToClipboard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Ephemeral MCP preview and authorization form. Each destination owns and resets its instance. */
internal class McpPreviewState {
    val savedServers = McpSavedServersState()
    var serverId by mutableStateOf<String?>(null)
    var serverLabel by mutableStateOf("")
    var endpoint by mutableStateOf("")
    var discoveredEndpoint by mutableStateOf<String?>(null)
    var callReview by mutableStateOf<McpToolCallReview?>(null)
    var callOutcome by mutableStateOf<McpToolCallOutcome?>(null)
    var callUncertain by mutableStateOf(false)
    var calling by mutableStateOf(false)
    var query by mutableStateOf("")
    var outcome by mutableStateOf<McpDiscoveryOutcome?>(null)
    var resourceInspection by mutableStateOf<McpAuthorizationInspection<McpProtectedResourceMetadata>?>(null)
    var authorizationInspection by mutableStateOf<McpAuthorizationInspection<McpAuthorizationServerMetadata>?>(null)
    var oauthGrant by mutableStateOf<McpOAuthGrant?>(null)
    var lastOAuthChallenge: McpAuthorizationChallenge? = null
    var oauthAttempt: McpOAuthSignIn.Attempt? = null
    var oauthNotice by mutableStateOf<String?>(null)
    var oauthClientId by mutableStateOf("")
    var signingIn by mutableStateOf(false)
    var registeringClient by mutableStateOf(false)
    var selectedTool by mutableStateOf<String?>(null)
    var copiedTool by mutableStateOf<String?>(null)
    var draftArguments by mutableStateOf("{}")
    var copiedCallDraft by mutableStateOf<String?>(null)
    var busy by mutableStateOf(false)
    var epoch = 0
    var job: Job? = null

    fun selectServer(server: McpServerConfiguration) {
        reset()
        serverId = server.id
        serverLabel = server.label
        endpoint = server.endpoint
    }

    fun newServer() {
        reset()
        serverId = null
        serverLabel = ""
        endpoint = ""
    }

    fun invalidateCall() {
        if (calling) cancelPending()
        callReview = null
        callOutcome = null
    }

    fun cancelPending() {
        epoch++
        if (registeringClient) oauthNotice = "Registration stopped. A remote client may already exist."
        else if (signingIn) oauthNotice = "Sign-in stopped. Any remote authorization may need revocation at the issuer."
        signingIn = false
        registeringClient = false
        oauthAttempt?.close()
        oauthAttempt = null
        if (calling) {
            callUncertain = true
            callOutcome = McpToolCallOutcome.Failure(McpToolCallFailure.CANCELLED)
        }
        calling = false
        callReview = null
        job?.cancel()
        job = null
        busy = false
    }

    /** Invalidate the catalog before dropping a grant. No anonymous replay. */
    fun requireAuthorization(challenge: McpAuthorizationChallenge, requestSent: Boolean) {
        val next = challenge.withPrevious(lastOAuthChallenge, requestSent)
        oauthGrant?.discard()
        oauthGrant = null
        lastOAuthChallenge = next
        callReview = null
        discoveredEndpoint = null
        selectedTool = null
        resourceInspection = null
        authorizationInspection = null
        oauthClientId = ""
        outcome = McpDiscoveryOutcome.AuthorizationRequired(next, requestSent)
        oauthNotice = if (!requestSent) "Authorization expired or unavailable. Nothing sent."
            else if (challenge.insufficientScope) "Additional permissions required. No automatic retry."
            else "Authorization required. No automatic retry."
    }

    fun reset(keepAuthorization: Boolean = false) {
        cancelPending()
        if (!keepAuthorization) {
            oauthGrant?.discard()
            oauthGrant = null
            lastOAuthChallenge = null
        }
        oauthNotice = null
        oauthClientId = ""
        outcome = null
        resourceInspection = null
        authorizationInspection = null
        discoveredEndpoint = null
        callOutcome = null
        selectedTool = null
        copiedTool = null
        copiedCallDraft = null
        draftArguments = "{}"
        query = ""
    }
}

/** Saved configurations, ephemeral discovery and user-reviewed manual tool calls. */
@Composable
internal fun McpDiscoveryPanel(
    state: McpPreviewState,
    modifier: Modifier = Modifier,
    serverStore: McpServerStore? = null,
    discovery: (suspend (String, String) -> McpDiscoveryOutcome)? = null,
    toolCaller: (suspend (McpToolCallReview) -> McpToolCallOutcome)? = null,
    authorizationInspector: McpAuthorizationInspector? = null,
) {
    val transport = remember { McpHttpDiscovery() }
    val authInspector = remember(authorizationInspector) { authorizationInspector ?: McpAuthorizationInspector() }
    val signIn = remember { McpOAuthSignIn() }
    val scope = rememberCoroutineScope()
    val onRun: (McpToolCallReview) -> Unit = { review ->
        val authorized = state.oauthGrant?.let(transport::withAuthorization)
        state.executeCall(review, scope, toolCaller ?: (authorized ?: transport)::callToolChecked)
    }
    val context = LocalContext.current
    val store = remember(context, serverStore) { serverStore ?: McpServerStore(context) }
    DisposableEffect(state) {
        onDispose { state.cancelPending() }
    }
    val catalog = (state.outcome as? McpDiscoveryOutcome.Success)?.catalog
    val tools = remember(catalog, state.query) { catalog?.browse(state.query, limit = 128).orEmpty() }

    Column(modifier.fillMaxSize()) {
        if (state.callUncertain) McpUncertainCallNotice { state.callUncertain = false }
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxSize().testTag("mcp_discovery_panel"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("MCP tools", style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold)
                    Text(
                        "Test a public HTTPS MCP 2026-07-28 endpoint. Tapping Discover contacts " +
                            "the server, which can see your network address. A connected grant is " +
                            "used only with its exact resource.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            item { McpSavedServerControls(state, store) }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (state.outcome !is McpDiscoveryOutcome.AuthorizationRequired) {
                        state.oauthNotice?.let { Text(it, style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.testTag("mcp_oauth_notice")) }
                    }
                    state.oauthGrant?.let { grant ->
                        val valid = validatedMcpEndpoint(state.endpoint.trim())?.let { grant.isUsableFor(it) } == true
                        Text(if (valid) "OAuth session connected (memory only)" else "OAuth session expired or rejected",
                            modifier = Modifier.testTag("mcp_oauth_connection"))
                        OutlinedButton(onClick = { state.reset() }, modifier = Modifier.testTag("mcp_oauth_disconnect")) {
                            Text("Disconnect locally")
                        }
                        Text("Disconnect discards the local grant, not the remote authorization.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    if (state.outcome is McpDiscoveryOutcome.AuthorizationRequired) {
                        OutlinedButton(onClick = { state.reset() }, enabled = !state.busy) { Text("Clear sign-in request") }
                    }
                    Button(
                        onClick = click@{
                            // State changes synchronously, before Compose recomposes the disabled button.
                            if (state.busy) return@click
                            if (state.outcome is McpDiscoveryOutcome.AuthorizationRequired) return@click
                            val grant = state.oauthGrant
                            state.reset(keepAuthorization = true)
                            state.busy = true
                            val requestEpoch = ++state.epoch
                            val url = state.endpoint.trim()
                            val serverId = state.serverId ?: "preview"
                            state.outcome = null
                            state.job = scope.launch {
                                val response = if (grant != null) transport.withAuthorization(grant)
                                    .discoverChecked(url, serverId)
                                else discovery?.invoke(url, serverId) ?: transport.discoverChecked(url, serverId)
                                if (requestEpoch == state.epoch) {
                                    if (response is McpDiscoveryOutcome.AuthorizationRequired) {
                                        state.requireAuthorization(response.challenge, response.requestSent)
                                    } else {
                                        state.outcome = response
                                        state.discoveredEndpoint = if (response is McpDiscoveryOutcome.Success)
                                            validatedMcpEndpoint(url)?.toString() else null
                                    }
                                    state.busy = false
                                    state.job = null
                                }
                            }
                        },
                        enabled = state.endpoint.isNotBlank() && !state.busy &&
                            state.outcome !is McpDiscoveryOutcome.AuthorizationRequired,
                        modifier = Modifier.testTag("mcp_discover"),
                    ) { Text(if (state.busy && state.outcome == null) "Discovering…" else "Discover tools") }
                    Text(
                        "No provider cookies, API keys, chats or local files are attached. " +
                            "An authorized MCP session sends only its scoped bearer grant. Manual calls require separate confirmation.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            when (val response = state.outcome) {
                is McpDiscoveryOutcome.Success -> {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(response.catalog.count.toString() + " discovered tools",
                                style = MaterialTheme.typography.titleSmall)
                            OutlinedTextField(
                                value = state.query,
                                onValueChange = {
                                    state.invalidateCall()
                                    state.query = it.take(256)
                                    state.selectedTool = null
                                    state.copiedCallDraft = null
                                    state.draftArguments = "{}"
                                },
                                label = { Text("Search tools") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().testTag("mcp_search"),
                            )
                            if (tools.isEmpty()) Text("No matching tools.")
                        }
                    }
                    items(tools, key = { it.nativeName }) { summary ->
                        McpToolCard(state, response.catalog, summary, onRun)
                    }
                }
                is McpDiscoveryOutcome.AuthorizationRequired -> item {
                    McpAuthorizationControls(state, response.challenge, scope, authInspector, signIn,
                        onGrantConnected = { grant ->
                            // Store the optional refresh grant on the matching saved server,
                            // encrypted at rest; the bearer token itself is never persisted.
                            val refresh = grant.refreshToken ?: return@McpAuthorizationControls
                            scope.launch(Dispatchers.IO) {
                                val endpoint = validatedMcpEndpoint(response.challenge.endpoint) ?: return@launch
                                val server = store.load().servers.firstOrNull { saved ->
                                    validatedMcpEndpoint(saved.endpoint) == endpoint
                                } ?: return@launch
                                val stored = store.saveOAuthGrant(
                                    id = server.id,
                                    endpoint = server.endpoint,
                                    refreshToken = refresh,
                                    tokenEndpoint = grant.tokenEndpoint,
                                    clientId = grant.clientId,
                                )
                                if (!stored) store.clearOAuthGrant(server.id)
                                state.savedServers.reload(store)
                            }
                        })
                }
                is McpDiscoveryOutcome.Failure -> item {
                    Text(
                        text = mcpDiscoveryFailureMessage(response.reason),
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("mcp_discovery_error"),
                    )
                }
                null -> Unit
            }
        }
    }
}

@Composable
private fun McpToolCard(state: McpPreviewState, catalog: McpToolCatalog, summary: McpToolSummary,
                        onRun: (McpToolCallReview) -> Unit) {
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(summary.title, style = MaterialTheme.typography.titleSmall,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(summary.remoteName, style = MaterialTheme.typography.labelSmall,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (summary.description != summary.remoteName) {
                Text(summary.description,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            McpServerHintText(summary.hints)
            OutlinedButton(
                onClick = {
                    state.invalidateCall()
                    state.selectedTool = if (state.selectedTool == summary.nativeName) null
                    else summary.nativeName
                    state.copiedTool = null
                    state.copiedCallDraft = null
                    state.draftArguments = "{}"
                }
            ) {
                Text(if (state.selectedTool == summary.nativeName) "Hide schema"
                    else "Inspect schema")
            }
            if (state.selectedTool == summary.nativeName) {
                McpToolDetails(state, catalog, summary.nativeName, onRun)
            }
        }
    }
}

/** Remote claims are informational; do not imply trust, safe retries or reduced consent. */
@Composable
internal fun McpServerHintText(hints: McpToolHints) {
    val labels = buildList {
        hints.readOnly?.let { add(if (it) "read-only" else "may modify data") }
        hints.destructive?.let { add(if (it) "potentially destructive" else "non-destructive") }
        hints.idempotent?.let { add(if (it) "idempotent" else "repeat effects possible") }
        hints.openWorld?.let { add(if (it) "external interaction" else "closed domain") }
    }
    if (labels.isNotEmpty()) {
        Text(
            "Server claims (unverified): " + labels.joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("mcp_server_hints"),
        )
    }
}

@Composable
private fun McpToolDetails(state: McpPreviewState, catalog: McpToolCatalog, nativeName: String,
                           onRun: (McpToolCallReview) -> Unit) {
    val context = LocalContext.current
    val schema = catalog.loadDefinition(nativeName)
        ?.inputSchema?.toString()
    if (schema != null) {
        Text(schema.take(2000) +
            if (schema.length > 2000) "\n… Preview truncated" else "",
            style = MaterialTheme.typography.bodySmall)
        val spec = catalog.exportToolSpec(nativeName)
        if (spec != null) {
            OutlinedButton(
                onClick = {
                    if (copyPlainTextToClipboard(
                            context, "MCP tool spec", spec, sensitive = true
                        )) state.copiedTool = nativeName
                },
                modifier = Modifier.testTag("mcp_copy_selected_tool"),
            ) {
                Text(if (state.copiedTool == nativeName)
                    "Copied spec" else "Copy tool spec")
            }
        }
        OutlinedTextField(
            value = state.draftArguments,
            onValueChange = {
                state.invalidateCall()
                state.draftArguments = it
                state.copiedCallDraft = null
            },
            label = { Text("tools/call arguments (JSON object)") },
            isError = parseMcpArguments(state.draftArguments) == null,
            supportingText = { Text("JSON object, up to $MAX_MCP_ARGUMENT_CHARS characters. Nothing sent until Run once.") },
            minLines = 2,
            maxLines = 6,
            modifier = Modifier.fillMaxWidth().testTag("mcp_call_draft_args"),
        )
        val draft = catalog.exportToolCallDraft(
            nativeName, state.draftArguments)
        OutlinedButton(
            onClick = {
                if (draft != null && copyPlainTextToClipboard(
                        context, "MCP tools/call draft", draft, sensitive = true
                    )) state.copiedCallDraft = nativeName
            },
            enabled = draft != null,
            modifier = Modifier.testTag("mcp_copy_call_draft"),
        ) {
            Text(if (state.copiedCallDraft == nativeName)
                "Copied call draft" else "Copy tools/call draft")
        }
        Text(
            "Local draft only. JSON syntax is checked, not the " +
                "server schema. Copying does not run a tool.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        McpManualToolCallControls(state, catalog, nativeName, onRun)
    }
}

private fun mcpDiscoveryFailureMessage(reason: McpDiscoveryFailure): String = when (reason) {
    McpDiscoveryFailure.INVALID_ENDPOINT ->
        "Enter a public HTTPS URL without credentials, query or fragment."
    McpDiscoveryFailure.INVALID_RESPONSE ->
        "No compatible MCP 2026-07-28 catalog. Legacy servers are not supported in this preview."
    McpDiscoveryFailure.NETWORK_FAILURE ->
        "Cannot reach this endpoint. Check the address and network."
    McpDiscoveryFailure.TIMEOUT ->
        "Discovery timed out before all pages arrived."
}
