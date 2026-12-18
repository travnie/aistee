package ais.tee.ui.screens

import ais.tee.data.engine.McpAuthorizationInspector
import ais.tee.data.engine.McpDiscoveryOutcome
import ais.tee.data.engine.McpOAuthSignIn
import ais.tee.data.model.MAX_MCP_CHAT_TOOLS
import ais.tee.data.model.canDeferMcpTools
import ais.tee.ui.viewmodel.NativeMcpChatPrompt
import ais.tee.ui.viewmodel.NativeMcpChatPromptKind
import ais.tee.ui.viewmodel.NativeMcpChatSession
import ais.tee.ui.viewmodel.NativeMcpChatUi
import ais.tee.ui.viewmodel.StudioUiState
import ais.tee.ui.viewmodel.nativeMcpChatEligible
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.first

@Composable
internal fun NativeMcpChatControls(session: NativeMcpChatSession, chat: StudioUiState) {
    val state by session.ui.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val authRequest = state.authorizationRequired
    val authState = rememberNativeMcpAuthorizationForm(session, state, lifecycle)

    if (nativeMcpChatEligible(chat) || state.armed || state.running) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            AssistChip(
                onClick = session::openPicker,
                enabled = !chat.isChatGenerating,
                label = {
                    Text(when {
                        state.running -> "MCP · active"
                        state.armed -> "MCP · ${state.names.size} next send"
                        else -> "MCP tools"
                    })
                },
                modifier = Modifier.testTag("native_mcp_picker"),
            )
            if (state.armed) TextButton(
                onClick = { session.clear() }, enabled = !chat.isChatGenerating,
                modifier = Modifier.testTag("native_mcp_clear"),
            ) { Text("Clear") }
        }
    }
    if (state.pickerOpen) {
        if (authRequest != null && authState != null) {
            NativeMcpAuthorizationDialog(authRequest, authState, session, lifecycle)
        } else NativeMcpPicker(state, session, chat.selectedChatModel)
    }
    state.prompt?.let { prompt -> key(prompt.id) { NativeMcpConsentDialog(prompt, session) } }
}

@Composable
private fun rememberNativeMcpAuthorizationForm(
    session: NativeMcpChatSession, state: NativeMcpChatUi, lifecycle: Lifecycle,
): McpPreviewState? {
    val authRequest = state.authorizationRequired
    val authState = remember(authRequest, state.server) {
        if (authRequest != null && state.server != null) McpPreviewState().apply {
            selectServer(requireNotNull(state.server))
            requireAuthorization(authRequest.challenge, authRequest.requestSent)
        } else null
    }
    val latestAuth by rememberUpdatedState(authState)
    val latestRequest by rememberUpdatedState(authRequest)
    // Collect revocation even while the authorization browser is foregrounded.
    LaunchedEffect(session, authRequest, authState) {
        if (authRequest != null && authState != null) {
            session.ui.first { it.authorizationRequired !== authRequest }
            authState.reset()
        }
    }
    DisposableEffect(authState) {
        onDispose { authState?.reset() }
    }
    DisposableEffect(session, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                val request = latestRequest
                val form = latestAuth
                val browserPending = request != null && form?.signingIn == true &&
                    form.oauthAttempt != null && session.canPauseForAuthorization(request)
                if (!browserPending) session.clear()
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            session.clear()
        }
    }

    return authState
}

