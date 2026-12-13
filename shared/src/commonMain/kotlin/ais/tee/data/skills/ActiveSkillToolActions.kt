package ais.tee.data.skills

import kotlin.time.Instant
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

private const val MAX_TITLE_CHARS = 200
private const val MAX_TEXT_CHARS = 10_000
private const val MAX_CLIPBOARD_CHARS = 64 * 1024
private const val MAX_RECIPIENTS = 10
private const val MAX_PHONE_INPUT_CHARS = 64
private val emailAddress = Regex("^[^@\\s,;<>\"]+@[^@\\s,;<>\"]+\\.[^@\\s,;<>\"]+$")
private val phoneNumber = Regex("^\\+?[0-9]+$")

/**
 * A validated native action, ready to show to the user for confirmation. Every field is exactly
 * what will be handed to the system UI; nothing else from the skill is passed along.
 */
sealed interface ActiveSkillToolAction {
    data object CurrentDateTime : ActiveSkillToolAction
    data class CalendarEvent(
        val title: String,
        val startEpochMs: Long,
        val endEpochMs: Long?,
        val location: String?,
        val description: String?,
    ) : ActiveSkillToolAction
    data class Email(val to: List<String>, val subject: String, val body: String) : ActiveSkillToolAction
    data class OpenDialer(val number: String) : ActiveSkillToolAction {
        override fun toString(): String = "OpenDialer(<redacted>)"
    }
    data class SmsDraft(val number: String, val body: String) : ActiveSkillToolAction {
        override fun toString(): String = "SmsDraft(<redacted>)"
    }
    data class Notification(val title: String, val text: String, val atEpochMs: Long) : ActiveSkillToolAction
    data class Clipboard(val text: String) : ActiveSkillToolAction
}

sealed interface ActiveSkillToolValidation {
    data class Valid(val action: ActiveSkillToolAction) : ActiveSkillToolValidation
    data class Invalid(val reason: String) : ActiveSkillToolValidation
}

