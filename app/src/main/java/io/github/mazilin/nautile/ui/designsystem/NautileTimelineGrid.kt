package io.github.mazilin.nautile.ui.designsystem

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.mazilin.nautile.ui.theme.NautileScheduleMetrics
import io.github.mazilin.nautile.ui.theme.NautileSpacing
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * 共享 24 小时固定密度时间轴网格（DS-04；06_R7统一视觉与交互规格 §1.2、§3.2、§5.3、§6.2）。
 *
 * - 支持 1 / 3 / 7 列（日 / 三天 / 周），固定小时行高 `HOUR_HEIGHT = 60.dp`（1 min = 1 dp），不做双指缩放；
 * - 泛型接收 [TimelineBlockRenderItem]，零业务模型耦合，日程与时间日志 100% 复用；
 * - 无数据时直接展示干净 24h 时间轴网格，不叠加任何遮挡性空态覆盖层；
 * - 今天列内绘制当前时间横线与左侧圆点；支持外部传入 [scrollState] 或 [autoScrollToNowKey] 纵向定位。
 */
@Composable
fun <T> NautileTimelineGrid(
    dates: List<LocalDate>,
    today: LocalDate,
    now: Instant,
    zoneId: ZoneId,
    items: List<TimelineBlockRenderItem<T>>,
    onItemClick: (T) -> Unit,
    modifier: Modifier = Modifier,
    scrollState: ScrollState = rememberScrollState(),
    autoScrollToNowKey: Any? = null,
    nowIndicatorColor: Color = MaterialTheme.colorScheme.primary,
    columnHeaderFormatter: (LocalDate, Int) -> String = ::defaultTimelineColumnHeader,
    gridTestTag: String? = null,
    hourRowTestTagPrefix: String = "timeline_hour_row_",
    columnTestTagPrefix: String = "timeline_grid_column_",
) {
    val density = LocalDensity.current
    val hourLabelStyle = MaterialTheme.typography.labelSmall
    val measurer = rememberTextMeasurer(cacheSize = HOURS_PER_DAY)
    val labelWidth = HOUR_LABELS.maxOf { label ->
        measurer.measure(label, style = hourLabelStyle, maxLines = 1, softWrap = false).size.width
    }
    val hourGutterWidth = with(density) {
        (labelWidth + NautileSpacing.space1.roundToPx()).toDp()
            .coerceAtLeast(NautileScheduleMetrics.HOUR_LABEL_WIDTH)
    }

    // 可选自动滚动到当前时刻视野（保留约 2 小时上方上下文，便于立即看到当前时段）。
    LaunchedEffect(autoScrollToNowKey) {
        if (autoScrollToNowKey == null || today !in dates) return@LaunchedEffect
        val zonedNow = now.atZone(zoneId)
        val minutesOfDay = zonedNow.hour * 60 + zonedNow.minute
        val targetMinute = (minutesOfDay - AUTO_SCROLL_CONTEXT_MINUTES).coerceAtLeast(0)
        val targetPx = with(density) {
            (NautileScheduleMetrics.HOUR_HEIGHT * (targetMinute / 60f)).roundToPx()
        }
        scrollState.scrollTo(targetPx)
    }

    BoxWithConstraints(
        modifier = modifier
            .then(if (gridTestTag != null) Modifier.testTag(gridTestTag) else Modifier),
    ) {
        val itemsByDate = remember(items) { items.groupBy { it.dayIndex } }
        val availableDayWidth = (maxWidth - NautileScheduleMetrics.PAGE_HORIZONTAL_PADDING - hourGutterWidth)
            .coerceAtLeast(0.dp) / dates.size.coerceAtLeast(1)
        val blocksByDate = dates.indices.map { index ->
            key(dates[index]) {
                val inset = if (index == 0) 0.dp else NautileScheduleMetrics.COLUMN_GAP / 2
                rememberTimelineBlocks(itemsByDate[index].orEmpty(), (availableDayWidth - inset).coerceAtLeast(0.dp))
            }
        }
        val maxLaneCount = blocksByDate.maxOfOrNull { day -> day.maxOfOrNull { it.columnCount } ?: 1 } ?: 1
        val minLaneWidth = MIN_READABLE_LANE_WIDTH * density.fontScale.coerceAtLeast(1f)
        val minDayWidth = minLaneWidth * maxLaneCount + NautileScheduleMetrics.COLUMN_GAP * (maxLaneCount - 1)
        val contentWidth = maxOf(
            maxWidth,
            NautileScheduleMetrics.PAGE_HORIZONTAL_PADDING + hourGutterWidth + minDayWidth * dates.size,
        )
        val horizontalScrollState = rememberScrollState()
        val todayIndex = dates.indexOf(today)
        LaunchedEffect(dates, contentWidth, maxWidth, autoScrollToNowKey) {
            if (contentWidth > maxWidth && todayIndex >= 0 && autoScrollToNowKey != null) {
                val dayRight = NautileScheduleMetrics.PAGE_HORIZONTAL_PADDING + hourGutterWidth +
                    (contentWidth - NautileScheduleMetrics.PAGE_HORIZONTAL_PADDING - hourGutterWidth) /
                    dates.size * (todayIndex + 1)
                horizontalScrollState.scrollTo(with(density) { (dayRight - maxWidth).roundToPx().coerceAtLeast(0) })
            }
        }
        // 列头和正文在同一横向滚动容器中，日期始终对齐其时间网格。
        Column(Modifier.horizontalScroll(horizontalScrollState).width(contentWidth)) {
            // 固定列头行：日视图“11月28日 周六”、三天视图“周六 11/28”、周视图“11/28”。
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(NautileSpacing.space8)
                    .padding(start = NautileScheduleMetrics.PAGE_HORIZONTAL_PADDING),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Spacer(modifier = Modifier.width(hourGutterWidth))
                dates.forEachIndexed { index, date ->
                    Box(
                        modifier = Modifier.weight(1f).then(dayColumnInset(index)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = columnHeaderFormatter(date, dates.size),
                            modifier = Modifier.testTag("${columnTestTagPrefix}header_$index"),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (date == today) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            // 24h 可垂直滚动主体（无数据时直接展示干净网格）。
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(scrollState)
                    .padding(start = NautileScheduleMetrics.PAGE_HORIZONTAL_PADDING),
            ) {
                TimelineHourScale(hourGutterWidth, hourRowTestTagPrefix)
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(NautileScheduleMetrics.DAY_HEIGHT),
                ) {
                    dates.forEachIndexed { index, date ->
                        TimelineDayColumn(
                            date = date,
                            dayIndex = index,
                            today = today,
                            now = now,
                            zoneId = zoneId,
                            placedBlocks = blocksByDate[index],
                            onItemClick = onItemClick,
                            nowIndicatorColor = nowIndicatorColor,
                            columnTestTag = "$columnTestTagPrefix$index",
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .then(dayColumnInset(index)),
                        )
                    }
                }
            }
        }
    }
}

private fun dayColumnInset(index: Int): Modifier =
    if (index == 0) Modifier else Modifier.padding(start = NautileScheduleMetrics.COLUMN_GAP / 2)

/** 刻度宽度随字号调整，刻度起点始终对应网格的 60dp 整点线。 */
@Composable
private fun TimelineHourScale(
    width: Dp,
    hourRowTestTagPrefix: String,
) {
    Box(modifier = Modifier.width(width).height(NautileScheduleMetrics.DAY_HEIGHT)) {
        HOUR_LABELS.forEachIndexed { hour, label ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .offset(y = NautileScheduleMetrics.HOUR_HEIGHT * hour)
                    .height(NautileScheduleMetrics.HOUR_HEIGHT)
                    .testTag("$hourRowTestTagPrefix$hour"),
                contentAlignment = Alignment.TopEnd,
            ) {
                Text(
                    text = label,
                    maxLines = 1,
                    softWrap = false,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(end = NautileSpacing.space1),
                )
            }
        }
    }
}

