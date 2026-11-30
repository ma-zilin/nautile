package io.github.mazilin.nautile.ui.screen.settings

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import io.github.mazilin.nautile.R
import io.github.mazilin.nautile.domain.repository.TaskTagUsage
import io.github.mazilin.nautile.ui.designsystem.NautileBottomSheet
import io.github.mazilin.nautile.ui.designsystem.NautileConfirmDialog
import io.github.mazilin.nautile.ui.designsystem.NautileIconButton
import io.github.mazilin.nautile.ui.designsystem.NautileInlineError
import io.github.mazilin.nautile.ui.designsystem.NautileSettingsRow
import io.github.mazilin.nautile.ui.designsystem.NautileSettingsScaffold
import io.github.mazilin.nautile.ui.designsystem.NautileSheetFooter
import io.github.mazilin.nautile.ui.designsystem.NautileSheetHeader
import io.github.mazilin.nautile.ui.designsystem.SheetInputExclusion
import io.github.mazilin.nautile.ui.designsystem.sheetInputArea
import io.github.mazilin.nautile.ui.theme.NautileSpacing

/**
 * 标签管理全屏子页（R7 Q2；设计 06 §5.5，DS-06）。
 *
 * - 100% 复用 `NautileSettingsScaffold` + `NautileSettingsRow` + `NautileBottomSheet` + `NautileConfirmDialog`；
 * - 系统标签（如“课程表”）展示 `{N} 条日程` 与行尾“系统”徽标，不可点击改名且不渲染删除按钮；
 * - 用户标签可点击整行改名，点击行尾删除图标弹出二次确认对话框，删除后关联日程平滑转为无标签。
 */
@Composable
fun TagManagementScreen(
    state: TagManagementUiState,
    onBack: () -> Unit,
    onCreate: () -> Unit,
    onEdit: (TagManagementRow) -> Unit,
    onRequestDelete: (TagManagementRow) -> Unit,
    onNameChanged: (String) -> Unit,
    onSave: () -> Unit,
    onCloseEdit: () -> Unit,
    onConfirmDelete: () -> Unit,
    onDismissDeleteConfirm: () -> Unit,
    modifier: Modifier = Modifier,
    onCreateTaskTag: () -> Unit = {},
    onEditTaskTag: (TaskTagUsage) -> Unit = {},
    onRequestDeleteTaskTag: (TaskTagUsage) -> Unit = {},
) {
    var lastEdit by remember { mutableStateOf(state.edit) }
    if (state.edit != null) lastEdit = state.edit

    NautileSettingsScaffold(
        title = "标签管理",
        onBack = onBack,
        backTestTag = "tag_management_back",
        modifier = modifier,
        actions = {
            NautileIconButton(
                iconRes = R.drawable.ic_add,
                contentDescription = if (state.taskTagsEnabled) "添加日程标签" else "添加标签",
                onClick = onCreate,
                testTag = "tag_add_button",
            )
        },
    ) {
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            if (state.taskTagsEnabled) {
                item("task_tag_section") {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = NautileSpacing.space4),
                    ) {
                        Text("待办标签", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        NautileIconButton(
                            iconRes = R.drawable.ic_add,
                            contentDescription = "添加待办标签",
                            onClick = onCreateTaskTag,
                            testTag = "task_tag_add_button",
                        )
                    }
                }
                items(state.taskRows, key = { "task_tag_${it.tag.id.value}" }) { row ->
                    NautileSettingsRow(
                        title = row.tag.name,
                        subtitle = "${row.taskCount} 条待办",
                        onClick = { onEditTaskTag(row) },
                        showDivider = true,
                        testTag = "task_tag_row_${row.tag.id.value}",
                        trailing = {
                            NautileIconButton(
                                iconRes = R.drawable.ic_delete,
                                contentDescription = "删除待办标签",
                                onClick = { onRequestDeleteTaskTag(row) },
                                testTag = "task_tag_delete_${row.tag.id.value}",
                            )
                        },
                    )
                }
                item("schedule_tag_section") {
                    Text(
                        "日程标签",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(NautileSpacing.space4),
                    )
                }
            }
            items(state.rows, key = { it.tag.id.value }) { row ->
                TagManagementRowItem(
                    row = row,
                    onEdit = { onEdit(row) },
                    onDelete = { onRequestDelete(row) },
                )
            }
            item(key = "tag_management_hint") {
                Text(
                    text = "提示：系统标签不可修改或删除；删除自定义标签不会删除关联日程。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(NautileSpacing.space4),
                )
            }
        }
    }

    lastEdit?.let { edit ->
        TagEditSheet(
            state = edit,
            visible = state.edit != null,
            onNameChanged = onNameChanged,
            onSave = onSave,
            onCancel = onCloseEdit,
            onDismissRequest = onCloseEdit,
            onExitFinished = { if (state.edit == null) lastEdit = null },
        )
    }

    state.pendingDelete?.let { row ->
        NautileConfirmDialog(
            visible = true,
            title = "删除标签？",
            message = "删除后，关联的 ${row.eventCount} 条日程将变为无标签，日程本身不会删除",
            confirmText = "删除",
            destructive = true,
            onConfirm = onConfirmDelete,
            onDismiss = onDismissDeleteConfirm,
            confirmTestTag = "tag_delete_confirm",
        )
    }

    state.pendingTaskTagDelete?.let { row ->
        NautileConfirmDialog(
            visible = true,
            title = "删除待办标签？",
            message = "将从 ${row.taskCount} 条待办移除「${row.tag.name}」。待办及其他标签会保留。",
            confirmText = "删除",
            destructive = true,
            onConfirm = onConfirmDelete,
            onDismiss = onDismissDeleteConfirm,
            confirmTestTag = "task_tag_delete_confirm",
        )
    }
}

