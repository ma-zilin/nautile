package io.github.mazilin.nautile.platform.network

import io.github.mazilin.nautile.domain.model.AiError
import io.github.mazilin.nautile.domain.model.AiGatewayException
import io.github.mazilin.nautile.domain.model.AiToolCall
import io.github.mazilin.nautile.domain.port.AiStreamEvent
import org.json.JSONObject

/** Anthropic SSE 事件帧（含可选 event 名称与 data 载荷）。 */
internal data class AnthropicSseFrame(val event: String?, val data: String)

/** 将 Anthropic SSE 行流切分为带 event 名的帧。 */
internal class AnthropicSseFrameParser {
    private var currentEvent: String? = null
    private val pendingData = StringBuilder()
    private var hasDataLine = false

    fun feed(line: String): List<AnthropicSseFrame> {
        val normalized = line.removeSuffix("\r")
        if (normalized.isEmpty()) {
            if (!hasDataLine) {
                currentEvent = null
                return emptyList()
            }
            val payload = pendingData.toString()
            val event = currentEvent
            pendingData.clear()
            currentEvent = null
            hasDataLine = false
            return if (payload.isEmpty()) emptyList() else listOf(AnthropicSseFrame(event, payload))
        }
        if (normalized.startsWith(":")) return emptyList()
        if (normalized.startsWith(EVENT_FIELD)) {
            var value = normalized.substring(EVENT_FIELD.length)
            if (value.startsWith(" ")) value = value.substring(1)
            currentEvent = value.trim()
            return emptyList()
        }
        if (!normalized.startsWith(DATA_FIELD)) return emptyList()

        var value = normalized.substring(DATA_FIELD.length)
        if (value.startsWith(" ")) value = value.substring(1)
        val separatorSize = if (hasDataLine) 1 else 0
        if (value.length > DeepSeekProtocolLimits.SSE_FRAME_CHARS - pendingData.length - separatorSize) {
            malformedProtocol()
        }
        if (separatorSize == 1) pendingData.append('\n')
        pendingData.append(value)
        hasDataLine = true
        return emptyList()
    }

    private companion object {
        const val EVENT_FIELD = "event:"
        const val DATA_FIELD = "data:"
    }
}

/**
 * Anthropic Messages 流式响应解析器。
 *
 * 支持的事件类型：
 * - `content_block_start`: 登记 `tool_use` 块的 id / name；
 * - `content_block_delta`: 派发 `text_delta` / `thinking_delta`，累积 `input_json_delta`；
 * - `message_delta`: 记录 `stop_reason`；
 * - `message_stop`: 标志流结束，由 [finish] 统一校验并输出完整工具调用。
 * - `error`: 按错误类型映射为 [AiGatewayException]。
 */
class AnthropicSseParser {
    private val toolBlocks = sortedMapOf<Int, PendingToolBlock>()
    private val reasoning = StringBuilder()
    private var stopReason: String? = null
    private var completed = false

