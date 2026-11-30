package io.github.mazilin.nautile.ui.screen.settings

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import io.github.mazilin.nautile.R
import io.github.mazilin.nautile.domain.model.TimeCategory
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
 * 分类管理全屏子页 P-09（R7-G3 统一迁入 DS-06 `NautileSettingsScaffold` + `NautileSettingsRow`）。
 *
 * 两级列表、添加、改名、删除；移除旧红字 `category_message` 横幅，页面级反馈统一走全局 Snackbar。
 */
@Composable
fun CategoryManagementScreen(
    state: CategoryManagementUiState,
    onBack: () -> Unit,
    onCreateTopLevel: () -> Unit,
    onCreateChild: (TimeCategory) -> Unit,
    onEdit: (CategoryManagementRow) -> Unit,
    onRequestDelete: (CategoryManagementRow) -> Unit,
    onNameChanged: (String) -> Unit,
    onSave: () -> Unit,
    onCloseEdit: () -> Unit,
    onConfirmDelete: () -> Unit,
    onDismissDeleteConfirm: () -> Unit,
    onDismissGuard: () -> Unit,
    onDismissMessage: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var lastEdit by remember { mutableStateOf(state.edit) }
    if (state.edit != null) lastEdit = state.edit

    NautileSettingsScaffold(
        title = "分类管理",
        onBack = onBack,
        backTestTag = "category_management_back",
        modifier = modifier,
        actions = {
            NautileIconButton(
                iconRes = R.drawable.ic_add,
                contentDescription = "添加分类",
                onClick = onCreateTopLevel,
                testTag = "category_add_top",
            )
        },
    ) {
        if (state.rows.isEmpty() && !state.isLoading) {
            Text(
                text = "还没有分类，点右上角添加",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(NautileSpacing.space4)
                    .testTag("category_empty"),
            )
        }
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            items(state.rows, key = { it.category.id.value }) { row ->
                CategoryManagementRowItem(
                    row = row,
                    onEdit = { onEdit(row) },
                    onAddChild = { onCreateChild(row.category) },
                    onDelete = { onRequestDelete(row) },
                )
            }
            item(key = "hint") {
                Text(
                    text = "提示：最多两级；有子级或日志时拒绝删除，需逐条处理",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(NautileSpacing.space4),
                )
            }
        }
    }

    lastEdit?.let { edit ->
        CategoryEditSheet(
            state = edit,
            visible = state.edit != null,
            onNameChanged = onNameChanged,
            onSave = onSave,
            onCancel = onCloseEdit,
            onDismissRequest = onCloseEdit,
            onExitFinished = { if (state.edit == null) lastEdit = null },
        )
    }

    state.guard?.let { guard ->
        NautileConfirmDialog(
            visible = true,
            title = "无法删除分类",
            message = "${guard.categoryName}：${guard.reason}",
            confirmText = "知道了",
            dismissText = null,
            onConfirm = onDismissGuard,
            onDismiss = onDismissGuard,
            confirmTestTag = "category_guard_ok",
            dialogTestTag = "category_delete_guard",
        )
    }

    state.pendingDelete?.let { row ->
        NautileConfirmDialog(
            visible = true,
            title = "删除分类？",
            message = "“${row.category.name}”删除后不可恢复",
            confirmText = "删除",
            destructive = true,
            onConfirm = onConfirmDelete,
            onDismiss = onDismissDeleteConfirm,
            confirmTestTag = "category_delete_confirm",
        )
    }
}

@Composable
private fun CategoryManagementRowItem(
    row: CategoryManagementRow,
    onEdit: () -> Unit,
    onAddChild: () -> Unit,
    onDelete: () -> Unit,
) {
    NautileSettingsRow(
        title = row.category.name,
        subtitle = "${row.childCount} 个子分类 · ${row.logCount} 条日志",
        onClick = onEdit,
        showDivider = true,
        testTag = "category_row_${row.category.id.value}",
        modifier = Modifier.padding(
            start = if (row.depth == 0) 0.dp else NautileSpacing.space4,
        ),
        trailing = {
            if (row.depth == 0) {
                NautileIconButton(
                    iconRes = R.drawable.ic_add,
                    contentDescription = "添加子分类",
                    onClick = onAddChild,
                    testTag = "category_add_child_${row.category.id.value}",
                )
            }
            NautileIconButton(
                iconRes = R.drawable.ic_delete,
                contentDescription = "删除分类",
                onClick = onDelete,
                testTag = "category_delete_${row.category.id.value}",
            )
        },
    )
}

/** 分类编辑半屏：名称输入 + 右下角 `[取消][保存]`；空名禁用保存。 */
@Composable
private fun CategoryEditSheet(
    state: CategoryEditUiState,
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
                titleTestTag = "category_edit_sheet",
            )
        },
        footer = {
            NautileSheetFooter(
                trailing = {
                    TextButton(
                        onClick = onCancel,
                        enabled = !state.isSaving,
                        modifier = Modifier.testTag("category_edit_cancel"),
                    ) {
                        Text("取消")
                    }
                    Button(
                        onClick = onSave,
                        enabled = state.canSave,
                        modifier = Modifier.testTag("category_edit_save"),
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
            label = { Text("名称") },
            singleLine = true,
            isError = state.error != null,
            supportingText = state.error?.let { message ->
                {
                    NautileInlineError(
                        message = message,
                        testTag = "category_name_error",
                    )
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onSave() }),
            modifier = Modifier
                .fillMaxWidth()
                .sheetInputArea(inputExclusion, "category_name")
                .testTag("category_name_field"),
        )
    }
}
