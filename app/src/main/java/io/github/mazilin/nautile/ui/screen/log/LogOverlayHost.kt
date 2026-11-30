package io.github.mazilin.nautile.ui.screen.log

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

/** 关闭时保留上一个草稿，直到共享底板完成退出动效。 */
@Composable
fun LogOverlayHost(
    viewModel: LogViewModel,
    editor: LogEditorUiState?,
    detail: LogDetailUiState?,
    uiState: LogUiState,
    onNavigateToCategoryManagement: () -> Unit,
    onOverlayClosed: () -> Unit,
) {
    var lastEditor by remember { mutableStateOf(editor) }
    if (editor != null) lastEditor = editor
    var lastDetail by remember { mutableStateOf(detail) }
    if (detail != null) lastDetail = detail
    when {
        editor != null || (detail == null && lastEditor != null) -> lastEditor?.let {
            LogActionSheet(
                draft = it,
                state = uiState,
                viewModel = viewModel,
                visible = editor != null,
                onClose = onOverlayClosed,
                onExitFinished = { if (editor == null) lastEditor = null },
                onNavigateToCategoryManagement = onNavigateToCategoryManagement,
            )
        }
        else -> lastDetail?.let {
            key(it.logId) {
                LogDetailSheet(
                    draft = it,
                    state = uiState,
                    viewModel = viewModel,
                    visible = detail != null,
                    onClose = onOverlayClosed,
                    onExitFinished = { if (detail == null) lastDetail = null },
                    onNavigateToCategoryManagement = onNavigateToCategoryManagement,
                )
            }
        }
    }
}
