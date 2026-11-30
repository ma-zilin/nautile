package io.github.mazilin.nautile.ui.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.mazilin.nautile.R
import io.github.mazilin.nautile.ui.theme.NautileScheduleMetrics
import io.github.mazilin.nautile.ui.theme.NautileSpacing
import java.time.DayOfWeek
import java.time.LocalDate
import kotlinx.coroutines.launch

/**
 * 共享日期条。日期格独立于调用方的查询范围，横滑只浏览，点按才改变选中日。
 * 步进按钮默认逐日移动，启用 [stepByWeek] 时移动七天并保留星期几。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NautileDateStrip(
    selectedDate: LocalDate,
    today: LocalDate,
    onDateSelected: (LocalDate) -> Unit,
    onPickDateClick: () -> Unit,
    onTodayClick: () -> Unit,
    modifier: Modifier = Modifier,
    pickDateContentDescription: String = "选择日期",
    todayContentDescription: String = "回到今日",
    pickDateTestTag: String? = null,
    stripTestTag: String? = null,
    todayTestTag: String? = null,
    dateCellTestTag: ((LocalDate) -> String?)? = null,
    minDate: LocalDate? = null,
    maxDate: LocalDate? = null,
    onPreviousDay: ((LocalDate) -> Unit)? = null,
    onNextDay: ((LocalDate) -> Unit)? = null,
    previousDayTestTag: String? = null,
    nextDayTestTag: String? = null,
    stepByWeek: Boolean = false,
    previousDayContentDescription: String = if (stepByWeek) "上一周" else "前一天",
    nextDayContentDescription: String = if (stepByWeek) "下一周" else "后一天",
    nextStepEnabled: Boolean? = null,
) {
    val years = DatePickerDefaults.YearRange
    val firstDate = minDate ?: minOf(LocalDate.of(years.first, 1, 1), selectedDate, today)
    val lastDate = maxDate ?: maxOf(LocalDate.of(years.last, 12, 31), selectedDate, today)
    val firstDay = firstDate.toEpochDay()
    val lastDay = lastDate.toEpochDay()
    val totalDays = lastDay - firstDay + 1
    require(totalDays in 1..Int.MAX_VALUE.toLong())
    val dayCount = totalDays.toInt()
    fun indexOf(date: LocalDate): Int = (date.coerceIn(firstDate, lastDate).toEpochDay() - firstDay).toInt()

    val stepDays = if (stepByWeek) 7 else 1
    val previousDay = selectedDate.toEpochDay() - stepDays
    val nextDay = selectedDate.toEpochDay() + stepDays

    val selectedIndex = indexOf(selectedDate)
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = selectedIndex)
    val scope = rememberCoroutineScope()
    val cellWidth = with(LocalDensity.current) { NautileScheduleMetrics.DATE_CELL_WIDTH.roundToPx() }
    fun centerOffset(): Int = (listState.layoutInfo.viewportSize.width - cellWidth).coerceAtLeast(0) / 2
    LaunchedEffect(firstDay, selectedIndex) {
        val layout = listState.layoutInfo
        val selectedItem = layout.visibleItemsInfo.firstOrNull { it.index == selectedIndex }
        if (selectedItem == null || selectedItem.offset < layout.viewportStartOffset ||
            selectedItem.offset + selectedItem.size > layout.viewportEndOffset
        ) {
            listState.scrollToItem(selectedIndex, scrollOffset = -centerOffset())
        }
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = DATE_STRIP_MIN_HEIGHT)
            .padding(
                horizontal = NautileSpacing.space1,
                vertical = NautileSpacing.space1,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NautileIconButton(
            iconRes = R.drawable.ic_calendar_today,
            contentDescription = pickDateContentDescription,
            onClick = onPickDateClick,
            testTag = pickDateTestTag,
        )
        if (onPreviousDay != null) {
            NautileIconButton(
                iconRes = R.drawable.ic_chevron_left,
                contentDescription = previousDayContentDescription,
                onClick = { onPreviousDay(LocalDate.ofEpochDay(previousDay)) },
                enabled = previousDay in firstDay..lastDay,
                testTag = previousDayTestTag,
            )
        }
        LazyRow(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .then(if (stripTestTag != null) Modifier.testTag(stripTestTag) else Modifier),
            horizontalArrangement = Arrangement.spacedBy(NautileSpacing.space1),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items(count = dayCount, key = { firstDay + it }) { index ->
                val date = LocalDate.ofEpochDay(firstDay + index)
                NautileDateCell(
                    date = date,
                    selected = date == selectedDate,
                    isToday = date == today,
                    onClick = { onDateSelected(date) },
                    testTag = dateCellTestTag?.invoke(date),
                )
            }
        }
        if (onNextDay != null) {
            NautileIconButton(
                iconRes = R.drawable.ic_chevron_right,
                contentDescription = nextDayContentDescription,
                onClick = { onNextDay(LocalDate.ofEpochDay(nextDay)) },
                enabled = nextStepEnabled ?: (nextDay in firstDay..lastDay),
                testTag = nextDayTestTag,
            )
        }
        NautileIconButton(
            iconRes = R.drawable.ic_today,
            contentDescription = todayContentDescription,
            onClick = {
                scope.launch { listState.scrollToItem(indexOf(today), scrollOffset = -centerOffset()) }
                onTodayClick()
            },
            enabled = today in firstDate..lastDate,
            testTag = todayTestTag,
        )
    }
}

/** 单个日期格：48×64dp，选中态 secondaryContainer 全圆角胶囊（CircleShape），今天显示 4dp 圆点。 */
@Composable
private fun NautileDateCell(
    date: LocalDate,
    selected: Boolean,
    isToday: Boolean,
    onClick: () -> Unit,
    testTag: String?,
) {
    val weekday = date.dayOfWeek.shortChineseLabel()
    val description = buildString {
        append("${date.monthValue}月${date.dayOfMonth}日，周$weekday")
        if (isToday) append("，今日")
        if (selected) append("，已选中")
    }
    Box(
        modifier = Modifier
            .width(NautileScheduleMetrics.DATE_CELL_WIDTH)
            .height(NautileScheduleMetrics.DATE_CELL_HEIGHT)
            .clip(CircleShape)
            .background(
                if (selected) {
                    MaterialTheme.colorScheme.secondaryContainer
                } else {
                    MaterialTheme.colorScheme.surface
                },
            )
            .clickable(onClick = onClick)
            .semantics(mergeDescendants = true) {
                this.selected = selected
                contentDescription = description
                role = Role.Button
            }
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = weekday,
                style = MaterialTheme.typography.labelSmall,
                color = if (selected) {
                    MaterialTheme.colorScheme.onSecondaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            Text(
                text = date.dayOfMonth.toString(),
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) {
                    MaterialTheme.colorScheme.onSecondaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
            )
            Spacer(modifier = Modifier.height(2.dp))
            if (isToday) {
                Box(
                    modifier = Modifier
                        .size(TODAY_DOT_SIZE)
                        .clip(CircleShape)
                        .background(
                            if (selected) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                        ),
                )
            }
        }
    }
}

/** 星期中文单字简称（一..日），供日期条与时间轴列头复用。 */
internal fun DayOfWeek.shortChineseLabel(): String = when (this) {
    DayOfWeek.MONDAY -> "一"
    DayOfWeek.TUESDAY -> "二"
    DayOfWeek.WEDNESDAY -> "三"
    DayOfWeek.THURSDAY -> "四"
    DayOfWeek.FRIDAY -> "五"
    DayOfWeek.SATURDAY -> "六"
    DayOfWeek.SUNDAY -> "日"
}

private val DATE_STRIP_MIN_HEIGHT = 72.dp
private val TODAY_DOT_SIZE = 4.dp