    internal fun accept(frame: AnthropicSseFrame): List<AiStreamEvent> {
        val root = readProtocolObject(frame.data)
        val type = frame.event?.takeIf { it.isNotEmpty() } ?: root.protocolString("type")
        return when (type) {
            "ping", "message_start", "content_block_stop" -> emptyList()

            "content_block_start" -> {
                val index = root.opt("index") as? Int ?: malformedProtocol()
                val block = root.optJSONObject("content_block") ?: return emptyList()
                when (block.protocolString("type")) {
                    "tool_use" -> {
                        if (toolBlocks.size >= DeepSeekProtocolLimits.TOOL_CALLS) malformedProtocol()
                        val id = block.protocolString("id") ?: malformedProtocol()
                        val name = block.protocolString("name") ?: malformedProtocol()
                        val pending = PendingToolBlock(id = id, name = name)
                        block.optJSONObject("input")?.let { input ->
                            val serialized = input.toString()
                            if (serialized != "{}") {
                                pending.arguments.appendBounded(serialized, DeepSeekProtocolLimits.TOOL_ARGUMENT_CHARS)
                            }
                        }
                        toolBlocks[index] = pending
                        emptyList()
                    }

                    "thinking" -> {
                        val text = block.protocolString("thinking").orEmpty()
                        if (text.isNotEmpty()) {
                            reasoning.appendBounded(text, DeepSeekProtocolLimits.REASONING_CHARS)
                            listOf(AiStreamEvent.Reasoning(text))
                        } else emptyList()
                    }

                    "text" -> {
                        val text = block.protocolString("text").orEmpty()
                        if (text.isNotEmpty()) listOf(AiStreamEvent.Delta(text)) else emptyList()
                    }

                    else -> emptyList()
                }
            }

            "content_block_delta" -> {
                val index = root.opt("index") as? Int ?: malformedProtocol()
                val delta = root.optJSONObject("delta") ?: malformedProtocol()
                when (delta.protocolString("type")) {
                    "text_delta" -> {
                        val text = delta.protocolString("text").orEmpty()
                        if (text.isNotEmpty()) listOf(AiStreamEvent.Delta(text)) else emptyList()
                    }

                    "thinking_delta" -> {
                        val text = delta.protocolString("thinking").orEmpty()
                        if (text.isNotEmpty()) {
                            reasoning.appendBounded(text, DeepSeekProtocolLimits.REASONING_CHARS)
                            listOf(AiStreamEvent.Reasoning(text))
                        } else emptyList()
                    }

                    "input_json_delta" -> {
                        val partial = delta.protocolString("partial_json").orEmpty()
                        val pending = toolBlocks[index] ?: malformedProtocol()
                        if (partial.isNotEmpty()) {
                            pending.arguments.appendBounded(partial, DeepSeekProtocolLimits.TOOL_ARGUMENT_CHARS)
                        }
                        emptyList()
                    }

                    else -> emptyList()
                }
            }

            "message_delta" -> {
                val delta = root.optJSONObject("delta")
                delta?.protocolString("stop_reason")?.let { stopReason = it }
                emptyList()
            }

            "message_stop" -> {
                completed = true
                emptyList()
            }

            "error" -> throw mapAnthropicStreamError(root.optJSONObject("error"))

            else -> emptyList()
        }
    }

    internal val isCompleted: Boolean
        get() = completed

    internal fun finish(): AiStreamEvent.ToolCalls? {
        if (stopReason == "max_tokens") throw AiGatewayException(AiError.OutputTruncated)
        if (stopReason != "tool_use") {
            if (toolBlocks.isNotEmpty()) malformedProtocol()
            return null
        }
        if (toolBlocks.isEmpty()) malformedProtocol()
        val ids = mutableSetOf<String>()
        val complete = toolBlocks.values.map { pending ->
            val id = pending.id
            val name = pending.name
            val arguments = pending.arguments.toString().ifBlank { "{}" }
            if (id.isBlank() || id.any { it.isISOControl() } || !ids.add(id) ||
                !DeepSeekProtocolLimits.isToolName(name)
            ) malformedProtocol()
            readProtocolObject(arguments)
            AiToolCall(id, name, arguments)
        }
        return AiStreamEvent.ToolCalls(complete, reasoning.toString().ifEmpty { null })
    }

    private fun mapAnthropicStreamError(error: JSONObject?): AiGatewayException {
        val errorType = error?.optString("type").orEmpty()
        val mapped = when (errorType) {
            "authentication_error", "permission_error" -> AiError.InvalidKey
            "rate_limit_error" -> AiError.RateLimited
            "invalid_request_error" -> AiError.RequestRejected
            "overloaded_error", "api_error" -> AiError.Server(529)
            else -> AiError.Unknown
        }
        return AiGatewayException(mapped)
    }

    private class PendingToolBlock(
        val id: String,
        val name: String,
    ) {
        val arguments = StringBuilder()
    }
}

private fun StringBuilder.appendBounded(fragment: String, maxChars: Int) {
    if (fragment.length > maxChars - length) malformedProtocol()
    append(fragment)
}
