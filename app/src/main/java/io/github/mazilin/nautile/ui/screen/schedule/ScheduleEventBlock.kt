package io.github.mazilin.nautile.ui.screen.schedule

import io.github.mazilin.nautile.domain.model.ScheduleId
import io.github.mazilin.nautile.domain.rule.EventColorRules
import io.github.mazilin.nautile.ui.designsystem.TimelineBlockRenderItem
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

/**
 * 将日程布局块映射为共享 24h 时间轴渲染项（DS-04；R7 #15/#16/#22）。
 *
 * - 色槽按持久化 `event.colorIndex` 消费，旧记录为 null 时经 `EventColorRules.resolveColorIndex` 确定性回退，
 *   交由共享 `NautileTimelineBlock` 绘制 1dp 同色系深框 + 3dp 左侧强调条与三档高度排版；
 * - 副标题仅在存在标签时显示标签名，无标签不占位（不再显示“普通”冗余字样）。
 */
internal fun ScheduleEventBlock.toTimelineRenderItem(
    tagName: String?,
    zoneId: ZoneId,
): TimelineBlockRenderItem<ScheduleId> {
    val formatter = timeFormatter(zoneId)
    val startMinute = (topFraction.coerceIn(0f, 1f) * MINUTES_PER_DAY).roundToInt()
        .coerceIn(0, MINUTES_PER_DAY)
    val endMinute = ((topFraction + heightFraction).coerceIn(0f, 1f) * MINUTES_PER_DAY).roundToInt()
        .coerceIn(startMinute, MINUTES_PER_DAY)
    val timeLabel = "${formatter.format(event.startAt)}–${formatter.format(event.endAt)}"
    val resolvedColorIndex = EventColorRules.resolveColorIndex(
        stored = event.colorIndex,
        id = event.id.value,
    )
    return TimelineBlockRenderItem(
        id = "${event.id.value}_$dayIndex",
        item = event.id,
        dayIndex = dayIndex,
        startMinute = startMinute,
        endMinute = endMinute,
        column = column,
        totalColumns = columnCount,
        title = event.title,
        timeLabel = timeLabel,
        subtitle = tagName,
        colorIndex = resolvedColorIndex,
        testTag = "schedule_event_${event.id.value}",
    )
}

/** 时间格式器按注入时区构造；不使用系统默认时区直接格式化。 */
private fun timeFormatter(zoneId: ZoneId): DateTimeFormatter =
    DateTimeFormatter.ofPattern("HH:mm").withZone(zoneId)

private const val MINUTES_PER_DAY = 24 * 60
