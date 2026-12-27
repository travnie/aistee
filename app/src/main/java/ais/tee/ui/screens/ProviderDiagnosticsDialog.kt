package ais.tee.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ais.tee.data.model.WebAiService
import ais.tee.data.model.WebChatActivityStatus
import ais.tee.ui.theme.AccentCyan
import ais.tee.web.ProviderDiagnosticLog
import ais.tee.web.ProviderDiagnosticsProbeResult
import ais.tee.web.ProviderDiagnosticsSnapshot
import ais.tee.web.ProviderHealthItem
import ais.tee.web.ProviderHealthRecord
import ais.tee.web.ProviderHealthSignals
import ais.tee.web.ProviderHealthStore
import ais.tee.web.providerDiagnosticsProbeSummary
import ais.tee.web.providerHealthItems
import ais.tee.web.providerHealthReport
import ais.tee.web.readProviderWebViewCapabilities
import java.text.DateFormat
import java.util.Date

private const val DIAGNOSTIC_NONE_YET = "None yet"

@Composable
internal fun ProviderDiagnosticsDialog(
    service: WebAiService,
    host: String,
    providerOwned: Boolean,
    webViewPackage: String,
    isDesktopMode: Boolean,
    activityTrackingSupported: Boolean,
    activityTrackingEnabled: Boolean,
    onToggleActivityTracking: (Boolean) -> Unit,
    activityStatus: WebChatActivityStatus,
    fileChooserRequests: Int,
    fileChooserMode: String?,
    fileChooserHost: String?,
    fileChooserAcceptTypes: String?,
    fileChooserOutcome: String?,
    probeResult: ProviderDiagnosticsProbeResult?,
    diagnosticLogEnabled: Boolean,
    onToggleDiagnosticLog: (Boolean) -> Unit,
    diagnosticLog: ProviderDiagnosticLog,
    onCopyLog: (String) -> Unit,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit,
    onCopyReport: (String) -> Unit
) {
    var webViewCapabilities by remember { mutableStateOf(readProviderWebViewCapabilities()) }
    var logEntries by remember(diagnosticLogEnabled) { mutableStateOf(diagnosticLog.snapshot()) }
    val activityTracking = when {
        !activityTrackingSupported -> "Not configured"
        activityTrackingEnabled -> "Configured"
        else -> "Turned off"
    }
    val probeSummary = providerDiagnosticsProbeSummary(probeResult)
    val snapshot = ProviderDiagnosticsSnapshot(
        providerName = service.shortName,
        host = host,
        providerOwned = providerOwned,
        webViewPackage = webViewPackage,
        webViewCapabilities = webViewCapabilities,
        siteMode = if (isDesktopMode) "desktop" else "mobile",
        activityTracking = activityTracking.lowercase(),
        activityState = activityStatus.name.lowercase(),
        fileChooserRequests = fileChooserRequests,
        fileChooserMode = fileChooserMode ?: "none",
        fileChooserHost = fileChooserHost ?: "none",
        fileChooserAcceptTypes = fileChooserAcceptTypes ?: "none",
        fileChooserOutcome = fileChooserOutcome ?: "none",
        domProbeSummary = probeSummary
    )
    val context = LocalContext.current
    val healthStore = remember(context) { ProviderHealthStore(context) }
    var healthRecords by remember(service, isDesktopMode) {
        mutableStateOf(healthStore.load(service, isDesktopMode))
    }
    val healthItems = providerHealthItems(
        service = service,
        records = healthRecords,
        webViewPackage = webViewPackage,
        signals = ProviderHealthSignals(
            activityTrackingConfigured = activityTrackingSupported,
            activityTrackingEnabled = activityTrackingEnabled,
            fileChooserRequests = fileChooserRequests,
            probe = probeResult,
        ),
    )
    val safeReport = snapshot.safeReport() + "\n" + providerHealthReport(healthItems)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Default.BugReport, contentDescription = null, tint = AccentCyan)
                Text("Provider diagnostics", fontWeight = FontWeight.Bold)
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 440.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "Privacy-safe diagnostics only: no page text, full URLs, cookies, tokens, form values or file names are collected.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                HorizontalDivider()
                Text("Health checklist", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Detection is not verification. Record a result only after trying it yourself. " +
                        "Results apply to the ${if (isDesktopMode) "desktop" else "mobile"} site and a " +
                        "WebView update resets them. If something fails, use the provider in your browser.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                healthItems.forEach { item ->
                    ProviderHealthRow(
                        item = item,
                        onRecord = { works ->
                            healthStore.record(
                                service,
                                item.check,
                                isDesktopMode,
                                ProviderHealthRecord(works, System.currentTimeMillis(), webViewPackage),
                            )
                            healthRecords = healthStore.load(service, isDesktopMode)
                        },
                        onClear = {
                            healthStore.clear(service, item.check, isDesktopMode)
                            healthRecords = healthStore.load(service, isDesktopMode)
                        },
                    )
                }
                if (activityTrackingSupported && !service.browserOnly) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("switch_activity_tracking")
                            .toggleable(
                                value = activityTrackingEnabled,
                                role = Role.Switch,
                                onValueChange = onToggleActivityTracking
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Activity tracking", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "Turn off if this site's redesign breaks the generating or unread badges. " +
                                    "Off also stops keeping a running reply alive in the background and blocks " +
                                    "desktop/mobile switching. The page observer goes away at the next reload.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(checked = activityTrackingEnabled, onCheckedChange = null)
                    }
                }
                HorizontalDivider()
                DiagnosticsLine("Provider", service.shortName)
                DiagnosticsLine("Host", host)
                DiagnosticsLine("Provider-owned page", if (providerOwned) "Yes" else "No")
                DiagnosticsLine("WebView", webViewPackage)
                DiagnosticsLine("WebView capabilities", webViewCapabilities.summary())
                DiagnosticsLine("Site mode", if (isDesktopMode) "Desktop" else "Mobile")
                DiagnosticsLine("Activity tracking", activityTracking)
                DiagnosticsLine("Current activity", activityStatus.name.lowercase())
                HorizontalDivider()
                DiagnosticsLine("File chooser requests", fileChooserRequests.toString())
                DiagnosticsLine("Picker mode", fileChooserMode ?: DIAGNOSTIC_NONE_YET)
                DiagnosticsLine("Last picker host", fileChooserHost ?: DIAGNOSTIC_NONE_YET)
                DiagnosticsLine("Accept types", fileChooserAcceptTypes ?: DIAGNOSTIC_NONE_YET)
                DiagnosticsLine("Last picker outcome", fileChooserOutcome ?: DIAGNOSTIC_NONE_YET)
                HorizontalDivider()
                DiagnosticsLine("DOM capability probe", probeSummary)
                HorizontalDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .toggleable(
                            value = diagnosticLogEnabled,
                            role = Role.Switch,
                            onValueChange = onToggleDiagnosticLog
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Diagnostic event log (opt-in)", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "Bounded adapter lifecycle, page detection and fallback events. Off by default; no page text, full URLs, cookies or credentials are logged.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = diagnosticLogEnabled, onCheckedChange = null)
                }
                if (diagnosticLogEnabled) {
                    if (logEntries.isEmpty()) {
                        Text(
                            "No events recorded yet.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        logEntries.forEach { entry ->
                            Text(
                                entry.render(),
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                    Text(
                        "At most ${ProviderDiagnosticLog.DEFAULT_MAX_ENTRIES} recent entries are kept.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    "Confirm sign-in, uploads and activity tracking on a signed-in device.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                webViewCapabilities = readProviderWebViewCapabilities()
                logEntries = diagnosticLog.snapshot()
                onRefresh()
            }) {
                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Refresh")
            }
        },
        dismissButton = {
            Row {
                if (diagnosticLogEnabled) {
                    TextButton(onClick = { onCopyLog(diagnosticLog.render()) }) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Copy log")
                    }
                }
                TextButton(onClick = { onCopyReport(safeReport) }) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Copy")
                }
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        }
    )
}

@Composable
private fun ProviderHealthRow(
    item: ProviderHealthItem,
    onRecord: (Boolean) -> Unit,
    onClear: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        DiagnosticsLine(item.check.label, "${item.status.label}. ${item.automated}.")
        item.record?.let { record ->
            val date = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(record.checkedAtEpochMs))
            val outcome = if (record.works) "works" else "problem"
            Text(
                if (item.outdated) "Outdated: $outcome on $date with another WebView version."
                else "You recorded: $outcome on $date.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (item.manualAllowed) {
            Row {
                TextButton(
                    onClick = { onRecord(true) },
                    modifier = Modifier.testTag("health_works_${item.check.id}")
                ) { Text("Works") }
                TextButton(
                    onClick = { onRecord(false) },
                    modifier = Modifier.testTag("health_problem_${item.check.id}")
                ) { Text("Problem") }
                if (item.record != null) TextButton(onClick = onClear) { Text("Reset") }
            }
        }
    }
}

@Composable
private fun DiagnosticsLine(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodySmall)
    }
}
