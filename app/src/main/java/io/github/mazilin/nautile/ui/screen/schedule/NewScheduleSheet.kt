package io.github.mazilin.nautile.ui.screen.schedule

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import io.github.mazilin.nautile.domain.model.ScheduleTagId
import io.github.mazilin.nautile.ui.designsystem.NautileBottomSheet
import io.github.mazilin.nautile.ui.designsystem.NautileDateTimePanel
import io.github.mazilin.nautile.ui.designsystem.NautileDateTimeRow
import io.github.mazilin.nautile.ui.designsystem.NautileInlineError
import io.github.mazilin.nautile.ui.designsystem.NautileSheetFooter
import io.github.mazilin.nautile.ui.designsystem.NautileSheetHeader
import io.github.mazilin.nautile.ui.designsystem.SheetInputExclusion
import io.github.mazilin.nautile.ui.designsystem.formatNautileDateTime
import io.github.mazilin.nautile.ui.designsystem.sheetInputArea
import io.github.mazilin.nautile.ui.theme.NautileMotion
import io.github.mazilin.nautile.ui.theme.NautileSpacing
import java.time.LocalDate
import java.time.LocalTime

/**
 * 新建日程半屏（R7-G3；设计 06 §5.1/§5.2，覆盖 #8/#9/#10/#12/#13/#21）。
 *
 * - 复用 DS-05 `NautileBottomSheet`（内置 `animateContentSize(ContainerExpand)`）+
 *   `NautileSheetHeader` + `NautileSheetFooter`（右下角对齐 `[取消][创建]`）；
 * - `Crossfade` 每个分支以 `Column(Modifier.fillMaxWidth())` 包裹，根除按钮与字段重叠（#12）；
 * - 起止时间使用两行 DS-03 `NautileDateTimeRow` 并切入共享 `NautileDateTimePanel(allowOptionalTime = false)`；
 * - 新建打开时标题为空绝不标红，且允许随时下拉/遮罩/系统返回无障碍退出丢弃草稿（#13）；
 * - 不渲染来源行（落库固定手动创建），标签栏常显并隐藏系统“课程表”标签（#8/#10）。
 */
