package io.github.mazilin.nautile.ui.screen.todo

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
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
import io.github.mazilin.nautile.domain.model.GtdPosition
import io.github.mazilin.nautile.domain.model.Priority
import io.github.mazilin.nautile.domain.model.Project
import io.github.mazilin.nautile.domain.model.ProjectId
import io.github.mazilin.nautile.ui.designsystem.NautileBottomSheet
import io.github.mazilin.nautile.ui.designsystem.NautileDateTimePanel
import io.github.mazilin.nautile.ui.designsystem.NautileDateTimeSubView
import io.github.mazilin.nautile.ui.designsystem.NautileInlineError
import io.github.mazilin.nautile.ui.designsystem.NautileSheetFooter
import io.github.mazilin.nautile.ui.designsystem.NautileSheetHeader
import io.github.mazilin.nautile.ui.designsystem.SheetInputExclusion
import io.github.mazilin.nautile.ui.designsystem.sheetInputArea
import io.github.mazilin.nautile.ui.theme.NautileSpacing
import java.time.LocalDate
import java.time.LocalTime

/**
 * 新建底部面板（S1-T09/T-071、FR-D-02、BR-69、R7 DS-03/DS-05/DS-07 收敛）。
 *
 * - 统一托管于 [NautileBottomSheet]：自动具备 `animateContentSize(ContainerExpand)`、
 *   T-088 输入框排除下拉守卫与统一遮罩/拖拽柄交互；
 * - 待办截止日期与 24h 时间选择 100% 复用 [NautileDateTimePanel]（`allowOptionalTime = true`）；
 * - 锚定属性菜单通过 `overlayContent` 渲染于同级根容器上层，无遮罩、不收键盘；
 * - 只有显式点击“创建/创建项目”才写库，取消或直接退出不生成半成品。
 */
