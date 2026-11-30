package io.github.mazilin.nautile.ui.screen.log

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import io.github.mazilin.nautile.domain.rule.TimeLogRules
import io.github.mazilin.nautile.ui.designsystem.NautileBottomSheet
import io.github.mazilin.nautile.ui.designsystem.NautileDateTimePanel
import io.github.mazilin.nautile.ui.designsystem.NautileInlineError
import io.github.mazilin.nautile.ui.designsystem.NautileSheetFooter
import io.github.mazilin.nautile.ui.designsystem.NautileSheetHeader
import io.github.mazilin.nautile.ui.designsystem.SheetInputExclusion
import io.github.mazilin.nautile.ui.theme.NautileMotion

@Composable
internal fun LogDetailSheet(
    draft: LogDetailUiState,
    state: LogUiState,
    viewModel: LogViewModel,
    visible: Boolean,
    onClose: () -> Unit,
    onExitFinished: () -> Unit,
    onNavigateToCategoryManagement: () -> Unit,
) {
    var page by remember { mutableStateOf(LogSheetPage.FORM) }
    var confirmDelete by remember { mutableStateOf(false) }
    val scroll = rememberScrollState()
    val inputExclusion = remember { SheetInputExclusion() }
    LaunchedEffect(page) { scroll.scrollTo(0) }
    LogSheetBackHandler(visible && page == LogSheetPage.CATEGORY) { page = LogSheetPage.FORM }
    val dismiss = { if (viewModel.dismissDetail()) onClose() }
    val timeError = draft.timeError(state.now, state.zoneId)
    NautileBottomSheet(
        visible = visible,
        onDismissRequest = dismiss,
        canDismiss = viewModel::canDismissDetail,
        onDismissed = onExitFinished,
        modifier = Modifier.testTag("log_detail_sheet"),
        contentModifier = Modifier.verticalScroll(scroll),
        contentScrollState = scroll,
        pullDownInputExclusion = inputExclusion,
        header = {
            if (page == LogSheetPage.FORM) {
                NautileSheetHeader(title = "记录详情", onClose = dismiss, closeTestTag = "log_detail_close")
            }
        },
        footer = {
            if (page == LogSheetPage.FORM) {
                NautileSheetFooter {
                    TextButton(
                        onClick = { confirmDelete = true },
                        enabled = !draft.running && !draft.isSaving && timeError == null,
                        modifier = Modifier.testTag("log_detail_delete"),
                    ) { Text("删除记录", color = if (draft.running || draft.isSaving || timeError != null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error) }
                }
            }
        },
    ) {
        Crossfade(page, animationSpec = NautileMotion.StandardEffects, label = "日志详情") { current ->
            when (current) {
                LogSheetPage.FORM -> Column {
                    LogCategoryRow(state.categoryPath(draft.categoryId), "log_detail_category") {
                        if (draft.running) viewModel.onDetailEditBlocked() else if (!draft.isSaving) page = LogSheetPage.CATEGORY
                    }
                    LogDateTimeRows(draft.startDate, draft.startTime, draft.endDate, draft.endTime, "log_detail") {
                        if (draft.running) viewModel.onDetailEditBlocked() else if (!draft.isSaving) page = it
                    }
                    if (draft.running) {
                        val elapsed = draft.startInstant(state.zoneId)?.let { TimeLogRules.elapsed(it, state.now) }
                        Text("计时中 · ${elapsed?.let(::formatElapsedText).orEmpty()}", modifier = Modifier.testTag("log_detail_running"))
                    }
                    NautileInlineError(timeError ?: draft.saveError, testTag = if (page == current) "log_detail_validation" else null)
                }
                LogSheetPage.CATEGORY -> LogCategoryList(
                    categories = state.categories,
                    selected = draft.categoryId,
                    tagPrefix = "log_detail_picker",
                    onSelect = { viewModel.onDetailCategorySelected(it); page = LogSheetPage.FORM },
                    onNavigateToCategoryManagement = {
                        if (viewModel.dismissDetail()) { onClose(); onNavigateToCategoryManagement() }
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
                                if (date != null && time != null) viewModel.onDetailDateTimeApplied(start, date, time)
                            },
                            onBackToForm = { page = LogSheetPage.FORM },
                            maxDate = state.today,
                            backEnabled = visible && page == current,
                            inputExclusion = inputExclusion,
                        )
                        if (page == current) {
                            NautileInlineError(draft.timeError(state.now, state.zoneId), testTag = "log_detail_validation")
                        }
                    }
                }
            }
        }
    }
    if (confirmDelete && visible) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("删除这条记录？") },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; viewModel.deleteLog(onClose) }, modifier = Modifier.testTag("log_detail_delete_confirm")) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
        )
    }
}
