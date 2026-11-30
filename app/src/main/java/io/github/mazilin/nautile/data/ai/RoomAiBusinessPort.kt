package io.github.mazilin.nautile.data.ai

import androidx.room.withTransaction
import io.github.mazilin.nautile.data.db.NautileDatabase
import io.github.mazilin.nautile.data.db.entity.AiWriteExemptionEntity
import io.github.mazilin.nautile.data.db.entity.AiWritePlanEntity
import io.github.mazilin.nautile.data.db.entity.AiWriteReceiptEntity
import io.github.mazilin.nautile.data.mapper.ScheduleMapper
import io.github.mazilin.nautile.data.mapper.TaskMapper
import io.github.mazilin.nautile.data.repository.RoomProjectRepository
import io.github.mazilin.nautile.data.repository.RoomScheduleRepository
import io.github.mazilin.nautile.data.repository.RoomTaskRepository
import io.github.mazilin.nautile.data.repository.RoomTimeCategoryRepository
import io.github.mazilin.nautile.data.repository.RoomTimeLogRepository
import io.github.mazilin.nautile.domain.ai.AiBusinessPort
import io.github.mazilin.nautile.domain.ai.AiObjectDomain
import io.github.mazilin.nautile.domain.ai.AiPermission
import io.github.mazilin.nautile.domain.ai.AiRecordReference
import io.github.mazilin.nautile.domain.ai.AiResultCard
import io.github.mazilin.nautile.domain.ai.AiResultRow
import io.github.mazilin.nautile.domain.ai.AiToolAnswer
import io.github.mazilin.nautile.domain.ai.AiToolContext
import io.github.mazilin.nautile.domain.ai.AiWriteAction
import io.github.mazilin.nautile.domain.ai.AiWriteOperation
import io.github.mazilin.nautile.domain.ai.AiWritePlan
import io.github.mazilin.nautile.domain.ai.AiWritePreview
import io.github.mazilin.nautile.domain.ai.AiWriteReceipt
import io.github.mazilin.nautile.domain.model.AiMessageId
import io.github.mazilin.nautile.domain.model.AiToolCall
import io.github.mazilin.nautile.domain.model.ClosedOutcome
import io.github.mazilin.nautile.domain.model.LocalDateRange
import io.github.mazilin.nautile.domain.model.ScheduleEvent
import io.github.mazilin.nautile.domain.model.ScheduleTag
import io.github.mazilin.nautile.domain.model.Task
import io.github.mazilin.nautile.domain.model.TimeRange
import io.github.mazilin.nautile.domain.port.Clock
import io.github.mazilin.nautile.domain.rule.TimeStats
import io.github.mazilin.nautile.domain.usecase.ScheduleCommands
import io.github.mazilin.nautile.domain.usecase.TaskCommands
import java.security.MessageDigest
import java.time.DateTimeException
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters.previousOrSame
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** 本地业务工具只接受结构化参数和结果卡引用。确认后的写入和回执共享一个 Room 事务。 */
class RoomAiBusinessPort(private val database: NautileDatabase, private val clock: Clock) : AiBusinessPort {
    private val dao = database.aiBusinessDao()
    private val tasks = RoomTaskRepository(database)
    private val projects = RoomProjectRepository(database)
    private val schedules = RoomScheduleRepository(database)
    private val logs = RoomTimeLogRepository(database)
    private val categories = RoomTimeCategoryRepository(database)

    override val tools get() = AiBusinessTools.definitions

    override suspend fun invoke(call: AiToolCall, context: AiToolContext): AiToolAnswer = withContext(Dispatchers.IO) {
        try {
            requireBusiness(call.arguments.length <= 16_000, "请缩小本次操作的参数范围。")
            val args = JSONObject(call.arguments)
            AiBusinessTools.checkKeys(call.name, args)
            when (call.name) {
                "query_tasks" -> queryTasks(args, context)
                "query_schedules" -> querySchedules(args, context)
                "query_free_slots" -> queryFreeSlots(args, context)
                "query_log_stats" -> queryStats(args, context)
                else -> database.withTransaction { propose(call.name, args, context) }
            }
        } catch (error: BusinessInput) {
            AiToolAnswer.Clarification(error.question, error.invalidatesDraft)
        } catch (_: DateTimeException) {
            AiToolAnswer.Clarification("请提供有效的日期和时刻。")
        } catch (_: JSONException) {
            AiToolAnswer.Clarification("请提供有效的业务工具参数。")
        }
    }

