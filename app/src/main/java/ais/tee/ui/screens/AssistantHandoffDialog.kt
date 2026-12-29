package ais.tee.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import ais.tee.data.model.CapabilityDecision
import ais.tee.data.model.WebAiService
import ais.tee.data.skills.ActiveSkillTool
import ais.tee.data.skills.ActiveSkillToolAction
import ais.tee.data.skills.ActiveSkillToolRequest
import ais.tee.data.skills.ActiveSkillToolValidation
import ais.tee.data.skills.validateActiveSkillToolRequest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

/** Handoff of a user-reviewed task to an always-on assistant. Nothing is sent by Aistee. */
internal object AssistantHandoff {
    const val EMAIL_SUBJECT = "Task from Aistee"

    /** Matches the email body cap of the skill validator, which would otherwise drop a longer body. */
    const val MAX_EMAIL_CHARS = 10_000
    const val MAX_ADDRESS_CHARS = 254

    /** Assistants with their own Web tab in Aistee. */
    val webTargets = WebAiService.entries.filter { it.assistantHandoff }

    /** Why the task cannot be staged as a draft for [target], or null when it can. */
    fun webBlocker(
        target: WebAiService,
        text: String,
        pendingDraft: WebAiService?,
        hasStoredDraft: Boolean,
    ): String? = when {
        text.isBlank() -> "Write the task first."
        !webPromptCanStage(text) -> "Too long for a Web draft. Copy it and paste it in ${target.shortName}."
        pendingDraft != null -> "Finish the pending ${pendingDraft.shortName} draft first."
        hasStoredDraft -> "Finish the saved ${target.shortName} draft first."
        else -> null
    }

    /** A one-recipient email, or null when the address or the text is not usable. */
    fun dotEmail(address: String, text: String): ActiveSkillToolAction.Email? {
        if (text.isBlank() || text.length > MAX_EMAIL_CHARS) return null
        val request = ActiveSkillToolRequest(
            tool = ActiveSkillTool.COMPOSE_EMAIL,
            arguments = buildJsonObject {
                put("to", JsonPrimitive(address.trim()))
                put("subject", JsonPrimitive(EMAIL_SUBJECT))
                put("body", JsonPrimitive(text))
            },
            decision = CapabilityDecision.REQUIRES_USER_INTERACTION,
        )
        val valid = validateActiveSkillToolRequest(request) as? ActiveSkillToolValidation.Valid ?: return null
        return valid.action as? ActiveSkillToolAction.Email
    }
}

/**
 * The task text stays in memory, so text from an incognito chat never reaches saved instance state; the
 * caller holds it and the address through the change callbacks across activity recreation. Failures keep the dialog open.
 */
@Composable
internal fun AssistantHandoffDialog(
    initialText: String,
    initialAddress: String,
    webBlocker: (WebAiService, String) -> String?,
    onOpenWeb: (WebAiService, String) -> Boolean,
    onEmailDot: (ActiveSkillToolAction.Email) -> Boolean,
    onCopy: (String) -> Unit,
    onDismiss: () -> Unit,
    onTaskChange: (String) -> Unit = {},
    onAddressChange: (String) -> Unit = {},
) {
    var task by remember { mutableStateOf(initialText) }
    var address by remember { mutableStateOf(initialAddress) }
    var failure by remember { mutableStateOf<String?>(null) }
    var mailOpened by remember { mutableStateOf(false) }
    val email = remember(address, task) { AssistantHandoff.dotEmail(address, task) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Hand off to assistant") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "The assistant works on its own computer. Nothing is sent until you send it " +
                        "in the assistant's tab or in your mail app.",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(
                    value = task,
                    onValueChange = { task = it; failure = null; mailOpened = false; onTaskChange(it) },
                    label = { Text("Task") },
                    modifier = Modifier.fillMaxWidth().heightIn(max = 200.dp).testTag("handoff_task"),
                )
                AssistantHandoff.webTargets.forEach { target ->
                    val blocker = webBlocker(target, task)
                    Button(
                        onClick = {
                            if (!onOpenWeb(target, task)) failure = "Could not stage the ${target.shortName} draft."
                        },
                        enabled = blocker == null,
                        modifier = Modifier.fillMaxWidth().testTag("handoff_web_${target.id}"),
                    ) { Text("Open in ${target.shortName}") }
                    if (blocker != null && task.isNotBlank()) {
                        Text(blocker, style = MaterialTheme.typography.labelSmall)
                    }
                }
                OutlinedTextField(
                    value = address,
                    onValueChange = {
                        address = it.take(AssistantHandoff.MAX_ADDRESS_CHARS)
                        failure = null
                        mailOpened = false
                        onAddressChange(address)
                    },
                    label = { Text("Your dot's email address") },
                    supportingText = { Text("Send from the address you use to sign in to ChatGPT.") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    modifier = Modifier.fillMaxWidth().testTag("handoff_dot_address"),
                )
                Button(
                    onClick = {
                        if (email != null) {
                            mailOpened = onEmailDot(email)
                            failure = if (mailOpened) null else "No email app could be opened."
                        }
                    },
                    enabled = email != null,
                    modifier = Modifier.fillMaxWidth().testTag("handoff_dot"),
                ) { Text("Email my dot") }
                if (task.length > AssistantHandoff.MAX_EMAIL_CHARS) {
                    Text("Too long for an email draft. Copy it instead.", style = MaterialTheme.typography.labelSmall)
                }
                if (mailOpened) {
                    // Not every mail app fills the draft, so the task stays here until the user closes this.
                    Text(
                        "Mail app opened. If the draft is empty, copy the task and paste it.",
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                failure?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
        dismissButton = {
            TextButton(
                onClick = { onCopy(task) },
                enabled = task.isNotBlank(),
                modifier = Modifier.testTag("handoff_copy"),
            ) { Text("Copy task") }
        },
    )
}
