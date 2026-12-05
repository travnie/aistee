package ais.tee.ui.screens

import ais.tee.data.model.MAX_MCP_CHAT_TOOLS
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

@Composable
internal fun NativeMcpChatControls(session: NativeMcpChatSession, chat: StudioUiState) {
    val state by session.ui.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(session, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) session.clear()
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            session.clear()
        }
    }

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
    if (state.pickerOpen) NativeMcpPicker(state, session)
    state.prompt?.let { prompt -> key(prompt.id) { NativeMcpConsentDialog(prompt, session) } }
}

@Composable
private fun NativeMcpPicker(state: NativeMcpChatUi, session: NativeMcpChatSession) {
    var query by remember(state.catalog) { mutableStateOf("") }
    var searchOpen by remember(state.catalog) { mutableStateOf(false) }
    val matches = remember(state.catalog, query) { state.catalog?.browse(query).orEmpty() }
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
                            item { Text(server.endpoint, style = MaterialTheme.typography.bodySmall) }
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
                            Text("${state.names.size}/$MAX_MCP_CHAT_TOOLS selected · ${catalog.count} available")
                        }
                        if (searchOpen) item {
                            OutlinedTextField(
                                value = query, onValueChange = { query = it.take(256) },
                                label = { Text("Search tools") }, singleLine = true,
                                modifier = Modifier.fillMaxWidth().testTag("native_mcp_search"),
                            )
                        }
                        items(matches, key = { "tool_${it.nativeName}" }) { tool ->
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
                        if (matches.size < catalog.count) item {
                            Text("Up to 20 matches shown. Refine the search to find other tools.",
                                style = MaterialTheme.typography.bodySmall)
                        }
                        item {
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                TextButton(onClick = {
                                    searchOpen = !searchOpen
                                    if (!searchOpen) query = ""
                                }) { Text(if (searchOpen) "Clear search" else "Search") }
                                state.server?.let { server ->
                                    TextButton(onClick = { session.chooseServer(server) }) { Text("Change server") }
                                }
                            }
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