    private suspend fun queryTasks(args: JSONObject, context: AiToolContext): AiToolAnswer.Data {
        val keyword = keyword(args)
        val dates = range(args)
        requireBusiness(keyword != null || dates != null, "请提供待办标题关键词或截止日期范围。")
        val time = args.localTime("due_time")
        val rows = database.taskDao().findForAi(keyword, dates?.startInclusive?.toString(), dates?.endInclusive?.toString(), time?.toString(), AI_RESULT_LIMIT + 1)
            .map(TaskMapper::toDomain)
        val shown = rows.take(AI_RESULT_LIMIT)
        val cardRows = shown.map { task ->
            val due = listOfNotNull(task.dueDate, task.dueTime).joinToString(" ").ifEmpty { "无" }
            val status = when (task.closedOutcome) {
                ClosedOutcome.COMPLETED -> "已完成"
                ClosedOutcome.ABANDONED -> "已放弃"
                null -> "未结束"
            }
            AiResultRow(task.id.value, fingerprint(task), task.title.take(120), "截止 $due · $status")
        }
        val items = shown.zip(cardRows).mapIndexed { index, (task, row) ->
            JSONObject().put("ref", context.reference(
                AiObjectDomain.TASK, row, rows.size == 1,
            ))
                .put("ordinal", index + 1).put("title", row.title)
                .put("due_date", task.dueDate?.toString() ?: JSONObject.NULL)
                .put("due_time", task.dueTime?.toString() ?: JSONObject.NULL)
                .put("status", task.closedOutcome?.name ?: task.position.name)
        }
        return matches(items, AiResultCard(AiObjectDomain.TASK, cardRows, rows.size > AI_RESULT_LIMIT))
    }

    private suspend fun querySchedules(args: JSONObject, context: AiToolContext): AiToolAnswer.Data {
        val keyword = keyword(args)
        val today = context.today()
        val dates = scheduleRange(args, context) ?: if (keyword != null) LocalDateRange(today, today.plusDays(30))
            else throw BusinessInput("请提供要查找日程的标题关键词或日期范围。")
        val interval = dates.instants(context.zoneId)
        val bounds = args.dailyReadBounds()
        val exactStart = args.localTime("start_time")
            ?.takeIf { !args.has("end_time") && !args.has("time_window") }
        val rows = if (exactStart == null && (bounds.start != null || bounds.end != null)) {
            val matches = linkedMapOf<Long, ScheduleEvent>()
            for (day in dates.dates()) {
                val start = bounds.start?.let { context.instantAt(day, it) } ?: day.atStartOfDay(context.zoneId).toInstant()
                val end = bounds.end?.let { context.instantAt(day, it) }
                    ?: day.plusDays(1).atStartOfDay(context.zoneId).toInstant()
                val daily = database.scheduleDao().findForAi(start.toEpochMilli(), end.toEpochMilli(), keyword, AI_RESULT_LIMIT + 1)
                daily.forEach { row -> matches.putIfAbsent(row.id, ScheduleMapper.toDomain(row)) }
                if (matches.size > AI_RESULT_LIMIT) break
            }
            matches.values.toList()
        } else if (exactStart == null) {
            database.scheduleDao().findForAi(interval.startInclusive.toEpochMilli(), interval.endExclusive.toEpochMilli(), keyword, AI_RESULT_LIMIT + 1)
                .map(ScheduleMapper::toDomain)
        } else {
            schedules.listInRange(interval).asSequence()
                .filter { it.seriesId == null && (keyword == null || it.title.contains(keyword, ignoreCase = true)) }
                .filter { it.startAt.atZone(context.zoneId).toLocalTime() == exactStart }
                .take(AI_RESULT_LIMIT + 1).toList()
        }
        val shown = rows.take(AI_RESULT_LIMIT)
        val cardRows = shown.map { event ->
            val start = event.startAt.atZone(context.zoneId).toLocalDateTime()
            val end = event.endAt.atZone(context.zoneId).toLocalDateTime()
            AiResultRow(event.id.value, fingerprint(event), event.title.take(120),
                "${start.toString().replace('T', ' ')} 至 ${end.toString().replace('T', ' ')}")
        }
        val items = shown.zip(cardRows).mapIndexed { index, (event, row) ->
            JSONObject().put("ref", context.reference(
                AiObjectDomain.SCHEDULE, row, rows.size == 1,
            ))
                .put("ordinal", index + 1).put("title", row.title)
                .put("start", event.startAt.atZone(context.zoneId).toLocalDateTime().toString())
                .put("end", event.endAt.atZone(context.zoneId).toLocalDateTime().toString())
        }
        return matches(items, AiResultCard(AiObjectDomain.SCHEDULE, cardRows, rows.size > AI_RESULT_LIMIT))
    }

