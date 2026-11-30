package io.github.mazilin.nautile.platform.network

import io.github.mazilin.nautile.domain.ai.AiDiagnostics
import io.github.mazilin.nautile.domain.ai.AiRequestBudget
import io.github.mazilin.nautile.domain.ai.AiSecretKeys
import io.github.mazilin.nautile.domain.ai.recordSafely
import io.github.mazilin.nautile.domain.model.AiError
import io.github.mazilin.nautile.domain.model.AiGatewayException
import io.github.mazilin.nautile.domain.model.AiRequest
import io.github.mazilin.nautile.domain.model.AiWebResult
import io.github.mazilin.nautile.domain.model.toErrorCode
import io.github.mazilin.nautile.domain.port.AiGateway
import io.github.mazilin.nautile.domain.port.AiStreamEvent
import io.github.mazilin.nautile.domain.port.SecretStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.single
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** DeepSeek 网关。聊天和搜索共用鉴权、错误映射及取消机制，各自使用固定端点和请求体。 */
class DeepSeekAiGateway(
    private val secretStore: SecretStore,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val diagnostics: AiDiagnostics = AiDiagnostics.None,
) : AiGateway {

    override fun stream(request: AiRequest): Flow<AiStreamEvent> = post(
        endpoint = DeepSeekConfig.ENDPOINT,
        accept = "text/event-stream",
        kind = AiDiagnostics.Kind.CHAT_REQUEST,
        inputLimitBytes = AiRequestBudget.MAX_INPUT_BYTES,
        body = { DeepSeekRequestJson.encode(request) },
    ) { connection ->
        val frames = SseStreamParser()
        val parser = DeepSeekSseParser()
        val deadline = deadlineNanos()
        connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
            val lines = SseLineReader(reader)
            while (true) {
                val line = lines.readLine(deadline) ?: throw AiGatewayException(AiError.StreamInterrupted)
                for (payload in frames.feed(line)) {
                    if (payload == SseStreamParser.DONE_SENTINEL) {
                        parser.finish()?.let { send(it) }
                        send(AiStreamEvent.Completed)
                        return@post
                    }
                    parser.accept(payload).forEach { send(it) }
                }
            }
        }
    }

    override suspend fun searchPublic(query: String): List<AiWebResult> = post(
        endpoint = DeepSeekConfig.SEARCH_ENDPOINT,
        accept = "application/json",
        kind = AiDiagnostics.Kind.SEARCH_REQUEST,
        body = { DeepSeekPublicSearch.body(query).toByteArray(Charsets.UTF_8) },
    ) { connection ->
        val deadline = deadlineNanos()
        val text = connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
            val buffer = CharArray(4096)
            buildString {
                while (true) {
                    checkDeadline(deadline)
                    val count = reader.read(buffer)
                    if (count == -1) break
                    if (count > DeepSeekPublicSearch.MAX_RESPONSE_CHARS - length) malformedProtocol()
                    append(buffer, 0, count)
                }
            }
        }
        send(DeepSeekPublicSearch.parse(text))
    }.single()

    private fun <T> post(
        endpoint: String,
        accept: String,
        kind: AiDiagnostics.Kind,
        inputLimitBytes: Int? = null,
        body: () -> ByteArray,
        read: suspend ProducerScope<T>.(HttpURLConnection) -> Unit,
    ): Flow<T> = channelFlow {
        val connectionRef = AtomicReference<HttpURLConnection?>(null)
        val reading = launch(ioDispatcher) {
            val started = System.nanoTime()
            var wireBytes: Int? = null
            var status: Int? = null
            var failure: AiError? = null
            try {
                val bytes = body()
                wireBytes = bytes.size
                if (inputLimitBytes != null && bytes.size > inputLimitBytes) {
                    throw AiGatewayException(AiError.ContextTooLong)
                }
                val key = secretStore.get(AiSecretKeys.DEEPSEEK_API_KEY)
                if (key.isNullOrBlank()) throw AiGatewayException(AiError.KeyMissing)
                ensureActive()
                val connection = URL(endpoint).openConnection() as HttpURLConnection
                connectionRef.set(connection)
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.connectTimeout = DeepSeekConfig.CONNECT_TIMEOUT_MS
                connection.readTimeout = DeepSeekConfig.READ_TIMEOUT_MS
                connection.instanceFollowRedirects = false
                connection.setRequestProperty("Authorization", "Bearer $key")
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connection.setRequestProperty("Accept", accept)
                connection.setFixedLengthStreamingMode(bytes.size)
                ensureActive()
                connection.outputStream.use { it.write(bytes) }
                val responseStatus = connection.responseCode
                status = responseStatus
                if (responseStatus !in 200..299) {
                    val error = if (kind == AiDiagnostics.Kind.CHAT_REQUEST && responseStatus in CHAT_REJECTION_STATUSES) {
                        readChatRejection(connection, responseStatus)
                    } else mapHttpStatus(responseStatus)
                    throw AiGatewayException(error)
                }
                read(connection)
                close()
            } catch (e: CancellationException) {
                close(e)
                throw e
            } catch (e: Throwable) {
                if (!isActive) throw CancellationException()
                failure = mapError(e)
                close(AiGatewayException(failure))
            } finally {
                connectionRef.getAndSet(null)?.disconnect()
                withContext(NonCancellable) {
                    diagnostics.recordSafely(AiDiagnostics.Event(
                        kind = kind,
                        wireBytes = wireBytes,
                        status = status,
                        elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started),
                        error = failure?.toErrorCode(),
                    ))
                }
            }
        }
        awaitClose {
            reading.cancel()
            connectionRef.getAndSet(null)?.disconnect()
        }
    }

    private fun readChatRejection(connection: HttpURLConnection, status: Int): AiError {
        val fallback = mapHttpStatus(status)
        return try {
            connection.errorStream?.use { stream ->
                val bytes = ByteArray(ERROR_BODY_LIMIT_BYTES + 1)
                val deadline = deadlineNanos()
                var size = 0
                while (size < bytes.size) {
                    checkDeadline(deadline)
                    val count = stream.read(bytes, size, bytes.size - size)
                    if (count == -1) break
                    size += count
                }
                if (size > ERROR_BODY_LIMIT_BYTES) fallback
                else mapChatRejection(status, String(bytes, 0, size, Charsets.UTF_8))
            } ?: fallback
        } catch (_: IOException) {
            fallback
        } catch (_: AiGatewayException) {
            fallback
        }
    }

    private companion object {
        const val ERROR_BODY_LIMIT_BYTES = 4 * 1024
        val CHAT_REJECTION_STATUSES = setOf(400, 422)
    }

    private fun deadlineNanos(): Long = System.nanoTime() +
        TimeUnit.MILLISECONDS.toNanos(DeepSeekConfig.OVERALL_TIMEOUT_MS.toLong())

    private fun checkDeadline(deadline: Long) {
        if (System.nanoTime() - deadline > 0) throw AiGatewayException(AiError.Timeout)
    }

    private inner class SseLineReader(private val reader: BufferedReader) {
        private var skipLf = false

        fun readLine(deadline: Long): String? {
            val line = StringBuilder()
            while (true) {
                if (line.length % 256 == 0) checkDeadline(deadline)
                val ch = reader.read()
                if (skipLf) {
                    skipLf = false
                    if (ch == '\n'.code) continue
                }
                when (ch) {
                    -1 -> return line.toString().ifEmpty { null }
                    '\n'.code -> return line.toString()
                    '\r'.code -> {
                        skipLf = true
                        return line.toString()
                    }
                    else -> {
                        if (line.length >= DeepSeekProtocolLimits.SSE_FRAME_CHARS + 6) malformedProtocol()
                        line.append(ch.toChar())
                    }
                }
            }
        }
    }
}
