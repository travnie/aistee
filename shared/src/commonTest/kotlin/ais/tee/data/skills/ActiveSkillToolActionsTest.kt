package ais.tee.data.skills

import ais.tee.data.model.CapabilityDecision
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs

class ActiveSkillToolActionsTest {
    private fun request(tool: ActiveSkillTool, json: String) = ActiveSkillToolRequest(
        tool,
        Json.parseToJsonElement(json) as JsonObject,
        CapabilityDecision.REQUIRES_USER_INTERACTION,
    )

    private fun valid(tool: ActiveSkillTool, json: String) =
        assertIs<ActiveSkillToolValidation.Valid>(validateActiveSkillToolRequest(request(tool, json))).action

    private fun invalid(tool: ActiveSkillTool, json: String) =
        assertIs<ActiveSkillToolValidation.Invalid>(validateActiveSkillToolRequest(request(tool, json)))

    @Test
    fun calendarEventsNeedTitleAndOrderedTimes() {
        val event = assertIs<ActiveSkillToolAction.CalendarEvent>(
            valid(
                ActiveSkillTool.CREATE_CALENDAR_EVENT,
                """{"title":"Standup","start":"2026-09-27T09:00:00+02:00","end":"2026-09-27T09:15:00+02:00","location":"Room 1"}""",
            )
        )
        assertEquals(15 * 60 * 1000L, event.endEpochMs!! - event.startEpochMs)
        assertEquals("Room 1", event.location)

        invalid(ActiveSkillTool.CREATE_CALENDAR_EVENT, """{"start":"2026-09-27T09:00:00Z"}""")
        invalid(ActiveSkillTool.CREATE_CALENDAR_EVENT, """{"title":"x","start":"tomorrow"}""")
        invalid(ActiveSkillTool.CREATE_CALENDAR_EVENT, """{"title":"x","start":"2026-09-27T10:00:00Z","end":"2026-09-27T09:00:00Z"}""")
        invalid(ActiveSkillTool.CREATE_CALENDAR_EVENT, """{"title":"x","start":"2026-09-27T10:00:00Z","attendees":["a@b.c"]}""")
    }

    @Test
    fun emailRecipientsAreChecked() {
        val email = assertIs<ActiveSkillToolAction.Email>(
            valid(ActiveSkillTool.COMPOSE_EMAIL, """{"to":["a@example.com"],"subject":"Hi","body":"Text"}""")
        )
        assertEquals(listOf("a@example.com"), email.to)
        assertEquals(listOf("b@example.com"), (valid(ActiveSkillTool.COMPOSE_EMAIL, """{"to":"b@example.com"}""") as ActiveSkillToolAction.Email).to)
        invalid(ActiveSkillTool.COMPOSE_EMAIL, """{"to":"not an address"}""")
        invalid(ActiveSkillTool.COMPOSE_EMAIL, """{"to":["a@example.com,b@example.com"]}""")
        invalid(ActiveSkillTool.COMPOSE_EMAIL, """{"bcc":"a@example.com"}""")
    }

    @Test
    fun phoneActionsNormalizeOneNumberAndKeepSmsBody() {
        val dial = valid(ActiveSkillTool.OPEN_DIALER, """{"number":"+48 (123) 456-789"}""")
        assertEquals(ActiveSkillToolAction.OpenDialer("+48123456789"), dial)

        val sms = valid(ActiveSkillTool.COMPOSE_SMS, """{"number":"+48 123 456 789","body":"First line\nSecond line."}""")
        assertEquals(ActiveSkillToolAction.SmsDraft("+48123456789", "First line\nSecond line."), sms)
        assertFalse(sms.toString().contains("123456789"))
        assertFalse(sms.toString().contains("First line"))
        assertEquals(ActiveSkillToolAction.SmsDraft("123", ""), valid(ActiveSkillTool.COMPOSE_SMS, """{"number":"123"}"""))
    }

    @Test
    fun phoneActionsRejectUrisDialCodesAndExtraRecipients() {
        for (number in listOf("tel:123", "123,456", "123;456", "#123*", "123/456", "123%0a456")) {
            invalid(ActiveSkillTool.OPEN_DIALER, """{"number":"$number"}""")
            invalid(ActiveSkillTool.COMPOSE_SMS, """{"number":"$number"}""")
        }
        invalid(ActiveSkillTool.OPEN_DIALER, """{"number":"123\n456"}""")
        invalid(ActiveSkillTool.OPEN_DIALER, """{"number":123}""")
        invalid(ActiveSkillTool.COMPOSE_SMS, """{"number":"123","body":1}""")
        invalid(ActiveSkillTool.COMPOSE_SMS, """{"number":"123","body":"${"x".repeat(10_001)}"}""")
        invalid(ActiveSkillTool.COMPOSE_SMS, """{"number":"123","cc":"456"}""")
    }

    @Test
    fun notificationClipboardAndDateTime() {
        assertIs<ActiveSkillToolAction.Notification>(
            valid(ActiveSkillTool.SCHEDULE_NOTIFICATION, """{"title":"Tea","at":"2026-09-27T16:00:00Z"}""")
        )
        invalid(ActiveSkillTool.SCHEDULE_NOTIFICATION, """{"title":"Tea"}""")
        assertEquals(ActiveSkillToolAction.Clipboard("abc"), valid(ActiveSkillTool.COPY_TO_CLIPBOARD, """{"text":"abc"}"""))
        invalid(ActiveSkillTool.COPY_TO_CLIPBOARD, """{"text":""}""")
        assertEquals(ActiveSkillToolAction.CurrentDateTime, valid(ActiveSkillTool.CURRENT_DATETIME, "{}"))
        invalid(ActiveSkillTool.CURRENT_DATETIME, """{"tz":"UTC"}""")
    }

    @Test
    fun userInputIsJsonWhenItParses() {
        assertEquals(Json.parseToJsonElement("""{"km":5}"""), activeSkillUserInput("""{"km":5}"""))
        assertEquals(JsonPrimitive("5 km to miles"), activeSkillUserInput("5 km to miles"))
        // kotlinx reads bare words as unquoted literals; they must stay strings.
        assertEquals(JsonPrimitive("go"), activeSkillUserInput("go"))
        assertEquals(JsonPrimitive(true), activeSkillUserInput("true"))
        assertEquals(JsonPrimitive(3), activeSkillUserInput("3"))
    }
}
