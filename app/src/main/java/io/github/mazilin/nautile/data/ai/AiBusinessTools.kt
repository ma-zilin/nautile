package io.github.mazilin.nautile.data.ai

import io.github.mazilin.nautile.domain.ai.AiToolContext
import io.github.mazilin.nautile.domain.model.AiToolDefinition
import io.github.mazilin.nautile.domain.model.LocalDateRange
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import org.json.JSONArray
import org.json.JSONObject

internal class BusinessInput(
    val question: String,
    val invalidatesDraft: Boolean = false,
) : IllegalArgumentException(question)

internal fun requireBusiness(condition: Boolean, question: String) {
    if (!condition) throw BusinessInput(question)
}

internal fun JSONObject.text(key: String): String? {
    if (!has(key) || isNull(key)) return null
    val value = opt(key)
    requireBusiness(value is String && value.length <= 4000, "请提供有效的文字参数。")
    return value as String
}

internal fun JSONObject.requiredText(key: String, question: String): String =
    text(key)?.takeIf { it.isNotBlank() } ?: throw BusinessInput(question)

internal fun JSONObject.localDate(key: String): LocalDate? = text(key)?.let(LocalDate::parse)
internal fun JSONObject.localTime(key: String): LocalTime? = text(key)?.let(LocalTime::parse)

internal fun AiToolContext.today(): LocalDate = now.atZone(zoneId).toLocalDate()

internal fun AiToolContext.instantAt(date: LocalDate, time: LocalTime): Instant {
    val local = date.atTime(time)
    val offsets = zoneId.rules.getValidOffsets(local)
    requireBusiness(offsets.size == 1, "该时刻遇到时区切换，请换一个无歧义的时刻。")
    return local.toInstant(offsets.single())
}

internal const val AI_RESULT_LIMIT = 20
internal const val MAX_DURATION_MINUTES = 31 * 24 * 60
private const val MAX_SHIFT_MINUTES = 31 * 24 * 60

internal enum class AiDatePeriod {
    TODAY, YESTERDAY, TOMORROW, DAY_AFTER_TOMORROW, LAST_7_DAYS, LAST_WEEK, THIS_WEEK, NEXT_WEEK;

    val key: String get() = name.lowercase(java.util.Locale.ROOT)
}

internal enum class AiReadTimeWindow(val start: LocalTime?, val end: LocalTime?) {
    MORNING(LocalTime.of(6, 0), LocalTime.NOON),
    AFTERNOON(LocalTime.NOON, LocalTime.of(18, 0)),
    EVENING(LocalTime.of(18, 0), null),
    BEFORE_LUNCH(null, LocalTime.NOON);

    val key: String get() = name.lowercase(java.util.Locale.ROOT)
}

internal data class AiDailyReadBounds(val start: LocalTime?, val end: LocalTime?)

internal fun JSONObject.dailyReadBounds(): AiDailyReadBounds {
    val question = "请明确一个查询时段，或提供具体起止时刻。"
    val named = text("time_window")?.let { key ->
        AiReadTimeWindow.entries.firstOrNull { it.key == key } ?: throw BusinessInput(question)
    }
    val start = localTime("start_time") ?: named?.start
    val end = localTime("end_time") ?: named?.end
    requireBusiness(start == null || end == null || start < end, question)
    requireBusiness(named?.start == null || start != null && start >= named.start, question)
    requireBusiness(named?.end == null || end != null && end <= named.end, question)
    return AiDailyReadBounds(start, end)
}

internal fun JSONObject.checkedInteger(key: String, range: IntRange, question: String, allowString: Boolean = false): Int? {
    if (!has(key)) return null
    val number = when (val value = opt(key)) {
        is Int -> value
        is Long -> value.takeIf { it in range.first.toLong()..range.last.toLong() }?.toInt()
        is String -> if (allowString && value.isNotEmpty() && value.all { it in '0'..'9' }) value.toIntOrNull() else null
        else -> null
    }
    return number?.takeIf { it in range } ?: throw BusinessInput(question)
}

