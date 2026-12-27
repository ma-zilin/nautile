package io.github.mazilin.nautile.platform.network

import io.github.mazilin.nautile.domain.model.AiRequest
import io.github.mazilin.nautile.domain.model.AiRole
import io.github.mazilin.nautile.domain.model.AiThinking
import io.github.mazilin.nautile.domain.model.AiToolCall
import io.github.mazilin.nautile.domain.model.AiToolDefinition
import io.github.mazilin.nautile.domain.model.AiTurn
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenAiAnthropicProtocolTest {

    @Test
    fun openAiRequestOmitsDeepSeekThinkingFieldWhenOff() {
        val request = AiRequest(
            systemPrompt = "你是一个助手",
            turns = listOf(AiTurn(AiRole.USER, "你好")),
            thinking = AiThinking.OFF,
        )
        val json = OpenAiRequestJson.build(request, "gpt-4o-mini")
        assertTrue(json.contains("\"model\":\"gpt-4o-mini\""))
        assertFalse("通用 OpenAI 请求不应包含 DeepSeek 专属 thinking 字段", json.contains("\"thinking\""))
    }

    @Test
    fun anthropicRequestMergesConsecutiveToolResultsAndUsesInputSchema() {
        val request = AiRequest(
            systemPrompt = "system rule",
            tools = listOf(
                AiToolDefinition("list_tasks", "列出任务", "{\"type\":\"object\"}"),
            ),
            turns = listOf(
                AiTurn(AiRole.USER, "看看任务"),
                AiTurn(
                    role = AiRole.ASSISTANT,
                    content = "",
                    toolCalls = listOf(
                        AiToolCall("call_1", "list_tasks", "{}"),
                        AiToolCall("call_2", "list_tasks", "{}"),
                    ),
                ),
                AiTurn(AiRole.TOOL, "result1", toolCallId = "call_1"),
                AiTurn(AiRole.TOOL, "result2", toolCallId = "call_2"),
            ),
        )
        val json = AnthropicRequestJson.build(request, "claude-sonnet-4-5")
        assertTrue(json.contains("\"system\":\"system rule\""))
        assertTrue(json.contains("\"input_schema\":{\"type\":\"object\"}"))
        assertTrue(json.contains("\"type\":\"tool_use\""))
        assertTrue(json.contains("\"tool_use_id\":\"call_1\""))
        assertTrue(json.contains("\"tool_use_id\":\"call_2\""))
        // 两条 tool_result 应合并在同一个 user message 里
        assertFalse(json.contains("},{\"role\":\"user\",\"content\":[{\"type\":\"tool_result\",\"tool_use_id\":\"call_2\""))
    }
}