    private fun matches(items: List<JSONObject>, card: AiResultCard) = AiToolAnswer.Data(
        JSONObject().put("matches", JSONArray(items)).put("truncated", card.truncated).toString(), card,
    )

    private suspend fun queryFreeSlots(args: JSONObject, context: AiToolContext): AiToolAnswer.Data {
        val dates = scheduleRange(args, context) ?: throw BusinessInput("请提供要查找空档的日期范围。")
        val (startTime, endTime) = args.dailyReadBounds()
        val busy = schedules.listInRange(dates.instants(context.zoneId))
        val slots = sequence {
            for (day in dates.dates()) {
                val windowStart = startTime?.let { context.instantAt(day, it) } ?: day.atStartOfDay(context.zoneId).toInstant()
                val windowEnd = endTime?.let { context.instantAt(day, it) } ?: day.plusDays(1).atStartOfDay(context.zoneId).toInstant()
                var cursor = maxOf(windowStart, context.now)
                if (cursor >= windowEnd) continue
                for (event in busy) {
                    if (event.endAt <= cursor || event.startAt >= windowEnd) continue
                    if (event.startAt > cursor) yield(cursor to event.startAt)
                    cursor = maxOf(cursor, event.endAt)
                    if (cursor >= windowEnd) break
                }
                if (cursor < windowEnd) yield(cursor to windowEnd)
            }
        }.take(AI_RESULT_LIMIT + 1).toList()
        fun local(instant: Instant) = instant.atZone(context.zoneId).toOffsetDateTime().toString()
        return AiToolAnswer.Data(JSONObject()
            .put("start_date", dates.startInclusive.toString()).put("end_date", dates.endInclusive.toString())
            .put("daily_start", startTime?.toString() ?: "00:00").put("daily_end", endTime?.toString() ?: "24:00")
            .put("slots", JSONArray(slots.take(AI_RESULT_LIMIT).map { (start, end) ->
                JSONObject().put("start", local(start)).put("end", local(end)).put("minutes", Duration.between(start, end).toMinutes())
            })).put("truncated", slots.size > AI_RESULT_LIMIT).toString())
    }

    private suspend fun queryStats(args: JSONObject, context: AiToolContext): AiToolAnswer.Data {
        val dates = args.statisticsRange(context.today())
        val (inputs, completions) = database.withTransaction {
            val start = dates.startInclusive.toString()
            val end = dates.endInclusive.toString()
            val taskDao = database.taskDao()
            val counts = ClosedOutcome.entries.associateWith { taskDao.countClosedForAi(it.name, start, end) }
            (logs.observeInRange(dates.instants(context.zoneId)).first() to categories.observeAll().first()) to counts
        }
        val (rows, categoryRows) = inputs
        val stats = TimeStats.computeRange(rows, categoryRows, dates, context.zoneId, context.now)
        val categoryNames = categoryRows.associate { it.id to it.name }
        val aggregates = stats.categories.take(AI_RESULT_LIMIT).mapIndexed { index, category ->
            JSONObject().put("group", index + 1).put("seconds", category.duration.seconds)
                .put("count", category.logCount)
                .put("category", categoryNames[category.categoryId]?.take(120) ?: JSONObject.NULL)
        }
        return AiToolAnswer.Data(JSONObject()
            .put("start_date", dates.startInclusive.toString()).put("end_date", dates.endInclusive.toString())
            .put("accumulated_seconds", stats.totalAccumulated.seconds).put("covered_seconds", stats.dedupCovered.seconds)
            .put("duplicate_seconds", stats.duplicateDuration.seconds).put("untracked_seconds", stats.untracked.seconds)
            .put("denominator_seconds", stats.denominator.seconds)
            .put("completed_count", completions.getValue(ClosedOutcome.COMPLETED))
            .put("abandoned_count", completions.getValue(ClosedOutcome.ABANDONED))
            .put("categories", JSONArray(aggregates)).put("categories_truncated", stats.categories.size > AI_RESULT_LIMIT).toString())
    }

