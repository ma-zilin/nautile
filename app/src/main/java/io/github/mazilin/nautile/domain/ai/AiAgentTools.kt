package io.github.mazilin.nautile.domain.ai

import io.github.mazilin.nautile.domain.model.AiError
import io.github.mazilin.nautile.domain.model.AiGatewayException
import io.github.mazilin.nautile.domain.model.AiToolDefinition
import io.github.mazilin.nautile.domain.model.AiWebResult
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal object AiAgentTools {
    val web = AiToolDefinition(
        "web_search",
        "搜索公开网页。仅填写适合公开发送的查询词。不要把本机记录、查询结果、个人记忆或私人对话带入搜索词。",
        """{"type":"object","additionalProperties":false,"properties":{"queries":{"type":"array","minItems":1,"maxItems":3,"items":{"type":"string","maxLength":128}}},"required":["queries"]}""",
    )
    val recall = AiToolDefinition(
        "recall_memory",
        "仅当回答需要用户确认过的长期偏好或作息时，读取少量本机个人记忆。",
        """{"type":"object","additionalProperties":false,"properties":{}}""",
    )
    const val APPLY = "apply_changes"
    const val ASK = "ask_user"
    val cancelDraft = AiToolDefinition("cancel_draft", "用户明确放弃待补充的操作时清除草稿。",
        """{"type":"object","additionalProperties":false,"properties":{}}""")

    fun apply(writes: List<AiToolDefinition>): AiToolDefinition {
        val variants = writes.map { tool ->
            buildJsonObject {
                put("type", "object")
                put("additionalProperties", false)
                put("properties", buildJsonObject {
                    put("operation", buildJsonObject { put("enum", JsonArray(listOf(JsonPrimitive(tool.name)))) })
                    put("arguments", parseObject(tool.parametersJson))
                })
                put("required", JsonArray(listOf(JsonPrimitive("operation"), JsonPrimitive("arguments"))))
            }
        }
        val schema = buildJsonObject {
            put("type", "object")
            put("additionalProperties", false)
            put("required", JsonArray(listOf(JsonPrimitive("operations"))))
            put("properties", buildJsonObject {
                put("resume", buildJsonObject { put("type", "boolean") })
                put("operations", buildJsonObject {
                    put("type", "array")
                    put("minItems", 1)
                    put("maxItems", MAX_OPERATIONS)
                    put("items", buildJsonObject { put("oneOf", JsonArray(variants)) })
                })
            })
        }
        return AiToolDefinition(APPLY, "提交用户要求的完整有序写入批次。仅续接草稿时传 resume=true，仍提交整批。" +
            "日期用 YYYY-MM-DD，时刻用 HH:mm；用户委托选择日程时段时传 needs_time_selection=true。" +
            "用查询结果中的 ref，或用 target_ordinal 明确指向上一张卡片。" +
            "待办 transition 为 complete、abandon、reopen；shift_minutes 提前为负、推迟为正。" +
            "新建日程用 end_time 或 duration_minutes 表示结束。待办仅在用户指定截止时填写截止字段。", schema.toString())
    }

    val ask = AiToolDefinition(ASK, "信息不足时只问一个问题。写入缺信息时传完整的已知操作批次，每项含 operation 和 arguments。" +
        "已知条件可以是不完整的结构化参数。仅在续接已有草稿时传 resume=true。",
        """{"type":"object","additionalProperties":false,"required":["question"],"properties":{"question":{"type":"string","maxLength":300},"resume":{"type":"boolean"},"operations":{"type":"array","maxItems":8,"items":{"type":"object","required":["operation","arguments"],"properties":{"operation":{"enum":["create_task","update_task","delete_task","create_schedule","update_schedule","delete_schedule"]},"arguments":{"type":"object"}}}}}}""")

    val writeNames = setOf("create_task", "update_task", "delete_task", "create_schedule", "update_schedule", "delete_schedule")

    private fun parseObject(arguments: String): JsonObject =
        runCatching { Json.parseToJsonElement(arguments) as? JsonObject }.getOrNull() ?: invalid()

    fun webQueries(arguments: String): List<String> {
        val args = parseObject(arguments)
        val queries = args["queries"] as? JsonArray ?: invalid()
        if (args.keys != setOf("queries") || queries.size !in 1..3) invalid()
        return queries.map { item ->
            val text = (item as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim() ?: invalid()
            if (text.isEmpty() || text.codePointCount(0, text.length) > 128 || text.any(Char::isISOControl)) invalid()
            text
        }.distinct()
    }

    fun webResult(results: List<AiWebResult>): String = buildJsonObject {
        put("results", JsonArray(results.distinctBy { it.url }.take(5).map { result ->
            buildJsonObject {
                put("title", result.title.take(180))
                put("url", result.url.take(600))
                put("snippet", result.snippet.take(900))
            }
        }))
    }.toString().let { encoded ->
        if (encoded.length <= 12_000) encoded else buildJsonObject {
            put("results", JsonArray(results.distinctBy { it.url }.take(3).map { result ->
                buildJsonObject {
                    put("title", result.title.take(80))
                    put("url", result.url.take(600))
                    put("snippet", result.snippet.take(180))
                }
            }))
        }.toString()
    }

    fun memoryResult(arguments: String, items: List<AiMemoryItem>): String {
        if (parseObject(arguments).isNotEmpty()) invalid()
        return buildJsonObject {
            put("memories", JsonArray(items.take(8).map { JsonPrimitive(it.text.take(300)) }))
        }.toString()
    }

    const val MAX_OPERATIONS = 8

    data class Change(val operation: String, val arguments: JsonObject)
    data class Batch(val changes: List<Change>, val resume: Boolean, val question: String?) {
        fun operationsJson(): String = JsonArray(changes.map { change -> buildJsonObject {
            put("operation", change.operation)
            put("arguments", change.arguments)
        } }).toString()
    }

    fun batch(arguments: String, writes: Set<String>, ask: Boolean): Batch {
        val args = parseObject(arguments)
        val keys = if (ask) setOf("question", "operations", "resume") else setOf("operations", "resume")
        if (args.keys.any { it !in keys }) invalid()
        val resume = args["resume"]?.let { (it as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: invalid() } ?: false
        val question = if (ask) args["question"].string()?.trim()?.takeIf { it.length in 1..300 } ?: invalid() else null
        val items = args["operations"]?.let { it as? JsonArray ?: invalid() } ?: JsonArray(emptyList())
        if (items.size !in (if (ask) 0 else 1)..MAX_OPERATIONS) invalid()
        val changes = items.map { item ->
            val operation = item as? JsonObject ?: invalid()
            if (operation.keys != setOf("operation", "arguments")) invalid()
            val name = operation["operation"].string()?.takeIf { it in writes } ?: invalid()
            val fields = operation["arguments"] as? JsonObject ?: invalid()
            if (fields.size > 16 || fields.values.any { it !is JsonPrimitive }) invalid()
            Change(name, fields)
        }
        return Batch(changes, resume, question)
    }

    fun requireEmpty(arguments: String) {
        if (parseObject(arguments).isNotEmpty()) invalid()
    }

    private fun JsonElement?.string(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun invalid(): Nothing = throw AiGatewayException(AiError.RequestRejected)
}