/** Strict per-tool argument check. Unknown fields are rejected so nothing unexpected is carried. */
fun validateActiveSkillToolRequest(request: ActiveSkillToolRequest): ActiveSkillToolValidation {
    val args = request.arguments
    fun invalid(reason: String) = ActiveSkillToolValidation.Invalid("${request.tool.id}: $reason")
    fun unknownField(allowed: Set<String>): String? = (args.keys - allowed).firstOrNull()

    return when (request.tool) {
        ActiveSkillTool.CURRENT_DATETIME -> {
            if (args.isNotEmpty()) invalid("takes no arguments") else ActiveSkillToolValidation.Valid(ActiveSkillToolAction.CurrentDateTime)
        }
        ActiveSkillTool.CREATE_CALENDAR_EVENT -> {
            unknownField(setOf("title", "start", "end", "location", "description"))?.let { return invalid("unexpected field '$it'") }
            val title = args.text("title", MAX_TITLE_CHARS) ?: return invalid("title must be 1-$MAX_TITLE_CHARS characters")
            val start = args.instant("start") ?: return invalid("start must be an ISO-8601 time with offset")
            val end = if ("end" in args) args.instant("end") ?: return invalid("end must be an ISO-8601 time with offset") else null
            if (end != null && end < start) return invalid("end is before start")
            ActiveSkillToolValidation.Valid(
                ActiveSkillToolAction.CalendarEvent(
                    title = title,
                    startEpochMs = start,
                    endEpochMs = end,
                    location = if ("location" in args) args.text("location", MAX_TITLE_CHARS) ?: return invalid("location is too long") else null,
                    description = if ("description" in args) args.text("description", MAX_TEXT_CHARS, allowEmpty = true) ?: return invalid("description is too long") else null,
                )
            )
        }
        ActiveSkillTool.COMPOSE_EMAIL -> {
            unknownField(setOf("to", "subject", "body"))?.let { return invalid("unexpected field '$it'") }
            val to = when (val value = args["to"]) {
                null -> emptyList()
                is JsonPrimitive -> if (value.isString) listOf(value.content) else return invalid("to must be addresses")
                is JsonArray -> value.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return invalid("to must be addresses") }
                else -> return invalid("to must be addresses")
            }.map(String::trim)
            if (to.size > MAX_RECIPIENTS || to.any { !emailAddress.matches(it) }) return invalid("to must be up to $MAX_RECIPIENTS valid addresses")
            ActiveSkillToolValidation.Valid(
                ActiveSkillToolAction.Email(
                    to = to,
                    subject = args.text("subject", MAX_TITLE_CHARS, allowEmpty = true) ?: "",
                    body = args.text("body", MAX_TEXT_CHARS, allowEmpty = true) ?: "",
                )
            )
        }
        ActiveSkillTool.OPEN_DIALER -> {
            unknownField(setOf("number"))?.let { return invalid("unexpected field '$it'") }
            val number = args.normalizedPhoneNumber() ?: return invalid("number must be one phone number")
            ActiveSkillToolValidation.Valid(ActiveSkillToolAction.OpenDialer(number))
        }
        ActiveSkillTool.COMPOSE_SMS -> {
            unknownField(setOf("number", "body"))?.let { return invalid("unexpected field '$it'") }
            val number = args.normalizedPhoneNumber() ?: return invalid("number must be one phone number")
            val body = if ("body" in args) {
                args.text("body", MAX_TEXT_CHARS, allowEmpty = true)
                    ?: return invalid("body must be text of at most $MAX_TEXT_CHARS characters")
            } else ""
            ActiveSkillToolValidation.Valid(ActiveSkillToolAction.SmsDraft(number, body))
        }
        ActiveSkillTool.SCHEDULE_NOTIFICATION -> {
            unknownField(setOf("title", "text", "at"))?.let { return invalid("unexpected field '$it'") }
            val title = args.text("title", MAX_TITLE_CHARS) ?: return invalid("title must be 1-$MAX_TITLE_CHARS characters")
            val text = args.text("text", MAX_TEXT_CHARS, allowEmpty = true) ?: ""
            val at = args.instant("at") ?: return invalid("at must be an ISO-8601 time with offset")
            ActiveSkillToolValidation.Valid(ActiveSkillToolAction.Notification(title, text, at))
        }
        ActiveSkillTool.COPY_TO_CLIPBOARD -> {
            unknownField(setOf("text"))?.let { return invalid("unexpected field '$it'") }
            val text = args.text("text", MAX_CLIPBOARD_CHARS) ?: return invalid("text must be 1-$MAX_CLIPBOARD_CHARS characters")
            ActiveSkillToolValidation.Valid(ActiveSkillToolAction.Clipboard(text))
        }
    }
}

private fun JsonObject.text(name: String, max: Int, allowEmpty: Boolean = false): String? {
    val value = (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
    return value.takeIf { (allowEmpty || it.isNotBlank()) && it.length <= max }
}

private fun JsonObject.normalizedPhoneNumber(): String? =
    text("number", MAX_PHONE_INPUT_CHARS)
        ?.filterNot { it in " .-()\u00A0\u202F" }
        ?.takeIf(phoneNumber::matches)

private fun JsonObject.instant(name: String): Long? {
    val value = (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
    return runCatching { Instant.parse(value).toEpochMilliseconds() }.getOrNull()
}

private val jsonLiteral = Regex("^(true|false|null|-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?)$")

/**
 * What the user or model typed as skill input: strict JSON when it parses as such, otherwise a
 * plain string. kotlinx accepts bare words like `go` as unquoted literals, which would reach the
 * skill as invalid JSON, so only objects, arrays, strings and real literals are kept.
 */
fun activeSkillUserInput(text: String): kotlinx.serialization.json.JsonElement {
    val parsed = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(text) }.getOrNull()
    val valid = when (parsed) {
        is JsonObject, is JsonArray -> true
        is JsonPrimitive -> parsed.isString || jsonLiteral.matches(parsed.content)
        else -> false
    }
    return if (valid) parsed!! else JsonPrimitive(text)
}
