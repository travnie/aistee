package ais.tee.ui.screens

import ais.tee.data.skills.StudioPackageAdapters
import ais.tee.data.skills.StudioPackageFiles
import ais.tee.data.skills.StudioPackageHost
import ais.tee.data.skills.StudioSkillLinkCheck
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/** Review the exact derived package before handing it to the export flow. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StudioPluginPackageReviewDialog(
    draft: StudioPackageFiles,
    host: StudioPackageHost,
    onHostChanged: (StudioPackageHost) -> Unit,
    preparing: Boolean,
    canExport: Boolean,
    onDismiss: () -> Unit,
    onExport: (StudioPackageFiles) -> Unit,
) {
    val exportDraft = remember(draft, host) {
        runCatching { StudioPackageAdapters.forHost(draft, host) }
    }
    val linkWarnings = remember(draft, host) {
        StudioSkillLinkCheck.warnings(exportDraft.getOrNull() ?: draft)
    }
    var inspectFiles by remember(draft, host) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Review plugin package") },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Export format", style = MaterialTheme.typography.bodyMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = host == StudioPackageHost.PORTABLE,
                        onClick = { onHostChanged(StudioPackageHost.PORTABLE) },
                        label = { Text("Portable") },
                        modifier = Modifier.testTag("studio_export_portable")
                    )
                    FilterChip(
                        selected = host == StudioPackageHost.CLAUDE_CODE,
                        onClick = { onHostChanged(StudioPackageHost.CLAUDE_CODE) },
                        label = { Text("Claude Code") },
                        modifier = Modifier.testTag("studio_export_claude")
                    )
                    FilterChip(
                        selected = host == StudioPackageHost.CODEX,
                        onClick = { onHostChanged(StudioPackageHost.CODEX) },
                        label = { Text("Codex / OpenAI") },
                        modifier = Modifier.testTag("studio_export_codex")
                    )
                    FilterChip(
                        selected = host == StudioPackageHost.GEMINI_CLI,
                        onClick = { onHostChanged(StudioPackageHost.GEMINI_CLI) },
                        label = { Text("Gemini CLI") },
                        modifier = Modifier.testTag("studio_export_gemini")
                    )
                    FilterChip(
                        selected = host == StudioPackageHost.ANTIGRAVITY,
                        onClick = { onHostChanged(StudioPackageHost.ANTIGRAVITY) },
                        label = { Text("Antigravity") },
                        modifier = Modifier.testTag("studio_export_antigravity")
                    )
                    FilterChip(
                        selected = host == StudioPackageHost.GROK_BUILD,
                        onClick = { onHostChanged(StudioPackageHost.GROK_BUILD) },
                        label = { Text("Grok Build") },
                        modifier = Modifier.testTag("studio_export_grok")
                    )
                    FilterChip(
                        selected = host == StudioPackageHost.CURSOR,
                        onClick = { onHostChanged(StudioPackageHost.CURSOR) },
                        label = { Text("Cursor") },
                        modifier = Modifier.testTag("studio_export_cursor")
                    )
                }
                Text("This ZIP will contain:", style = MaterialTheme.typography.bodyMedium)
                exportDraft.getOrNull()?.let { derived ->
                    derived.paths.sorted().forEach { path ->
                        val size = derived.attachments[path]?.size
                        Text(if (size == null) path else "$path · $size B", style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (linkWarnings.isNotEmpty()) {
                    Text(
                        "Warning: a SKILL.md links to a file or folder this package does not contain. " +
                            "The export is not blocked.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    linkWarnings.take(10).forEach { warning ->
                        Text("${warning.skillPath} · ${warning.target}",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    if (linkWarnings.size > 10) {
                        Text("and ${linkWarnings.size - 10} more",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
                exportDraft.getOrNull()?.let { derived ->
                    TextButton(onClick = { inspectFiles = !inspectFiles }) {
                        Text(if (inspectFiles) "Hide generated configuration" else "Inspect generated configuration")
                    }
                    if (inspectFiles) {
                        derived.files.filterKeys { it.endsWith(".json") }.toSortedMap().forEach { (path, contents) ->
                            Text(path, style = MaterialTheme.typography.bodyMedium)
                            SelectionContainer {
                                Text(contents, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
                exportDraft.exceptionOrNull()?.message?.let { message ->
                    Text(message, color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall)
                }
                Text(
                    when (host) {
                        StudioPackageHost.CLAUDE_CODE ->
                            "Claude Code files are generated from the portable manifest. " +
                                "Use claude plugin validate before installation."
                        StudioPackageHost.CODEX ->
                            "Portable manifest plus Codex compatibility files. " +
                                "Test in a local marketplace. Remote MCP publication requires " +
                                "separate connection setup; no registered app ID is generated."
                        StudioPackageHost.GEMINI_CLI ->
                            "gemini-extension.json at the package root with inline MCP servers " +
                                "(httpUrl); skills load from the conventional skills/ directory."
                        StudioPackageHost.ANTIGRAVITY ->
                            "Native Antigravity manifest and mcp_config.json. Marketplace requires publisher metadata and a logo; validate with agy plugin validate --strict."
                        StudioPackageHost.GROK_BUILD ->
                            "Grok Build reads Claude-compatible plugin and MCP configuration; validate with grok plugin validate."
                        StudioPackageHost.CURSOR ->
                            "Native Cursor manifest and mcp.json. Local package, not a marketplace submission."
                        StudioPackageHost.PORTABLE -> "Portable Agent Plugins 1.0 draft."
                    },
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    "Export does not connect MCP, register an app, grant permissions, " +
                        "or install or publish anything. Review included scripts and assets before installation on another host.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { exportDraft.getOrNull()?.let(onExport) },
                enabled = !preparing && canExport && exportDraft.isSuccess,
                modifier = Modifier.testTag("studio_plugin_export")
            ) { Text(if (preparing) "Preparing…" else "Export ZIP") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Back") }
        }
    )
}
