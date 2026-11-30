package io.github.mazilin.nautile.ui.screen.todo

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.mazilin.nautile.R
import io.github.mazilin.nautile.domain.model.Priority
import io.github.mazilin.nautile.domain.model.TaskId
import io.github.mazilin.nautile.ui.designsystem.NautileBottomSheet
import io.github.mazilin.nautile.ui.designsystem.NautileDateTimePanel
import io.github.mazilin.nautile.ui.designsystem.NautileDateTimeSubView
import io.github.mazilin.nautile.ui.designsystem.NautileIconButton
import io.github.mazilin.nautile.ui.designsystem.NautileInlineError
import io.github.mazilin.nautile.ui.designsystem.NautileSheetFooter
import io.github.mazilin.nautile.ui.designsystem.NautileSheetHeader
import io.github.mazilin.nautile.ui.designsystem.SheetInputExclusion
import io.github.mazilin.nautile.ui.designsystem.sheetInputArea
import io.github.mazilin.nautile.ui.theme.NautileMotion
import io.github.mazilin.nautile.ui.theme.NautileSpacing
import java.time.LocalDate
import java.time.LocalTime

/**
 * 项目半屏详情（R5-9 / R7 #2 / #21 / #24 / #25 / DS-05 / DS-07 收敛）。
 *
 * - 统一托管于 [NautileBottomSheet]，取消 60% 硬定高改为最大 85% 屏高自适应，
 *   配合 `animateContentSize(ContainerExpand)` 使子任务展开/收起时面板平滑伸缩；
 * - 项目名称内联编辑即保存，空名报错并阻止关闭；
 * - 完成率与项目列表 100% 共用 [io.github.mazilin.nautile.domain.rule.ProjectRules.progress] 口径；
 * - 底部操作行经 [NautileSheetFooter] 统一承载：
 *   - 未结束态：左“删除”（`error` 二次确认），右“放弃”（`onSurfaceVariant`）+ 主按钮“完成”；
 *   - 已结项态：左“删除”（`error` 二次确认），右置主按钮“恢复未结束状态”。
 */
