package io.github.mazilin.nautile.platform.network

import io.github.mazilin.nautile.domain.ai.AiRequestBudget
import io.github.mazilin.nautile.domain.model.AiError
import io.github.mazilin.nautile.domain.model.AiGatewayException
import io.github.mazilin.nautile.domain.model.AiRequest
import io.github.mazilin.nautile.domain.model.AiRole
import io.github.mazilin.nautile.domain.model.AiThinking
import io.github.mazilin.nautile.domain.model.AiTurn
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * 通用 OpenAI Chat Completions 兼容协议请求序列化。
 *
 * 与 [DeepSeekRequestJson] 的区别：
 * - 不发送 DeepSeek 专有的 `thinking: { type: ... }` 字段，避免 OpenAI / SiliconFlow /
 *   Gemini / Moonshot 等接口因未知字段返回 400；
 * - 仅在 [AiThinking.LOW] / [AiThinking.HIGH] 时附带标准 `reasoning_effort`；
 * - 不强制向历史 assistant 消息补空 `reasoning_content`。
 */
object OpenAiRequestJson {

    fun wireBytes(request: AiRequest, model: String): Int = encode(request, model).size

    internal fun encode(request: AiRequest, model: String): ByteArray =
        build(request, model).toByteArray(Charsets.UTF_8)

    fun build(request: AiRequest, model: String): String = buildString {
        append("{\"model\":")
        appendQuoted(model)
        append(",\"stream\":true,\"max_tokens\":")
        append(AiRequestBudget.RESERVED_OUTPUT_TOKENS)
        when (request.thinking) {
            AiThinking.OFF -> Unit
            AiThinking.LOW -> append(",\"reasoning_effort\":\"low\"")
            AiThinking.HIGH -> append(",\"reasoning_effort\":\"high\"")
        }
        appendTools(request)
        append(",\"messages\":[{\"role\":\"system\",\"content\":")
        appendQuoted(request.systemPrompt)
        append('}')
        request.turns.forEach { appendTurn(it) }
        append("]}")
    }

    private fun StringBuilder.appendTools(request: AiRequest) {
        if (request.tools.isEmpty()) return
        if (request.tools.size > DeepSeekProtocolLimits.TOOL_DEFINITIONS) rejected()
        val names = mutableSetOf<String>()
        append(",\"tools\":[")
        request.tools.forEachIndexed { index, tool ->
            if (!DeepSeekProtocolLimits.isToolName(tool.name) || !names.add(tool.name)) rejected()
            validateObject(tool.parametersJson, DeepSeekProtocolLimits.TOOL_SCHEMA_CHARS)
            if (index > 0) append(',')
            append("{\"type\":\"function\",\"function\":{\"name\":")
            appendQuoted(tool.name)
            append(",\"description\":")
            appendQuoted(tool.description)
            append(",\"parameters\":")
            append(tool.parametersJson)
            append("}}")
        }
        append(']')
    }

    private fun StringBuilder.appendTurn(turn: AiTurn) {
        if (turn.role != AiRole.ASSISTANT && (turn.toolCalls.isNotEmpty() || turn.reasoning != null)) rejected()
        if (turn.role != AiRole.TOOL && turn.toolCallId != null) rejected()
        append(",{\"role\":")
        appendQuoted(turn.role.toApiRole())
        append(",\"content\":")
        if (turn.content.isEmpty() && turn.toolCalls.isNotEmpty()) append("null") else appendQuoted(turn.content)
        when (turn.role) {
            AiRole.USER -> Unit
            AiRole.ASSISTANT -> appendCalls(turn)
            AiRole.TOOL -> {
                val id = turn.toolCallId ?: rejected()
                validateCallId(id)
                append(",\"tool_call_id\":")
                appendQuoted(id)
            }
        }
        append('}')
    }

    private fun StringBuilder.appendCalls(turn: AiTurn) {
        if (turn.toolCalls.isEmpty()) return
        if (turn.toolCalls.size > DeepSeekProtocolLimits.TOOL_CALLS) rejected()
        val ids = mutableSetOf<String>()
        append(",\"tool_calls\":[")
        turn.toolCalls.forEachIndexed { index, call ->
            validateCallId(call.id)
            if (!ids.add(call.id) || !DeepSeekProtocolLimits.isToolName(call.name)) rejected()
            validateObject(call.arguments, DeepSeekProtocolLimits.TOOL_ARGUMENT_CHARS)
            if (index > 0) append(',')
            append("{\"id\":")
            appendQuoted(call.id)
            append(",\"type\":\"function\",\"function\":{\"name\":")
            appendQuoted(call.name)
            append(",\"arguments\":")
            appendQuoted(call.arguments)
            append("}}")
        }
        append(']')
    }

    private fun validateCallId(id: String) {
        if (id.isBlank() || id.length > DeepSeekProtocolLimits.TOOL_ID_CHARS || id.any { it.isISOControl() }) {
            rejected()
        }
    }

    private fun validateObject(text: String, maxChars: Int) {
        if (text.length > maxChars) rejected()
        val element = try {
            Json.parseToJsonElement(text)
        } catch (_: SerializationException) {
            rejected()
        } catch (_: IllegalArgumentException) {
            rejected()
        }
        if (element !is JsonObject || exceedsMaxDepth(element, 0)) rejected()
    }

    private fun exceedsMaxDepth(element: JsonElement, depth: Int): Boolean {
        if (depth > 32) return true
        return when (element) {
            is JsonObject -> element.values.any { exceedsMaxDepth(it, depth + 1) }
            is JsonArray -> element.any { exceedsMaxDepth(it, depth + 1) }
            else -> false
        }
    }

    private fun rejected(): Nothing = throw AiGatewayException(AiError.RequestRejected)

    private fun AiRole.toApiRole(): String = when (this) {
        AiRole.USER -> "user"
        AiRole.ASSISTANT -> "assistant"
        AiRole.TOOL -> "tool"
    }

    private fun StringBuilder.appendQuoted(value: String) {
        append('"')
        value.forEach { ch ->
            when (ch) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                else -> if (ch < ' ') {
                    append("\\u")
                    append(ch.code.toString(16).padStart(4, '0'))
                } else {
                    append(ch)
                }
            }
        }
        append('"')
    }
}
