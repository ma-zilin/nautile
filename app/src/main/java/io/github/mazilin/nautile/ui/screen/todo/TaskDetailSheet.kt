package io.github.mazilin.nautile.ui.screen.todo

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.mazilin.nautile.R
import io.github.mazilin.nautile.domain.model.GtdPosition
import io.github.mazilin.nautile.domain.model.Priority
import io.github.mazilin.nautile.domain.model.Project
import io.github.mazilin.nautile.domain.model.ProjectId
import io.github.mazilin.nautile.domain.repository.TaskTagRepository
import io.github.mazilin.nautile.ui.designsystem.NautileBottomSheet
import io.github.mazilin.nautile.ui.designsystem.NautileConfirmDialog
import io.github.mazilin.nautile.ui.designsystem.NautileDateTimePanel
import io.github.mazilin.nautile.ui.designsystem.NautileDateTimeSubView
import io.github.mazilin.nautile.ui.designsystem.NautileInlineError
import io.github.mazilin.nautile.ui.designsystem.NautileIconButton
import io.github.mazilin.nautile.ui.designsystem.NautileSheetFooter
import io.github.mazilin.nautile.ui.designsystem.NautileSheetHeader
import io.github.mazilin.nautile.ui.designsystem.SheetInputExclusion
import io.github.mazilin.nautile.ui.designsystem.sheetInputArea
import io.github.mazilin.nautile.ui.theme.NautileSpacing
import java.time.LocalDate
import java.time.LocalTime

/**
 * 待办下半屏详情（R5-8 / R7 #2 / #25 / DS-03 / DS-05 / DS-07 收敛）。
 *
 * - 统一托管于 [NautileBottomSheet]，自动具备 `animateContentSize(ContainerExpand)`、
 *   T-088 输入框排除下拉守卫与自适应高度上限；
 * - 截止日期与 24h 时间选择 100% 复用 [NautileDateTimePanel]；
 * - 底部操作行经 [NautileSheetFooter] 统一承载：
 *   - 未结束态：左侧删除、放弃、完成图标，完成和删除需确认；右侧按钮用于关闭。
 *   - 已结束态：左侧删除图标，右侧保留恢复按钮。
 */
