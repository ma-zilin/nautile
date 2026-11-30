package io.github.mazilin.nautile.domain.ai

import io.github.mazilin.nautile.domain.model.AiError
import io.github.mazilin.nautile.domain.model.AiErrorCode
import io.github.mazilin.nautile.domain.model.AiGatewayException
import io.github.mazilin.nautile.domain.model.AiRequest
import io.github.mazilin.nautile.domain.model.AiRole
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** 每次模型调用的输入线长预算，计量函数必须使用实际传输的序列化格式。 */
class AiRequestBudget(
    private val wireBytes: (AiRequest) -> Int,
    private val diagnostics: AiDiagnostics = AiDiagnostics.None,
) {
    fun newTurn(): Window = Window()

    /** 当前轮继续调用模型时沿用已裁剪的窗口，完整保留用户消息和后续工具链。 */
    inner class Window internal constructor() {
        private var dropped = 0
        private var retried = false

        suspend fun <T> execute(
            request: AiRequest,
            canRetry: () -> Boolean = { true },
            send: suspend (AiRequest) -> T,
        ): T {
            val userStarts = request.turns.indices.filter { request.turns[it].role == AiRole.USER }
            val starts = listOf(0) + userStarts.drop(1)
            dropped = dropped.coerceAtMost(starts.lastIndex)
            fun fit() = request.copy(turns = request.turns.drop(starts[dropped]))

            var fitted = fit()
            var bytes = wireBytes(fitted)
            while (bytes > MAX_INPUT_BYTES && dropped < starts.lastIndex) {
                currentCoroutineContext().ensureActive()
                dropped++
                fitted = fit()
                bytes = wireBytes(fitted)
            }
            if (bytes > MAX_INPUT_BYTES) {
                diagnostics.recordSafely(AiDiagnostics.Event(
                    AiDiagnostics.Kind.CONTEXT_REJECTED, bytes, dropped, error = AiErrorCode.CONTEXT_TOO_LONG,
                ))
                throw AiGatewayException(AiError.ContextTooLong)
            }
            diagnostics.recordSafely(AiDiagnostics.Event(AiDiagnostics.Kind.CONTEXT_FIT, bytes, dropped))
            currentCoroutineContext().ensureActive()
            try {
                return send(fitted)
            } catch (failure: AiGatewayException) {
                if (failure.error != AiError.ContextTooLong || retried || dropped == starts.lastIndex || !canRetry()) {
                    throw failure
                }
            }
            currentCoroutineContext().ensureActive()
            val remainingHistory = starts.lastIndex - dropped
            dropped += (remainingHistory + 1) / 2
            retried = true
            val retry = fit()
            diagnostics.recordSafely(AiDiagnostics.Event(
                AiDiagnostics.Kind.CONTEXT_RETRY, wireBytes(retry), dropped, error = AiErrorCode.CONTEXT_TOO_LONG,
            ))
            currentCoroutineContext().ensureActive()
            return send(retry)
        }
    }

    companion object {
        const val MAX_INPUT_BYTES = 24 * 1024
        const val RESERVED_OUTPUT_TOKENS = 8192
    }
}