@Composable
fun NewScheduleSheet(
    state: ScheduleEditorUiState,
    onTitleChanged: (String) -> Unit,
    onNoteChanged: (String) -> Unit,
    onStartDateSelected: (LocalDate) -> Unit,
    onEndDateSelected: (LocalDate) -> Unit,
    onTimeConfirmed: (ScheduleEditorField, LocalTime) -> Unit,
    onDateTimeApplied: (ScheduleEditorField, LocalDate, LocalTime) -> Unit = { field, date, time ->
        if (field == ScheduleEditorField.START) onStartDateSelected(date) else onEndDateSelected(date)
        onTimeConfirmed(field, time)
    },
    onTagSelected: (ScheduleTagId?) -> Unit,
    onCreate: () -> Unit,
    onCancel: () -> Unit,
    onDismissRequest: () -> Unit,
    canDismiss: () -> Boolean,
    visible: Boolean = true,
    onExitFinished: () -> Unit = {},
) {
    var panelField by remember { mutableStateOf<ScheduleEditorField?>(null) }
    val scrollState = rememberScrollState()
    val inputExclusion = remember { SheetInputExclusion() }

    LaunchedEffect(visible) {
        if (!visible) {
            panelField = null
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
                    title = "新建日程",
                    onClose = dismissRequest,
                    closeTestTag = "new_schedule_close",
                    closeEnabled = !state.isSaving,
                    titleTestTag = "new_schedule_sheet",
                )
            }
        },
        footer = {
            if (panelField == null) {
                NautileSheetFooter(
                    trailing = {
                        TextButton(
                            onClick = onCancel,
                            enabled = !state.isSaving,
                            modifier = Modifier.testTag("schedule_cancel"),
                        ) {
                            Text("取消")
                        }
                        Button(
                            onClick = onCreate,
                            enabled = !state.isSaving,
                            modifier = Modifier.testTag("schedule_create"),
                        ) {
                            Text("创建")
                        }
                    },
                )
            }
        },
    ) {
        Crossfade(
            targetState = panelField,
            animationSpec = NautileMotion.StandardEffects,
            label = "schedule_create_crossfade",
            modifier = Modifier.fillMaxWidth(),
        ) { currentField ->
            if (currentField == null) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    ScheduleEditorFields(
                        state = state,
                        showSourceRow = false,
                        onTitleChanged = onTitleChanged,
                        onTitleDone = onCreate,
                        onTitleFocusLost = {},
                        onNoteChanged = onNoteChanged,
                        onCommitNote = {},
                        onOpenDateTime = { selected ->
                            inputExclusion.clear()
                            panelField = selected
                        },
                        onTagSelected = onTagSelected,
                        inputExclusion = inputExclusion,
                    )
                    if (state.isSaving) {
                        Text(
                            text = "创建中…",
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
}

/**
 * 新建/详情共用的字段区（标题、备注、单行起止日期时间、可选只读来源、常显标签栏、内联错误）。
 */
@Composable
internal fun ScheduleEditorFields(
    state: ScheduleEditorUiState,
    showSourceRow: Boolean,
    onTitleChanged: (String) -> Unit,
    onTitleDone: () -> Unit,
    onTitleFocusLost: () -> Unit,
    onNoteChanged: (String) -> Unit,
    onCommitNote: () -> Unit,
    onOpenDateTime: (ScheduleEditorField) -> Unit,
    onTagSelected: (ScheduleTagId?) -> Unit,
    modifier: Modifier = Modifier,
    inputExclusion: SheetInputExclusion? = null,
) {
    val focusManager = LocalFocusManager.current
    var titleHadFocus by remember { mutableStateOf(false) }
    var noteHadFocus by remember { mutableStateOf(false) }
    val titleError = state.visibleTitleError

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(NautileSpacing.space2),
    ) {
        OutlinedTextField(
            value = state.title,
            onValueChange = onTitleChanged,
            label = { Text("标题") },
            singleLine = true,
            isError = titleError != null,
            supportingText = titleError?.let { message ->
                {
                    NautileInlineError(
                        message = message,
                        testTag = "schedule_title_error",
                    )
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(
                onDone = {
                    focusManager.clearFocus()
                    onTitleDone()
                },
            ),
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { focus ->
                    if (focus.isFocused) {
                        titleHadFocus = true
                    } else if (titleHadFocus) {
                        titleHadFocus = false
                        onTitleFocusLost()
                    }
                }
                .then(
                    if (inputExclusion != null) {
                        Modifier.sheetInputArea(inputExclusion, "schedule_title")
                    } else {
                        Modifier
                    },
                )
                .testTag("schedule_title_field"),
        )
        OutlinedTextField(
            value = state.note,
            onValueChange = onNoteChanged,
            label = { Text("备注（可选）") },
            minLines = 1,
            maxLines = 3,
            textStyle = MaterialTheme.typography.bodySmall,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(
                onDone = {
                    focusManager.clearFocus()
                    onCommitNote()
                },
            ),
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { focus ->
                    if (focus.isFocused) {
                        noteHadFocus = true
                    } else if (noteHadFocus) {
                        noteHadFocus = false
                        onCommitNote()
                    }
                }
                .then(
                    if (inputExclusion != null) {
                        Modifier.sheetInputArea(inputExclusion, "schedule_note")
                    } else {
                        Modifier
                    },
                )
                .testTag("schedule_note_field"),
        )

        NautileDateTimeRow(
            label = "开始",
            valueText = formatNautileDateTime(state.startDate, state.startTime),
            onClick = { onOpenDateTime(ScheduleEditorField.START) },
            testTag = "schedule_start_datetime",
        )
        NautileDateTimeRow(
            label = "结束",
            valueText = formatNautileDateTime(state.endDate, state.endTime),
            onClick = { onOpenDateTime(ScheduleEditorField.END) },
            testTag = "schedule_end_datetime",
        )
        NautileInlineError(
            message = state.rangeError,
            modifier = Modifier.fillMaxWidth(),
            testTag = "schedule_validation_error",
        )

        if (showSourceRow) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = NautileSpacing.space12),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "来源",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = state.sourceLabel,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("schedule_source_value"),
                )
            }
        }

        // 标签栏常显：新建仅展示“无标签”+用户自定义标签（隐藏系统“课程表”）；详情额外只读保留原本已关联的系统标签。
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = NautileSpacing.space12)
                .horizontalScroll(rememberScrollState())
                .selectableGroup()
                .testTag("schedule_tag_row"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(NautileSpacing.space2),
        ) {
            Text(
                text = "标签",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            FilterChip(
                selected = state.tagId == null,
                onClick = { onTagSelected(null) },
                label = { Text("无标签") },
                modifier = Modifier.testTag("schedule_tag_none"),
            )
            state.preservedSystemTag?.let { systemTag ->
                FilterChip(
                    selected = state.tagId == systemTag.id,
                    onClick = {},
                    label = { Text(systemTag.name) },
                    modifier = Modifier.testTag("schedule_tag_${systemTag.id.value}"),
                )
            }
            state.userTags.forEach { tag ->
                FilterChip(
                    selected = state.tagId == tag.id,
                    onClick = { onTagSelected(tag.id) },
                    label = { Text(tag.name) },
                    modifier = Modifier.testTag("schedule_tag_${tag.id.value}"),
                )
            }
        }
        if (state.mode == ScheduleEditorMode.CREATE && state.userTags.isEmpty()) {
            Text(
                text = "可在设置 > 标签管理中添加",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        val distinctSaveError = state.saveError
            ?.takeIf { it != titleError && it != state.rangeError }
        NautileInlineError(
            message = distinctSaveError,
            modifier = Modifier.fillMaxWidth(),
            testTag = "schedule_save_error",
        )
    }
}