/** 单日列：整点/半点 1dp 网格线 + 8 色事件/日志块 + 今天当前时间线。 */
@Composable
private fun <T> TimelineDayColumn(
    date: LocalDate,
    dayIndex: Int,
    today: LocalDate,
    now: Instant,
    zoneId: ZoneId,
    placedBlocks: List<TimelineVisualBlock<T>>,
    onItemClick: (T) -> Unit,
    nowIndicatorColor: Color,
    columnTestTag: String,
    modifier: Modifier = Modifier,
) {
    val hourLineColor = MaterialTheme.colorScheme.outlineVariant
    val halfHourLineColor = MaterialTheme.colorScheme.surfaceContainerHighest

    BoxWithConstraints(
        modifier = modifier
            .clipToBounds()
            .testTag(columnTestTag),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val hourPx = NautileScheduleMetrics.HOUR_HEIGHT.toPx()
            val strokePx = 1.dp.toPx()
            for (hour in 0..HOURS_PER_DAY) {
                val y = hour * hourPx
                drawLine(
                    color = hourLineColor,
                    start = Offset(0f, y),
                    end = Offset(size.width, y),
                    strokeWidth = strokePx,
                )
                if (hour < HOURS_PER_DAY) {
                    drawLine(
                        color = halfHourLineColor,
                        start = Offset(0f, y + hourPx / 2f),
                        end = Offset(size.width, y + hourPx / 2f),
                        strokeWidth = strokePx,
                    )
                }
            }
        }

        placedBlocks.forEach { placed ->
            val block = placed.item
            key(block.id, dayIndex) {
                val gap = NautileScheduleMetrics.COLUMN_GAP.coerceAtMost(maxWidth / (placed.columnCount * 4))
                val blockWidth = (maxWidth - gap * (placed.columnCount - 1)) / placed.columnCount
                val x = (blockWidth + gap) * placed.column

                NautileTimelineBlock(
                    title = block.title,
                    timeLabel = block.timeLabel,
                    subtitle = block.subtitle,
                    colorIndex = block.colorIndex,
                    onClick = { onItemClick(block.item) },
                    contentDescription = block.contentDescription,
                    testTag = block.testTag,
                    nominalHeight = placed.nominalHeight,
                    modifier = Modifier
                        .offset(x = x, y = placed.top)
                        .width(blockWidth)
                        .height(placed.height),
                )
            }
        }

        // 当前时间线仅在“今天”的列内绘制，每分钟跳位、不使用无限动画。
        if (date == today) {
            val dayStart = date.atStartOfDay(zoneId).toInstant()
            val dayEnd = date.plusDays(1).atStartOfDay(zoneId).toInstant()
            if (!now.isBefore(dayStart) && now.isBefore(dayEnd)) {
                val fraction = (
                    (now.toEpochMilli() - dayStart.toEpochMilli()).toDouble() /
                        MILLIS_PER_DAY
                    ).toFloat().coerceIn(0f, 1f)
                val lineY = NautileScheduleMetrics.DAY_HEIGHT * fraction
                Box(
                    modifier = Modifier
                        .offset(y = lineY)
                        .fillMaxWidth()
                        .height(NautileScheduleMetrics.NOW_LINE_HEIGHT)
                        .background(nowIndicatorColor),
                )
                Box(
                    modifier = Modifier
                        .offset(
                            x = 0.dp,
                            y = (lineY - NautileScheduleMetrics.NOW_DOT_SIZE / 2)
                                .coerceAtLeast(0.dp),
                        )
                        .width(NautileScheduleMetrics.NOW_DOT_SIZE)
                        .height(NautileScheduleMetrics.NOW_DOT_SIZE)
                        .background(nowIndicatorColor, CircleShape),
                )
            }
        }
    }
}

