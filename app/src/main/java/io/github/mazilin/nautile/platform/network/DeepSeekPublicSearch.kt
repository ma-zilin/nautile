package io.github.mazilin.nautile.platform.network

import io.github.mazilin.nautile.domain.model.AiError
import io.github.mazilin.nautile.domain.model.AiGatewayException
import io.github.mazilin.nautile.domain.model.AiWebResult
import java.net.URI
import java.net.URISyntaxException
import java.util.Locale

internal object DeepSeekPublicSearch {
    const val MAX_RESPONSE_CHARS = 256 * 1024
    private const val MAX_RESULTS = 5
    private const val MAX_QUERY_CODE_POINTS = 128
    private const val MAX_URL_CHARS = 4096

    fun body(query: String): String {
        if (query.isBlank() || query.codePointCount(0, query.length) > MAX_QUERY_CODE_POINTS) {
            throw AiGatewayException(AiError.RequestRejected)
        }
        return DeepSeekRequestJson.searchBody(query)
    }

    fun parse(body: String): List<AiWebResult> {
        val rows = readProtocolObject(body).optJSONArray("results") ?: malformedProtocol()
        val seen = mutableSetOf<String>()
        return buildList {
            for (i in 0 until rows.length()) {
                val row = rows.optJSONObject(i) ?: malformedProtocol()
                val title = row.protocolString("title") ?: malformedProtocol()
                val url = row.protocolString("url") ?: malformedProtocol()
                val snippet = row.protocolString("snippet") ?: malformedProtocol()
                val key = urlKey(url) ?: continue
                if (size < MAX_RESULTS && seen.add(key)) {
                    add(AiWebResult(title.take(512), url, snippet.take(2048)))
                }
            }
        }
    }

    /** URL 仅作为引用返回。去掉片段并统一域名、默认端口和路径后进行去重。 */
    private fun urlKey(url: String): String? {
        if (url.length > MAX_URL_CHARS) return null
        val uri = try {
            URI(url).normalize()
        } catch (_: URISyntaxException) {
            return null
        }
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        if (scheme != "https" && scheme != "http") return null
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        if (uri.rawUserInfo != null || uri.port > 65535 || uri.port == 0) return null
        val defaultPort = if (scheme == "https") 443 else 80
        val port = if (uri.port == -1 || uri.port == defaultPort) "" else ":${uri.port}"
        val path = uri.rawPath.ifEmpty { "/" }
        val query = uri.rawQuery?.let { "?$it" }.orEmpty()
        return "$scheme://$host$port$path$query"
    }
}
