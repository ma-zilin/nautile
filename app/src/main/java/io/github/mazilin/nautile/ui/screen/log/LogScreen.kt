package io.github.mazilin.nautile.ui.screen.log

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import io.github.mazilin.nautile.R
import io.github.mazilin.nautile.domain.model.ScheduleViewMode
import io.github.mazilin.nautile.domain.model.StatsPeriod
import io.github.mazilin.nautile.domain.model.TimeCategoryId
import io.github.mazilin.nautile.domain.model.TimeLogId
import io.github.mazilin.nautile.ui.designsystem.NautileCalendarViewMenu
import io.github.mazilin.nautile.ui.designsystem.NautileDatePickerDialog
import io.github.mazilin.nautile.ui.designsystem.NautileDateStrip
import io.github.mazilin.nautile.ui.designsystem.NautileIconButton
import io.github.mazilin.nautile.ui.designsystem.NautilePageHeader
import io.github.mazilin.nautile.ui.designsystem.NautileTimelineGrid
import io.github.mazilin.nautile.ui.designsystem.calendarHeaderSubtitle
import io.github.mazilin.nautile.ui.theme.NautileMotion
import io.github.mazilin.nautile.ui.theme.NautileSpacing
import java.time.LocalDate

@Composable
fun LogScreen(
    state: LogUiState = LogUiState(),
    onOpenSettings: () -> Unit = {},
    onOpenLog: (TimeLogId) -> Unit = {},
    onOpenAction: () -> Unit = {},
    onNavigationVisibilityChanged: (Boolean) -> Unit = {},
    onToggleMode: () -> Unit = {},
    onDateSelected: (LocalDate) -> Unit = {},
    onViewModeSelected: (ScheduleViewMode) -> Unit = {},
    onGoToToday: () -> Unit = {},
    onSelectDayPeriod: () -> Unit = {},
    onSelectMonthPeriod: () -> Unit = {},
    onSelectYearPeriod: () -> Unit = {},
    onOpenPeriodPanel: () -> Unit = {},
    onToggleStatsParent: (TimeCategoryId) -> Unit = {},
    onLeaveScreen: () -> Unit = {},
    modifier: Modifier = Modifier,
    onStatsDateSelected: (LocalDate) -> Unit = {},
    onStatsGoToToday: () -> Unit = {},
    onStepStatsPeriod: (Int) -> Unit = {},
    onSelectWeekPeriod: () -> Unit = {},
) {
    val recordScroll = rememberScrollState()
    val statsScroll = rememberScrollState()
    val latestNavigationCallback by rememberUpdatedState(onNavigationVisibilityChanged)
    val latestLeaveCallback by rememberUpdatedState(onLeaveScreen)
    var datePickerMode by remember(state.mode) { mutableStateOf<LogMode?>(null) }
    DisposableEffect(Unit) { onDispose { latestLeaveCallback() } }

    LaunchedEffect(state.mode, state.scrollToNowKey) {
        latestNavigationCallback(true)
        if (state.mode == LogMode.RECORD) statsScroll.scrollTo(0)
    }

    val recordNavigationScroll = remember(recordScroll) {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && consumed.y != 0f) {
                    latestNavigationCallback(consumed.y > 0f || !recordScroll.canScrollBackward)
                }
                return Offset.Zero
            }
        }
    }
    Box(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            NautilePageHeader(
                title = "日志",
                subtitle = when (state.mode) {
                    LogMode.RECORD -> state.visibleRange.calendarHeaderSubtitle()
                    LogMode.STATS -> state.stats.range.calendarHeaderSubtitle()
                },
                subtitleMaxLines = 2,
                actions = {
                    val recording = state.mode == LogMode.RECORD
                    TextButton(
                        onClick = {
                            datePickerMode = null
                            onToggleMode()
                        },
                        modifier = Modifier.testTag("log_mode_toggle"),
                    ) {
                        Icon(painterResource(if (recording) R.drawable.ic_pie_chart else R.drawable.ic_schedule), null)
                        Text(if (recording) "统计" else "记录", Modifier.padding(start = NautileSpacing.space1))
                    }
                    if (recording) {
                        NautileCalendarViewMenu(
                            viewMode = state.viewMode,
                            onViewModeSelected = onViewModeSelected,
                            accessibilityPrefix = "日志视图",
                            buttonTestTag = "log_view_button",
                            optionTestTagPrefix = "log_view_mode_",
                            iconOnly = true,
                        )
                    } else {
                        StatsPeriodMenu(
                            period = state.stats.period,
                            onSelectDay = onSelectDayPeriod,
                            onSelectWeek = onSelectWeekPeriod,
                            onSelectMonth = onSelectMonthPeriod,
                            onSelectYear = onSelectYearPeriod,
                            onOpenCustom = onOpenPeriodPanel,
                        )
                    }
                    NautileIconButton(R.drawable.ic_settings, "设置", onOpenSettings, testTag = "settings_entry")
                },
            )
            Crossfade(state.mode, animationSpec = NautileMotion.StandardEffects, modifier = Modifier.weight(1f), label = "log_mode") { mode ->
                when (mode) {
                    LogMode.RECORD -> Column(Modifier.fillMaxSize()) {
                        val range = state.visibleRange
                        NautileDateStrip(
                            selectedDate = state.selectedDate,
                            today = state.today,
                            onDateSelected = onDateSelected,
                            onPickDateClick = { datePickerMode = LogMode.RECORD },
                            onTodayClick = onGoToToday,
                            pickDateTestTag = "log_pick_date_button",
                            stripTestTag = "log_date_strip",
                            todayTestTag = "log_today_button",
                            onPreviousDay = onDateSelected,
                            onNextDay = onDateSelected,
                            stepByWeek = state.viewMode == ScheduleViewMode.WEEK,
                            previousDayTestTag = "log_previous_day_button",
                            nextDayTestTag = "log_next_day_button",
                            dateCellTestTag = { "log_date_$it" },
                        )
                        NautileTimelineGrid(
                            dates = range.dates().toList(),
                            today = state.today,
                            now = state.now,
                            zoneId = state.zoneId,
                            items = remember(state.logs, range, state.now, state.zoneId) { state.timelineItems() },
                            onItemClick = onOpenLog,
                            modifier = Modifier.weight(1f).nestedScroll(recordNavigationScroll),
                            scrollState = recordScroll,
                            autoScrollToNowKey = state.scrollToNowKey,
                            gridTestTag = "log_time_grid",
                            columnTestTagPrefix = "log_grid_column_",
                            hourRowTestTagPrefix = "log_hour_row_",
                        )
                    }
                    LogMode.STATS -> Column(Modifier.fillMaxSize()) {
                        val stats = state.stats
                        val stepLabel = when (stats.period) {
                            is StatsPeriod.Day, is StatsPeriod.Custom -> "一天"
                            is StatsPeriod.Week -> "一周"
                            is StatsPeriod.Month -> "一个月"
                            is StatsPeriod.Year -> "一年"
                        }
                        key(stats.dateRefocusKey) {
                            NautileDateStrip(
                                selectedDate = stats.anchorDate,
                                today = stats.today,
                                maxDate = stats.today,
                                onDateSelected = onStatsDateSelected,
                                onPickDateClick = { datePickerMode = LogMode.STATS },
                                onTodayClick = onStatsGoToToday,
                                pickDateTestTag = "stats_pick_date_button",
                                stripTestTag = "stats_date_strip",
                                todayTestTag = "stats_today_button",
                                dateCellTestTag = { "stats_date_$it" },
                                onPreviousDay = { onStepStatsPeriod(-1) },
                                onNextDay = { onStepStatsPeriod(1) },
                                previousDayTestTag = "stats_period_previous",
                                nextDayTestTag = "stats_period_next",
                                previousDayContentDescription = "前$stepLabel",
                                nextDayContentDescription = "后$stepLabel",
                                nextStepEnabled = stats.canStepForward,
                            )
                        }
                        StatsContent(
                            state = stats,
                            categories = state.categories,
                            onToggleParent = onToggleStatsParent,
                            modifier = Modifier.weight(1f),
                            scrollState = statsScroll,
                        )
                    }
                }
            }
        }
        if (state.mode == LogMode.RECORD) {
            FloatingActionButton(
                onClick = onOpenAction,
                modifier = Modifier.align(Alignment.BottomEnd).padding(NautileSpacing.space4).testTag("add_log"),
                shape = MaterialTheme.shapes.large,
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ) { Icon(painterResource(R.drawable.ic_add), "添加日志") }
        }
    }
    datePickerMode?.let { mode ->
        val statsPicker = mode == LogMode.STATS
        NautileDatePickerDialog(
            visible = mode == state.mode,
            initialDate = if (statsPicker) state.stats.anchorDate else state.selectedDate,
            onDateSelected = if (statsPicker) onStatsDateSelected else onDateSelected,
            onDismissRequest = { datePickerMode = null },
            maxDate = if (statsPicker) state.stats.today else null,
            testTag = if (statsPicker) "stats_date_picker_dialog" else "log_date_picker_dialog",
        )
    }
}