@Composable
private fun TagManagementRowItem(
    row: TagManagementRow,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val countText = "${row.eventCount} 条日程"
    if (row.isSystem) {
        NautileSettingsRow(
            title = row.tag.name,
            subtitle = countText,
            onClick = null,
            showDivider = true,
            rowContentDescription = "${row.tag.name}，系统标签，不可修改或删除，$countText",
            testTag = "tag_row_${row.tag.id.value}",
            trailing = {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier = Modifier
                        .padding(end = NautileSpacing.space2)
                        .testTag("tag_system_badge_${row.tag.id.value}"),
                ) {
                    Text(
                        text = "系统",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(
                            horizontal = NautileSpacing.space2,
                            vertical = NautileSpacing.space1,
                        ),
                    )
                }
            },
        )
    } else {
        NautileSettingsRow(
            title = row.tag.name,
            subtitle = countText,
            onClick = onEdit,
            showDivider = true,
            rowContentDescription = "${row.tag.name}，$countText，点按编辑标签",
            testTag = "tag_row_${row.tag.id.value}",
            trailing = {
                NautileIconButton(
                    iconRes = R.drawable.ic_delete,
                    contentDescription = "删除标签",
                    onClick = onDelete,
                    testTag = "tag_delete_${row.tag.id.value}",
                )
            },
        )
    }
}

/** 标签新建/编辑半屏：仅名称输入（无颜色选择器），右下角对齐 `[取消][保存]`。 */
@Composable
private fun TagEditSheet(
    state: TagEditUiState,
    visible: Boolean,
    onNameChanged: (String) -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit,
    onDismissRequest: () -> Unit,
    onExitFinished: () -> Unit,
) {
    val inputExclusion = remember { SheetInputExclusion() }
    LaunchedEffect(visible) {
        if (!visible) inputExclusion.clear()
    }
    val scrollState = rememberScrollState()
    NautileBottomSheet(
        visible = visible,
        onDismissRequest = onDismissRequest,
        canDismiss = { !state.isSaving },
        onDismissed = onExitFinished,
        contentModifier = Modifier.verticalScroll(scrollState),
        contentScrollState = scrollState,
        pullDownInputExclusion = inputExclusion,
        header = {
            NautileSheetHeader(
                title = state.title,
                titleTestTag = "tag_edit_sheet",
            )
        },
        footer = {
            NautileSheetFooter(
                trailing = {
                    TextButton(
                        onClick = onCancel,
                        enabled = !state.isSaving,
                        modifier = Modifier.testTag("tag_edit_cancel"),
                    ) {
                        Text("取消")
                    }
                    Button(
                        onClick = onSave,
                        enabled = state.canSave,
                        modifier = Modifier.testTag("tag_edit_save"),
                    ) {
                        Text("保存")
                    }
                },
            )
        },
    ) {
        OutlinedTextField(
            value = state.name,
            onValueChange = onNameChanged,
            label = { Text("标签名称") },
            singleLine = true,
            isError = state.error != null,
            supportingText = state.error?.let { message ->
                {
                    NautileInlineError(
                        message = message,
                        testTag = "tag_name_error",
                    )
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onSave() }),
            modifier = Modifier
                .fillMaxWidth()
                .sheetInputArea(inputExclusion, "tag_name")
                .testTag("tag_name_field"),
        )
    }
}