internal fun JSONObject.relativeShiftMinutes(): Int? {
    val question = "请提供非零的移动分钟数，提前为负数，推迟为正数。"
    return checkedInteger("shift_minutes", -MAX_SHIFT_MINUTES..MAX_SHIFT_MINUTES, question)?.also {
        requireBusiness(it != 0, question)
    }
}

private fun JSONObject.structuredDate(key: String): LocalDate? {
    val value = text(key) ?: return null
    val date = LocalDate.parse(value)
    requireBusiness(value.length == 10 && date.toString() == value, "日期须为 YYYY-MM-DD。")
    return date
}

internal fun JSONObject.statisticsRange(today: LocalDate): LocalDateRange {
    val start = structuredDate("start_date")
    val end = structuredDate("end_date")
    if (start == null && end == null) return LocalDateRange(today.minusDays(6), today)
    requireBusiness(start != null && end != null && end >= start && end <= today &&
        end.toEpochDay() - start.toEpochDay() < 366, "请选择截至今天、按顺序排列且最多 366 天的统计范围。")
    return LocalDateRange(checkNotNull(start), checkNotNull(end))
}

internal object AiBusinessTools {
    private fun tool(name: String, description: String, fields: String, required: List<String> = emptyList()) =
        AiToolDefinition(name, description, JSONObject()
            .put("type", "object")
            .put("additionalProperties", false)
            .put("properties", JSONObject().apply {
                fields.split(' ').filter(String::isNotEmpty).forEach { key ->
                    val schema = JSONObject()
                    when (key) {
                        "period" -> schema.put("type", "string").put("enum", JSONArray(AiDatePeriod.entries.map { it.key }))
                        "time_window" -> schema.put("type", "string").put("enum", JSONArray(AiReadTimeWindow.entries.map { it.key }))
                        "target_ordinal" -> schema.put("type", "integer").put("minimum", 1).put("maximum", AI_RESULT_LIMIT)
                        "shift_minutes" -> schema.put("type", "integer").put("minimum", -MAX_SHIFT_MINUTES)
                            .put("maximum", MAX_SHIFT_MINUTES).put("not", JSONObject().put("const", 0))
                        "duration_minutes" -> schema.put("anyOf", JSONArray(listOf(
                            JSONObject().put("type", "integer").put("minimum", 1).put("maximum", MAX_DURATION_MINUTES),
                            JSONObject().put("type", "string"),
                        )))
                        "needs_time_selection" -> schema.put("type", "boolean")
                        else -> schema.put("type", if (key.endsWith('?')) JSONArray(listOf("string", "null")) else "string")
                    }
                    put(key.removeSuffix("?"), schema)
                }
            })
            .put("required", JSONArray(required))
            .toString())

    private const val PERIOD = "用户说今天、上周、本周、下周、最近七天等时可传 period，具体日期用 YYYY-MM-DD，日程与空档的自定义范围最多 31 天。"
    private const val READ_WINDOW = "time_window 可选 morning（上午、明早）、afternoon、evening 或 before_lunch（午饭前，截止 12:00）。省略表示不使用命名时段。"
    private const val TARGET = "目标按标题描述时，先查询并使用本轮唯一匹配的 ref。用户明确说第几条时，传对应卡片的 target_ordinal（从 1 开始）。优先只传 ref 或 target_ordinal；同时传入时两者必须指向同一项。不要猜序号或使用数据库 ID。"
    private const val SHIFT = "相对移动用 shift_minutes（整数，提前为负，推迟为正），不能与绝对日期或时刻合用。"

