package io.github.mazilin.nautile.data.repository

import io.github.mazilin.nautile.domain.ai.AiDateEvidence
import io.github.mazilin.nautile.domain.ai.AiObjectDomain
import io.github.mazilin.nautile.domain.ai.AiPendingBatch
import io.github.mazilin.nautile.domain.ai.AiPendingClarification
import io.github.mazilin.nautile.domain.ai.AiRecordReference
import io.github.mazilin.nautile.domain.ai.AiResultCard
import io.github.mazilin.nautile.domain.ai.AiResultRow
import io.github.mazilin.nautile.domain.ai.AiScheduleDraft
import io.github.mazilin.nautile.domain.ai.AiTurnArtifacts
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.time.LocalDate
import java.time.LocalTime

internal fun encodeCard(card: AiResultCard?): String? = card?.let {
    JSONObject().put("domain", it.domain.name).put("truncated", it.truncated).put("rows", JSONArray(
        it.rows.map { row -> JSONObject().put("id", row.id).put("fingerprint", row.fingerprint)
            .put("title", row.title).put("detail", row.detail) },
    )).toString()
}

internal fun decodeCard(data: String?): AiResultCard? = data?.let { raw ->
    runCatching {
        val json = JSONObject(raw)
        val rows = json.getJSONArray("rows")
        AiResultCard(AiObjectDomain.valueOf(json.getString("domain")), List(rows.length()) { index ->
            val row = rows.getJSONObject(index)
            AiResultRow(row.getLong("id"), row.getString("fingerprint"), row.getString("title"), row.getString("detail"))
        }, json.getBoolean("truncated"))
    }.getOrNull()
}

private const val DRAFT_KIND = "kind"
private const val CLARIFICATION_KIND = "clarification"
private const val BATCH_KIND = "batch"

internal fun encodeDraft(artifacts: AiTurnArtifacts): String? {
    if (artifacts.clearDraft) return null
    artifacts.batch?.let { return encodeBatch(it) }
    return artifacts.clarification?.let { clarification ->
        JSONObject().put(DRAFT_KIND, CLARIFICATION_KIND)
            .put("operation", clarification.operation)
            .put("arguments", clarification.arguments)
            .put("question", clarification.question)
            .put("next_field", clarification.nextField)
            .put("origin", clarification.origin)
            .put("date_evidence", JSONArray(clarification.dateEvidence.map {
                JSONObject().put("text", it.text).put("date", it.date.toString())
            }))
            .toString()
    } ?: encodeScheduleDraft(artifacts.scheduleDraft)
}

private fun encodeScheduleDraft(draft: AiScheduleDraft?): String? = draft?.let {
    JSONObject().put("title", it.title).put("date", it.date?.toString()).put("hour", it.hour)
        .put("minute", it.minute).put("afternoon", it.afternoon).put("needs_period", it.needsPeriod)
        .put("duration", it.durationMinutes).put("end", it.endTime?.toString()).toString()
}

internal fun decodeDraft(data: String?): AiTurnArtifacts {
    if (data == null) return AiTurnArtifacts()
    return runCatching {
        val json = parseJsonObject(data)
        when {
            !json.has(DRAFT_KIND) -> AiTurnArtifacts(scheduleDraft = decodeScheduleDraft(json))
            json.opt(DRAFT_KIND) == CLARIFICATION_KIND -> AiTurnArtifacts(clarification = decodeClarification(json))
            json.opt(DRAFT_KIND) == BATCH_KIND -> AiTurnArtifacts(batch = decodeBatch(json))
            else -> AiTurnArtifacts()
        }
    }.getOrElse { AiTurnArtifacts() }
}

private fun encodeBatch(batch: AiPendingBatch): String = JSONObject()
    .put(DRAFT_KIND, BATCH_KIND)
    .put("operations", batch.operations)
    .put("question", batch.question)
    .put("anchor_date", batch.anchorDate.toString())
    .put("card", encodeCard(batch.card))
    .put("references", JSONObject().apply {
        batch.references.forEach { (key, reference) ->
            put(key, JSONObject().put("domain", reference.domain.name)
                .put("id", reference.id).put("fingerprint", reference.fingerprint))
        }
    })
    .toString()

private fun decodeBatch(json: JSONObject): AiPendingBatch {
    val operations = json.get("operations") as String
    val array = Json.parseToJsonElement(operations) as JsonArray
    require(array.all { it is JsonObject })
    val card = if (json.isNull("card")) null else requireNotNull(decodeCard(json.get("card") as String))
    val references = json.getJSONObject("references")
    return AiPendingBatch(
        operations = operations,
        question = json.get("question") as String,
        anchorDate = LocalDate.parse(json.get("anchor_date") as String),
        card = card,
        references = references.keys().asSequence().associateWith { key ->
            val reference = references.getJSONObject(key)
            AiRecordReference(
                AiObjectDomain.valueOf(reference.get("domain") as String),
                reference.getLong("id"),
                reference.get("fingerprint") as String,
            )
        },
    )
}

private fun decodeClarification(json: JSONObject): AiPendingClarification {
    val arguments = json.get("arguments") as String
    parseJsonObject(arguments)
    return AiPendingClarification(
        operation = json.get("operation") as String,
        arguments = arguments,
        question = json.get("question") as String,
        nextField = json.get("next_field") as String,
        origin = json.get("origin") as String,
        dateEvidence = json.optJSONArray("date_evidence")?.let { entries ->
            List(entries.length()) { index ->
                val entry = entries.getJSONObject(index)
                AiDateEvidence(entry.getString("text"), LocalDate.parse(entry.getString("date")))
            }
        }.orEmpty(),
    )
}

private fun parseJsonObject(raw: String): JSONObject {
    val tokenizer = JSONTokener(raw)
    val value = tokenizer.nextValue()
    require(value is JSONObject && tokenizer.nextClean() == '\u0000')
    return value
}

private fun decodeScheduleDraft(json: JSONObject) = AiScheduleDraft(
    title = json.takeUnless { it.isNull("title") }?.getString("title"),
    date = json.takeUnless { it.isNull("date") }?.getString("date")?.let(LocalDate::parse),
    hour = json.takeUnless { it.isNull("hour") }?.getInt("hour"), minute = json.getInt("minute"),
    afternoon = json.takeUnless { it.isNull("afternoon") }?.getBoolean("afternoon"),
    needsPeriod = json.getBoolean("needs_period"),
    durationMinutes = json.takeUnless { it.isNull("duration") }?.getInt("duration"),
    endTime = json.takeUnless { it.isNull("end") }?.getString("end")?.let(LocalTime::parse),
)
