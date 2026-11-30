package io.github.mazilin.nautile.data.ai

import io.github.mazilin.nautile.domain.ai.AiRecordReference
import io.github.mazilin.nautile.domain.ai.AiToolContext
import io.github.mazilin.nautile.domain.ai.AiWriteAction
import io.github.mazilin.nautile.domain.ai.AiWritePreview
import io.github.mazilin.nautile.domain.model.GtdPosition
import io.github.mazilin.nautile.domain.model.Priority
import io.github.mazilin.nautile.domain.model.ScheduleEvent
import io.github.mazilin.nautile.domain.model.ScheduleId
import io.github.mazilin.nautile.domain.model.ScheduleSource
import io.github.mazilin.nautile.domain.model.ScheduleTagId
import io.github.mazilin.nautile.domain.model.Task
import io.github.mazilin.nautile.domain.model.TaskId
import io.github.mazilin.nautile.domain.model.TimeRange
import io.github.mazilin.nautile.domain.repository.ScheduleRepository
import io.github.mazilin.nautile.domain.repository.TaskRepository
import io.github.mazilin.nautile.domain.usecase.ScheduleCommandResult
import io.github.mazilin.nautile.domain.usecase.ScheduleCommands
import io.github.mazilin.nautile.domain.usecase.ScheduleFieldUpdate
import io.github.mazilin.nautile.domain.usecase.TaskCommandError
import io.github.mazilin.nautile.domain.usecase.TaskCommandResult
import io.github.mazilin.nautile.domain.usecase.TaskCommands
import io.github.mazilin.nautile.domain.usecase.TaskFieldUpdate
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import org.json.JSONObject

internal data class PreparedWrite(
    val preview: AiWritePreview,
    val payload: JSONObject,
    val requiresExplicitConfirmation: Boolean = false,
)

internal data class ScheduleWriteResult(val title: String, val mutation: ScheduleMutation)
internal data class ScheduleMutation(val id: Long, val before: String?, val after: String?)