    private fun keyword(args: JSONObject): String? = args.text("keyword")?.trim()?.also {
        requireBusiness(it.length in 1..100, "请给出 1 至 100 字的标题关键词。")
    }

    private fun range(args: JSONObject): LocalDateRange? {
        val start = args.localDate("start_date")
        val end = args.localDate("end_date")
        requireBusiness(start != null || end == null, "请同时提供范围的开始日期。")
        if (start == null) return null
        val last = end ?: start
        requireBusiness(last >= start && last.toEpochDay() - start.toEpochDay() < 31,
            "请选择按顺序排列且最多 31 天的范围。")
        return LocalDateRange(start, last)
    }

    private fun scheduleRange(args: JSONObject, context: AiToolContext): LocalDateRange? {
        val key = args.text("period") ?: return range(args)
        val selected = AiDatePeriod.entries.firstOrNull { it.key == key }
            ?: throw BusinessInput("请选择有效的日程查询周期。")
        val today = context.today()
        val monday = today.with(previousOrSame(DayOfWeek.MONDAY))
        fun day(offset: Long) = today.plusDays(offset).let { LocalDateRange(it, it) }
        val dates = when (selected) {
            AiDatePeriod.TODAY -> day(0)
            AiDatePeriod.YESTERDAY -> day(-1)
            AiDatePeriod.TOMORROW -> day(1)
            AiDatePeriod.DAY_AFTER_TOMORROW -> day(2)
            AiDatePeriod.LAST_7_DAYS -> LocalDateRange(today.minusDays(6), today)
            AiDatePeriod.LAST_WEEK -> LocalDateRange(monday.minusDays(7), monday.minusDays(1))
            AiDatePeriod.THIS_WEEK -> LocalDateRange(monday, monday.plusDays(6))
            AiDatePeriod.NEXT_WEEK -> LocalDateRange(monday.plusDays(7), monday.plusDays(13))
        }
        val start = args.localDate("start_date")
        val end = args.localDate("end_date")
        requireBusiness((start == null || start == dates.startInclusive) && (end == null || end == dates.endInclusive),
            "日期周期与起止日期不一致，请明确查询范围。")
        return dates
    }

    private fun LocalDateRange.instants(zone: ZoneId) = TimeRange(
        startInclusive.atStartOfDay(zone).toInstant(), endInclusive.plusDays(1).atStartOfDay(zone).toInstant(),
    )

    // 由卡片快照复算引用，因此不需要在结果卡格式里额外保存数据库标识或引用。
    private fun opaqueReference(domain: AiObjectDomain, row: AiResultRow): String =
        UUID.nameUUIDFromBytes("${domain.name}:${row.id}:${row.fingerprint}".toByteArray(Charsets.UTF_8)).toString()

    private fun AiToolContext.reference(domain: AiObjectDomain, row: AiResultRow, unique: Boolean): String {
        val key = opaqueReference(domain, row)
        val stamp = if (unique) row.fingerprint else "ambiguous:${row.fingerprint}"
        requireBusiness(key in references || references.size < 256, "请缩小本轮业务查询范围。")
        references[key] = AiRecordReference(domain, row.id, stamp)
        return key
    }

    private suspend fun propose(name: String, args: JSONObject, context: AiToolContext): AiToolAnswer.Proposed {
        val domain = if (name.endsWith("_task")) AiObjectDomain.TASK else AiObjectDomain.SCHEDULE
        val action = AiWriteAction.valueOf(name.substringBefore('_').uppercase())
        val reference = if (action == AiWriteAction.CREATE) null else context.resolveTarget(domain, args)
        val shift = if (action == AiWriteAction.UPDATE) args.relativeShiftMinutes() else null
        val editor = AiBusinessEditor(tasks, schedules, TaskCommands(tasks, projects, clock, context.zoneId), ScheduleCommands(schedules, clock, context.zoneId))
        val prepared = when (domain) {
            AiObjectDomain.TASK -> editor.prepareTask(action, args, reference, context, shift)
            AiObjectDomain.SCHEDULE -> editor.prepareSchedule(action, args, reference, context, shift)
        }
        val operation = AiWriteOperation(
            AiPermission(domain, action), prepared.preview, prepared.payload.put("zone", context.zoneId.id).toString(),
            requiresExplicitConfirmation = prepared.requiresExplicitConfirmation,
        )
        return AiToolAnswer.Proposed(AiWritePlan(context.requestId, listOf(operation)))
    }

