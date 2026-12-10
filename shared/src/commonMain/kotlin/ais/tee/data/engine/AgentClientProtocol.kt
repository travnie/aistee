package ais.tee.data.engine

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

sealed interface AcpSessionEvent {
    data class AgentText(val delta: String) : AcpSessionEvent {
        override fun toString(): String = "AgentText(<redacted>)"
    }
    data class ToolUpdate(val id: String, val title: String?, val status: String?) : AcpSessionEvent {
        override fun toString(): String = "ToolUpdate(<redacted>)"
    }
    data class ServerRequest(val id: JsonPrimitive, val method: String, val params: JsonObject) : AcpSessionEvent {
        override fun toString(): String = "ServerRequest(<redacted>)"
    }
    // Host sends this protocol-level denial; never display it as a permission prompt.
    data class ReplyRequired(val frame: String) : AcpSessionEvent {
        override fun toString(): String = "ReplyRequired(<redacted>)"
    }
    // Protocol failures require transport recovery, not another prompt on the same connection.
    data class TurnFinished(
        val outcome: AcpTurnOutcome,
        val error: AcpRpcError? = null,
        val protocolError: Boolean = false,
    ) : AcpSessionEvent
    data object Ignored : AcpSessionEvent
}

enum class AcpTurnOutcome { COMPLETED, LIMIT_REACHED, REFUSED, CANCELLED, FAILED }

/** Provider message is untrusted UI detail, never a log or exception message. */
data class AcpRpcError(val code: Long, val providerMessage: String) {
    override fun toString(): String = "AcpRpcError(code=$code)"
}

class AcpRpcException(val error: AcpRpcError) :
    IllegalArgumentException("ACP RPC failed (code=" + error.code + ")")

/**
 * ACP v1 framing. No process, credentials, permissions or transport ownership.
 * Host routes frames to their owning session; one outstanding prompt per session.
 * After malformed correlated replies or invalid frames, close/recover the transport before reuse.
 * ACP v1 initialization ends with the initialize response, not an MCP initialized notification.
 */
object AgentClientProtocol {
    private const val MAX_FRAME_CHARS = 256 * 1024
    private const val MAX_PROMPT_CHARS = 20_000
    private const val MAX_ID_CHARS = 512
    private const val MAX_JSON_DEPTH = 64
    private val jsonNumber = Regex("-?(0|[1-9][0-9]*)([.][0-9]+)?([eE][+-]?[0-9]+)?")

    fun initialize(id: Long, version: String): String {
        require(version.isNotBlank() && version.length <= 128)
        return request(id, "initialize", buildJsonObject {
            put("protocolVersion", 1)
            put("clientCapabilities", buildJsonObject {})
            put("clientInfo", buildJsonObject {
                put("name", "aistee")
                put("title", "Aistee")
                put("version", version)
            })
        })
    }

    fun verifyInitialization(frame: String, id: Long) {
        val result = response(frame, id)
        val version = result["protocolVersion"] as? JsonPrimitive
        require(version != null && !version.isString && version.intOrNull == 1) {
            "Unsupported ACP protocol version"
        }
    }

    fun newSession(id: Long, cwd: String): String {
        require(cwd.length <= 4096 && cwd.none { it.isISOControl() } && isAbsolutePath(cwd))
        return request(id, "session/new", buildJsonObject {
            put("cwd", cwd)
            put("mcpServers", JsonArray(emptyList()))
        })
    }

    fun sessionId(frame: String, id: Long): String =
        response(frame, id).string("sessionId")?.takeIf(::validId)
            ?: throw IllegalArgumentException("Invalid ACP session ID")

    fun prompt(id: Long, sessionId: String, text: String): String {
        require(validId(sessionId) && text.isNotBlank() && text.length <= MAX_PROMPT_CHARS)
        return request(id, "session/prompt", buildJsonObject {
            put("sessionId", sessionId)
            put("prompt", JsonArray(listOf(buildJsonObject {
                put("type", "text")
                put("text", text)
            })))
        })
    }

