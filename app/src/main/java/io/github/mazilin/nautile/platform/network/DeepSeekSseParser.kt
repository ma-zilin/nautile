package io.github.mazilin.nautile.platform.network

import io.github.mazilin.nautile.domain.model.AiError
import io.github.mazilin.nautile.domain.model.AiGatewayException
import io.github.mazilin.nautile.domain.model.AiToolCall
import io.github.mazilin.nautile.domain.port.AiStreamEvent
import org.json.JSONArray
import org.json.JSONObject

/** 单次响应的解析状态。工具参数在结束哨兵前始终留在这里。 */
class DeepSeekSseParser {
    private val calls = sortedMapOf<Int, PendingCall>()
    private val reasoning = StringBuilder()
    private var finishReason: String? = null

    internal fun accept(payload: String): List<AiStreamEvent> {
        val choice = choiceOf(payload) ?: return emptyList()
        if (finishReason != null) malformedProtocol()
        val delta = choice.delta()
        val terminal = choice.protocolString("finish_reason")
        if (delta == null && terminal == null) malformedProtocol()
        val thought = delta?.protocolString("reasoning_content")?.takeIf { it.isNotEmpty() }
        if (thought != null) reasoning.appendBounded(thought, DeepSeekProtocolLimits.REASONING_CHARS)
        val content = delta?.protocolString("content")
        if (delta != null && !delta.isNull("tool_calls")) {
            val fragments = delta.opt("tool_calls") as? JSONArray ?: malformedProtocol()
            if (fragments.length() > DeepSeekProtocolLimits.TOOL_CALLS) malformedProtocol()
            for (i in 0 until fragments.length()) {
                acceptFragment(fragments.optJSONObject(i) ?: malformedProtocol())
            }
        }
        finishReason = terminal
        return buildList {
            if (thought != null) add(AiStreamEvent.Reasoning(thought))
            if (!content.isNullOrEmpty()) add(AiStreamEvent.Delta(content))
        }
    }

    /** 只在收到 [DONE] 后调用。整批校验完成后才允许上层收到任意工具调用。 */
    internal fun finish(): AiStreamEvent.ToolCalls? {
        if (finishReason == "length") throw AiGatewayException(AiError.OutputTruncated)
        if (finishReason != "tool_calls") {
            if (calls.isNotEmpty()) malformedProtocol()
            return null
        }
        if (calls.isEmpty()) malformedProtocol()
        val ids = mutableSetOf<String>()
        val complete = calls.entries.mapIndexed { expectedIndex, (index, call) ->
            val id = call.id.toString()
            val name = call.name.toString()
            val arguments = call.arguments.toString()
            if (index != expectedIndex || id.isBlank() || id.any { it.isISOControl() } || !ids.add(id) ||
                !DeepSeekProtocolLimits.isToolName(name)
            ) malformedProtocol()
            readProtocolObject(arguments)
            AiToolCall(id, name, arguments)
        }
        return AiStreamEvent.ToolCalls(complete, reasoning.toString().ifEmpty { null })
    }

    private fun acceptFragment(fragment: JSONObject) {
        val index = fragment.opt("index") as? Int ?: malformedProtocol()
        if (index !in 0 until DeepSeekProtocolLimits.TOOL_CALLS) malformedProtocol()
        val type = fragment.protocolString("type")
        if (type != null && type != "function") malformedProtocol()
        val call = calls.getOrPut(index) { PendingCall() }
        fragment.protocolString("id")?.let { call.id.appendBounded(it, DeepSeekProtocolLimits.TOOL_ID_CHARS) }
        if (!fragment.isNull("function")) {
            val function = fragment.optJSONObject("function") ?: malformedProtocol()
            function.protocolString("name")?.let { call.name.appendBounded(it, DeepSeekProtocolLimits.TOOL_NAME_CHARS) }
            function.protocolString("arguments")?.let {
                call.arguments.appendBounded(it, DeepSeekProtocolLimits.TOOL_ARGUMENT_CHARS)
            }
        }
    }

    private class PendingCall {
        val id = StringBuilder()
        val name = StringBuilder()
        val arguments = StringBuilder()
    }

    companion object {
        fun contentOf(payload: String): String? = choiceOf(payload)?.delta()
            ?.protocolString("content")?.ifEmpty { null }

        private fun choiceOf(payload: String): JSONObject? {
            val root = readProtocolObject(payload)
            val choices = root.optJSONArray("choices") ?: malformedProtocol()
            if (choices.length() == 0) return null // usage 块
            if (choices.length() != 1) malformedProtocol()
            val choice = choices.optJSONObject(0) ?: malformedProtocol()
            if (choice.has("index") && choice.opt("index") != 0) malformedProtocol()
            return choice
        }

        private fun JSONObject.delta(): JSONObject? =
            if (isNull("delta")) null else optJSONObject("delta") ?: malformedProtocol()
    }
}

private fun StringBuilder.appendBounded(fragment: String, maxChars: Int) {
    if (fragment.length > maxChars - length) malformedProtocol()
    append(fragment)
}