private data class TimelineVisualBlock<T>(
    val item: TimelineBlockRenderItem<T>,
    val top: Dp,
    val height: Dp,
    val nominalHeight: Dp,
    val column: Int = item.column,
    val columnCount: Int = item.totalColumns,
) {
    val bottom: Dp get() = top + height
}

/** 只在视觉框相交时重新分列。日末空间不足时将框上移至网格内，保留原始时间数据。 */
@Composable
private fun <T> rememberTimelineBlocks(
    items: List<TimelineBlockRenderItem<T>>,
    dayWidth: Dp,
): List<TimelineVisualBlock<T>> {
    val density = LocalDensity.current
    val titleStyle = MaterialTheme.typography.labelMedium
    val detailStyle = MaterialTheme.typography.labelSmall
    val measurer = rememberTextMeasurer(cacheSize = 32)
    return remember(items, dayWidth, density, titleStyle, detailStyle, measurer) {
        val dayHeight = NautileScheduleMetrics.DAY_HEIGHT
        val blocks = items.map { item ->
            val start = item.startMinute.coerceIn(0, MINUTES_PER_DAY)
            val end = item.endMinute.coerceIn(start, MINUTES_PER_DAY)
            val nominalHeight = NautileScheduleMetrics.HOUR_HEIGHT * ((end - start) / 60f)
            val titleHeight = measurer.measure(item.title, style = titleStyle, maxLines = 1, softWrap = false).size.height
            val minHeight = with(density) {
                val textHeight = if (fontScale <= 1f && nominalHeight >= TIMELINE_MEDIUM_HEIGHT_THRESHOLD) {
                    val timeHeight = item.timeLabel.takeIf { it.isNotBlank() }?.let {
                        measurer.measure(it, style = detailStyle, maxLines = 1, softWrap = false).size.height
                    } ?: 0
                    val laneCount = item.totalColumns.coerceAtLeast(1)
                    val gap = NautileScheduleMetrics.COLUMN_GAP.coerceAtMost(dayWidth / (laneCount * 4))
                    val laneWidth = (dayWidth - gap * (laneCount - 1)) / laneCount
                    // 宽色块有独立的标签行，预留它的高度。窄色块继续使用较矮的内容框。
                    val subtitleHeight = item.subtitle?.takeIf {
                        laneWidth >= WIDE_BLOCK_WIDTH && nominalHeight >= TIMELINE_STANDARD_HEIGHT_THRESHOLD && it.isNotBlank()
                    }?.let {
                        measurer.measure(it, style = detailStyle, maxLines = 1, softWrap = false).size.height
                    } ?: 0
                    titleHeight + timeHeight + subtitleHeight + 2 * TIMELINE_STANDARD_VERTICAL_PADDING.roundToPx()
                } else {
                    titleHeight + 2 * TIMELINE_COMPACT_VERTICAL_PADDING.roundToPx()
                }
                textHeight.toDp()
                    .coerceAtLeast(NautileScheduleMetrics.EVENT_BLOCK_MIN_HEIGHT)
                    .coerceAtMost(dayHeight)
            }
            val height = nominalHeight.coerceIn(minHeight, dayHeight)
            val top = (NautileScheduleMetrics.HOUR_HEIGHT * (start / 60f)).coerceAtMost(dayHeight - height)
            TimelineVisualBlock(item, top, height, nominalHeight)
        }.sortedBy { it.top }

        val placed = mutableListOf<TimelineVisualBlock<T>>()
        val cluster = mutableListOf<TimelineVisualBlock<T>>()
        var clusterBottom = 0.dp
        for (block in blocks) {
            if (block.top >= clusterBottom) {
                placed.addAll(reflowCollidingBlocks(cluster))
                cluster.clear()
                clusterBottom = 0.dp
            }
            cluster += block
            clusterBottom = maxOf(clusterBottom, block.bottom)
        }
        placed.addAll(reflowCollidingBlocks(cluster))
        placed
    }
}

