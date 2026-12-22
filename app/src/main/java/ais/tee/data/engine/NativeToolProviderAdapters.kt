package ais.tee.data.engine

import ais.tee.data.model.MAX_NATIVE_TOOL_CALLS_PER_ROUND
import ais.tee.data.model.NativeToolCall
import ais.tee.data.model.NativeToolDefinition
import ais.tee.data.model.NativeToolResult
import ais.tee.data.model.validateNativeToolResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

private const val TOOL_TYPE = "function"
private const val TOOL_CALL_TYPE = "function_call"
private const val TOOL_CALL_OUTPUT_TYPE = "function_call_output"
private const val TOOL_USE_TYPE = "tool_use"
private const val TOOL_RESULT_TYPE = "tool_result"
private const val FUNCTION_CALL_KEY = "functionCall"
private const val FUNCTION_RESPONSE_KEY = "functionResponse"
private const val OPENAI_MCP_TOOL_NAMESPACE = "aistee_mcp"

internal data class ParsedProviderToolCall(
    val call: NativeToolCall,
    val providerCallId: String? = call.callId,
)

internal suspend fun executeNativeToolBatch(
    parsedCalls: List<ParsedProviderToolCall>,
    definitions: List<NativeToolDefinition>,
    executor: suspend (NativeToolCall) -> NativeToolResult,
): List<NativeToolResult> {
    require(parsedCalls.size <= MAX_NATIVE_TOOL_CALLS_PER_ROUND) {
        "Provider requested too many tool calls in one round"
    }
    require(parsedCalls.map { it.call.callId }.distinct().size == parsedCalls.size) {
        "Provider returned duplicate tool call ids"
    }
    val allowedNames = definitions.mapTo(hashSetOf()) { it.name }
    return parsedCalls.map { parsed ->
        currentCoroutineContext().ensureActive()
        val call = parsed.call
        if (call.name !in allowedNames) {
            NativeToolResult(
                callId = call.callId,
                name = call.name,
                output = "Tool is not available.",
                isError = true,
            )
        } else {
            try {
                validateNativeToolResult(call, executor(call))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                NativeToolResult(
                    callId = call.callId,
                    name = call.name,
                    output = "Tool execution failed.",
                    isError = true,
                )
            }
        }
    }
}

private fun buildOpenAiToolDefinition(tool: NativeToolDefinition, deferred: Boolean = false): JsonObject =
    buildJsonObject {
        put("type", TOOL_TYPE)
        put("name", tool.name)
        put("description", tool.description)
        put("parameters", tool.inputSchema)
        put("strict", false)
        if (deferred) put("defer_loading", true)
    }

internal fun buildOpenAiToolDefinitions(
    tools: List<NativeToolDefinition>,
    deferredMcpNames: Set<String> = emptySet(),
): JsonArray = buildJsonArray {
    val (deferred, eager) = tools.partition { it.name in deferredMcpNames }
    eager.forEach { add(buildOpenAiToolDefinition(it)) }
    if (deferred.isNotEmpty()) {
        val summary = deferred.joinToString(", ", prefix = "Selected MCP tools: ") { tool ->
            tool.description.trim().lineSequence().first().take(96).trimEnd()
        }
        add(buildJsonObject {
            put("type", "namespace")
            put("name", OPENAI_MCP_TOOL_NAMESPACE)
            put("description", summary)
            put("tools", JsonArray(deferred.map { buildOpenAiToolDefinition(it, deferred = true) }))
        })
        add(buildJsonObject {
            put("type", "tool_search")
            put("execution", "server")
        })
    }
}

/** The ChatGPT-plan route requires client function tools inside a namespace. */
internal fun buildOpenAiPlanToolDefinitions(tools: List<NativeToolDefinition>): JsonArray =
    buildJsonArray {
        if (tools.isNotEmpty()) {
            add(buildJsonObject {
                put("type", "namespace")
                put("name", "aistee")
                put("description", "User-approved tools executed locally by Aistee.")
                put("tools", buildOpenAiToolDefinitions(tools))
            })
        }
    }

/** Refuse a function call explicitly addressed to a different namespace. */
internal fun parseOpenAiPlanToolCalls(
    response: JsonObject,
    json: Json = Json,
): List<ParsedProviderToolCall> {
    val output = response["output"] as? JsonArray ?: return emptyList()
    output.mapNotNull { it as? JsonObject }.forEach { item ->
        if (item["type"]?.jsonPrimitive?.contentOrNull == "function_call") {
            val namespace = item["namespace"]?.jsonPrimitive?.contentOrNull
            require(namespace == null || namespace == "aistee") {
                "ChatGPT plan returned a function call outside Aistee's namespace"
            }
        }
    }
    return parseOpenAiToolCalls(response, json)
}

