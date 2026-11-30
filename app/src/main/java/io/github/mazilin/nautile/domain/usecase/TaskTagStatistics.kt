package io.github.mazilin.nautile.domain.usecase

import io.github.mazilin.nautile.domain.port.Clock
import io.github.mazilin.nautile.domain.repository.TaskTag
import io.github.mazilin.nautile.domain.repository.TaskTagFact
import io.github.mazilin.nautile.domain.repository.TaskTagRepository
import java.time.LocalDate
import java.time.ZoneId

data class TaskTagDateRange(val startInclusive: LocalDate, val endInclusive: LocalDate) {
    init {
        require(!startInclusive.isAfter(endInclusive)) { "结项统计的开始日期不能晚于结束日期" }
    }
}

data class TaskTagShare(val tag: TaskTag, val taskCount: Int, val percent: Double)

data class TaskTagGroupStats(
    val taskCount: Int,
    val untaggedTaskCount: Int,
    val shares: List<TaskTagShare>,
)

data class TaskTagStatisticsResult(
    val asOfDate: LocalDate,
    val closedPeriod: TaskTagDateRange,
    val open: TaskTagGroupStats,
    val closed: TaskTagGroupStats,
)

/** 两组均以组内全部任务数为分母。多标签任务分别贡献给所选标签，因此占比合计可超过 100%。 */
class TaskTagStatistics(
    private val repository: TaskTagRepository,
    private val clock: Clock,
    private val zoneId: ZoneId = ZoneId.systemDefault(),
) {
    suspend operator fun invoke(closedPeriod: TaskTagDateRange? = null): TaskTagStatisticsResult {
        val today = clock.now().atZone(zoneId).toLocalDate()
        val period = closedPeriod ?: TaskTagDateRange(today.minusDays(6), today)
        val (open, closed) = repository.readFacts(period.startInclusive, period.endInclusive)
            .partition { it.isOpen }
        return TaskTagStatisticsResult(today, period, summarize(open), summarize(closed))
    }

    private fun summarize(facts: List<TaskTagFact>): TaskTagGroupStats {
        val tasks = facts.groupBy { it.taskId }
        val counts = mutableMapOf<TaskTag, Int>()
        var untagged = 0
        tasks.values.forEach { rows ->
            val tags = rows.mapNotNull { it.tag }.toSet()
            if (tags.isEmpty()) untagged++
            tags.forEach { tag -> counts[tag] = (counts[tag] ?: 0) + 1 }
        }
        val shares = counts.map { (tag, count) ->
            TaskTagShare(tag, count, count * 100.0 / tasks.size)
        }.sortedWith(compareByDescending<TaskTagShare> { it.taskCount }.thenBy { it.tag.id.value })
        return TaskTagGroupStats(tasks.size, untagged, shares)
    }
}