@Composable
fun NewTaskSheet(
    state: NewTaskUiState,
    projects: List<Project> = emptyList(),
    onKindChanged: (NewTaskKind) -> Unit = {},
    onTargetChanged: (GtdPosition) -> Unit = {},
    onTitleChanged: (String) -> Unit = {},
    onDetailChanged: (String) -> Unit = {},
    onProjectNameChanged: (String) -> Unit = {},
    onPriorityChanged: (Priority) -> Unit = {},
    onDueDateChanged: (LocalDate?) -> Unit = {},
    onDueTimeChanged: (LocalTime?) -> Unit = {},
    onDueDateTimeApplied: (LocalDate?, LocalTime?) -> Unit = { date, time ->
        onDueDateChanged(date)
        if (date != null) onDueTimeChanged(time)
    },
    onProjectChanged: (ProjectId?) -> Unit = {},
    onProjectDraftChanged: (String) -> Unit = {},
    onCreateProjectForTask: () -> Unit = {},
    @Suppress("UNUSED_PARAMETER")
    onClearDetail: () -> Unit = {},
    onCreate: () -> Unit = {},
    onCreateProject: () -> Unit = {},
    onCancel: () -> Unit = {},
    onDismissRequest: () -> Unit = {},
    visible: Boolean = true,
    onExitFinished: () -> Unit = {},
    onProjectPriorityChanged: (Priority) -> Unit = {},
    onProjectDueDateTimeApplied: (LocalDate?, LocalTime?) -> Unit = { _, _ -> },
) {
    val scrollState = rememberScrollState()
    val inputExclusion = remember { SheetInputExclusion() }
    val maxSheetHeight = LocalConfiguration.current.screenHeightDp.dp * MAX_SHEET_HEIGHT_FRACTION

    // 面板内瞬时界面状态：无遮罩锚定菜单与共享日期时间选择子视图。
    var openMenu by remember { mutableStateOf<TaskAttribute?>(null) }
    var datePanelOpen by remember { mutableStateOf(false) }
    var activeDateSubView by remember { mutableStateOf(NautileDateTimeSubView.CALENDAR) }
    var backToCalendarRequest by remember { mutableIntStateOf(0) }
    val attributeAnchors = remember { mutableStateMapOf<TaskAttribute, Rect>() }
    var overlayOrigin by remember { mutableStateOf(Offset.Zero) }
    var overlayRootSize by remember { mutableStateOf(IntSize.Zero) }
    // 项目菜单内“新建项目”等待新项目回填；成功后自动关闭菜单（CMP-34）。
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
            inputExclusion.clear()
        }
    }
    LaunchedEffect(state.kind) {
        openMenu = null
        datePanelOpen = false
        activeDateSubView = NautileDateTimeSubView.CALENDAR
    }
    LaunchedEffect(state.projectId) {
        if (awaitingProjectCreate) {
            awaitingProjectCreate = false
            openMenu = null
        }
    }
    LaunchedEffect(state.projectDraftError) {
        if (state.projectDraftError != null) awaitingProjectCreate = false
    }

    val editingProject = state.kind == NewTaskKind.PROJECT
    val openDatePanel = {
        openMenu = null
        activeDateSubView = NautileDateTimeSubView.CALENDAR
        datePanelOpen = true
    }
    val projectName = projects.firstOrNull { it.id == state.projectId }?.name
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
            // 弹层关闭层级“最上层优先”：先关菜单，再关时间圆盘，再关日期日历，最后关新建面板。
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

                else -> onDismissRequest()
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
                // G6/R5-8 锚定菜单：面板内浮层，透明点按层关闭菜单，不加遮罩、不收键盘（CMP-31.1）。
                TaskAttributeMenuHost(
                    openMenu = openMenu,
                    anchors = attributeAnchors,
                    origin = overlayOrigin,
                    rootSize = overlayRootSize,
                    priority = if (editingProject) state.projectPriority else state.priority,
                    projectId = state.projectId,
                    projects = projects,
                    projectDraftName = state.projectDraftName,
                    projectDraftError = state.projectDraftError,
                    creatingProject = state.creatingProject,
                    position = state.targetPosition,
                    onDismiss = { openMenu = null },
                    onPrioritySelected = if (editingProject) onProjectPriorityChanged else onPriorityChanged,
                    onProjectSelected = onProjectChanged,
                    onProjectDraftChanged = onProjectDraftChanged,
                    onCreateProject = {
                        awaitingProjectCreate = true
                        onCreateProjectForTask()
                    },
                    onPositionSelected = onTargetChanged,
                )
            }
        },
        header = {
            if (!datePanelOpen) {
                NautileSheetHeader(
                    title = "新建",
                    onClose = onDismissRequest,
                    closeTestTag = "new_task_close_button",
                    closeEnabled = !state.saving,
                )
                Row(
                    modifier = Modifier.padding(top = NautileSpacing.space1),
                    horizontalArrangement = Arrangement.spacedBy(NautileSpacing.space2),
                ) {
                    FilterChip(
                        selected = state.kind == NewTaskKind.TODO,
                        onClick = { onKindChanged(NewTaskKind.TODO) },
                        label = { Text("待办") },
                    )
                    FilterChip(
                        selected = state.kind == NewTaskKind.PROJECT,
                        onClick = { onKindChanged(NewTaskKind.PROJECT) },
                        label = { Text("项目") },
                    )
                }
            }
        },
        footer = {
            if (!datePanelOpen) {
                NautileSheetFooter(
                    showDivider = false,
                    trailing = {
                        TextButton(
                            onClick = onCancel,
                            enabled = !state.saving,
                        ) {
                            Text("取消")
                        }
                        Button(
                            onClick = if (state.kind == NewTaskKind.TODO) {
                                onCreate
                            } else {
                                onCreateProject
                            },
                            enabled = !state.saving,
                        ) {
                            Text(if (state.kind == NewTaskKind.TODO) "创建" else "创建项目")
                        }
                    },
                )
            }
        },
    ) {
        if (datePanelOpen) {
            NautileDateTimePanel(
                title = "选择截止日期",
                date = if (editingProject) state.projectDueDate else state.dueDate,
                time = if (editingProject) state.projectDueTime else state.dueTime,
                onApply = if (editingProject) onProjectDueDateTimeApplied else onDueDateTimeApplied,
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
        } else when (state.kind) {
            NewTaskKind.TODO -> {
                Spacer(modifier = Modifier.height(NautileSpacing.space2))
                OutlinedTextField(
                    value = state.title,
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
                    keyboardActions = KeyboardActions(onDone = { onCreate() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .sheetInputArea(inputExclusion, "new_task_title")
                        .testTag("new_task_title"),
                )
                // 固定第二行：详情小字行，始终显示，不提供展开/隐藏（FR-D-03、03 规格 §2.4）。
                OutlinedTextField(
                    value = state.detail,
                    onValueChange = onDetailChanged,
                    label = { Text("详情（可选）") },
                    textStyle = MaterialTheme.typography.bodySmall,
                    minLines = 1,
                    maxLines = 3,
                    modifier = Modifier
                        .fillMaxWidth()
                        .sheetInputArea(inputExclusion, "new_task_detail")
                        .testTag("new_task_detail"),
                )
                // R5-8 四属性工具栏：日期、优先级、项目、清单，与待办详情完全同构共用。
                TaskAttributeToolbar(
                    dueDate = state.dueDate,
                    dueTime = state.dueTime,
                    priority = state.priority,
                    projectName = projectName,
                    position = state.targetPosition,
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
                )
            }

            NewTaskKind.PROJECT -> {
                Spacer(modifier = Modifier.height(NautileSpacing.space2))
                OutlinedTextField(
                    value = state.projectName,
                    onValueChange = onProjectNameChanged,
                    label = { Text("项目名称") },
                    singleLine = true,
                    isError = state.projectNameInvalid,
                    supportingText = if (state.projectNameInvalid) {
                        { NautileInlineError(message = "项目名称不能为空") }
                    } else {
                        null
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { onCreateProject() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .sheetInputArea(inputExclusion, "new_project_name"),
                )
                ProjectAttributeToolbar(
                    dueDate = state.projectDueDate,
                    dueTime = state.projectDueTime,
                    priority = state.projectPriority,
                    tagPrefix = "new_project",
                    enabled = !state.saving,
                    onOpenDate = openDatePanel,
                    onOpenPriority = { openMenu = TaskAttribute.PRIORITY },
                    onPriorityBounds = { attributeAnchors[TaskAttribute.PRIORITY] = it },
                )
            }
        }

        NautileInlineError(
            message = state.error,
            modifier = Modifier.padding(
                horizontal = if (datePanelOpen) NautileSpacing.space4 else 0.dp,
            ),
        )
        if (state.saving) {
            Text(
                text = "创建中…",
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(
                    horizontal = if (datePanelOpen) NautileSpacing.space4 else 0.dp,
                ),
            )
        }
    }
}

private const val MAX_SHEET_HEIGHT_FRACTION = 0.85f