    private fun AiToolContext.resolveTarget(domain: AiObjectDomain, args: JSONObject): AiRecordReference {
        val question = "请先查询并明确唯一的操作目标。"
        val ordinal = args.checkedInteger("target_ordinal", 1..AI_RESULT_LIMIT, "请输入结果卡中显示的序号。")
        val ref = args.text("ref")
        requireBusiness(ordinal != null || ref != null, question)
        val card = priorCard?.takeIf { it.domain == domain }
        fun cardRow(row: AiResultRow): AiRecordReference {
            requireBusiness(card?.rows?.count { it.id == row.id } == 1, question)
            return AiRecordReference(domain, row.id, row.fingerprint)
        }
        if (ordinal != null) {
            val row = card?.rows?.getOrNull(ordinal - 1)
                ?: throw BusinessInput("结果卡没有这个序号，请重新查询并指定目标。", invalidatesDraft = true)
            val target = cardRow(row)
            if (ref != null) {
                requireBusiness(ref == opaqueReference(domain, row) || references[ref] == target,
                    "查询引用与结果卡序号不一致，请重新指定目标。")
            }
            return target
        }
        val registered = references[ref]
        if (registered != null) {
            requireBusiness(registered.domain == domain && !registered.fingerprint.startsWith("ambiguous:"), question)
            return registered
        }
        val row = card?.takeUnless { it.truncated }?.rows?.singleOrNull()?.takeIf { opaqueReference(domain, it) == ref }
            ?: throw BusinessInput(question, invalidatesDraft = true)
        return cardRow(row)
    }

    override suspend fun prepareBatch(plan: AiWritePlan): AiWritePlan {
        val ranges = plan.operations.map { operation ->
            if (operation.permission.domain != AiObjectDomain.SCHEDULE || operation.permission.action == AiWriteAction.DELETE) {
                null
            } else {
                val data = JSONObject(operation.payload)
                TimeRange(Instant.parse(data.getString("start")), Instant.parse(data.getString("end")))
            }
        }
        return plan.copy(operations = plan.operations.mapIndexed { index, operation ->
            val range = ranges[index] ?: return@mapIndexed operation
            val overlapping = ranges.indices.filter { other ->
                val candidate = ranges[other]
                other != index && candidate != null && candidate.startInclusive < range.endExclusive &&
                    range.startInclusive < candidate.endExclusive
            }
            if (overlapping.isEmpty()) return@mapIndexed operation
            val numbers = overlapping.joinToString("、") { (it + 1).toString() }
            val batchConflict = "时段与本批次第 $numbers 项日程重叠。"
            operation.copy(
                preview = operation.preview.copy(conflict = (operation.preview.conflict.orEmpty().lines().filter(String::isNotEmpty) + batchConflict)
                    .distinct().joinToString("\n")),
                requiresExplicitConfirmation = true,
            )
        })
    }

    override suspend fun savePlan(plan: AiWritePlan) = database.withTransaction {
        require(plan.operations.isNotEmpty())
        val distinctOperations = plan.operations.map { it.permission to it.payload }.toSet()
        require(distinctOperations.size == plan.operations.size) { "计划包含重复操作" }
        val messageId = plan.requestId.value
        check(dao.hasAssistantMessage(messageId)) { "计划必须属于已有助手消息" }
        val row = AiWritePlanEntity(messageId, encode(plan))
        dao.insertPlan(row)
        check(dao.plan(messageId) == row) { "已有不同的确认计划" }
    }