    fun cancel(sessionId: String): String {
        require(validId(sessionId))
        return envelope("session/cancel", buildJsonObject { put("sessionId", sessionId) }).toString()
    }

    /** Cancel permission requests; no allow/approve path in this proof. */
    fun cancelPermission(request: AcpSessionEvent.ServerRequest): String {
        require(request.method == "session/request_permission" && validRpcId(request.id))
        return permissionCancellation(request.id)
    }

    private fun permissionCancellation(id: JsonPrimitive): String =
        buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put("result", buildJsonObject {
                put("outcome", buildJsonObject { put("outcome", "cancelled") })
            })
        }.toString()

    /** No advertised filesystem or terminal support. Reply without executing. */
    fun rejectUnsupportedRequest(request: AcpSessionEvent.ServerRequest): String {
        require(request.method != "session/request_permission" && validRpcId(request.id))
        return unsupportedReply(request.id)
    }

    private fun unsupportedReply(id: JsonPrimitive): String =
        buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put("error", buildJsonObject {
                put("code", -32601)
                put("message", "Method not supported")
            })
        }.toString()

    fun event(frame: String, sessionId: String, promptId: Long): AcpSessionEvent {
        require(validId(sessionId) && promptId >= 0)
        val root = parse(frame)
        val method = root.string("method")
        if (method == null) {
            if ("method" in root) return AcpSessionEvent.Ignored
            if (!matchesId(root, promptId)) return AcpSessionEvent.Ignored
            if ("error" in root) {
                if ("result" in root) return malformedReply()
                val error = (root["error"] as? JsonObject)?.rpcError() ?: return malformedReply()
                return AcpSessionEvent.TurnFinished(AcpTurnOutcome.FAILED, error)
            }
            val result = root["result"] as? JsonObject ?: return malformedReply()
            val outcome = when (result.string("stopReason")) {
                "end_turn" -> AcpTurnOutcome.COMPLETED
                "max_tokens", "max_turn_requests" -> AcpTurnOutcome.LIMIT_REACHED
                "refusal" -> AcpTurnOutcome.REFUSED
                "cancelled" -> AcpTurnOutcome.CANCELLED
                else -> return malformedReply()
            }
            return AcpSessionEvent.TurnFinished(outcome)
        }
        val params = root["params"] as? JsonObject
        if ("id" in root) {
            val id = root["id"] as? JsonPrimitive ?: return AcpSessionEvent.Ignored
            if (!validRpcId(id)) return AcpSessionEvent.Ignored
            val requestSessionId = params?.string("sessionId")
            if (method == "session/request_permission") {
                if (requestSessionId != sessionId) {
                    return AcpSessionEvent.ReplyRequired(permissionCancellation(id))
                }
            } else if (params != null && "sessionId" in params && requestSessionId != sessionId) {
                return AcpSessionEvent.ReplyRequired(unsupportedReply(id))
            }
            // Unscoped extension requests still need a method-not-found reply.
            return AcpSessionEvent.ServerRequest(id, method, params ?: buildJsonObject {})
        }
        if (method != "session/update" || params == null || params.string("sessionId") != sessionId) {
            return AcpSessionEvent.Ignored
        }
        val update = params["update"] as? JsonObject ?: return AcpSessionEvent.Ignored
        return when (update.string("sessionUpdate")) {
            "agent_message_chunk" -> {
                val content = update["content"] as? JsonObject ?: return AcpSessionEvent.Ignored
                val text = content.string("text")
                if (content.string("type") == "text" && !text.isNullOrEmpty()) {
                    AcpSessionEvent.AgentText(text)
                } else AcpSessionEvent.Ignored
            }
            "tool_call", "tool_call_update" -> {
                val id = update.string("toolCallId")?.takeIf(::validId) ?: return AcpSessionEvent.Ignored
                AcpSessionEvent.ToolUpdate(id, update.string("title")?.bounded(512), update.string("status")?.bounded(64))
            }
            else -> AcpSessionEvent.Ignored
        }
    }

    private fun malformedReply() =
        AcpSessionEvent.TurnFinished(AcpTurnOutcome.FAILED, protocolError = true)

    private fun validId(id: String): Boolean =
        id.isNotBlank() && id.length <= MAX_ID_CHARS && id.none { it.isISOControl() }

    private fun validRpcId(id: JsonPrimitive): Boolean =
        id == JsonNull || (id.content.length <= MAX_ID_CHARS && (id.isString || jsonNumber.matches(id.content)))

    // Lexical check only; the host must resolve and authorize its own workspace.
    private fun isAbsolutePath(path: String): Boolean =
        path.startsWith("/") || path.startsWith("\\\\") ||
            (path.length >= 3 && (path[0] in 'A'..'Z' || path[0] in 'a'..'z') &&
                path[1] == ':' && (path[2] == '/' || path[2] == '\\'))

    private fun String.bounded(max: Int): String {
        if (length <= max) return this
        val end = if (this[max - 1] in '\uD800'..'\uDBFF') max - 1 else max
        return substring(0, end)
    }

    private fun JsonObject.rpcError(): AcpRpcError? {
        val code = (get("code") as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull ?: return null
        val message = string("message") ?: return null
        return AcpRpcError(code, message.bounded(1024))
    }

    private fun JsonObject.string(key: String): String? =
        (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    private fun parse(frame: String): JsonObject {
        require(frame.length <= MAX_FRAME_CHARS) { "ACP frame too large" }
        requireBoundedDepth(frame)
        val root = runCatching { Json.parseToJsonElement(frame) as? JsonObject }.getOrNull()
            ?: throw IllegalArgumentException("Invalid ACP frame")
        require(root.string("jsonrpc") == "2.0") { "Unsupported JSON-RPC version" }
        return root
    }

    // Bound nesting before recursive parsing; delimiters inside strings do not count.
    private fun requireBoundedDepth(frame: String) {
        var depth = 0
        var inString = false
        var escaped = false
        for (char in frame) {
            if (inString) {
                when {
                    escaped -> escaped = false
                    char == '\\' -> escaped = true
                    char == '"' -> inString = false
                }
            } else {
                when (char) {
                    '"' -> inString = true
                    '{', '[' -> {
                        depth++
                        require(depth <= MAX_JSON_DEPTH) { "ACP frame nested too deeply" }
                    }
                    '}', ']' -> {
                        depth--
                        require(depth >= 0) { "Invalid ACP frame" }
                    }
                }
            }
        }
        require(depth == 0 && !inString) { "Invalid ACP frame" }
    }

    private fun matchesId(root: JsonObject, expected: Long): Boolean {
        val id = root["id"] as? JsonPrimitive ?: return false
        return !id.isString && id.longOrNull == expected
    }

    private fun response(frame: String, id: Long): JsonObject {
        require(id >= 0)
        val root = parse(frame)
        require(matchesId(root, id) && "method" !in root) { "Unexpected ACP reply" }
        if ("error" in root) {
            require("result" !in root) { "Invalid ACP reply" }
            val error = (root["error"] as? JsonObject)?.rpcError()
                ?: throw IllegalArgumentException("Invalid ACP error")
            throw AcpRpcException(error)
        }
        return root["result"] as? JsonObject ?: throw IllegalArgumentException("Missing ACP result")
    }

    private fun envelope(method: String, params: JsonObject, id: Long? = null): JsonObject =
        buildJsonObject {
            put("jsonrpc", "2.0")
            if (id != null) put("id", id)
            put("method", method)
            put("params", params)
        }

    private fun request(id: Long, method: String, params: JsonObject): String {
        require(id >= 0)
        return envelope(method, params, id).toString()
    }
}