@Composable
fun ProjectDetailSheet(
    state: ProjectDetailUiState,
    onNameChanged: (String) -> Unit,
    onCommitName: () -> Unit,
    onToggleCollapsed: () -> Unit,
    onOpenChild: (TaskId) -> Unit = {},
    onCloseRequested: () -> Unit,
    onReopen: () -> Unit = {},
    visible: Boolean = true,
    onExitFinished: () -> Unit = {},
    onComplete: () -> Unit = {},
    onAbandon: () -> Unit = {},
    onDelete: () -> Unit = {},
    onPriorityChanged: (Priority) -> Unit = {},
    onDueDateTimeApplied: (LocalDate?, LocalTime?) -> Unit = { _, _ -> },
) {
    val scrollState = rememberScrollState()
    val inputExclusion = remember { SheetInputExclusion() }
    val maxSheetHeight = LocalConfiguration.current.screenHeightDp.dp * PROJECT_DETAIL_MAX_HEIGHT_FRACTION

    val projectId = state.project.id
    var datePanelOpen by remember(projectId) { mutableStateOf(false) }
    var activeDateSubView by remember(projectId) { mutableStateOf(NautileDateTimeSubView.CALENDAR) }
    var backToCalendarRequest by remember(projectId) { mutableIntStateOf(0) }
    var priorityMenuOpen by remember(projectId) { mutableStateOf(false) }
    var priorityAnchor by remember { mutableStateOf<Rect?>(null) }
    var overlayOrigin by remember { mutableStateOf(Offset.Zero) }
    var overlaySize by remember { mutableStateOf(IntSize.Zero) }

    BackHandler(enabled = visible && priorityMenuOpen) { priorityMenuOpen = false }
    LaunchedEffect(visible) {
        if (!visible) {
            datePanelOpen = false
            priorityMenuOpen = false
            activeDateSubView = NautileDateTimeSubView.CALENDAR
            inputExclusion.clear()
        }
    }

    // ANIM-13：子任务折叠 chevron 旋转（收起 0° 朝下 ↔ 展开 180° 朝上）。
    val chevronRotation by animateFloatAsState(
        targetValue = if (state.collapsed) 0f else 180f,
        animationSpec = NautileMotion.StandardSpatial,
        label = "project_children_chevron_rotation",
    )
    val statusSummary = state.completionPercent?.let { percent ->
        "状态：${state.closedLabel} · 已完成 ${state.completedChildCount}/${state.totalChildCount}（$percent%）"
    } ?: "状态：${state.closedLabel}"

    NautileBottomSheet(
        visible = visible,
        onDismissRequest = {
            when {
                priorityMenuOpen -> priorityMenuOpen = false
                datePanelOpen && activeDateSubView == NautileDateTimeSubView.TIME -> {
                    activeDateSubView = NautileDateTimeSubView.CALENDAR
                    backToCalendarRequest++
                }
                datePanelOpen -> datePanelOpen = false
                else -> onCloseRequested()
            }
        },
        canDismiss = { true },
        onDismissed = onExitFinished,
        modifier = Modifier.heightIn(max = maxSheetHeight),
        contentModifier = Modifier.verticalScroll(scrollState),
        contentScrollState = scrollState,
        pullDownInputExclusion = inputExclusion,
        pullDownEnabled = !datePanelOpen,
        contentPadding = PaddingValues(
            start = if (datePanelOpen) NautileSpacing.space2 else NautileSpacing.space6,
            end = if (datePanelOpen) NautileSpacing.space2 else NautileSpacing.space6,
            top = NautileSpacing.space2,
            bottom = NautileSpacing.space6,
        ),
        overlayContent = {
            if (priorityMenuOpen) {
                Box(
                    Modifier.fillMaxSize()
                        .onGloballyPositioned { overlayOrigin = it.positionInRoot() }
                        .onSizeChanged { overlaySize = it },
                ) {
                    AttributeMenuOverlay(
                        anchor = priorityAnchor,
                        origin = overlayOrigin,
                        rootSize = overlaySize,
                        onDismiss = { priorityMenuOpen = false },
                    ) {
                        PriorityMenuContent(selected = state.project.priority) { priority ->
                            priorityMenuOpen = false
                            onPriorityChanged(priority)
                        }
                    }
                }
            }
        },
        header = {
            if (!datePanelOpen) NautileSheetHeader(
                title = "项目详情",
                onClose = onCloseRequested,
                closeTestTag = "project_detail_close_button",
            )
        },
        footer = {
            if (!datePanelOpen) NautileSheetFooter(
                showDivider = true,
                leading = {
                    TextButton(
                        onClick = onDelete,
                        enabled = !state.saving,
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = MaterialTheme.colorScheme.error,
                        ),
                        modifier = Modifier.testTag("project_detail_delete"),
                    ) {
                        Text("删除", maxLines = 1, softWrap = false)
                    }
                },
                trailing = {
                    if (state.canReopen) {
                        // 已结项态：右置主按钮“恢复未结束状态”。
                        Button(
                            onClick = onReopen,
                            enabled = !state.saving,
                            modifier = Modifier.testTag("project_detail_restore"),
                        ) {
                            Text(RESTORE_OPEN_STATUS_LABEL, maxLines = 1, softWrap = false)
                        }
                    } else {
                        // 未结束态：次操作“放弃” + 主操作“完成”。
                        TextButton(
                            onClick = onAbandon,
                            enabled = !state.saving,
                            colors = ButtonDefaults.textButtonColors(
                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            ),
                            modifier = Modifier.testTag("project_detail_abandon"),
                        ) {
                            Text("放弃", maxLines = 1, softWrap = false)
                        }
                        Button(
                            onClick = onComplete,
                            enabled = !state.saving,
                            modifier = Modifier.testTag("project_detail_complete"),
                        ) {
                            Text("完成", maxLines = 1, softWrap = false)
                        }
                    }
                },
            )
        },
    ) {
        if (datePanelOpen) {
            NautileDateTimePanel(
                title = "选择截止日期",
                date = state.project.dueDate,
                time = state.project.dueTime,
                onApply = onDueDateTimeApplied,
                onBackToForm = {
                    datePanelOpen = false
                    activeDateSubView = NautileDateTimeSubView.CALENDAR
                },
                allowOptionalTime = true,
                allowClearDate = true,
                backEnabled = visible,
                inputExclusion = inputExclusion,
                onSubViewChanged = { activeDateSubView = it },
                backToCalendarRequest = backToCalendarRequest,
            )
            return@NautileBottomSheet
        }
        Spacer(modifier = Modifier.height(NautileSpacing.space2))
        OutlinedTextField(
            value = state.nameValue,
            onValueChange = onNameChanged,
            label = { Text("项目名称") },
            singleLine = true,
            isError = state.nameInvalid,
            supportingText = if (state.nameInvalid) {
                { NautileInlineError(message = "项目名称不能为空") }
            } else {
                null
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onCommitName() }),
            modifier = Modifier
                .fillMaxWidth()
                .sheetInputArea(inputExclusion, "project_detail_name")
                .onFocusChanged { focus ->
                    if (!focus.isFocused && state.nameDraft != null) onCommitName()
                }
                .testTag("project_detail_name"),
        )
        ProjectAttributeToolbar(
            dueDate = state.project.dueDate,
            dueTime = state.project.dueTime,
            priority = state.project.priority,
            tagPrefix = "project_detail",
            enabled = !state.saving,
            onOpenDate = { datePanelOpen = true },
            onOpenPriority = { priorityMenuOpen = true },
            onPriorityBounds = { priorityAnchor = it },
        )
        Spacer(modifier = Modifier.height(NautileSpacing.space2))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "子任务（${state.totalChildCount}）",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = statusSummary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            // R5-9：纯图标折叠按钮（无文字），随展开态旋转 0°↔180°。
            NautileIconButton(
                iconRes = R.drawable.ic_expand_more,
                contentDescription = if (state.collapsed) "展开子任务" else "收起子任务",
                onClick = onToggleCollapsed,
                modifier = Modifier.graphicsLayer { rotationZ = chevronRotation },
                testTag = "project_children_toggle",
            )
        }
        AnimatedVisibility(
            visible = !state.collapsed,
            enter = expandVertically(animationSpec = NautileMotion.ContainerExpand) +
                fadeIn(animationSpec = NautileMotion.StandardEffects),
            exit = shrinkVertically(animationSpec = NautileMotion.ContainerExpand) +
                fadeOut(animationSpec = NautileMotion.StandardEffects),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                if (state.children.isEmpty()) {
                    Text(
                        text = "暂无子任务",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = NautileSpacing.space2),
                    )
                } else {
                    state.children.forEach { child ->
                        val closed = child.closedOutcome != null
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable { onOpenChild(child.id) }
                                .testTag("project_child_${child.id.value}")
                                .padding(vertical = NautileSpacing.space2),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = child.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (closed) {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                                    textDecoration = if (closed) {
                                        TextDecoration.LineThrough
                                    } else {
                                        TextDecoration.None
                                    },
                                )
                                Text(
                                    text = child.detailStatusLabel(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Icon(
                                painter = painterResource(R.drawable.ic_chevron_right),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(24.dp),
                            )
                        }
                    }
                }
            }
        }

        if (state.saving) {
            Text(
                text = "保存中…",
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(top = NautileSpacing.space1),
            )
        }
        NautileInlineError(
            message = state.error,
            modifier = Modifier.padding(top = NautileSpacing.space1),
        )

        // R7 #2 / #25：统一底部操作行（NautileSheetFooter）。
    }
}