@Composable
private fun NativeMcpAuthorizationDialog(
    request: McpDiscoveryOutcome.AuthorizationRequired,
    form: McpPreviewState,
    session: NativeMcpChatSession,
    lifecycle: Lifecycle,
) {
    val scope = rememberCoroutineScope()
    val inspector = remember { McpAuthorizationInspector() }
    val signIn = remember { McpOAuthSignIn() }
    AlertDialog(
        onDismissRequest = { session.clear() },
        title = { Text("MCP sign-in") },
        text = {
            Column(
                Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val challenge = (form.outcome as? McpDiscoveryOutcome.AuthorizationRequired)?.challenge
                if (challenge != null) {
                    McpAuthorizationControls(form, challenge, scope, inspector, signIn)
                } else {
                    Text("Browser sign-in finished. Use this memory-only session for the next send.")
                    form.oauthNotice?.let { Text(it) }
                    Text("Discovery and each tool call still require separate actions. Closing or leaving the chat discards the grant.")
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = form.oauthGrant != null && !form.busy,
                onClick = {
                    val candidate = form.oauthGrant ?: return@TextButton
                    if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@TextButton
                    // Detach before publishing the ownership transfer, so disposal cannot revoke it.
                    form.oauthGrant = null
                    if (!session.acceptAuthorization(request, candidate, form.lastOAuthChallenge ?: request.challenge)) {
                        candidate.discard()
                        session.clear()
                    }
                },
                modifier = Modifier.testTag("native_mcp_accept_authorization"),
            ) { Text("Use signed-in session") }
        },
        dismissButton = { TextButton(onClick = { session.clear() }) { Text("Cancel") } },
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
    )
}

@Composable
private fun NativeMcpPicker(state: NativeMcpChatUi, session: NativeMcpChatSession, model: String) {
    var query by remember(state.catalog) { mutableStateOf("") }
    var searchOpen by remember(state.catalog) { mutableStateOf(false) }
    val matches = remember(state.catalog, query) { state.catalog?.browse(query, limit = 21).orEmpty() }
    val visibleMatches = remember(matches) { matches.take(20) }
    AlertDialog(
        onDismissRequest = { session.clear() },
        title = { Text("MCP tools for next send") },
        text = {
            key(state.catalog) {
                LazyColumn(
                    Modifier.fillMaxWidth().heightIn(max = 420.dp).testTag("native_mcp_tool_list"),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (state.catalog == null) {
                        item {
                            Text("Choose a saved server. Selected schemas go to the OpenAI API for this send only. Each call and result needs separate approval.")
                        }
                        items(state.servers, key = { "server_${it.id}" }) { server ->
                            FilterChip(
                                selected = state.server == server,
                                enabled = !state.busy,
                                onClick = { session.chooseServer(server) },
                                label = { Text(server.label) },
                                modifier = Modifier.testTag("native_mcp_server_${server.id}"),
                            )
                        }
                        state.server?.let { server ->
                            item {
                                Text(server.endpoint, style = MaterialTheme.typography.bodySmall)
                                if (state.authorized) Text("Signed in · memory only", style = MaterialTheme.typography.bodySmall)
                            }
                            item {
                                OutlinedButton(
                                    onClick = session::discover, enabled = !state.busy,
                                    modifier = Modifier.testTag("native_mcp_discover"),
                                ) { Text("Discover tools") }
                            }
                        }
                        if (state.busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                    }
                    state.catalog?.let { catalog ->
                        item {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text("${state.names.size}/$MAX_MCP_CHAT_TOOLS selected · ${catalog.count} available",
                                    modifier = Modifier.weight(1f))
                                TextButton(onClick = {
                                    searchOpen = !searchOpen
                                    if (!searchOpen) query = ""
                                }, modifier = Modifier.testTag("native_mcp_search_toggle")) {
                                    Text(if (searchOpen) "Clear search" else "Search")
                                }
                            }
                        }
                        if (canDeferMcpTools(model, state.names.size)) item(key = "loading") {
                            Row(
                                Modifier.fillMaxWidth().toggleable(
                                    value = state.preferDeferred, role = Role.Switch,
                                    onValueChange = session::setDeferredLoading,
                                ).testTag("native_mcp_defer"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text("Load tools on demand", style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        "OpenAI receives the selected schemas either way. Turn off to load them all into context up front.",
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                                Switch(checked = state.preferDeferred, onCheckedChange = null)
                            }
                        }
                        if (searchOpen) item {
                            OutlinedTextField(
                                value = query, onValueChange = { query = it.take(256) },
                                label = { Text("Search tools") }, singleLine = true,
                                modifier = Modifier.fillMaxWidth().testTag("native_mcp_search"),
                            )
                        }
                        items(visibleMatches, key = { "tool_${it.nativeName}" }) { tool ->
                            Row(
                                Modifier.fillMaxWidth().testTag("native_mcp_tool_${tool.nativeName}").toggleable(
                                    value = tool.nativeName in state.names,
                                    role = Role.Checkbox,
                                    onValueChange = { session.toggleTool(tool.nativeName) },
                                ).padding(vertical = 4.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                Checkbox(checked = tool.nativeName in state.names, onCheckedChange = null)
                                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                                    Text(tool.remoteName, style = MaterialTheme.typography.titleSmall)
                                    if (tool.description.isNotBlank()) Text(
                                        tool.description, style = MaterialTheme.typography.bodySmall,
                                        maxLines = 4, overflow = TextOverflow.Ellipsis,
                                    )
                                    McpServerHintText(tool.hints)
                                }
                            }
                        }
                        if (matches.size > 20) item {
                            Text("Results are capped at 20. Refine the search to narrow them.",
                                style = MaterialTheme.typography.bodySmall)
                        }
                        state.server?.let { server ->
                            item { TextButton(onClick = { session.chooseServer(server) }) { Text("Change server") } }
                        }
                    }
                    state.notice?.let { notice -> item { Text(notice, color = MaterialTheme.colorScheme.error) } }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = session::arm, enabled = state.names.isNotEmpty() && !state.busy,
                modifier = Modifier.testTag("native_mcp_arm"),
            ) { Text("Use next send") }
        },
        dismissButton = { TextButton(onClick = { session.clear() }) { Text("Cancel") } },
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
    )
}

private const val MCP_CONSENT_PAGE_CHARS = 4_000

/** Preserve all content, including UTF-16 surrogate pairs, without measuring 40k chars at once. */
internal fun mcpConsentPages(content: String): List<String> = buildList {
    var start = 0
    while (start < content.length) {
        var end = (start + MCP_CONSENT_PAGE_CHARS).coerceAtMost(content.length)
        if (end < content.length && content[end - 1].isHighSurrogate() && content[end].isLowSurrogate()) end--
        add(content.substring(start, end))
        start = end
    }
    if (isEmpty()) add("")
}

@Composable
private fun NativeMcpConsentDialog(prompt: NativeMcpChatPrompt, session: NativeMcpChatSession) {
    val run = prompt.kind == NativeMcpChatPromptKind.RUN
    val pages = remember(prompt.id) { mcpConsentPages(prompt.content) }
    var page by remember(prompt.id) { mutableIntStateOf(0) }
    val scroll = rememberScrollState()
    LaunchedEffect(prompt.id, page) { scroll.scrollTo(0) }
    AlertDialog(
        onDismissRequest = { session.answer(prompt.id, false) },
        title = { Text(if (run) "Run this MCP tool once?" else "Share MCP result with OpenAI?") },
        modifier = Modifier.testTag("native_mcp_consent_dialog"),
        text = {
            Column(
                Modifier.heightIn(max = 420.dp).verticalScroll(scroll),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(prompt.endpoint, style = MaterialTheme.typography.bodySmall)
                Text(prompt.toolName, style = MaterialTheme.typography.titleMedium)
                prompt.hints?.let { McpServerHintText(it) }
                Text(if (run) "Exact arguments" else if (prompt.isError) "Tool error" else "Tool result")
                if (pages.size > 1) {
                    Text("All ${pages.size} pages are included if approved.", style = MaterialTheme.typography.bodySmall)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = { page = (page - 1).coerceIn(0, pages.lastIndex) }, enabled = page > 0) { Text("Prev") }
                        Text("${page + 1}/${pages.size}")
                        TextButton(onClick = { page = (page + 1).coerceIn(0, pages.lastIndex) }, enabled = page < pages.lastIndex) { Text("Next") }
                    }
                }
                SelectionContainer { Text(pages[page]) }
                if (run) {
                    if (prompt.mappedHeaders.isNotEmpty()) Text(
                        "Arguments also sent as HTTP headers: " + prompt.mappedHeaders.joinToString(),
                        color = MaterialTheme.colorScheme.error,
                    )
                    Text("This may change remote data or incur costs. Stopping cannot undo a sent request.")
                } else Text("This content will be sent to the OpenAI API only if you approve.")
            }
        },
        confirmButton = {
            TextButton(
                onClick = { session.answer(prompt.id, true) },
                modifier = Modifier.testTag(if (run) "native_mcp_run_once" else "native_mcp_share_result"),
            ) { Text(if (run) "Run once" else "Share result") }
        },
        dismissButton = {
            TextButton(
                onClick = { session.answer(prompt.id, false) },
                modifier = Modifier.testTag("native_mcp_deny"),
            ) { Text(if (run) "Deny" else "Withhold") }
        },
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
    )
}
