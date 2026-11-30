package io.github.mazilin.nautile.platform.network

import android.util.JsonReader
import android.util.JsonToken
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.io.StringReader

/** JSONObject 在 Android 上允许部分非标准 JSON，协议入口先验证语法和对象边界。 */
internal fun readProtocolObject(text: String): JSONObject {
    try {
        JsonReader(StringReader(text)).use { reader ->
            if (reader.peek() != JsonToken.BEGIN_OBJECT) malformedProtocol()
            reader.readValue(depth = 0)
            if (reader.peek() != JsonToken.END_DOCUMENT) malformedProtocol()
        }
        return JSONObject(text)
    } catch (_: IOException) {
        malformedProtocol()
    } catch (_: IllegalStateException) {
        malformedProtocol()
    } catch (_: JSONException) {
        malformedProtocol()
    }
}

private fun JsonReader.readValue(depth: Int) {
    if (depth > 32) malformedProtocol()
    when (peek()) {
        JsonToken.BEGIN_OBJECT -> {
            beginObject()
            val keys = mutableSetOf<String>()
            while (hasNext()) {
                if (!keys.add(nextName())) malformedProtocol()
                readValue(depth + 1)
            }
            endObject()
        }
        JsonToken.BEGIN_ARRAY -> {
            beginArray()
            while (hasNext()) readValue(depth + 1)
            endArray()
        }
        JsonToken.STRING, JsonToken.NUMBER -> nextString()
        JsonToken.BOOLEAN -> nextBoolean()
        JsonToken.NULL -> nextNull()
        else -> malformedProtocol()
    }
}

internal fun JSONObject.protocolString(key: String): String? {
    if (isNull(key)) return null
    return opt(key) as? String ?: malformedProtocol()
}

internal fun malformedProtocol(): Nothing = throw JSONException("Malformed DeepSeek response or JSON")

internal object DeepSeekProtocolLimits {
    const val TOOL_DEFINITIONS = 128
    const val TOOL_CALLS = 16
    const val TOOL_NAME_CHARS = 128
    const val TOOL_ID_CHARS = 256
    const val TOOL_ARGUMENT_CHARS = 16 * 1024
    const val TOOL_SCHEMA_CHARS = 32 * 1024
    const val REASONING_CHARS = 256 * 1024
    const val SSE_FRAME_CHARS = 256 * 1024

    fun isToolName(value: String): Boolean = value.length in 1..TOOL_NAME_CHARS && value.all { ch ->
        ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch == '_' || ch == '-'
    }
}
