package io.github.mazilin.nautile.ui.screen.schedule

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import io.github.mazilin.nautile.domain.model.ScheduleTagId
import io.github.mazilin.nautile.ui.designsystem.NautileBottomSheet
import io.github.mazilin.nautile.ui.designsystem.NautileConfirmDialog
import io.github.mazilin.nautile.ui.designsystem.NautileDateTimePanel
import io.github.mazilin.nautile.ui.designsystem.NautileSheetFooter
import io.github.mazilin.nautile.ui.designsystem.NautileSheetHeader
import io.github.mazilin.nautile.ui.designsystem.SheetInputExclusion
import io.github.mazilin.nautile.ui.theme.NautileMotion
import io.github.mazilin.nautile.ui.theme.NautileSpacing
import java.time.LocalDate
import java.time.LocalTime

/**
 * 日程详情半屏（R7-G3；设计 06 §5.1/§5.2，覆盖 #8/#9/#11/#12/#13/#21）。
 *
 * - 编辑即保存，非法字段（空标题 / 结束不晚于开始）内联报错并阻止离开；
 * - 复用 DS-05 `NautileBottomSheet` + `NautileSheetHeader` + `NautileSheetFooter`（右下角对齐 `[删除日程]`）
 *   + `NautileConfirmDialog`（删除确认后关闭面板并由 ViewModel 发 Snackbar“已删除日程”）；
 * - `Crossfade` 每个分支以 `Column(Modifier.fillMaxWidth())` 包裹，彻底杜绝内容重叠；
 * - 只读展示真实来源（“手动创建”/“AI创建”/“导入”）；标签栏常显并仅保留原本关联的系统“课程表”标签。
 */
@Composable
fun ScheduleDetailSheet(
    state: ScheduleEditorUiState,
    onTitleChanged: (String) -> Unit,
    onCommitTitle: () -> Unit,
    onNoteChanged: (String) -> Unit,
    onCommitNote: () -> Unit,
    onStartDateSelected: (LocalDate) -> Unit,
    onEndDateSelected: (LocalDate) -> Unit,
    onTimeConfirmed: (ScheduleEditorField, LocalTime) -> Unit,
    onDateTimeApplied: (ScheduleEditorField, LocalDate, LocalTime) -> Unit = { field, date, time ->
        if (field == ScheduleEditorField.START) onStartDateSelected(date) else onEndDateSelected(date)
        onTimeConfirmed(field, time)
    },
    onTagSelected: (ScheduleTagId?) -> Unit,
    onCloseRequested: () -> Unit,
    onDelete: () -> Unit,
    onDismissRequest: () -> Unit,
    canDismiss: () -> Boolean,
    visible: Boolean = true,
    onExitFinished: () -> Unit = {},
) {
    var panelField by remember { mutableStateOf<ScheduleEditorField?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    val scrollState = rememberScrollState()
    val inputExclusion = remember { SheetInputExclusion() }

    LaunchedEffect(visible) {
        if (!visible) {
            panelField = null
            confirmDelete = false
            inputExclusion.clear()
        }
    }

    val dismissRequest: () -> Unit = {
        if (panelField != null) {
            inputExclusion.clear()
            panelField = null
        } else if (canDismiss()) {
            onDismissRequest()
        }
    }

    val sheetPadding = if (panelField != null) {
        PaddingValues(
            start = NautileSpacing.space2,
            end = NautileSpacing.space2,
            top = NautileSpacing.space2,
            bottom = NautileSpacing.space6,
        )
    } else {
        PaddingValues(
            start = NautileSpacing.space6,
            end = NautileSpacing.space6,
            top = NautileSpacing.space2,
            bottom = NautileSpacing.space6,
        )
    }

    NautileBottomSheet(
        visible = visible,
        onDismissRequest = dismissRequest,
        canDismiss = { if (panelField != null) true else canDismiss() },
        onDismissed = onExitFinished,
        contentModifier = Modifier
            .fillMaxWidth()
            .verticalScroll(scrollState),
        contentScrollState = scrollState,
        pullDownInputExclusion = inputExclusion,
        contentPadding = sheetPadding,
        pullDownEnabled = panelField == null,
        header = {
            if (panelField == null) {
                NautileSheetHeader(
                    title = "日程详情",
                    onClose = onCloseRequested,
                    closeTestTag = "schedule_close",
                    titleTestTag = "schedule_detail_sheet",
                )
            }
        },
        footer = {
            if (panelField == null) {
                NautileSheetFooter(
                    trailing = {
                        TextButton(
                            onClick = { confirmDelete = true },
                            enabled = !state.isSaving,
                            modifier = Modifier.testTag("schedule_delete"),
                        ) {
                            Text(
                                text = "删除日程",
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    },
                )
            }
        },
    ) {
        Crossfade(
            targetState = panelField,
            animationSpec = NautileMotion.StandardEffects,
            label = "schedule_detail_crossfade",
            modifier = Modifier.fillMaxWidth(),
        ) { currentField ->
            if (currentField == null) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    ScheduleEditorFields(
                        state = state,
                        showSourceRow = true,
                        onTitleChanged = onTitleChanged,
                        onTitleDone = onCommitTitle,
                        onTitleFocusLost = onCommitTitle,
                        onNoteChanged = onNoteChanged,
                        onCommitNote = onCommitNote,
                        onOpenDateTime = { selected ->
                            inputExclusion.clear()
                            panelField = selected
                        },
                        onTagSelected = onTagSelected,
                        inputExclusion = inputExclusion,
                    )
                    if (state.isSaving) {
                        Text(
                            text = "保存中…",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                val isStart = currentField == ScheduleEditorField.START
                Column(modifier = Modifier.fillMaxWidth()) {
                    NautileDateTimePanel(
                        title = if (isStart) "选择开始时间" else "选择结束时间",
                        date = if (isStart) state.startDate else state.endDate,
                        time = if (isStart) state.startTime else state.endTime,
                        onApply = { date, time ->
                            if (date != null && time != null) onDateTimeApplied(currentField, date, time)
                        },
                        onBackToForm = {
                            inputExclusion.clear()
                            panelField = null
                        },
                        allowOptionalTime = false,
                        allowClearDate = false,
                        backEnabled = visible,
                        inputExclusion = inputExclusion,
                    )
                }
            }
        }
    }

    NautileConfirmDialog(
        visible = confirmDelete,
        title = "删除日程？",
        message = "删除后不可恢复",
        confirmText = "删除",
        destructive = true,
        onConfirm = {
            confirmDelete = false
            onDelete()
        },
        onDismiss = { confirmDelete = false },
        confirmTestTag = "schedule_delete_confirm",
    )
}
