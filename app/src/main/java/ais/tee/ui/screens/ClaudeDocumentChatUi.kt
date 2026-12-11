package ais.tee.ui.screens

import ais.tee.data.model.ClaudeDocumentAnswer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun ClaudeDocumentConfirmationDialog(
    title: String,
    model: String,
    question: String,
    canSend: Boolean,
    onSend: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Ask Claude with citations") },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text("Claude API · $model", style = MaterialTheme.typography.labelMedium)
                Text("Sends this document and your draft question using your Claude API key. API charges apply.")
                Text(question)
                if (!canSend) Text("Reconnect or reopen the document to send.")
            }
        },
        confirmButton = { TextButton(onClick = onSend, enabled = canSend) { Text("Send to Claude") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
internal fun ClaudeDocumentCitations(answer: ClaudeDocumentAnswer) {
    var expanded by remember(answer) { mutableStateOf(false) }
    if (answer.citations.isEmpty()) {
        Text("Claude returned no citations.", style = MaterialTheme.typography.labelMedium)
        return
    }

    TextButton(onClick = { expanded = !expanded }) {
        Text(if (expanded) "Hide citations" else "Show citations (${answer.citations.size})")
    }
    if (expanded) {
        SelectionContainer {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(answer.title, style = MaterialTheme.typography.titleSmall)
                answer.citations.forEach { citation ->
                    val range = if (citation.firstLine == citation.lastLine) {
                        "Line ${citation.firstLine}"
                    } else {
                        "Lines ${citation.firstLine}–${citation.lastLine}"
                    }
                    Text(range, style = MaterialTheme.typography.labelMedium)
                    Text(citation.excerpt, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