    val definitions by lazy {
        listOf(
            tool("query_tasks", "在本轮用户给出的标题关键词或截止日期范围内查找待办，返回临时引用、标题与日期状态，不返回详情。按截止日期和 ID 稳定排序，最多返回 20 条。",
                "keyword start_date end_date due_time"),
            tool("query_schedules", "查明天有什么事、当天安排或单次日程。可用原话中的标题关键词缩小范围。带时段的请求使用 time_window，具体时刻才传 HH:mm。只提供明确的 start_time 时按开始时刻精确查找，提供 end_time 时按窗口重叠查找。返回标题、起止和临时引用，最多 20 条。$PERIOD $READ_WINDOW",
                "period keyword start_date end_date time_window start_time end_time"),
            tool("query_free_slots", "查询指定日期内尚未过去的可用空档，例如明天午饭前有没有空。start_time/end_time 可用用户给出的 HH:mm 限定每天的窗口。最多 20 个空档。$PERIOD $READ_WINDOW",
                "period start_date end_date time_window start_time end_time"),
            tool("create_task", "提议新建单条待办。可把用户选中的建议写成标题和详情，由用户确认后保存。若用户给了原文，沿用其文字。只有有依据时才填截止日期 YYYY-MM-DD、时刻 HH:mm 和优先级 NONE/LOW/MEDIUM/HIGH。",
                "title detail? due_date? due_time? priority", listOf("title")),
            tool("update_task", "提议修改唯一待办。${TARGET} ${SHIFT} transition 为 complete/abandon/reopen，不能与字段修改合用。日期/时刻/详情传 null 可清除。",
                "ref target_ordinal shift_minutes title detail? due_date? due_time? priority transition"),
            tool("delete_task", "提议删除唯一待办。$TARGET 对按标题删除，先用用户明确给出的完整标题查找。", "ref target_ordinal"),
            tool("create_schedule", "提议新建单次日程。传用户明确给出的标题、日期 YYYY-MM-DD 和开始时刻 HH:mm。结束用 end_time 或用户明确给出的 duration_minutes（整数或数字字符串）。未提供 end_date 表示同一天。上午、饭前等查询窗口不能用来推断写入时刻。tag 使用标签全名。需要用户选时段时传 needs_time_selection=true。",
                "title note? start_date start_time end_date end_time duration_minutes tag? needs_time_selection", listOf("title", "start_date", "start_time")),
            tool("update_schedule", "提议修改唯一单次日程。$TARGET $SHIFT 只有提供的字段会改动。若只写同一天的两个新时刻则传 start_time/end_time。tag 可传 null 清除。也可用 duration_minutes 设置时长。需要用户选时段时传 needs_time_selection=true。",
                "ref target_ordinal shift_minutes title note? start_date start_time end_date end_time duration_minutes tag? needs_time_selection"),
            tool("delete_schedule", "提议删除唯一单次日程。$TARGET 对按标题删除，先用用户明确给出的完整标题查找。", "ref target_ordinal"),
            tool("query_log_stats", "只读聚合日志统计，含完成和放弃待办计数。省略日期时使用本机含今天的最近七天。自定义范围须同时传起止日期 YYYY-MM-DD，最多 366 天。返回总量、去重、重复、未追踪及分类时长，不返回日志正文。",
                "start_date end_date"),
        )
    }

    fun checkKeys(name: String, args: JSONObject) {
        val definition = definitions.firstOrNull { it.name == name } ?: throw BusinessInput("该业务工具不可用。")
        val properties = JSONObject(definition.parametersJson).getJSONObject("properties")
        requireBusiness(args.keys().asSequence().all(properties::has), "该操作包含不支持的字段。")
        requireBusiness(args.keys().asSequence().none { key ->
            args.isNull(key) && properties.getJSONObject(key).optJSONArray("type") == null
        }, "该字段不能为 null。")
        for (key in args.keys().asSequence().filterNot(args::isNull)) {
            when {
                key.endsWith("_date") -> args.structuredDate(key)
                key.endsWith("_time") -> {
                    val value = args.requiredText(key, "时刻须为 HH:mm。")
                    requireBusiness(value.length == 5 && args.localTime(key)?.toString() == value, "时刻须为 HH:mm。")
                }
                else -> Unit
            }
        }
    }
}
