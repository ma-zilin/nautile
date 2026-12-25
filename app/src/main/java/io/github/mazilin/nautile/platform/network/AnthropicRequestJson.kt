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
 * Anthropic Messages API (`/v1/messages`) 请求序列化。
 *
 * 规则：
 * - `system` 放在顶层字段，不混入 `messages`；
 * - 连续的 `TOOL` 消息合并为同一条 `user` 消息里的多个 `tool_result` block，满足 Anthropic 交替角色要求；
 * - `assistant` 的工具调用编码为 `tool_use` content block；
 * - `thinking` 在 `LOW`/`HIGH` 时启用扩展思考并附带预算 tokens。
 */
object AnthropicRequestJson {

    private const val THINKING_BUDGET_LOW = 1024
    private const val THINKING_BUDGET_HIGH = 4096

    fun wireBytes(request: AiRequest, model: String): Int = encode(request, model).size

    internal fun encode(request: AiRequest, model: String): ByteArray =
        build(request, model).toByteArray(Charsets.UTF_8)

    fun build(request: AiRequest, model: String): String = buildString {
        append("{\"model\":")
        appendQuoted(model)
        append(",\"stream\":true,\"max_tokens\":")
        append(AiRequestBudget.RESERVED_OUTPUT_TOKENS)
        if (request.systemPrompt.isNotEmpty()) {
            append(",\"system\":")
            appendQuoted(request.systemPrompt)
        }
        when (request.thinking) {
            AiThinking.OFF -> Unit
            AiThinking.LOW -> {
                append(",\"thinking\":{\"type\":\"enabled\",\"budget_tokens\":")
                append(THINKING_BUDGET_LOW)
                append('}')
            }
            AiThinking.HIGH -> {
                append(",\"thinking\":{\"type\":\"enabled\",\"budget_tokens\":")
                append(THINKING_BUDGET_HIGH)
                append('}')
            }
        }
        appendTools(request)
        append(",\"messages\":[")
        appendMessages(request.turns)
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
            append("{\"name\":")
            appendQuoted(tool.name)
            append(",\"description\":")
            appendQuoted(tool.description)
            append(",\"input_schema\":")
            append(tool.parametersJson)
            append('}')
        }
        append(']')
    }

    private fun StringBuilder.appendMessages(turns: List<AiTurn>) {
        var firstMessage = true
        var i = 0
        while (i < turns.size) {
            val turn = turns[i]
            if (turn.role != AiRole.ASSISTANT && (turn.toolCalls.isNotEmpty() || turn.reasoning != null)) rejected()
            if (turn.role != AiRole.TOOL && turn.toolCallId != null) rejected()

            if (!firstMessage) append(',')
            firstMessage = false

            when (turn.role) {
                AiRole.USER -> {
                    append("{\"role\":\"user\",\"content\":")
                    appendQuoted(turn.content)
                    append('}')
                    i++
                }

                AiRole.TOOL -> {
                    // 合并连续的 TOOL 消息为单条 user 消息里的 tool_result 数组
                    append("{\"role\":\"user\",\"content\":[")
                    var firstBlock = true
                    while (i < turns.size && turns[i].role == AiRole.TOOL) {
                        val toolTurn = turns[i]
                        val id = toolTurn.toolCallId ?: rejected()
                        validateCallId(id)
                        if (!firstBlock) append(',')
                        firstBlock = false
                        append("{\"type\":\"tool_result\",\"tool_use_id\":")
                        appendQuoted(id)
                        append(",\"content\":")
                        appendQuoted(toolTurn.content)
                        append('}')
                        i++
                    }
                    append("]}")
                }

                AiRole.ASSISTANT -> {
                    append("{\"role\":\"assistant\",\"content\":[")
                    var firstBlock = true
                    if (turn.content.isNotEmpty() || turn.toolCalls.isEmpty()) {
                        append("{\"type\":\"text\",\"text\":")
                        appendQuoted(turn.content)
                        append('}')
                        firstBlock = false
                    }
                    if (turn.toolCalls.size > DeepSeekProtocolLimits.TOOL_CALLS) rejected()
                    val ids = mutableSetOf<String>()
                    turn.toolCalls.forEach { call ->
                        validateCallId(call.id)
                        if (!ids.add(call.id) || !DeepSeekProtocolLimits.isToolName(call.name)) rejected()
                        validateObject(call.arguments, DeepSeekProtocolLimits.TOOL_ARGUMENT_CHARS)
                        if (!firstBlock) append(',')
                        firstBlock = false
                        append("{\"type\":\"tool_use\",\"id\":")
                        appendQuoted(call.id)
                        append(",\"name\":")
                        appendQuoted(call.name)
                        append(",\"input\":")
                        append(call.arguments)
                        append('}')
                    }
                    append("]}")
                    i++
                }
            }
        }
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
