package io.github.mazilin.nautile.data.ai

import io.github.mazilin.nautile.domain.ai.AiBusinessPort
import io.github.mazilin.nautile.domain.ai.AiToolAnswer
import io.github.mazilin.nautile.domain.ai.AiToolContext
import io.github.mazilin.nautile.domain.model.AiToolCall
import io.github.mazilin.nautile.domain.model.AiToolDefinition
import io.github.mazilin.nautile.domain.usecase.TaskTagDateRange
import io.github.mazilin.nautile.domain.usecase.TaskTagGroupStats
import io.github.mazilin.nautile.domain.usecase.TaskTagStatistics
import java.time.DateTimeException
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

class AiTagStatisticsPort(
    private val delegate: AiBusinessPort,
    private val statistics: TaskTagStatistics,
) : AiBusinessPort by delegate {
    override val tools: List<AiToolDefinition> get() = delegate.tools + DEFINITION

    override fun toolsFor(context: AiToolContext): List<AiToolDefinition> =
        delegate.toolsFor(context) + DEFINITION

    override suspend fun invoke(call: AiToolCall, context: AiToolContext): AiToolAnswer {
        if (call.name != DEFINITION.name) return delegate.invoke(call, context)
        if (call.arguments.length > MAX_ARGUMENT_LENGTH) return invalid()
        val period = try {
            val arguments = JSONObject(call.arguments)
            if (arguments.keys().asSequence().any { it !in PERIOD_FIELDS }) return invalid()
            if (arguments.keys().asSequence().any(arguments::isNull)) return invalid()
            val dates = arguments.statisticsRange(context.today())
            TaskTagDateRange(dates.startInclusive, dates.endInclusive)
        } catch (_: BusinessInput) {
            return invalid()
        } catch (_: DateTimeException) {
            return invalid()
        } catch (_: JSONException) {
            return invalid()
        }
        val report = statistics(period)
        return AiToolAnswer.Data(JSONObject()
            .put("open_as_of", context.today())
            .put("closed_start", report.closedPeriod.startInclusive)
            .put("closed_end", report.closedPeriod.endInclusive)
            .put("open", report.open.toJson())
            .put("closed", report.closed.toJson())
            .put("counting_rule", "组内任务数含无标签，多标签分别计数，标签占比合计可能超过100%。")
            .toString())
    }

    private fun TaskTagGroupStats.toJson(): JSONObject = JSONObject()
        .put("denominator", taskCount)
        .put("untagged_tasks", untaggedTaskCount)
        .put("tags", JSONArray(shares.take(30).map { share ->
            JSONObject().put("label", share.tag.name.take(100))
                .put("tasks", share.taskCount).put("percent", share.percent)
        }))
        .put("tags_truncated", shares.size > 30)

    private fun invalid() = AiToolAnswer.Clarification("请明确结项统计的起止日期，或使用默认的过去一周。")

    companion object {
        private const val MAX_ARGUMENT_LENGTH = 512
        private val PERIOD_FIELDS = setOf("start_date", "end_date")
        private val DEFINITION = AiToolDefinition(
            "query_task_tag_stats",
            "比较当前未结项和一个周期内已结项的待办标签分布。适合回答最近主要在忙什么、完成的事集中在哪些类别。默认结项范围为含今天的最近七天。自定义范围同时传start_date 和 end_date（YYYY-MM-DD），最多 366 天，结束日期不晚于今天。每组最多返回 30 个标签和任务分母。",
            """{"type":"object","properties":{"start_date":{"type":"string"},"end_date":{"type":"string"}},"additionalProperties":false}""",
        )
    }
}
