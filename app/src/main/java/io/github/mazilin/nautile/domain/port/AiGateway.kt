package io.github.mazilin.nautile.domain.port

import io.github.mazilin.nautile.domain.model.AiRequest
import io.github.mazilin.nautile.domain.model.AiToolCall
import io.github.mazilin.nautile.domain.model.AiWebResult
import kotlinx.coroutines.flow.Flow

/**
 * AI 网关端口；实现放 platform/network，domain 不感知 HTTP/Android。
 *
 * 约定：
 * - 收集取消即取消网络请求；
 * - 正常结束必须发射 [AiStreamEvent.Completed]；
 * - 失败抛 [io.github.mazilin.nautile.domain.model.AiGatewayException]；
 * - 取消抛 `CancellationException`，不包装成业务错误。
 */
interface AiGateway {

    fun stream(request: AiRequest): Flow<AiStreamEvent>

    /** 使用独立搜索请求；旧实现默认返回空结果。 */
    suspend fun searchPublic(query: String): List<AiWebResult> = emptyList()
}

/** 流式增量事件；错误不以事件发射，避免“流正常关闭但携带失败”的歧义。 */
sealed interface AiStreamEvent {

    /** 一段增量文本；可能为空串，由实现过滤。 */
    data class Delta(val text: String) : AiStreamEvent

    /** 思考文本增量，仅用于本轮协议回放。 */
    data class Reasoning(val text: String) : AiStreamEvent

    /** 流正常结束时，一批已完整组装的调用。 */
    data class ToolCalls(val calls: List<AiToolCall>, val reasoning: String?) : AiStreamEvent

    /** 收到结束标记，回复正常完成。 */
    data object Completed : AiStreamEvent
}