/** 用可信记录构建本地预览。执行时重新读取目标、标签与冲突集合。 */
internal class AiBusinessEditor(
    private val tasks: TaskRepository,
    private val schedules: ScheduleRepository,
    private val taskCommands: TaskCommands,
    private val scheduleCommands: ScheduleCommands,
) {
    suspend fun prepareTask(action: AiWriteAction, args: JSONObject, ref: AiRecordReference?, context: AiToolContext, shiftMinutes: Int?): PreparedWrite {
        val current = ref?.let { readTask(it.id, it.fingerprint) }
        val data = JSONObject()
        current?.let { data.target(it.id.value, fingerprint(it)).put("target_title", it.title) }
        if (action == AiWriteAction.UPDATE) {
            requireBusiness(args.keys().asSequence().any { it !in setOf("ref", "target_ordinal") }, "请说明要修改的待办字段。")
        }
        val transition = args.text("transition")
        if (transition != null) {
            requireBusiness(transition in listOf("complete", "abandon", "reopen") && shiftMinutes == null &&
                args.keys().asSequence().all { it in setOf("ref", "target_ordinal", "transition") }, "请单独说明要完成、放弃还是恢复这条待办。")
            val task = checkNotNull(current)
            val invalid = if (transition == "reopen") taskCommands.validateReopen(task) else taskCommands.validateClose(task)
            invalid?.let { throw BusinessInput(taskError(it)) }
            data.put("transition", transition)
            val verb = when (transition) { "complete" -> "完成"; "abandon" -> "放弃"; else -> "恢复" }
            return PreparedWrite(AiWritePreview("修改待办 · ${task.title}", "${verb}这条待办。"), data)
        }
        if (action == AiWriteAction.DELETE) {
            val task = checkNotNull(current)
            return PreparedWrite(AiWritePreview("删除待办 · ${task.title}", taskInfo(task.title, task.detail, task.priority, task.dueDate, task.dueTime)), data)
        }
        val title = if (args.has("title")) args.requiredText("title", "请提供待办标题。").trim() else current?.title
        requireBusiness(!title.isNullOrBlank(), "请提供待办标题。")
        val detail = if (args.has("detail")) args.text("detail")?.takeIf(String::isNotBlank) else current?.detail
        val priority = args.text("priority")?.let { input ->
            Priority.entries.firstOrNull { it.name.equals(input, ignoreCase = true) } ?: throw BusinessInput("请提供有效的待办优先级。")
        } ?: current?.priority ?: Priority.NONE
        val changeDue = shiftMinutes != null || args.has("due_date") || args.has("due_time")
        val (date, time) = if (shiftMinutes != null) {
            requireBusiness(!args.has("due_date") && !args.has("due_time"), "请只指定相对移动或新的截止日期与时刻。")
            val dueDate = current?.dueDate ?: throw BusinessInput("这条待办没有截止日期，请提供新的截止日期与时刻。")
            val dueTime = current?.dueTime ?: throw BusinessInput("这条待办没有截止时刻，请提供新的截止时刻。")
            val shifted = context.instantAt(dueDate, dueTime).plusSeconds(shiftMinutes * 60L).atZone(context.zoneId)
            // 待办只保存本地日期和时间，重叠时段无法保留偏移量。
            context.instantAt(shifted.toLocalDate(), shifted.toLocalTime())
            shifted.toLocalDate() to shifted.toLocalTime()
        } else {
            val date = if (args.has("due_date")) args.localDate("due_date") else current?.dueDate
            val time = when {
                args.has("due_time") -> args.localTime("due_time")
                args.has("due_date") && date == null -> null
                else -> current?.dueTime
            }
            date to time
        }
        if (action == AiWriteAction.CREATE || changeDue) {
            requireBusiness(time == null || date != null, "请明确待办截止时刻对应的日期。")
        }
        val proposedTitle = checkNotNull(title)
        if (action == AiWriteAction.CREATE) {
            taskCommands.validateCreate(proposedTitle, GtdPosition.INBOX, null)?.let { throw BusinessInput(taskError(it)) }
        }
        if (action == AiWriteAction.UPDATE) {
            requireBusiness(shiftMinutes != null || args.keys().asSequence().any { it in setOf("title", "detail", "priority", "due_date", "due_time") },
                "请说明要修改的待办字段。")
        }
        data.put("title", proposedTitle).nullable("detail", detail).put("priority", priority.name)
            .nullable("date", date?.toString()).nullable("time", time?.toString())
            .put("change_due", changeDue)
        if (current != null) acceptTaskPreview(taskCommands.prepareFields(current, taskFields(data)))
        val before = current?.let { "原值\n${taskInfo(it.title, it.detail, it.priority, it.dueDate, it.dueTime)}\n新值\n" }.orEmpty()
        return PreparedWrite(
            AiWritePreview("${action.label}待办 · $proposedTitle", before + taskInfo(proposedTitle, detail, priority, date, time)),
            data,
        )
    }

    suspend fun writeTask(action: AiWriteAction, data: JSONObject): String {
        val target = if (action == AiWriteAction.CREATE) null else readTask(data.getLong("id"), data.getString("stamp"))
        val result = when (action) {
            AiWriteAction.CREATE -> taskCommands.create(
                title = data.getString("title"), position = GtdPosition.INBOX, detail = data.text("detail"),
                priority = Priority.valueOf(data.getString("priority")), dueDate = data.localDate("date"), dueTime = data.localTime("time"),
            )
            AiWriteAction.DELETE -> taskCommands.delete(checkNotNull(target).id)
            AiWriteAction.UPDATE -> {
                val id = checkNotNull(target).id
                when (data.text("transition")) {
                    "complete" -> taskCommands.complete(id)
                    "abandon" -> taskCommands.abandon(id)
                    "reopen" -> taskCommands.reopen(id)
                    else -> taskCommands.updateFields(id, taskFields(data))
                }
            }
        }
        return when (result) {
            is TaskCommandResult.Success -> {
                val saved = checkNotNull(tasks.get(result.task.id))
                check(saved == result.task.copy(createdAt = result.task.createdAt.dbPrecision(),
                    updatedAt = result.task.updatedAt.dbPrecision(), closedAt = result.task.closedAt?.dbPrecision()))
                saved.title
            }
            TaskCommandResult.Deleted -> checkNotNull(target).let {
                check(tasks.get(it.id) == null)
                it.title
            }
            else -> throw BusinessInput(taskError(result))
        }
    }

    private suspend fun readTask(id: Long, stamp: String): Task = tasks.get(TaskId(id))
        ?.takeIf { fingerprint(it) == stamp } ?: throw BusinessInput(
            "待办已变化或已删除，请重新查询并确认。", invalidatesDraft = true,
        )

    private fun acceptTaskPreview(result: TaskCommandResult) {
        if (result !is TaskCommandResult.Success) throw BusinessInput(taskError(result))
    }

    private fun taskError(result: TaskCommandResult): String = when (result) {
        is TaskCommandResult.NeedsProjectReopen -> "该待办所属项目已结束，请先在项目页面恢复项目。"
        is TaskCommandResult.NotFound -> "找不到这条待办，请重新查询。"
        is TaskCommandResult.Invalid -> when (result.error) {
            TaskCommandError.BLANK_TITLE -> "请提供待办标题。"
            TaskCommandError.ALREADY_CLOSED -> "这条待办已经结束。"
            TaskCommandError.NOT_CLOSED -> "这条待办仍处于未结束状态。"
            TaskCommandError.PROJECT_NOT_FOUND -> "找不到这条待办所属项目。"
            TaskCommandError.TARGET_ENDED -> "请通过完成或放弃来结束待办。"
        }
        else -> error("预期为待办命令失败结果")
    }

    private fun taskFields(data: JSONObject): List<TaskFieldUpdate> = buildList {
        add(TaskFieldUpdate.Title(data.getString("title")))
        add(TaskFieldUpdate.Detail(data.text("detail")))
        add(TaskFieldUpdate.Priority(Priority.valueOf(data.getString("priority"))))
        if (data.getBoolean("change_due")) add(TaskFieldUpdate.DueDateTime(data.localDate("date"), data.localTime("time")))
    }

    private fun taskInfo(title: String, detail: String?, priority: Priority, date: LocalDate?, time: LocalTime?) =
        listOf("标题 $title", "详情 ${detail ?: "无"}", "优先级 ${priority.label()}",
            "截止 ${listOfNotNull(date, time).joinToString(" ").ifEmpty { "无" }}").joinToString("\n")

    private fun Priority.label(): String = when (this) {
        Priority.HIGH -> "高"
        Priority.MEDIUM -> "中"
        Priority.LOW -> "低"
        Priority.NONE -> "无"
    }

    suspend fun prepareSchedule(action: AiWriteAction, args: JSONObject, ref: AiRecordReference?, context: AiToolContext, shiftMinutes: Int?): PreparedWrite {
        val current = ref?.let { readSchedule(it.id, it.fingerprint) }
        val data = JSONObject()
        current?.let { data.target(it.id.value, fingerprint(it)).put("target_title", it.title) }
        if (action == AiWriteAction.DELETE) {
            val event = checkNotNull(current)
            val tag = event.tagId?.let { schedules.getTag(it)?.name }
            return PreparedWrite(AiWritePreview("删除日程 · ${event.title}", scheduleInfo(event.title, event.note, event.startAt, event.endAt, tag, context.zoneId)), data)
        }
        if (action == AiWriteAction.UPDATE) {
            requireBusiness(shiftMinutes != null || args.keys().asSequence().any {
                it in setOf("title", "note", "tag", "start_date", "start_time", "end_date", "end_time", "duration_minutes")
            }, "请说明要修改的日程字段。")
        }
        val title = if (args.has("title")) args.requiredText("title", "请提供日程标题。").trim() else current?.title
        val eventTitle = title ?: throw BusinessInput("请提供日程标题。")
        val note = if (args.has("note")) args.text("note")?.takeIf(String::isNotBlank) else current?.note
        val needsTimeSelection = args.needsTimeSelection()
        val (start, end) = if (shiftMinutes != null) {
            requireBusiness(listOf("start_date", "start_time", "end_date", "end_time", "duration_minutes").none(args::has),
                "请只指定相对移动或新的日程起止时间。")
            val event = checkNotNull(current)
            val seconds = shiftMinutes * 60L
            event.startAt.plusSeconds(seconds) to event.endAt.plusSeconds(seconds)
        } else {
            val start = endpoint(args, context, "start", current?.startAt, null)
            val previousEnd = current?.endAt
            val moveSameDay = args.has("start_date") && current?.let {
                it.startAt.atZone(context.zoneId).toLocalDate() == it.endAt.atZone(context.zoneId).toLocalDate()
            } == true
            val duration = args.checkedInteger("duration_minutes", 1..MAX_DURATION_MINUTES, "请提供有效的日程时长。", allowString = true)
            val end = if (duration != null) {
                requireBusiness(!args.has("end_time") && !args.has("end_date"), "请只提供结束时刻或时长中的一种。")
                start.plusSeconds(duration * 60L)
            } else endpoint(args, context, "end", previousEnd, if (current == null || moveSameDay) start else null)
            start to end
        }
        val tag = if (args.has("tag")) {
            args.text("tag")?.trim()?.let { name ->
                requireBusiness(name.isNotEmpty(), "请提供明确的日程标签全名。")
                schedules.listTags().singleOrNull { it.name.equals(name, ignoreCase = true) }
                    ?: throw BusinessInput("找不到唯一匹配的日程标签。")
            }
        } else current?.tagId?.let { schedules.getTag(it) }
        requireBusiness(scheduleCommands.validate(eventTitle, start, end, tag?.id) == null, "请提供有效标题和起止时间，结束须晚于开始。")
        val checkConflicts = current == null || start != current.startAt || end != current.endAt
        val overlaps = if (checkConflicts) conflicts(start, end, current?.id) else emptyList()
        val conflict = if (overlaps.isEmpty()) null else buildString {
            append("该时段与 ${overlaps.size} 条日程重叠，是否仍要${action.label}？")
            overlaps.take(3).forEach { append("\n${it.title} · ${format(it.startAt, context.zoneId)} 至 ${format(it.endAt, context.zoneId)}") }
        }
        data.put("title", eventTitle).nullable("note", note).put("start", start.toString()).put("end", end.toString())
            .nullable("tag_id", tag?.id?.value).nullable("tag_stamp", tag?.let(::fingerprint))
            .put("check_conflicts", checkConflicts).put("overlaps", fingerprint(overlaps))
            .put("overlap_rows", JSONObject(overlaps.associate { it.id.value.toString() to fingerprint(it) }))
        val before = current?.let {
            val oldTag = it.tagId?.let { id -> schedules.getTag(id)?.name }
            "原值\n${scheduleInfo(it.title, it.note, it.startAt, it.endAt, oldTag, context.zoneId)}\n新值\n"
        }.orEmpty()
        return PreparedWrite(
            AiWritePreview("${action.label}日程 · $eventTitle", before + scheduleInfo(eventTitle, note, start, end, tag?.name, context.zoneId), conflict),
            data,
            requiresExplicitConfirmation = needsTimeSelection || overlaps.isNotEmpty(),
        )
    }

    suspend fun writeSchedule(
        action: AiWriteAction,
        data: JSONObject,
        completedMutations: List<ScheduleMutation>,
    ): ScheduleWriteResult {
        val target = if (action == AiWriteAction.CREATE) null else readSchedule(data.getLong("id"), data.getString("stamp"))
        val result = if (action == AiWriteAction.DELETE) {
            scheduleCommands.delete(checkNotNull(target).id)
        } else {
            val start = Instant.parse(data.getString("start"))
            val end = Instant.parse(data.getString("end"))
            val tagId = if (data.isNull("tag_id")) null else ScheduleTagId(data.getLong("tag_id"))
            if (tagId != null) {
                val tag = schedules.getTag(tagId)
                requireBusiness(tag != null && fingerprint(tag) == data.getString("tag_stamp"), "日程标签已变化，请重新确认。")
            }
            if (data.getBoolean("check_conflicts")) {
                checkConflicts(data, conflicts(start, end, target?.id), completedMutations)
            }
            val title = data.getString("title")
            val note = data.text("note")
            if (target == null) scheduleCommands.create(title, note, start, end, tagId, ScheduleSource.AI)
            else scheduleCommands.updateFields(target.id, listOf(
                ScheduleFieldUpdate.Title(title), ScheduleFieldUpdate.Note(note), ScheduleFieldUpdate.Range(start, end), ScheduleFieldUpdate.Tag(tagId),
            ))
        }
        return when (result) {
            is ScheduleCommandResult.Success -> {
                val event = result.event
                val saved = checkNotNull(schedules.get(event.id))
                check(saved == event.copy(startAt = event.startAt.dbPrecision(), endAt = event.endAt.dbPrecision(),
                    createdAt = event.createdAt.dbPrecision(), updatedAt = event.updatedAt.dbPrecision()))
                ScheduleWriteResult(event.title, ScheduleMutation(event.id.value, target?.let(::fingerprint), fingerprint(saved)))
            }
            is ScheduleCommandResult.Deleted -> {
                check(schedules.get(result.id) == null)
                val deleted = checkNotNull(target)
                ScheduleWriteResult(deleted.title, ScheduleMutation(deleted.id.value, fingerprint(deleted), null))
            }
            is ScheduleCommandResult.Invalid -> throw BusinessInput("日程字段已无效，请重新确认。")
            is ScheduleCommandResult.NotFound -> throw BusinessInput("找不到这条日程，请重新查询。")
        }
    }

    private suspend fun checkConflicts(
        data: JSONObject,
        overlaps: List<ScheduleEvent>,
        completedMutations: List<ScheduleMutation>,
    ) {
        val question = "时段冲突已变化，请重新查看并确认。"
        val preview = data.optJSONObject("overlap_rows")
        if (preview == null) {
            requireBusiness(fingerprint(overlaps) == data.getString("overlaps"), question)
            return
        }
        val expected = preview.keys().asSequence().associateWith { preview.getString(it) }.toMutableMap()
        val actual = overlaps.associate { it.id.value.toString() to fingerprint(it) }.toMutableMap()
        for (mutation in completedMutations) {
            val key = mutation.id.toString()
            if (key !in expected && key !in actual) continue
            requireBusiness(expected[key] == null || expected[key] == mutation.before, question)
            val current = schedules.get(ScheduleId(mutation.id))
            requireBusiness(current?.let(::fingerprint) == mutation.after, question)
            expected.remove(key)
            actual.remove(key)
        }
        requireBusiness(actual == expected, question)
    }

    private suspend fun readSchedule(id: Long, stamp: String): ScheduleEvent = schedules.get(ScheduleId(id))
        ?.takeIf { it.seriesId == null && fingerprint(it) == stamp } ?: throw BusinessInput(
            "日程已变化或已删除，请重新查询并确认。", invalidatesDraft = true,
        )

    private suspend fun conflicts(start: Instant, end: Instant, except: ScheduleId?): List<ScheduleEvent> =
        schedules.listInRange(TimeRange(start, end)).filter { it.id != except }

    private fun endpoint(args: JSONObject, context: AiToolContext, prefix: String, existing: Instant?, inheritDate: Instant?): Instant {
        val newDate = args.localDate("${prefix}_date")
        val newTime = args.localTime("${prefix}_time")
        if (newDate == null && newTime == null && inheritDate == null && existing != null) return existing
        val date = newDate ?: (inheritDate ?: existing)?.atZone(context.zoneId)?.toLocalDate()
            ?: throw BusinessInput("请明确日程的开始日期与时刻。")
        val time = newTime ?: existing?.atZone(context.zoneId)?.toLocalTime()
            ?: throw BusinessInput("请明确日程的开始与结束时刻。")
        return context.instantAt(date, time)
    }

    private fun scheduleInfo(title: String, note: String?, start: Instant, end: Instant, tag: String?, zone: ZoneId) =
        listOf("标题 $title", "时段 ${format(start, zone)} 至 ${format(end, zone)}", "标签 ${tag ?: "无"}", "备注 ${note ?: "无"}").joinToString("\n")

    private fun format(instant: Instant, zone: ZoneId) = instant.atZone(zone).toLocalDateTime().toString().replace('T', ' ')
    private fun Instant.dbPrecision(): Instant = Instant.ofEpochMilli(toEpochMilli())
    private fun JSONObject.target(id: Long, stamp: String) = put("id", id).put("stamp", stamp)
    private fun JSONObject.nullable(key: String, value: Any?) = put(key, value ?: JSONObject.NULL)
}
