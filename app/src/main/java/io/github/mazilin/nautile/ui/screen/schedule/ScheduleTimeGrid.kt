package io.github.mazilin.nautile.ui.screen.schedule

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import io.github.mazilin.nautile.domain.model.ScheduleId
import io.github.mazilin.nautile.ui.designsystem.NautileTimelineGrid
import io.github.mazilin.nautile.ui.designsystem.defaultTimelineColumnHeader
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * 日程 24h 时间轴薄适配器（DS-04；R7 #4/#15/#16/#22）。
 *
 * 100% 复用共享 `NautileTimelineGrid` 与 `NautileTimelineBlock`，不维护独立网格与色块模板；
 * 无日程时直接呈现干净可读的 24h 时间轴网格，不覆盖全屏空态。
 */
@Composable
fun ScheduleTimeGrid(
    dates: List<LocalDate>,
    today: LocalDate,
    now: Instant,
    zoneId: ZoneId,
    blocks: List<ScheduleEventBlock>,
    tagNames: Map<Long, String>,
    onEventClick: (ScheduleId) -> Unit,
    modifier: Modifier = Modifier,
    autoScrollToNowKey: Any? = null,
    columnHeaderFormatter: (LocalDate, Int) -> String = ::defaultTimelineColumnHeader,
) {
    val renderItems = remember(blocks, tagNames, zoneId) {
        blocks.map { block ->
            block.toTimelineRenderItem(
                tagName = block.event.tagId?.let { tagNames[it.value] },
                zoneId = zoneId,
            )
        }
    }
    NautileTimelineGrid(
        dates = dates,
        today = today,
        now = now,
        zoneId = zoneId,
        items = renderItems,
        onItemClick = onEventClick,
        modifier = modifier,
        autoScrollToNowKey = autoScrollToNowKey,
        columnHeaderFormatter = columnHeaderFormatter,
        gridTestTag = "schedule_time_grid",
        hourRowTestTagPrefix = "schedule_hour_row_",
        columnTestTagPrefix = "schedule_grid_column_",
    )
}
