package io.github.mazilin.nautile.platform.network

import io.github.mazilin.nautile.domain.ai.AiRequestBudget
import io.github.mazilin.nautile.domain.model.AiError
import io.github.mazilin.nautile.domain.model.AiGatewayException
import io.github.mazilin.nautile.domain.model.AiRequest
import io.github.mazilin.nautile.domain.model.AiRole
import io.github.mazilin.nautile.domain.model.AiThinking
import io.github.mazilin.nautile.domain.model.AiTurn
import org.json.JSONException

/**
 * DeepSeek 请求 JSON 构造。
 *
 * 只序列化调用方提供的聊天协议字段，不从设备或页面采集上下文。
 * 手写最小转义：`"`、`\`、换行、回车、制表、退格、换页与控制字符。
 */
object DeepSeekRequestJson {

    fun wireBytes(request: AiRequest): Int = encode(request).size

    internal fun encode(request: AiRequest): ByteArray = build(request).toByteArray(Charsets.UTF_8)

    fun build(request: AiRequest, model: String = DeepSeekConfig.MODEL): String = buildString {
        append("{\"model\":")
        appendQuoted(model)
        append(",\"stream\":true,\"max_tokens\":")
        append(AiRequestBudget.RESERVED_OUTPUT_TOKENS)
        append(",\"thinking\":{\"type\":")
        appendQuoted(if (request.thinking == AiThinking.OFF) "disabled" else "enabled")
        append('}')
        when (request.thinking) {
            AiThinking.OFF -> Unit
            AiThinking.LOW -> append(",\"reasoning_effort\":\"low\"")
            AiThinking.HIGH -> append(",\"reasoning_effort\":\"high\"")
        }
        appendTools(request)
        append(",\"messages\":[{\"role\":\"system\",\"content\":")
        appendQuoted(request.systemPrompt)
        append('}')
        val replayReasoning = request.tools.isNotEmpty() && request.thinking != AiThinking.OFF
        request.turns.forEach { appendTurn(it, replayReasoning) }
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

    private fun StringBuilder.appendTurn(turn: AiTurn, replayReasoning: Boolean) {
        if (turn.role != AiRole.ASSISTANT && (turn.toolCalls.isNotEmpty() || turn.reasoning != null)) rejected()
        if (turn.role != AiRole.TOOL && turn.toolCallId != null) rejected()
        append(",{\"role\":")
        appendQuoted(turn.role.toApiRole())
        append(",\"content\":")
        if (turn.content.isEmpty() && turn.toolCalls.isNotEmpty()) append("null") else appendQuoted(turn.content)
        when (turn.role) {
            AiRole.USER -> Unit
            AiRole.ASSISTANT -> {
                if (turn.reasoning != null || replayReasoning) {
                    val reasoning = turn.reasoning.orEmpty()
                    if (reasoning.length > DeepSeekProtocolLimits.REASONING_CHARS) rejected()
                    append(",\"reasoning_content\":")
                    appendQuoted(reasoning)
                }
                appendCalls(turn)
            }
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
        if (id.isBlank() || id.length > DeepSeekProtocolLimits.TOOL_ID_CHARS || id.any { it.isISOControl() }) rejected()
    }

    private fun validateObject(text: String, maxChars: Int) {
        if (text.length > maxChars) rejected()
        try {
            readProtocolObject(text)
        } catch (_: JSONException) {
            rejected()
        }
    }

    private fun rejected(): Nothing = throw AiGatewayException(AiError.RequestRejected)

    private fun AiRole.toApiRole(): String = when (this) {
        AiRole.USER -> "user"
        AiRole.ASSISTANT -> "assistant"
        AiRole.TOOL -> "tool"
    }

    internal fun searchBody(query: String): String = buildString {
        append("{\"query\":")
        appendQuoted(query)
        append('}')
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
