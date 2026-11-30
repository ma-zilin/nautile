package io.github.mazilin.nautile.domain.model

import io.github.mazilin.nautile.domain.ai.AiResultCard
import java.time.Instant

/** AI 会话 ID 值类；以 Long 承载。 */
@JvmInline
value class AiSessionId(val value: Long)

/** AI 消息 ID 值类；以 Long 承载。 */
@JvmInline
value class AiMessageId(val value: Long)

/**
 * AI 会话（Phase A 只有一段对话，仍保留会话实体便于未来多会话与消息归属）。
 *
 * 时间统一用 [Instant]；持久化为 UTC epoch 毫秒。
 */
data class AiSession(
    val id: AiSessionId,
    val createdAt: Instant,
    val updatedAt: Instant,
)

/** 消息角色。TOOL 仅用于请求协议，历史消息只持久化 USER / ASSISTANT。 */
enum class AiRole { USER, ASSISTANT, TOOL }

/**
 * 消息状态。
 *
 * [STREAMING] 只用于助手占位行；进程死亡后由启动恢复改为 [STOPPED]。
 */
enum class AiMessageStatus {
    STREAMING,
    COMPLETE,
    STOPPED,
    FAILED,
}

/**
 * 一条已持久化的 AI 消息。
 *
 * @property content 占位行为空串，不存 null；用户消息只写 [AiMessageStatus.COMPLETE]
 * @property errorCode 仅助手 [AiMessageStatus.FAILED] 时有值；只存稳定短码，不存敏感信息
 * @property createdAt 消息行创建时刻；用户消息与助手占位行使用同一发送时刻
 */
data class AiMessage(
    val id: AiMessageId,
    val sessionId: AiSessionId,
    val role: AiRole,
    val content: String,
    val status: AiMessageStatus,
    val errorCode: AiErrorCode?,
    val createdAt: Instant,
    val modelContext: Boolean = true,
    val resultCard: AiResultCard? = null,
)

/** 发送给模型的消息，包括本次请求内临时回放的工具交互。 */
data class AiTurn(
    val role: AiRole,
    val content: String,
    val toolCalls: List<AiToolCall> = emptyList(),
    val toolCallId: String? = null,
    val reasoning: String? = null,
)

/** 固定系统提示 + 本次对话消息；不包含 Key，也不包含任何页面数据。 */
data class AiRequest(
    val systemPrompt: String,
    val turns: List<AiTurn>,
    val tools: List<AiToolDefinition> = emptyList(),
    val thinking: AiThinking = AiThinking.OFF,
)

data class AiToolDefinition(val name: String, val description: String, val parametersJson: String)

enum class AiThinking { OFF, LOW, HIGH }

data class AiToolCall(val id: String, val name: String, val arguments: String)

data class AiWebResult(val title: String, val url: String, val snippet: String)
