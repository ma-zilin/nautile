package io.github.mazilin.nautile.ui.screen.log

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import io.github.mazilin.nautile.R
import io.github.mazilin.nautile.domain.model.StatsPeriod
import io.github.mazilin.nautile.ui.designsystem.CalendarViewOption
import io.github.mazilin.nautile.ui.designsystem.NautileBottomSheet
import io.github.mazilin.nautile.ui.designsystem.NautileCalendarViewMenu
import io.github.mazilin.nautile.ui.designsystem.NautileDatePickerDialog
import io.github.mazilin.nautile.ui.designsystem.NautileDateTimeRow
import io.github.mazilin.nautile.ui.designsystem.NautileInlineError
import io.github.mazilin.nautile.ui.designsystem.NautileSheetFooter
import io.github.mazilin.nautile.ui.designsystem.NautileSheetHeader
import io.github.mazilin.nautile.ui.theme.NautileSpacing
import java.time.LocalDate

private enum class StatsPeriodOption { DAY, WEEK, MONTH, YEAR, CUSTOM }

private val statsPeriodOptions = listOf(
    CalendarViewOption(StatsPeriodOption.DAY, "日", R.drawable.ic_calendar_view_day, "stats_period_day"),
    CalendarViewOption(StatsPeriodOption.WEEK, "周", R.drawable.ic_view_week, "stats_period_week"),
    CalendarViewOption(StatsPeriodOption.MONTH, "月", R.drawable.ic_calendar_view_month, "stats_period_month"),
    CalendarViewOption(StatsPeriodOption.YEAR, "年", R.drawable.ic_date_range, "stats_period_year"),
    CalendarViewOption(StatsPeriodOption.CUSTOM, "自定义", R.drawable.ic_tune, "stats_period_custom"),
)

@Composable
internal fun StatsPeriodMenu(
    period: StatsPeriod,
    onSelectDay: () -> Unit,
    onSelectWeek: () -> Unit,
    onSelectMonth: () -> Unit,
    onSelectYear: () -> Unit,
    onOpenCustom: () -> Unit,
) {
    val selected = when (period) {
        is StatsPeriod.Day -> StatsPeriodOption.DAY
        is StatsPeriod.Week -> StatsPeriodOption.WEEK
        is StatsPeriod.Month -> StatsPeriodOption.MONTH
        is StatsPeriod.Year -> StatsPeriodOption.YEAR
        is StatsPeriod.Custom -> StatsPeriodOption.CUSTOM
    }
    NautileCalendarViewMenu(
        selectedValue = selected,
        options = statsPeriodOptions,
        onSelected = {
            when (it) {
                StatsPeriodOption.DAY -> onSelectDay()
                StatsPeriodOption.WEEK -> onSelectWeek()
                StatsPeriodOption.MONTH -> onSelectMonth()
                StatsPeriodOption.YEAR -> onSelectYear()
                StatsPeriodOption.CUSTOM -> onOpenCustom()
            }
        },
        buttonContentDescription = { "切换统计周期，当前：${it.label}" },
        buttonTestTag = "stats_period_menu",
        iconOnly = true,
        minButtonHeight = NautileSpacing.space8,
    )
}

@Composable
fun StatsPeriodOverlayHost(
    visible: Boolean,
    state: StatsUiState,
    onStartChanged: (LocalDate) -> Unit,
    onEndChanged: (LocalDate) -> Unit,
    onConfirmPeriod: () -> Unit,
    onDismissPeriodPanel: () -> Unit,
) {
    var lastVisible by remember { mutableStateOf(false) }
    var snapshot by remember { mutableStateOf(state) }
    if (visible) {
        lastVisible = true
        snapshot = state
    }
    if (lastVisible) {
        StatsPeriodPanel(
            state = snapshot,
            visible = visible,
            onStartChanged = onStartChanged,
            onEndChanged = onEndChanged,
            onConfirm = onConfirmPeriod,
            onDismissRequest = onDismissPeriodPanel,
            onExitFinished = { if (!visible) lastVisible = false },
        )
    }
}

/** 自定义周期只选择日期，范围校验由统计状态提供。 */
@Composable
fun StatsPeriodPanel(
    state: StatsUiState,
    visible: Boolean,
    onStartChanged: (LocalDate) -> Unit,
    onEndChanged: (LocalDate) -> Unit,
    onConfirm: () -> Unit,
    onDismissRequest: () -> Unit,
    onExitFinished: () -> Unit = {},
) {
    var selectingStart by remember(visible) { mutableStateOf<Boolean?>(null) }
    val scroll = rememberScrollState()
    NautileBottomSheet(
        visible = visible,
        onDismissRequest = onDismissRequest,
        canDismiss = { true },
        onDismissed = onExitFinished,
        contentModifier = Modifier.fillMaxWidth().verticalScroll(scroll),
        contentScrollState = scroll,
        header = {
            NautileSheetHeader(
                title = "选择统计范围",
                onClose = onDismissRequest,
                closeTestTag = "stats_period_close",
                titleTestTag = "stats_period_panel",
            )
        },
        footer = {
            NautileSheetFooter {
                TextButton(onClick = onDismissRequest, modifier = Modifier.testTag("stats_custom_cancel")) { Text("取消") }
                Button(
                    onClick = onConfirm,
                    enabled = state.customStart != null && state.customEnd != null && state.validationError == null,
                    modifier = Modifier.testTag("stats_custom_confirm"),
                ) { Text("确定") }
            }
        },
    ) {
        NautileDateTimeRow(
            "开始", state.customStart?.toString() ?: "未选择", { selectingStart = true },
            contentDescription = "选择开始日期", testTag = "stats_custom_start",
        )
        NautileDateTimeRow(
            "结束", state.customEnd?.toString() ?: "未选择", { selectingStart = false },
            contentDescription = "选择结束日期", testTag = "stats_custom_end",
        )
        NautileInlineError(state.validationError, testTag = "stats_custom_error")
        if (state.validationError == null) {
            Text("最长 366 天，结束日期不晚于今天", style = MaterialTheme.typography.bodySmall)
        }
    }
    selectingStart?.let { start ->
        NautileDatePickerDialog(
            visible = visible,
            initialDate = (if (start) state.customStart else state.customEnd) ?: state.today,
            onDateSelected = if (start) onStartChanged else onEndChanged,
            onDismissRequest = { selectingStart = null },
            maxDate = state.today,
            testTag = "stats_date_panel",
        )
    }
}
