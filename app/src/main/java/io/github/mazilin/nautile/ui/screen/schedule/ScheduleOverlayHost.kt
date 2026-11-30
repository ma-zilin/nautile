package io.github.mazilin.nautile.ui.screen.schedule

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

/**
 * 日程新建/详情覆盖层宿主（R7-G3）。
 *
 * - 只渲染一个主覆盖层；新建与详情互斥，不叠第二层遮罩（NO-08）；
 * - 覆盖层关闭后保留最后一次状态快照用于退出动效，动效结束才释放（CMP-19）；
 * - 新建模式允许随时下拉/点遮罩/取消退出并丢弃草稿；详情模式非法字段由 ViewModel 拦截并内联提示。
 */
@Composable
fun ScheduleOverlayHost(
    viewModel: ScheduleViewModel,
    editor: ScheduleEditorUiState?,
    onOverlayClosed: () -> Unit,
) {
    var lastEditor by remember { mutableStateOf(editor) }
    if (editor != null) lastEditor = editor
    val visible = editor != null

    lastEditor?.let { state ->
        val onExitFinished = {
            if (editor == null) lastEditor = null
        }
        when (state.mode) {
            ScheduleEditorMode.CREATE -> NewScheduleSheet(
                state = state,
                onTitleChanged = viewModel::onEditorTitleChanged,
                onNoteChanged = viewModel::onEditorNoteChanged,
                onStartDateSelected = viewModel::onEditorStartDateSelected,
                onEndDateSelected = viewModel::onEditorEndDateSelected,
                onTimeConfirmed = viewModel::onEditorTimeConfirmed,
                onDateTimeApplied = viewModel::onEditorDateTimeApplied,
                onTagSelected = viewModel::onTagSelected,
                onCreate = { viewModel.createNew(onOverlayClosed) },
                onCancel = {
                    viewModel.closeEditor()
                    onOverlayClosed()
                },
                onDismissRequest = {
                    if (viewModel.dismissEditor()) onOverlayClosed()
                },
                canDismiss = { viewModel.canDismissEditor() },
                visible = visible,
                onExitFinished = onExitFinished,
            )

            ScheduleEditorMode.EDIT -> ScheduleDetailSheet(
                state = state,
                onTitleChanged = viewModel::onEditorTitleChanged,
                onCommitTitle = viewModel::commitEditorTitle,
                onNoteChanged = viewModel::onEditorNoteChanged,
                onCommitNote = viewModel::commitEditorNote,
                onStartDateSelected = viewModel::onEditorStartDateSelected,
                onEndDateSelected = viewModel::onEditorEndDateSelected,
                onTimeConfirmed = viewModel::onEditorTimeConfirmed,
                onDateTimeApplied = viewModel::onEditorDateTimeApplied,
                onTagSelected = viewModel::onTagSelected,
                onCloseRequested = {
                    if (viewModel.dismissEditor()) onOverlayClosed()
                },
                onDelete = { viewModel.deleteSchedule(onOverlayClosed) },
                onDismissRequest = {
                    if (viewModel.dismissEditor()) onOverlayClosed()
                },
                canDismiss = { viewModel.canDismissEditor() },
                visible = visible,
                onExitFinished = onExitFinished,
            )
        }
    }
}
