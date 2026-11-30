package io.github.mazilin.nautile.ui.screen.log

import io.github.mazilin.nautile.domain.model.TimeLogId
import io.github.mazilin.nautile.domain.rule.EventColorRules
import io.github.mazilin.nautile.domain.rule.TimeLogRules
import io.github.mazilin.nautile.domain.rule.TimelineLayout
import io.github.mazilin.nautile.ui.designsystem.TimelineBlockRenderItem
import kotlin.math.roundToInt

/** 跨天只产生渲染片段，点按各片段仍打开同一条日志。 */
internal fun LogUiState.timelineItems(): List<TimelineBlockRenderItem<TimeLogId>> = TimelineLayout.layoutRange(
    items = logs,
    range = visibleRange,
    zoneId = zoneId,
    startOf = { it.log.startAt },
    endOf = { row ->
        val start = row.log.startAt
        row.log.endAt ?: maxOf(TimeLogRules.stopEndAt(start, now), start.plusMillis(1))
    },
    tieBreakerId = { it.log.id.value },
).map { slot ->
    val row = slot.item
    val log = row.log
    val timeLabel = formatLogRange(row, zoneId)
    val subtitle = if (log.isRunning) "计时中 · ${formatElapsedText(row.duration)}" else formatDurationText(row.duration)
    TimelineBlockRenderItem(
        id = log.id to slot.dayIndex,
        item = log.id,
        dayIndex = slot.dayIndex,
        startMinute = (slot.topFraction * MINUTES_PER_DAY).toInt().coerceIn(0, MINUTES_PER_DAY - 1),
        endMinute = ((slot.topFraction + slot.heightFraction) * MINUTES_PER_DAY).roundToInt(),
        column = slot.column,
        totalColumns = slot.columnCount,
        title = row.categoryPath,
        timeLabel = timeLabel,
        subtitle = subtitle,
        colorIndex = EventColorRules.resolveColorIndex(log.colorIndex, log.id.value),
        contentDescription = "${row.categoryPath}，$timeLabel，$subtitle",
        testTag = "log_block_${log.id.value}",
    )
}

private const val MINUTES_PER_DAY = 24 * 60