    override suspend fun execute(plan: AiWritePlan, index: Int): AiWriteReceipt = database.withTransaction {
        val operation = plan.operations.getOrNull(index) ?: return@withTransaction AiWriteReceipt(index, false, "找不到该项操作。")
        val messageId = plan.requestId.value
        if (dao.plan(messageId)?.payload != encode(plan)) {
            return@withTransaction AiWriteReceipt(index, false, "确认计划无效或已清除，请重新发起请求。")
        }
        val operationId = "$messageId:$index"
        dao.receipt(operationId)?.let { return@withTransaction it.toDomain() }
        val payload = JSONObject(operation.payload)
        val zone = ZoneId.of(payload.getString("zone"))
        val editor = AiBusinessEditor(tasks, schedules, TaskCommands(tasks, projects, clock, zone), ScheduleCommands(schedules, clock, zone))
        val result = try {
            val scheduleResult = if (operation.permission.domain == AiObjectDomain.SCHEDULE) {
                val completedMutations = dao.receipts(messageId).filter { it.saved }
                    .sortedBy { it.operationIndex }.mapNotNull { it.scheduleReceipt()?.second }
                editor.writeSchedule(operation.permission.action, payload, completedMutations)
            } else null
            val title = scheduleResult?.title ?: editor.writeTask(operation.permission.action, payload)
            val message = "已${operation.permission.action.label}${operation.permission.domain.label}「${title.take(120)}」。"
            AiWriteReceiptEntity(operationId, messageId, index, true,
                scheduleResult?.let { message.withScheduleMutation(it.mutation) } ?: message)
        } catch (error: BusinessInput) {
            // BusinessInput 只在业务写入前抛出；写入后的回读不一致必须回滚整个事务。
            AiWriteReceiptEntity(operationId, messageId, index, false, error.question)
        }
        dao.insertReceipt(result)
        checkNotNull(dao.receipt(operationId)).also { check(it == result) }.toDomain()
    }

    override suspend fun recover(requestId: AiMessageId): List<AiWriteReceipt> = dao.receipts(requestId.value).map { it.toDomain() }

    override suspend fun exemptions(): Set<AiPermission> = dao.exemptions().mapNotNull { row ->
        AiPermission.all.firstOrNull { it.domain.name == row.domain && it.action.name == row.action }
    }.toSet()

    override suspend fun setExemptions(permissions: Set<AiPermission>, exempt: Boolean) = database.withTransaction {
        if (exempt) dao.exempt(permissions.map { AiWriteExemptionEntity(it.domain.name, it.action.name) })
        else permissions.forEach { dao.revoke(it.domain.name, it.action.name) }
    }

    // 回执与写入同事务保存。重新打开数据库后仍能辨认已执行的批次操作。
    private fun String.withScheduleMutation(mutation: ScheduleMutation): String = SCHEDULE_RECEIPT_PREFIX + JSONObject()
        .put("message", this).put("id", mutation.id)
        .put("before", mutation.before ?: JSONObject.NULL).put("after", mutation.after ?: JSONObject.NULL)
        .toString()

    private fun AiWriteReceiptEntity.scheduleReceipt(): Pair<String, ScheduleMutation>? {
        if (!message.startsWith(SCHEDULE_RECEIPT_PREFIX)) return null
        val value = JSONObject(message.removePrefix(SCHEDULE_RECEIPT_PREFIX))
        return value.getString("message") to ScheduleMutation(value.getLong("id"), value.text("before"), value.text("after"))
    }

    private fun AiWriteReceiptEntity.toDomain() = AiWriteReceipt(operationIndex, saved, scheduleReceipt()?.first ?: message)

    private fun encode(plan: AiWritePlan): String = JSONArray(plan.operations.map { operation ->
        JSONObject().put("domain", operation.permission.domain.name).put("action", operation.permission.action.name)
            .put("title", operation.preview.title).put("detail", operation.preview.detail)
            .put("conflict", operation.preview.conflict ?: JSONObject.NULL)
            .put("explicit", operation.requiresExplicitConfirmation).put("payload", operation.payload)
    }).toString()

}

private const val SCHEDULE_RECEIPT_PREFIX = "schedule-receipt-v1:"

internal fun fingerprint(value: Any): String {
    val fields = when (value) {
        is Task -> listOf(value.id.value, value.title, value.detail, value.projectId?.value, value.position,
            value.positionBeforeClose, value.priority, value.dueDate, value.dueTime, value.closedOutcome,
            value.closedAt, value.closedOn, value.createdAt, value.updatedAt, value.manualOrder)
        is ScheduleEvent -> listOf(value.id.value, value.title, value.note, value.startAt, value.endAt, value.source,
            value.tagId?.value, value.seriesId, value.originalStartAt, value.createdAt, value.updatedAt, value.colorIndex)
        is ScheduleTag -> listOf(value.id.value, value.name, value.systemKey, value.sortOrder)
        is List<*> -> value.map { fingerprint(checkNotNull(it)) }
        else -> error("未定义业务记录快照格式")
    }
    val encoded = fields.joinToString("") { field -> field?.toString()?.let { "${it.length}:$it" } ?: "-:" }
    return MessageDigest.getInstance("SHA-256").digest(encoded.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
}