internal fun parseOpenAiToolCalls(
    response: JsonObject,
    json: Json = Json,
    deferredMcpNames: Set<String> = emptySet(),
    scoped: Boolean = deferredMcpNames.isNotEmpty(),
): List<ParsedProviderToolCall> =
    (response["output"] as? JsonArray).orEmpty().mapNotNull { element ->
        val item = element as? JsonObject ?: return@mapNotNull null
        if (item["type"]?.jsonPrimitive?.contentOrNull != TOOL_CALL_TYPE) return@mapNotNull null
        val callId = item["call_id"]?.jsonPrimitive?.contentOrNull
            ?.takeIf(String::isNotBlank)
            ?: error("OpenAI function call is missing call_id")
        val name = item["name"]?.jsonPrimitive?.contentOrNull
            ?.takeIf(String::isNotBlank)
            ?: error("OpenAI function call is missing name")
        if (scoped) {
            val expectedNamespace = OPENAI_MCP_TOOL_NAMESPACE.takeIf { name in deferredMcpNames }
            require(item["namespace"]?.jsonPrimitive?.contentOrNull == expectedNamespace) {
                "OpenAI returned a function call outside its declared namespace"
            }
        }
        val rawArguments = item["arguments"]?.jsonPrimitive?.contentOrNull
            ?: error("OpenAI function call is missing arguments")
        val arguments = json.parseToJsonElement(rawArguments) as? JsonObject
            ?: error("OpenAI function arguments must be an object")
        ParsedProviderToolCall(NativeToolCall(callId, name, arguments))
    }

internal fun buildOpenAiToolResultItems(
    results: List<NativeToolResult>,
    deferredMcpNames: Set<String> = emptySet(),
): JsonArray =
    buildJsonArray {
        results.forEach { result ->
            add(buildJsonObject {
                put("type", TOOL_CALL_OUTPUT_TYPE)
                put("call_id", result.callId)
                if (result.name in deferredMcpNames) put("namespace", OPENAI_MCP_TOOL_NAMESPACE)
                put(
                    "output",
                    if (result.isError) {
                        buildJsonObject {
                            put("error", true)
                            put("message", result.output)
                        }.toString()
                    } else {
                        result.output
                    }
                )
            })
        }
    }

