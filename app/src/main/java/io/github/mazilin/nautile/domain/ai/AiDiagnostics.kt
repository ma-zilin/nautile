package io.github.mazilin.nautile.domain.ai

import io.github.mazilin.nautile.domain.model.AiErrorCode
import kotlinx.coroutines.CancellationException

/** 诊断只收固定事件和数字，不提供文本、标识符或异常对象入口。 */
fun interface AiDiagnostics {
    suspend fun record(event: Event)

    data class Event(
        val kind: Kind,
        val wireBytes: Int? = null,
        val droppedHistoryRounds: Int? = null,
        val status: Int? = null,
        val elapsedMillis: Long? = null,
        val error: AiErrorCode? = null,
        val thinking: io.github.mazilin.nautile.domain.model.AiThinking? = null,
        val publicWeb: Boolean? = null,
        val exceptionType: String? = null,
    )

    enum class Kind {
        CONTEXT_FIT, CONTEXT_RETRY, CONTEXT_REJECTED, CHAT_REQUEST, SEARCH_REQUEST,
        TURN_START, TURN_DONE, TURN_FAILED, TOOL_START, TOOL_DONE, SAVE_FAILED,
        SCHEDULE_DRAFT_QUESTION, SCHEDULE_DRAFT_READY, TOOL_CLARIFICATION, LOCAL_SCHEDULE_QUERY, LOCAL_SCHEDULE_MOVE,
    }

    companion object {
        val None = AiDiagnostics { }
    }
}

internal suspend fun AiDiagnostics.recordSafely(event: AiDiagnostics.Event) {
    try {
        record(event)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        // 诊断失败不改变对话结果。
    }
}