@Composable
fun TaskDetailSheet(
    state: TaskDetailUiState,
    onTitleChanged: (String) -> Unit,
    onCommitTitle: () -> Unit,
    onReopen: () -> Unit,
    onCloseRequested: () -> Unit,
    onDetailChanged: (String) -> Unit = {},
    onCommitDetail: () -> Unit = {},
    visible: Boolean = true,
    onExitFinished: () -> Unit = {},
    projects: List<Project> = emptyList(),
    onPriorityChanged: (Priority) -> Unit = {},
    onDueDateChanged: (LocalDate?) -> Unit = {},
    onDueTimeChanged: (LocalTime?) -> Unit = {},
    onDueDateTimeApplied: (LocalDate?, LocalTime?) -> Unit = { date, time ->
        onDueDateChanged(date)
        if (date != null) onDueTimeChanged(time)
    },
    onProjectChanged: (ProjectId?) -> Unit = {},
    onGtdChanged: (GtdPosition) -> Unit = {},
    onProjectDraftChanged: (String) -> Unit = {},
    onCreateProjectForTask: () -> Unit = {},
    @Suppress("UNUSED_PARAMETER")
    onClearDetail: () -> Unit = {},
    onComplete: () -> Unit = {},
    onAbandon: () -> Unit = {},
    onDelete: () -> Unit = {},
    taskTags: TaskTagRepository? = null,
) {
    val scrollState = rememberScrollState()
    val inputExclusion = remember { SheetInputExclusion() }
    val maxSheetHeight = LocalConfiguration.current.screenHeightDp.dp * DETAIL_MAX_HEIGHT_FRACTION

    // 面板内瞬时界面状态：无遮罩锚定菜单、共享日期时间子视图与删除确认框。
    var openMenu by remember { mutableStateOf<TaskAttribute?>(null) }
    var datePanelOpen by remember { mutableStateOf(false) }
    var activeDateSubView by remember { mutableStateOf(NautileDateTimeSubView.CALENDAR) }
    var backToCalendarRequest by remember { mutableIntStateOf(0) }
    var deleteDialogVisible by remember { mutableStateOf(false) }
    var completeDialogVisible by remember { mutableStateOf(false) }
    val attributeAnchors = remember { mutableStateMapOf<TaskAttribute, Rect>() }
    var overlayOrigin by remember { mutableStateOf(Offset.Zero) }
    var overlayRootSize by remember { mutableStateOf(IntSize.Zero) }
    var awaitingProjectCreate by remember { mutableStateOf(false) }

    // 系统返回优先收起锚定菜单；日期/时间圆盘分层递退由 NautileDateTimePanel 内置 BackHandler 承担。
    BackHandler(enabled = visible && openMenu != null) {
        openMenu = null
    }
    LaunchedEffect(visible) {
        if (!visible) {
            openMenu = null
            datePanelOpen = false
            activeDateSubView = NautileDateTimeSubView.CALENDAR
            deleteDialogVisible = false
            completeDialogVisible = false
            inputExclusion.clear()
        }
    }
    LaunchedEffect(state.task.projectId) {
        if (awaitingProjectCreate) {
            awaitingProjectCreate = false
            openMenu = null
        }
    }
    LaunchedEffect(state.projectDraftError) {
        if (state.projectDraftError != null) awaitingProjectCreate = false
    }

    val checklistEnabled = state.task.closedOutcome == null
    val sheetContentPadding = if (datePanelOpen) {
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
        onDismissRequest = {
            // 点按遮罩分层关闭：菜单 → 时间圆盘 → 日期日历 → 详情（含无效字段守卫）。
            when {
                openMenu != null -> openMenu = null
                datePanelOpen && activeDateSubView == NautileDateTimeSubView.TIME -> {
                    activeDateSubView = NautileDateTimeSubView.CALENDAR
                    backToCalendarRequest++
                }

                datePanelOpen -> {
                    datePanelOpen = false
                    activeDateSubView = NautileDateTimeSubView.CALENDAR
                }

                else -> onCloseRequested()
            }
        },
        canDismiss = { true },
        onDismissed = onExitFinished,
        modifier = Modifier.heightIn(max = maxSheetHeight),
        contentModifier = Modifier.verticalScroll(scrollState),
        contentScrollState = scrollState,
        pullDownInputExclusion = inputExclusion,
        contentPadding = sheetContentPadding,
        pullDownEnabled = !datePanelOpen,
        overlayContent = {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .onGloballyPositioned { overlayOrigin = it.positionInRoot() }
                    .onSizeChanged { overlayRootSize = it },
            ) {
                // 与新建共用的无遮罩锚定菜单：打开不收键盘、点菜单外或系统返回先关菜单。
                TaskAttributeMenuHost(
                    openMenu = openMenu,
                    anchors = attributeAnchors,
                    origin = overlayOrigin,
                    rootSize = overlayRootSize,
                    priority = state.task.priority,
                    projectId = state.task.projectId,
                    projects = projects,
                    projectDraftName = state.projectDraftName,
                    projectDraftError = state.projectDraftError,
                    creatingProject = state.creatingProject,
                    position = state.task.position,
                    onDismiss = { openMenu = null },
                    onPrioritySelected = onPriorityChanged,
                    onProjectSelected = onProjectChanged,
                    onProjectDraftChanged = onProjectDraftChanged,
                    onCreateProject = {
                        awaitingProjectCreate = true
                        onCreateProjectForTask()
                    },
                    onPositionSelected = onGtdChanged,
                )
            }
        },
        header = {
            if (!datePanelOpen) {
                NautileSheetHeader(
                    title = "任务详情",
                    onClose = onCloseRequested,
                    closeTestTag = "detail_close_button",
                )
            }
        },
        footer = {
            if (!datePanelOpen) {
                NautileSheetFooter(
                    showDivider = true,
                    leading = {
                        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.error) {
                            NautileIconButton(
                                iconRes = R.drawable.ic_delete,
                                contentDescription = "删除待办",
                                onClick = { deleteDialogVisible = true },
                                enabled = !state.saving,
                                testTag = "task_detail_delete",
                            )
                        }
                        if (!state.canReopen) {
                            NautileIconButton(
                                iconRes = R.drawable.ic_cancel,
                                contentDescription = "放弃待办",
                                onClick = onAbandon,
                                enabled = !state.saving,
                                testTag = "task_detail_abandon",
                            )
                            NautileIconButton(
                                iconRes = R.drawable.ic_check,
                                contentDescription = "标记为已完成",
                                onClick = { completeDialogVisible = true },
                                enabled = !state.saving,
                                testTag = "task_detail_complete",
                            )
                        }
                    },
                    trailing = {
                        if (state.canReopen) {
                            Button(
                                onClick = onReopen,
                                enabled = !state.saving,
                                modifier = Modifier.testTag("task_detail_restore"),
                            ) {
                                Text(RESTORE_OPEN_STATUS_LABEL, maxLines = 1, softWrap = false)
                            }
                        } else {
                            Button(
                                onClick = onCloseRequested,
                                enabled = !state.saving,
                                modifier = Modifier.testTag("task_detail_done_editing"),
                            ) {
                                Text("关闭", maxLines = 1, softWrap = false)
                            }
                        }
                    },
                )
            }
        },
    ) {

        if (datePanelOpen) {
            // 100% 复用 DS-03 共享日期时间面板（可选时间 + 可清除日期），不叠第二层遮罩。
            NautileDateTimePanel(
                title = "选择截止日期",
                date = state.task.dueDate,
                time = state.task.dueTime,
                onApply = onDueDateTimeApplied,
                onBackToForm = {
                    datePanelOpen = false
                    activeDateSubView = NautileDateTimeSubView.CALENDAR
                },
                allowOptionalTime = true,
                allowClearDate = true,
                backEnabled = visible && openMenu == null,
                inputExclusion = inputExclusion,
                onSubViewChanged = { activeDateSubView = it },
                backToCalendarRequest = backToCalendarRequest,
            )
        } else {
            Spacer(modifier = Modifier.height(NautileSpacing.space2))
            OutlinedTextField(
                value = state.titleValue,
                onValueChange = onTitleChanged,
                label = { Text("标题") },
                singleLine = true,
                isError = state.titleInvalid,
                supportingText = if (state.titleInvalid) {
                    { NautileInlineError(message = "标题不能为空") }
                } else {
                    null
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onCommitTitle() }),
                modifier = Modifier
                    .fillMaxWidth()
                    .sheetInputArea(inputExclusion, "task_detail_title")
                    .onFocusChanged { focus ->
                        if (!focus.isFocused && state.titleDraft != null) onCommitTitle()
                    }
                    .testTag("task_detail_title"),
            )
            // 固定第二行：小字详情输入框，与 NewTaskSheet 同构，直接编辑即保存（FR-D-03）。
            OutlinedTextField(
                value = state.detailValue,
                onValueChange = onDetailChanged,
                label = { Text("详情（可选）") },
                minLines = 1,
                maxLines = 4,
                textStyle = MaterialTheme.typography.bodySmall,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onCommitDetail() }),
                modifier = Modifier
                    .fillMaxWidth()
                    .sheetInputArea(inputExclusion, "task_detail_detail")
                    .onFocusChanged { focus ->
                        if (!focus.isFocused && state.detailDraft != null) {
                            onCommitDetail()
                        }
                    }
                    .testTag("task_detail_detail"),
            )
            // 与新建完全同构的四属性工具栏：日期、优先级、项目、清单，选择即保存。
            TaskAttributeToolbar(
                dueDate = state.task.dueDate,
                dueTime = state.task.dueTime,
                priority = state.task.priority,
                projectName = state.projectName,
                position = state.task.position,
                onOpenDatePanel = {
                    openMenu = null
                    activeDateSubView = NautileDateTimeSubView.CALENDAR
                    datePanelOpen = true
                },
                onToggleMenu = { attr ->
                    openMenu = if (openMenu == attr) null else attr
                },
                onAnchorBounds = { attr, rect ->
                    attributeAnchors[attr] = rect
                },
                checklistEnabled = checklistEnabled,
            )
            if (visible && taskTags != null) TaskDetailTags(state.task.id, taskTags)

        }

        if (state.saving) {
            Text(
                text = "保存中…",
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(
                    horizontal = if (datePanelOpen) NautileSpacing.space4 else 0.dp,
                ),
            )
        }
        NautileInlineError(
            message = state.error,
            modifier = Modifier.padding(
                horizontal = if (datePanelOpen) NautileSpacing.space4 else 0.dp,
            ),
        )
    }

    NautileConfirmDialog(
        visible = visible && completeDialogVisible && !state.canReopen,
        title = "将此待办标记为已完成？",
        message = "确认后，待办将移到已结束清单。",
        confirmText = "确认完成",
        onConfirm = {
            completeDialogVisible = false
            if (!state.saving) onComplete()
        },
        onDismiss = { completeDialogVisible = false },
        dialogTestTag = "task_complete_confirm_dialog",
        confirmTestTag = "task_complete_confirm_button",
        dismissTestTag = "task_complete_cancel_button",
    )

    NautileConfirmDialog(
        visible = deleteDialogVisible,
        title = "删除待办",
        message = "删除这条待办？删除后不可恢复",
        confirmText = "删除",
        destructive = true,
        onConfirm = {
            deleteDialogVisible = false
            onDelete()
        },
        onDismiss = { deleteDialogVisible = false },
        dialogTestTag = "task_delete_confirm_dialog",
        confirmTestTag = "task_delete_confirm_button",
    )
}

private const val DETAIL_MAX_HEIGHT_FRACTION = 0.85f