private const val PROJECT_DETAIL_MAX_HEIGHT_FRACTION = 0.85f

/** 项目面板只提供日期和优先级，复用待办属性按钮和优先级旗标。 */
@Composable
internal fun ProjectAttributeToolbar(
    dueDate: LocalDate?,
    dueTime: LocalTime?,
    priority: Priority,
    tagPrefix: String,
    enabled: Boolean,
    onOpenDate: () -> Unit,
    onOpenPriority: () -> Unit,
    onPriorityBounds: (Rect) -> Unit,
) {
    val dueSummary = dueSummaryText(dueDate, dueTime)
    val prioritySummary = priority.chineseLabel()
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = NautileSpacing.space2),
        horizontalArrangement = Arrangement.spacedBy(NautileSpacing.space2),
    ) {
        AttributeToolbarItem(
            iconRes = R.drawable.ic_calendar_today,
            summary = dueSummary ?: "日期",
            description = "设置截止日期，当前：${dueSummary ?: "未设置"}",
            enabled = enabled,
            onActivate = onOpenDate,
            onBounds = {},
            testTag = "${tagPrefix}_date",
        )
        AttributeToolbarItem(
            iconRes = R.drawable.ic_flag,
            summary = if (priority == Priority.NONE) "优先级" else prioritySummary,
            description = "设置优先级，当前：$prioritySummary",
            enabled = enabled,
            icon = { PriorityFlag(priority) },
            onActivate = onOpenPriority,
            onBounds = onPriorityBounds,
            testTag = "${tagPrefix}_priority",
        )
    }
}
