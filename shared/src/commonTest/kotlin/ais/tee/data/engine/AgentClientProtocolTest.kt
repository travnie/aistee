package ais.tee.data.engine

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class AgentClientProtocolTest {
    private fun payload(frame: String) = Json.parseToJsonElement(frame).jsonObject

    @Test
    fun handshakeAndSessionDoNotAdvertiseHostCapabilities() {
        val init = payload(AgentClientProtocol.initialize(0, "1.0"))
        assertEquals("2.0", init["jsonrpc"]?.jsonPrimitive?.content)
        val params = init["params"]!!.jsonObject
        assertEquals("1", params["protocolVersion"]?.jsonPrimitive?.content)
        assertEquals(0, params["clientCapabilities"]!!.jsonObject.size)
        AgentClientProtocol.verifyInitialization("""{"jsonrpc":"2.0","id":0,"result":{"protocolVersion":1}}""", 0)
        assertFailsWith<IllegalArgumentException> {
            AgentClientProtocol.verifyInitialization("""{"jsonrpc":"2.0","id":0,"result":{"protocolVersion":2}}""", 0)
        }
        listOf("workspace", "C:workspace", "1:/workspace", "").forEach { path ->
            assertFailsWith<IllegalArgumentException> { AgentClientProtocol.newSession(1, path) }
        }
        listOf("C:\\workspace", "D:/workspace", "\\\\server\\share").forEach { path ->
            assertEquals(path, payload(AgentClientProtocol.newSession(1, path))["params"]!!
                .jsonObject["cwd"]?.jsonPrimitive?.content)
        }
        val start = payload(AgentClientProtocol.newSession(1, "/workspace"))
        assertEquals("session/new", start["method"]?.jsonPrimitive?.content)
        assertEquals(0, start["params"]!!.jsonObject["mcpServers"]!!.jsonArray.size)
        assertEquals("session-a", AgentClientProtocol.sessionId(
            """{"jsonrpc":"2.0","id":1,"result":{"sessionId":"session-a"}}""", 1))
        assertFailsWith<IllegalArgumentException> {
            AgentClientProtocol.sessionId("""{"jsonrpc":"2.0","id":"1","result":{"sessionId":"session-a"}}""", 1)
        }
    }

    @Test
    fun promptsAndCancelAreExplicitlyScoped() {
        val prompt = payload(AgentClientProtocol.prompt(2, "session-a", "Check code"))
        assertEquals("session/prompt", prompt["method"]?.jsonPrimitive?.content)
        assertEquals("Check code", prompt["params"]!!.jsonObject["prompt"]!!.jsonArray[0]
            .jsonObject["text"]?.jsonPrimitive?.content)
        val cancel = payload(AgentClientProtocol.cancel("session-a"))
        assertEquals("session/cancel", cancel["method"]?.jsonPrimitive?.content)
        assertFalse("id" in cancel)
        assertFailsWith<IllegalArgumentException> { AgentClientProtocol.prompt(2, "", "Check code") }
        assertFailsWith<IllegalArgumentException> { AgentClientProtocol.prompt(2, "session-a", "x".repeat(20_001)) }
    }

    @Test
    fun updatesAreSessionScopedAndThoughtsAreIgnored() {
        val text = """{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"session-a","update":{"sessionUpdate":"agent_message_chunk","content":{"type":"text","text":"ok"}}}}"""
        assertEquals(AcpSessionEvent.AgentText("ok"), AgentClientProtocol.event(text, "session-a", 2))
        assertEquals(AcpSessionEvent.Ignored, AgentClientProtocol.event(text, "session-b", 2))
        assertEquals(AcpSessionEvent.Ignored, AgentClientProtocol.event(
            text.replace("agent_message_chunk", "agent_thought_chunk"), "session-a", 2))
        val tool = """{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"session-a","update":{"sessionUpdate":"tool_call_update","toolCallId":"tool-a","status":"completed","rawOutput":"secret"}}}"""
        assertEquals(AcpSessionEvent.ToolUpdate("tool-a", null, "completed"),
            AgentClientProtocol.event(tool, "session-a", 2))
    }

    @Test
    fun toolTitleDoesNotSplitSurrogatePairs() {
        val title = "x".repeat(511) + "\uD83D\uDE00"
        val frame = """{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"session-a","update":{"sessionUpdate":"tool_call","toolCallId":"tool-a","title":"$title"}}}"""
        assertEquals(AcpSessionEvent.ToolUpdate("tool-a", "x".repeat(511), null),
            AgentClientProtocol.event(frame, "session-a", 2))
    }

    @Test
    fun permissionRequestsRequireExplicitCancellationAndAreNotText() {
        val request = """{"jsonrpc":"2.0","id":"approval-a","method":"session/request_permission","params":{"sessionId":"session-a","toolCall":{"toolCallId":"tool-a"},"options":[]}}"""
        val event = AgentClientProtocol.event(request, "session-a", 2) as AcpSessionEvent.ServerRequest
        val cancellation = payload(AgentClientProtocol.cancelPermission(event))
        assertEquals("approval-a", cancellation["id"]?.jsonPrimitive?.content)
        assertEquals("cancelled", cancellation["result"]!!.jsonObject["outcome"]!!
            .jsonObject["outcome"]?.jsonPrimitive?.content)
        val wrongSession = AgentClientProtocol.event(request, "session-b", 2) as AcpSessionEvent.ReplyRequired
        assertEquals(cancellation, payload(wrongSession.frame))
        val nullId = AgentClientProtocol.event(request.replace("\"approval-a\"", "null"), "session-a", 2)
            as AcpSessionEvent.ServerRequest
        assertEquals(JsonNull, payload(AgentClientProtocol.cancelPermission(nullId))["id"])
        val unsupported = event.copy(method = "fs/read_text_file")
        val error = payload(AgentClientProtocol.rejectUnsupportedRequest(unsupported))
        assertEquals("approval-a", error["id"]?.jsonPrimitive?.content)
        assertEquals("-32601", error["error"]!!.jsonObject["code"]?.jsonPrimitive?.content)
        assertFailsWith<IllegalArgumentException> { AgentClientProtocol.rejectUnsupportedRequest(event) }
        assertFailsWith<IllegalArgumentException> {
            AgentClientProtocol.cancelPermission(event.copy(method = "fs/read_text_file"))
        }
    }

    @Test
    fun unscopedExtensionRequestsCanBeRejectedWithoutWeakeningSessionIsolation() {
        val request = """{"jsonrpc":"2.0","id":9,"method":"_extension","params":{"extra":true}}"""
        val event = AgentClientProtocol.event(request, "session-a", 2) as AcpSessionEvent.ServerRequest
        val reply = payload(AgentClientProtocol.rejectUnsupportedRequest(event))
        assertEquals("9", reply["id"]?.jsonPrimitive?.content)
        assertEquals("-32601", reply["error"]!!.jsonObject["code"]?.jsonPrimitive?.content)
        val missingParams = """{"jsonrpc":"2.0","id":10,"method":"_extension"}"""
        val withoutParams = AgentClientProtocol.event(missingParams, "session-a", 2)
            as AcpSessionEvent.ServerRequest
        assertEquals("10", payload(AgentClientProtocol.rejectUnsupportedRequest(withoutParams))["id"]?.jsonPrimitive?.content)
        val unscopedPermission = AgentClientProtocol.event(
            request.replace("_extension", "session/request_permission"), "session-a", 2) as AcpSessionEvent.ReplyRequired
        val cancellation = payload(unscopedPermission.frame)
        assertEquals("9", cancellation["id"]?.jsonPrimitive?.content)
        assertEquals("cancelled", cancellation["result"]!!.jsonObject["outcome"]!!
            .jsonObject["outcome"]?.jsonPrimitive?.content)
        assertEquals(AcpSessionEvent.Ignored, AgentClientProtocol.event(
            request.replace("_extension", "session/update").replace("\"id\":9,", ""), "session-a", 2))
        val wrongSession = AgentClientProtocol.event(
            request.replace("\"extra\":true", "\"sessionId\":\"session-b\""), "session-a", 2)
            as AcpSessionEvent.ReplyRequired
        assertEquals(reply, payload(wrongSession.frame))
    }

    @Test
    fun handshakeErrorsRetainBoundedProviderDetailWithoutLoggingIt() {
        val frame = """{"jsonrpc":"2.0","id":1,"error":{"code":-32000,"message":"quota exhausted","data":{"secret":"never"}}}"""
        val error = assertFailsWith<AcpRpcException> { AgentClientProtocol.sessionId(frame, 1) }
        assertEquals(AcpRpcError(-32000, "quota exhausted"), error.error)
        assertFalse(error.toString().contains("quota exhausted"))
        assertFalse(error.error.toString().contains("quota exhausted"))
        assertFailsWith<AcpRpcException> { AgentClientProtocol.verifyInitialization(frame, 1) }
        val mismatch = assertFailsWith<IllegalArgumentException> { AgentClientProtocol.sessionId(frame, 2) }
        assertFalse(mismatch is AcpRpcException)
        val longMessage = "x".repeat(1025)
        val bounded = assertFailsWith<AcpRpcException> {
            AgentClientProtocol.sessionId(frame.replace("quota exhausted", longMessage), 1)
        }
        assertEquals(1024, bounded.error.providerMessage.length)
    }

    @Test
    fun malformedErrorsCannotCompleteAnActivePromptOrBecomeProviderFailures() {
        val invalidErrors = listOf("null", "\"error\"", "{}", """{"code":-32000}""",
            """{"code":"-32000","message":"bad"}""", """{"code":-32000,"message":null}""")
        for (error in invalidErrors) {
            val frame = """{"jsonrpc":"2.0","id":2,"error":$error}"""
            assertEquals(AcpSessionEvent.Ignored, AgentClientProtocol.event(frame, "session-a", 2))
            val failure = assertFailsWith<IllegalArgumentException> { AgentClientProtocol.sessionId(frame, 2) }
            assertFalse(failure is AcpRpcException)
        }
        val mixed = """{"jsonrpc":"2.0","id":2,"error":{"code":-32000,"message":"bad"},"result":{"stopReason":"end_turn"}}"""
        assertEquals(AcpSessionEvent.Ignored, AgentClientProtocol.event(mixed, "session-a", 2))
        val failure = assertFailsWith<IllegalArgumentException> { AgentClientProtocol.sessionId(mixed, 2) }
        assertFalse(failure is AcpRpcException)
    }

    @Test
    fun onlyMatchingPromptResponsesCompleteTurns() {
        val response = """{"jsonrpc":"2.0","id":2,"result":{"stopReason":"end_turn"}}"""
        assertEquals(AcpSessionEvent.TurnFinished(AcpTurnOutcome.COMPLETED),
            AgentClientProtocol.event(response, "session-a", 2))
        assertEquals(AcpSessionEvent.Ignored, AgentClientProtocol.event(response, "session-a", 3))
        assertEquals(AcpSessionEvent.TurnFinished(AcpTurnOutcome.CANCELLED),
            AgentClientProtocol.event(response.replace("end_turn", "cancelled"), "session-a", 2))
        assertEquals(AcpSessionEvent.TurnFinished(AcpTurnOutcome.LIMIT_REACHED),
            AgentClientProtocol.event(response.replace("end_turn", "max_tokens"), "session-a", 2))
        assertEquals(AcpSessionEvent.TurnFinished(AcpTurnOutcome.FAILED),
            AgentClientProtocol.event(response.replace("end_turn", "unknown"), "session-a", 2))
        val failure = """{"jsonrpc":"2.0","id":2,"error":{"code":-32000,"message":"boom"}}"""
        assertEquals(AcpSessionEvent.TurnFinished(AcpTurnOutcome.FAILED, AcpRpcError(-32000, "boom")),
            AgentClientProtocol.event(failure, "session-a", 2))
        assertEquals(AcpSessionEvent.Ignored, AgentClientProtocol.event(failure, "session-a", 3))
        assertEquals("ACP frame too large", assertFailsWith<IllegalArgumentException> {
            AgentClientProtocol.event("x".repeat(262_145), "session-a", 2)
        }.message)
    }
}
