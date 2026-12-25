package io.github.mazilin.nautile.platform.network

import io.github.mazilin.nautile.domain.model.AiError
import io.github.mazilin.nautile.domain.model.AiGatewayException
import org.json.JSONException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException

/**
 * HTTP 状态码 → [AiError]（纯函数，可 JVM 单测；架构 §5.5）。
 *
 * 只映射为业务错误，不读取/打印响应体；3xx 归入 [AiError.HttpError]。
 */
fun mapHttpStatus(status: Int): AiError = when {
    status == 401 || status == 403 -> AiError.InvalidKey
    status == 402 -> AiError.InsufficientBalance
    status == 429 -> AiError.RateLimited
    status == 400 || status == 422 -> AiError.RequestRejected
    status in 500..599 -> AiError.Server(status)
    else -> AiError.HttpError(status)
}

/** 仅识别明确的上下文错误，绝不把响应原文带出协议层。 */
internal fun mapChatRejection(status: Int, body: String): AiError {
    val fallback = mapHttpStatus(status)
    if (fallback != AiError.RequestRejected) return fallback
    val detail = try {
        readProtocolObject(body).optJSONObject("error")
    } catch (_: JSONException) {
        null
    } ?: return fallback
    val message = detail.opt("message") as? String
    return if (detail.opt("code") == "context_length_exceeded" ||
        detail.opt("type") == "context_length_exceeded" ||
        message?.let(::isContextLengthMessage) == true ||
        (message != null && message.contains("prompt is too long", ignoreCase = true))
    ) AiError.ContextTooLong else fallback
}

private fun isContextLengthMessage(message: String): Boolean {
    var offset = 0

    fun consume(literal: String): Boolean {
        if (!message.regionMatches(offset, literal, 0, literal.length, ignoreCase = true)) return false
        offset += literal.length
        return true
    }

    fun consumeCount(): Boolean {
        val start = offset
        while (offset < message.length && message[offset] in '0'..'9') offset++
        return offset > start
    }

    if (!consume("this model's maximum context length is ") || !consumeCount() ||
        !consume(" tokens. however, you requested ") || !consumeCount() || !consume(" tokens")
    ) return false

    if (consume(" (")) {
        if (!consumeCount() || !consume(" in the messages, ") || !consumeCount() ||
            !consume(" in the completion).")
        ) return false
    } else {
        consume(".")
    }

    return offset == message.length ||
        (consume(" please reduce the length of the messages or completion.") && offset == message.length)
}

/**
 * 异常 → [AiError]（纯函数，可 JVM 单测）。
 *
 * 取消（`CancellationException`）不进入此函数；调用方必须原样抛出，停止不显示为失败。
 */
fun mapError(error: Throwable): AiError = when (error) {
    is AiGatewayException -> error.error
    is SocketTimeoutException -> AiError.Timeout
    is InterruptedIOException -> AiError.Timeout
    is JSONException -> AiError.StreamInterrupted
    is IOException -> AiError.Network
    else -> AiError.Unknown
}
