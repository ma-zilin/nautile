package io.github.mazilin.nautile.ui.screen.log

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import io.github.mazilin.nautile.ui.designsystem.NautileBottomSheet
import io.github.mazilin.nautile.ui.designsystem.NautileDateTimePanel
import io.github.mazilin.nautile.ui.designsystem.NautileDateTimeRow
import io.github.mazilin.nautile.ui.designsystem.NautileInlineError
import io.github.mazilin.nautile.ui.designsystem.NautileSheetFooter
import io.github.mazilin.nautile.ui.designsystem.NautileSheetHeader
import io.github.mazilin.nautile.ui.designsystem.SheetInputExclusion
import io.github.mazilin.nautile.ui.theme.NautileMotion
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter

internal enum class LogSheetPage { FORM, CATEGORY, START, END }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LogActionSheet(
    draft: LogEditorUiState,
    state: LogUiState,
    viewModel: LogViewModel,
    visible: Boolean,
    onClose: () -> Unit,
    onExitFinished: () -> Unit,
    onNavigateToCategoryManagement: () -> Unit,
) {
    var manual by remember { mutableStateOf(false) }
    var page by remember { mutableStateOf(LogSheetPage.FORM) }
    val scroll = rememberScrollState()
    val inputExclusion = remember { SheetInputExclusion() }
    LaunchedEffect(page, manual) { scroll.scrollTo(0) }
    LogSheetBackHandler(visible && page == LogSheetPage.CATEGORY) { page = LogSheetPage.FORM }
    val dismiss = { if (viewModel.dismissEditor()) onClose() }
    val timeError = draft.timeError(state.now, state.zoneId)
    NautileBottomSheet(
        visible = visible,
        onDismissRequest = dismiss,
        canDismiss = viewModel::canDismissEditor,
        onDismissed = onExitFinished,
        modifier = Modifier.testTag("log_action_sheet"),
        contentModifier = Modifier.verticalScroll(scroll),
        contentScrollState = scroll,
        pullDownInputExclusion = inputExclusion,
        header = {
            if (page == LogSheetPage.FORM) {
                NautileSheetHeader(
                    title = "记录时间",
                    onClose = dismiss,
                    closeTestTag = "log_action_close",
                    closeEnabled = !draft.isSaving,
                )
                PrimaryTabRow(selectedTabIndex = if (manual) 1 else 0) {
                    Tab(!manual, { manual = false }, enabled = !draft.isSaving, modifier = Modifier.testTag("log_tab_timer"), text = { Text("计时") })
                    Tab(manual, { manual = true }, enabled = !draft.isSaving, modifier = Modifier.testTag("log_tab_manual"), text = { Text("补录") })
                }
            }
        },
        footer = {
            if (page == LogSheetPage.FORM) {
                NautileSheetFooter {
                    if (manual) {
                        TextButton(onClick = dismiss, enabled = !draft.isSaving, modifier = Modifier.testTag("log_manual_cancel")) { Text("取消") }
                        Button(
                            onClick = { viewModel.createManual(onClose) },
                            enabled = timeError == null && !draft.isSaving,
                            modifier = Modifier.testTag("log_manual_save"),
                        ) { Text("保存") }
                    } else {
                        TextButton(onClick = dismiss, enabled = !draft.isSaving, modifier = Modifier.testTag("log_timer_cancel")) { Text("取消") }
                        Button(
                            onClick = { viewModel.confirmTimerSelection(dismiss) },
                            enabled = draft.timerSelection.isNotEmpty() && !draft.isSaving,
                            modifier = Modifier.testTag("log_timer_start"),
                        ) { Text("开始计时") }
                    }
                }
            }
        },
    ) {
        Crossfade(page, animationSpec = NautileMotion.StandardEffects, label = "日志操作面板") { current ->
            when (current) {
                LogSheetPage.FORM -> Column {
                    if (manual) {
                        LogCategoryRow(state.categoryPath(draft.categoryId), "log_manual_category") {
                            if (!draft.isSaving) page = LogSheetPage.CATEGORY
                        }
                        LogDateTimeRows(draft.startDate, draft.startTime, draft.endDate, draft.endTime, "log_manual") {
                            if (!draft.isSaving) page = it
                        }
                        NautileInlineError(timeError ?: draft.saveError, testTag = if (page == current) "log_manual_validation" else null)
                    } else {
                        LogCategoryList(
                            categories = state.categories,
                            running = state.running.mapTo(mutableSetOf()) { it.categoryId },
                            tagPrefix = "log_timer",
                            onSelect = viewModel::onToggleTimerSelection,
                            checkedIds = draft.timerSelection,
                            enabled = !draft.isSaving,
                            onNavigateToCategoryManagement = {
                                if (viewModel.dismissEditor()) {
                                    onClose()
                                    onNavigateToCategoryManagement()
                                }
                            },
                        )
                        NautileInlineError(draft.timerError, testTag = "log_timer_error")
                    }
                }
                LogSheetPage.CATEGORY -> LogCategoryList(
                    categories = state.categories,
                    selected = draft.categoryId,
                    tagPrefix = "log_manual_picker",
                    onSelect = { viewModel.onEditorCategorySelected(it); page = LogSheetPage.FORM },
                    onNavigateToCategoryManagement = {
                        if (viewModel.dismissEditor()) {
                            onClose()
                            onNavigateToCategoryManagement()
                        }
                    },
                    onBack = { page = LogSheetPage.FORM },
                )
                LogSheetPage.START, LogSheetPage.END -> {
                    val start = current == LogSheetPage.START
                    Column {
                        NautileDateTimePanel(
                            title = if (start) "开始时间" else "结束时间",
                            date = if (start) draft.startDate else draft.endDate,
                            time = if (start) draft.startTime else draft.endTime,
                            onApply = { date, time ->
                                if (date != null && time != null) viewModel.onEditorDateTimeApplied(start, date, time)
                            },
                            onBackToForm = { page = LogSheetPage.FORM },
                            maxDate = state.today,
                            backEnabled = visible && page == current,
                            inputExclusion = inputExclusion,
                        )
                        if (page == current) {
                            NautileInlineError(draft.timeError(state.now, state.zoneId), testTag = "log_manual_validation")
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun LogDateTimeRows(
    startDate: LocalDate,
    startTime: LocalTime?,
    endDate: LocalDate,
    endTime: LocalTime?,
    tagPrefix: String,
    onOpen: (LogSheetPage) -> Unit,
) {
    NautileDateTimeRow("开始", logDateTimeLabel(startDate, startTime), { onOpen(LogSheetPage.START) }, testTag = "${tagPrefix}_start_datetime")
    NautileDateTimeRow("结束", logDateTimeLabel(endDate, endTime), { onOpen(LogSheetPage.END) }, testTag = "${tagPrefix}_end_datetime")
}

private fun logDateTimeLabel(date: LocalDate, time: LocalTime?): String =
    time?.let { date.atTime(it).format(LOG_DATE_TIME_FORMAT) } ?: "计时中"

private val LOG_DATE_TIME_FORMAT = DateTimeFormatter.ofPattern("M月d日 HH:mm")

@Composable
internal fun LogSheetBackHandler(enabled: Boolean, onBack: () -> Unit) {
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    BackHandler(enabled = enabled && !imeVisible, onBack = onBack)
}