private fun <T> reflowCollidingBlocks(blocks: List<TimelineVisualBlock<T>>): List<TimelineVisualBlock<T>> {
    val hasCollision = blocks.indices.any { index ->
        val block = blocks[index]
        (0 until index).any { previous ->
            val other = blocks[previous]
            other.bottom > block.top &&
                other.column * block.columnCount < (block.column + 1) * other.columnCount &&
                block.column * other.columnCount < (other.column + 1) * block.columnCount
        }
    }
    if (!hasCollision) return blocks.toList()

    val laneBottoms = mutableListOf<Dp>()
    val placed = blocks.map { block ->
        val available = laneBottoms.indexOfFirst { it <= block.top }
        val lane = if (available >= 0) available else laneBottoms.size
        if (available >= 0) laneBottoms[lane] = block.bottom else laneBottoms += block.bottom
        block.copy(column = lane)
    }
    return placed.map { it.copy(columnCount = laneBottoms.size) }
}

/** 默认列头格式：1 列显示完整日期与星期，3 列显示星期+月/日，7 列显示月/日。 */
fun defaultTimelineColumnHeader(date: LocalDate, columnCount: Int): String = when {
    columnCount <= 1 -> "${date.monthValue}月${date.dayOfMonth}日 周${date.dayOfWeek.shortChineseLabel()}"
    columnCount <= 3 -> "周${date.dayOfWeek.shortChineseLabel()} ${date.monthValue}/${date.dayOfMonth}"
    else -> "${date.monthValue}/${date.dayOfMonth}"
}

private val MIN_READABLE_LANE_WIDTH = 48.dp
private const val HOURS_PER_DAY = 24
private const val MINUTES_PER_DAY = 24 * 60
private const val MILLIS_PER_DAY = 86_400_000.0
private const val AUTO_SCROLL_CONTEXT_MINUTES = 120
private val HOUR_LABELS = List(HOURS_PER_DAY) { hour -> "${hour.toString().padStart(2, '0')}:00" }