private fun JsonObject.stringField(name: String): String? =
    (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

internal fun buildDeepSeekToolDefinitions(tools: List<NativeToolDefinition>): JsonArray =
    buildJsonArray {
        tools.forEach { tool ->
            add(buildJsonObject {
                put("type", TOOL_TYPE)
                putJsonObject("function") {
                    put("name", tool.name)
                    put("description", tool.description)
                    put("parameters", tool.inputSchema)
                }
            })
        }
    }

internal fun extractDeepSeekAssistantMessage(response: JsonObject): JsonObject {
    val choices = response["choices"] as? JsonArray
        ?: throw IllegalArgumentException("DeepSeek response is missing choices")
    val choice = choices.firstOrNull() as? JsonObject
        ?: throw IllegalArgumentException("DeepSeek response is missing a choice")
    return choice["message"] as? JsonObject
        ?: throw IllegalArgumentException("DeepSeek response is missing message")
}

internal fun extractDeepSeekFinishReason(response: JsonObject): String? {
    val choices = response["choices"] as? JsonArray ?: return null
    val choice = choices.firstOrNull() as? JsonObject ?: return null
    return choice.stringField("finish_reason")
}

internal fun validateDeepSeekToolRound(
    calls: List<ParsedProviderToolCall>,
    finishReason: String?,
) {
    require(finishReason != "length" && finishReason != "content_filter") {
        "DeepSeek stopped before completing the tool round"
    }
    if (calls.isNotEmpty()) {
        require(finishReason == "tool_calls") {
            "DeepSeek returned tool calls without a tool_calls finish reason"
        }
    } else {
        require(finishReason != "tool_calls") {
            "DeepSeek returned a tool_calls finish reason without tool calls"
        }
        require(finishReason == "stop") {
            "DeepSeek stopped before completing the tool round"
        }
    }
}

internal fun parseDeepSeekToolCallsFromMessage(
    message: JsonObject,
    json: Json = Json,
): List<ParsedProviderToolCall> {
    val rawCalls = message["tool_calls"] ?: return emptyList()
    val calls = rawCalls as? JsonArray
        ?: throw IllegalArgumentException("DeepSeek tool_calls must be an array")
    return calls.map { element ->
        val call = element as? JsonObject
            ?: throw IllegalArgumentException("DeepSeek tool call must be an object")
        val callId = call.stringField("id")?.takeIf(String::isNotBlank)
            ?: throw IllegalArgumentException("DeepSeek tool call is missing id")
        val type = call.stringField("type")
        require(type == TOOL_TYPE) { "DeepSeek tool call has an unsupported type" }
        val function = call["function"] as? JsonObject
            ?: throw IllegalArgumentException("DeepSeek tool call is missing function")
        val name = function.stringField("name")?.takeIf(String::isNotBlank)
            ?: throw IllegalArgumentException("DeepSeek tool call is missing function name")
        val rawArguments = function.stringField("arguments")
            ?: throw IllegalArgumentException("DeepSeek tool call is missing arguments")
        val arguments = json.parseToJsonElement(rawArguments) as? JsonObject
            ?: throw IllegalArgumentException("DeepSeek tool arguments must be an object")
        ParsedProviderToolCall(NativeToolCall(callId, name, arguments))
    }
}

internal fun parseDeepSeekToolCalls(
    response: JsonObject,
    json: Json = Json,
): List<ParsedProviderToolCall> =
    parseDeepSeekToolCallsFromMessage(extractDeepSeekAssistantMessage(response), json)

internal fun buildDeepSeekAssistantReplayMessage(message: JsonObject): JsonObject =
    buildJsonObject {
        put("role", "assistant")
        listOf("content", "reasoning_content", "tool_calls").forEach { key ->
            message[key]?.let { value -> put(key, value) }
        }
    }

internal fun buildDeepSeekToolResultMessages(results: List<NativeToolResult>): JsonArray =
    buildJsonArray {
        results.forEach { result ->
            add(buildJsonObject {
                put("role", "tool")
                put("tool_call_id", result.callId)
                put("content", result.output)
            })
        }
    }

internal class DeepSeekToolStreamAccumulator {
    private data class MutableToolCall(
        var id: String = "",
        var type: String? = null,
        var name: String = "",
        val arguments: StringBuilder = StringBuilder(),
    )

    private val content = StringBuilder()
    private val reasoningContent = StringBuilder()
    private val calls = sortedMapOf<Int, MutableToolCall>()
    private var completedFinishReason: String? = null

    fun accept(event: JsonObject) {
        val choices = event["choices"] as? JsonArray ?: return
        val first = choices.firstOrNull() ?: return
        val choice = first as? JsonObject
            ?: throw IllegalArgumentException("DeepSeek stream choice must be an object")
        choice.stringField("finish_reason")?.let { completedFinishReason = it }
        val delta = choice["delta"] as? JsonObject ?: return
        delta.stringField("content")?.let(content::append)
        delta.stringField("reasoning_content")?.let(reasoningContent::append)
        val rawCalls = delta["tool_calls"] ?: return
        val toolCalls = rawCalls as? JsonArray
            ?: throw IllegalArgumentException("DeepSeek stream tool_calls must be an array")
        toolCalls.forEachIndexed { position, element ->
            val call = element as? JsonObject
                ?: throw IllegalArgumentException("DeepSeek stream tool call must be an object")
            val index = (call["index"] as? JsonPrimitive)?.intOrNull ?: position
            require(index >= 0) { "DeepSeek stream tool call index must not be negative" }
            val current = calls.getOrPut(index) { MutableToolCall() }
            call.stringField("id")?.takeIf(String::isNotBlank)?.let { id ->
                require(current.id.isEmpty() || current.id == id) {
                    "DeepSeek stream tool call id changed between deltas"
                }
                current.id = id
            }
            call.stringField("type")?.let { type ->
                require(type == TOOL_TYPE) { "DeepSeek stream tool call has an unsupported type" }
                current.type = type
            }
            val function = call["function"] as? JsonObject
            if (function != null) {
                function.stringField("name")?.takeIf(String::isNotBlank)?.let { name ->
                    require(current.name.isEmpty() || current.name == name) {
                        "DeepSeek stream tool call name changed between deltas"
                    }
                    current.name = name
                }
                function.stringField("arguments")?.let(current.arguments::append)
            }
        }
    }

    fun text(): String = content.toString()

    fun finishReason(): String? = completedFinishReason

    fun assistantMessage(): JsonObject = buildJsonObject {
        put("role", "assistant")
        put("content", content.toString())
        if (reasoningContent.isNotEmpty()) {
            put("reasoning_content", reasoningContent.toString())
        }
        if (calls.isNotEmpty()) {
            put("tool_calls", buildJsonArray {
                calls.forEach { (_, call) ->
                    add(buildJsonObject {
                        put("id", call.id)
                        put("type", call.type
                            ?: throw IllegalArgumentException("DeepSeek stream tool call is missing type"))
                        putJsonObject("function") {
                            put("name", call.name)
                            put("arguments", call.arguments.toString())
                        }
                    })
                }
            })
        }
    }
}

internal fun buildClaudeToolDefinitions(tools: List<NativeToolDefinition>): JsonArray =
    buildJsonArray {
        tools.forEach { tool ->
            add(buildJsonObject {
                put("name", tool.name)
                put("description", tool.description)
                put("input_schema", tool.inputSchema)
            })
        }
    }

internal fun parseClaudeToolCalls(response: JsonObject): List<ParsedProviderToolCall> =
    (response["content"] as? JsonArray).orEmpty().mapNotNull { element ->
        val block = element as? JsonObject ?: return@mapNotNull null
        if (block["type"]?.jsonPrimitive?.contentOrNull != TOOL_USE_TYPE) return@mapNotNull null
        val callId = block["id"]?.jsonPrimitive?.contentOrNull
            ?.takeIf(String::isNotBlank)
            ?: error("Claude tool_use block is missing id")
        val name = block["name"]?.jsonPrimitive?.contentOrNull
            ?.takeIf(String::isNotBlank)
            ?: error("Claude tool_use block is missing name")
        val arguments = block["input"] as? JsonObject
            ?: error("Claude tool_use input must be an object")
        ParsedProviderToolCall(NativeToolCall(callId, name, arguments))
    }

internal fun buildClaudeToolResultContent(results: List<NativeToolResult>): JsonArray =
    buildJsonArray {
        results.forEach { result ->
            add(buildJsonObject {
                put("type", TOOL_RESULT_TYPE)
                put("tool_use_id", result.callId)
                put("content", result.output)
                if (result.isError) put("is_error", true)
            })
        }
    }

internal fun buildGeminiToolDefinitions(tools: List<NativeToolDefinition>): JsonArray =
    buildJsonArray {
        add(buildJsonObject {
            put("functionDeclarations", buildJsonArray {
                tools.forEach { tool ->
                    add(buildJsonObject {
                        put("name", tool.name)
                        put("description", tool.description)
                        put("parameters", tool.inputSchema)
                    })
                }
            })
        })
    }

internal fun parseGeminiToolCalls(
    modelContent: JsonObject,
    round: Int,
): List<ParsedProviderToolCall> =
    (modelContent["parts"] as? JsonArray).orEmpty().mapIndexedNotNull { index, element ->
        val part = element as? JsonObject ?: return@mapIndexedNotNull null
        val functionCall = part[FUNCTION_CALL_KEY] as? JsonObject ?: return@mapIndexedNotNull null
        val providerId = functionCall["id"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank)
        val name = functionCall["name"]?.jsonPrimitive?.contentOrNull
            ?.takeIf(String::isNotBlank)
            ?: error("Gemini functionCall is missing name")
        val arguments = functionCall["args"] as? JsonObject ?: JsonObject(emptyMap())
        val localId = providerId ?: "gemini-$round-$index-$name"
        ParsedProviderToolCall(
            call = NativeToolCall(localId, name, arguments),
            providerCallId = providerId,
        )
    }

internal fun buildGeminiToolResultContent(
    calls: List<ParsedProviderToolCall>,
    results: List<NativeToolResult>,
    json: Json = Json,
): JsonObject {
    require(calls.size == results.size) { "Gemini tool result count does not match calls" }
    return buildJsonObject {
        put("role", "user")
        put("parts", buildJsonArray {
            calls.zip(results).forEach { (parsed, result) ->
                add(buildJsonObject {
                    putJsonObject(FUNCTION_RESPONSE_KEY) {
                        parsed.providerCallId?.let { put("id", it) }
                        put("name", result.name)
                        putJsonObject("response") {
                            val parsedOutput = runCatching { json.parseToJsonElement(result.output) }.getOrNull()
                            put("output", parsedOutput ?: JsonPrimitive(result.output))
                            if (result.isError) put("isError", true)
                        }
                    }
                })
            }
        })
    }
}
