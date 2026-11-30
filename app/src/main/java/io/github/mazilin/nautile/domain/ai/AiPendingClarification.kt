package io.github.mazilin.nautile.domain.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.LocalDate
import java.time.LocalTime

data class AiDateEvidence(val text: String, val date: LocalDate)

/** 可跨轮次恢复的澄清状态。arguments 是操作参数的 JSON 对象文本。 */
data class AiPendingClarification(
    val operation: String,
    val arguments: String,
    val question: String,
    val nextField: String,
    val origin: String,
    val dateEvidence: List<AiDateEvidence> = emptyList(),
)

/** 一批尚待补充或确认的操作。operations 是 JSON 数组文本。 */
data class AiPendingBatch(
    val operations: String,
    val question: String,
    val anchorDate: LocalDate,
    val card: AiResultCard? = null,
    val references: Map<String, AiRecordReference> = emptyMap(),
)

/** 从活动草稿槽位取得批次，旧格式仅在读取时转换。 */
internal fun AiTurnArtifacts.toPendingBatch(fallback: LocalDate): AiPendingBatch? {
    if (clearDraft) return null
    val card = resultCard.takeUnless { clearCard }
    return batch ?: clarification?.let { convertClarification(it, card, fallback) }
        ?: scheduleDraft?.let { convertScheduleDraft(it, card, fallback) }
}

private fun convertClarification(
    draft: AiPendingClarification,
    card: AiResultCard?,
    fallback: LocalDate,
): AiPendingBatch? {
    val parsed = runCatching { Json.parseToJsonElement(draft.arguments) as? JsonObject }.getOrNull() ?: return null
    val arguments = parsed.toMutableMap()
    // 旧请求的临时引用已失效，只能根据当前结果卡重建。
    arguments.remove("ref")
    val title = (arguments.remove("target_title") as? JsonPrimitive)?.takeIf { it.isString }?.content
    val domain = when (draft.operation) {
        "update_schedule", "delete_schedule" -> AiObjectDomain.SCHEDULE
        "update_task", "delete_task" -> AiObjectDomain.TASK
        else -> null
    }
    val row = if (title.isNullOrBlank() || "target_ordinal" in arguments) null
    else card?.takeIf { it.domain == domain && !it.truncated }?.rows
        ?.singleOrNull { it.title == title && it.title.length < 120 }
    val references = if (row != null && domain != null) {
        val key = "legacy-target"
        arguments["ref"] = JsonPrimitive(key)
        mapOf(key to AiRecordReference(domain, row.id, row.fingerprint))
    } else emptyMap()
    val needsNewTarget = domain != null && "target_ordinal" !in arguments && references.isEmpty()
    return AiPendingBatch(
        operations = legacyOperation(draft.operation, JsonObject(arguments)),
        question = if (needsNewTarget) {
            "请重新查询并确认要操作的记录。${draft.question}"
        } else draft.question,
        anchorDate = draft.dateEvidence.firstOrNull()?.date ?: fallback,
        card = card,
        references = references,
    )
}

private fun convertScheduleDraft(
    draft: AiScheduleDraft,
    card: AiResultCard?,
    fallback: LocalDate,
): AiPendingBatch? {
    val hour = draft.hour
    val needsPeriod = draft.needsPeriod && draft.afternoon == null
    val start = hour?.let {
        val resolved = if (draft.needsPeriod && draft.afternoon == true) it + 12 else it
        runCatching { LocalTime.of(resolved, draft.minute) }.getOrNull() ?: return null
    }
    val arguments = buildJsonObject {
        draft.title?.let { put("title", it) }
        draft.date?.let { put("start_date", it.toString()) }
        if (needsPeriod && start != null) {
            put("start_hour", start.hour)
            put("start_minute", start.minute)
        } else start?.let { put("start_time", it.toString()) }
        if (draft.durationMinutes != null) put("duration_minutes", draft.durationMinutes.toString())
        else draft.endTime?.let { put("end_time", it.toString()) }
    }
    val question = when {
        draft.title == null -> "这条日程叫什么？"
        draft.date == null -> "这条日程安排在哪一天？"
        start == null -> "几点开始？"
        needsPeriod -> "你说的 ${start.hour} 点是上午还是下午或晚上？"
        draft.durationMinutes == null && draft.endTime == null -> "这条日程持续多久？也可以告诉我几点结束。"
        else -> ""
    }
    return AiPendingBatch(
        operations = legacyOperation("create_schedule", arguments),
        question = question,
        anchorDate = fallback,
        card = card,
    )
}

private fun legacyOperation(operation: String, arguments: JsonObject): String =
    JsonArray(listOf(buildJsonObject {
        put("operation", operation)
        put("arguments", arguments)
    })).toString()
