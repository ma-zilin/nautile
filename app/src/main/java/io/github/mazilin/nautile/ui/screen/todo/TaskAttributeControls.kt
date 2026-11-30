package io.github.mazilin.nautile.ui.screen.todo

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.mazilin.nautile.R
import io.github.mazilin.nautile.domain.model.GtdPosition
import io.github.mazilin.nautile.domain.model.Priority
import io.github.mazilin.nautile.domain.model.Project
import io.github.mazilin.nautile.domain.model.ProjectId
import io.github.mazilin.nautile.domain.model.ViewClassification
import io.github.mazilin.nautile.domain.model.ViewOptions
import io.github.mazilin.nautile.domain.model.ViewSort
import io.github.mazilin.nautile.domain.rule.TaskTimeRules
import io.github.mazilin.nautile.ui.designsystem.NautileInlineError
import io.github.mazilin.nautile.ui.theme.NautileMotion
import io.github.mazilin.nautile.ui.theme.NautileSpacing
import io.github.mazilin.nautile.ui.theme.PriorityFlagBlack
import io.github.mazilin.nautile.ui.theme.priorityFlagNeutralBadge
import io.github.mazilin.nautile.ui.theme.priorityFlagYellow
import io.github.mazilin.nautile.ui.theme.NautileStates
import java.time.LocalDate
import java.time.LocalTime

/**
 * G6 属性工具栏与锚定菜单（CMP-30—CMP-37），新建面板与详情面板共用同一套实现（CMP-37）。
 *
 * 只承载视图与语义：选中值由调用方状态提供，选择/清除立即回调；本文件不写业务数据。
 * 日期与 24h 时间选择已统一收敛至共享组件 [io.github.mazilin.nautile.ui.designsystem.NautileDateTimePanel]（DS-03）。
 */

/** 属性入口固定为四项：日期、优先级、项目、清单（R5-8、03 规格 §2.4）。 */
internal enum class TaskAttribute { DATE, PRIORITY, PROJECT, CHECKLIST }

private val MenuWidth = 248.dp
private val MenuMaxHeight = 320.dp
private val MenuShadow = 3.dp

/** 工具栏单项：图标 24dp、触控 ≥48dp、摘要单行省略，按钮合并子节点语义。 */
@Composable
internal fun AttributeToolbarItem(
    iconRes: Int,
    summary: String?,
    description: String,
    onActivate: () -> Unit,
    onBounds: (Rect) -> Unit,
    icon: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
    testTag: String? = null,
) {
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
            .clip(MaterialTheme.shapes.small)
            .clickable(enabled = enabled, onClick = onActivate)
            .onGloballyPositioned { onBounds(it.boundsInRoot()) }
            // 图标自身不重复朗读，由按钮提供合并后的完整语义（CMP-30.3）。
            .clearAndSetSemantics {
                contentDescription = description
                role = Role.Button
                if (enabled) {
                    onClick(label = description) {
                        onActivate()
                        true
                    }
                } else {
                    disabled()
                }
            }
            .alpha(if (enabled) 1f else NautileStates.DISABLED_CONTENT_ALPHA)
            .padding(horizontal = NautileSpacing.space1, vertical = NautileSpacing.space1),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (icon != null) {
                icon()
            } else {
                Icon(
                    painter = painterResource(iconRes),
                    contentDescription = null,
                    modifier = Modifier.size(24.dp),
                )
            }
            summary?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 96.dp),
                )
            }
        }
    }
}

/**
 * 统一的四属性工具栏（R5-8、03 规格 §2.4）：新建与待办详情完全同构共用。
 *
 * 固定顺序四项：日期、优先级、项目、清单；始终“图标 + 文字”，未设置显示属性名、设置后显示摘要；
 * 清单始终显示当前清单名，已结项任务在详情中禁用清单入口并说明原因。
 */
@Composable
internal fun TaskAttributeToolbar(
    dueDate: LocalDate?,
    dueTime: LocalTime?,
    priority: Priority,
    projectName: String?,
    position: GtdPosition,
    onOpenDatePanel: () -> Unit,
    onToggleMenu: (TaskAttribute) -> Unit,
    onAnchorBounds: (TaskAttribute, Rect) -> Unit,
    checklistEnabled: Boolean = true,
    checklistDisabledDescription: String = "已结项，请在详情$RESTORE_OPEN_STATUS_LABEL",
) {
    val dueSummary = dueSummaryText(dueDate, dueTime)
    val prioritySummary = priority.chineseLabel()
    val dueLabel = dueSummary ?: "日期"
    val priorityLabel = if (priority == Priority.NONE) "优先级" else prioritySummary
    val projectLabel = projectName ?: "项目"
    val checklistDescription = if (checklistEnabled) {
        "移动到 GTD 清单，当前：${position.title}"
    } else {
        checklistDisabledDescription
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = NautileSpacing.space2)
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(NautileSpacing.space2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AttributeToolbarItem(
            iconRes = R.drawable.ic_calendar_today,
            summary = dueLabel,
            description = "设置截止日期，当前：${dueSummary ?: "未设置"}",
            onActivate = onOpenDatePanel,
            onBounds = { onAnchorBounds(TaskAttribute.DATE, it) },
            testTag = "attr_date",
        )
        AttributeToolbarItem(
            iconRes = R.drawable.ic_flag,
            summary = priorityLabel,
            description = "设置优先级，当前：$prioritySummary",
            icon = { PriorityFlag(priority) },
            onActivate = { onToggleMenu(TaskAttribute.PRIORITY) },
            onBounds = { onAnchorBounds(TaskAttribute.PRIORITY, it) },
            testTag = "attr_priority",
        )
        AttributeToolbarItem(
            iconRes = R.drawable.ic_folder,
            summary = projectLabel,
            description = "设置项目，当前：${projectName ?: "无项目"}",
            onActivate = { onToggleMenu(TaskAttribute.PROJECT) },
            onBounds = { onAnchorBounds(TaskAttribute.PROJECT, it) },
            testTag = "attr_project",
        )
        AttributeToolbarItem(
            iconRes = R.drawable.ic_checklist,
            summary = position.title,
            description = checklistDescription,
            enabled = checklistEnabled,
            onActivate = { onToggleMenu(TaskAttribute.CHECKLIST) },
            onBounds = { onAnchorBounds(TaskAttribute.CHECKLIST, it) },
            testTag = "attr_checklist",
        )
    }
}

/**
 * 新建与待办详情共用的无遮罩锚定菜单宿主（R5-8、03 规格 §2.4/§2.7）。
 */
@Composable
internal fun TaskAttributeMenuHost(
    openMenu: TaskAttribute?,
    anchors: Map<TaskAttribute, Rect>,
    origin: Offset,
    rootSize: IntSize,
    priority: Priority,
    projectId: ProjectId?,
    projects: List<Project>,
    projectDraftName: String,
    projectDraftError: String?,
    creatingProject: Boolean,
    position: GtdPosition,
    onDismiss: () -> Unit,
    onPrioritySelected: (Priority) -> Unit,
    onProjectSelected: (ProjectId?) -> Unit,
    onProjectDraftChanged: (String) -> Unit,
    onCreateProject: () -> Unit,
    onPositionSelected: (GtdPosition) -> Unit,
) {
    if (openMenu == null) return
    AttributeMenuOverlay(
        anchor = anchors[openMenu],
        origin = origin,
        rootSize = rootSize,
        onDismiss = onDismiss,
    ) {
        when (openMenu) {
            TaskAttribute.PRIORITY -> PriorityMenuContent(
                selected = priority,
                onSelect = { level ->
                    onPrioritySelected(level)
                    onDismiss()
                },
            )

            TaskAttribute.PROJECT -> ProjectMenuContent(
                selectedProjectId = projectId,
                projects = projects,
                draftName = projectDraftName,
                draftError = projectDraftError,
                creating = creatingProject,
                onProjectSelected = { id ->
                    onProjectSelected(id)
                    onDismiss()
                },
                onDraftChanged = onProjectDraftChanged,
                onCreateProject = onCreateProject,
            )

            TaskAttribute.CHECKLIST -> ChecklistMenuContent(
                selected = position,
                onSelect = { target ->
                    onPositionSelected(target)
                    onDismiss()
                },
            )

            TaskAttribute.DATE -> Unit
        }
    }
}

/**
 * 锚定菜单浮层：透明点按层关闭菜单，不改变面板高度、不打断输入焦点（CMP-31.1）。
 * 菜单在触发图标上方展开，超出面板高度时内部滚动。
 */
@Composable
internal fun AttributeMenuOverlay(
    anchor: Rect?,
    origin: Offset,
    rootSize: IntSize,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    var menuSize by remember { mutableStateOf(IntSize.Zero) }
    // MOT-16：锚定菜单打开用 StandardEffects 淡入；首帧测量完成后再开始，避免跳位。
    var appeared by remember { mutableStateOf(false) }
    LaunchedEffect(menuSize.height) {
        if (menuSize.height > 0) appeared = true
    }
    val menuAlpha by animateFloatAsState(
        targetValue = if (appeared) 1f else 0f,
        animationSpec = NautileMotion.StandardEffects,
        label = "attribute_menu_fade",
    )
    Box(modifier = Modifier.fillMaxSize()) {
        // 透明点按层：点菜单外关闭菜单，不写状态、不收键盘。
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
        )
        if (anchor != null) {
            val gap = with(LocalDensity.current) { NautileSpacing.space1.roundToPx() }
            Surface(
                modifier = Modifier
                    .width(MenuWidth)
                    .heightIn(max = MenuMaxHeight)
                    .offset {
                        val x = (anchor.left - origin.x).toInt()
                            .coerceIn(0, (rootSize.width - menuSize.width).coerceAtLeast(0))
                        val y = (anchor.top - origin.y - menuSize.height - gap)
                            .toInt()
                            .coerceAtLeast(0)
                        IntOffset(x, y)
                    }
                    .onSizeChanged { menuSize = it }
                    // 首帧尚未测量时先隐藏，避免菜单从触发图标位置跳到目标位置；随后按 Standard 淡入。
                    .alpha(menuAlpha),
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surfaceContainer,
                contentColor = MaterialTheme.colorScheme.onSurface,
                shadowElevation = MenuShadow,
            ) {
                Column(
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .selectableGroup()
                        .padding(vertical = NautileSpacing.space1),
                    content = content,
                )
            }
        }
    }
}

@Composable
internal fun AttributeMenuItem(
    text: String,
    description: String,
    selected: Boolean,
    onClick: () -> Unit,
    enabled: Boolean = true,
    supporting: String? = null,
    leading: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .selectable(
                selected = selected,
                enabled = enabled,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .semantics(mergeDescendants = true) { contentDescription = description }
            .alpha(if (enabled) 1f else NautileStates.DISABLED_CONTENT_ALPHA)
            .padding(horizontal = NautileSpacing.space3, vertical = NautileSpacing.space2),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(NautileSpacing.space2),
    ) {
        leading?.invoke()
        Column(modifier = Modifier.weight(1f)) {
            Text(text = text, style = MaterialTheme.typography.bodyMedium)
            supporting?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (selected) {
            Icon(
                painter = painterResource(R.drawable.ic_check),
                contentDescription = null,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/** 优先级四项固定顺序：高、中、低、无；彩旗 + 中文文字，颜色不是唯一区分（CMP-33）。 */
@Composable
internal fun PriorityMenuContent(selected: Priority, onSelect: (Priority) -> Unit) {
    val order = listOf(Priority.HIGH, Priority.MEDIUM, Priority.LOW, Priority.NONE)
    order.forEach { level ->
        AttributeMenuItem(
            text = level.chineseLabel(),
            description = "优先级：${level.chineseLabel()}",
            selected = selected == level,
            onClick = { onSelect(level) },
            leading = { PriorityFlag(level) },
        )
    }
}

/**
 * 项目菜单：无项目、活跃项目、新建项目（CMP-34）。
 * 只列出传入的 [projects]（调用方过滤为活跃项目），已结项项目不可选。
 */
@Composable
internal fun ProjectMenuContent(
    selectedProjectId: ProjectId?,
    projects: List<Project>,
    draftName: String,
    draftError: String?,
    creating: Boolean,
    onProjectSelected: (ProjectId?) -> Unit,
    onDraftChanged: (String) -> Unit,
    onCreateProject: () -> Unit,
) {
    var showCreateForm by remember { mutableStateOf(false) }
    AttributeMenuItem(
        text = "无项目",
        description = if (selectedProjectId == null) "项目：无项目，已选择" else "项目：无项目",
        selected = selectedProjectId == null,
        onClick = { onProjectSelected(null) },
        leading = { MenuLeadingIcon(R.drawable.ic_folder) },
    )
    projects.forEach { project ->
        AttributeMenuItem(
            text = project.name,
            description = "项目：${project.name}",
            selected = selectedProjectId == project.id,
            onClick = { onProjectSelected(project.id) },
            leading = {
                Icon(
                    painter = painterResource(R.drawable.ic_folder),
                    contentDescription = null,
                    modifier = Modifier.size(24.dp),
                )
            },
        )
    }
    AttributeMenuItem(
        text = "新建项目",
        description = "新建项目",
        selected = false,
        onClick = { showCreateForm = !showCreateForm },
        leading = {
            Icon(
                painter = painterResource(R.drawable.ic_add),
                contentDescription = null,
                modifier = Modifier.size(24.dp),
            )
        },
    )
    if (showCreateForm) {
        Column(
            modifier = Modifier.padding(
                start = NautileSpacing.space3,
                end = NautileSpacing.space3,
                bottom = NautileSpacing.space2,
            ),
        ) {
            OutlinedTextField(
                value = draftName,
                onValueChange = onDraftChanged,
                label = { Text("项目名称") },
                singleLine = true,
                isError = draftError != null,
                supportingText = draftError?.let { message ->
                    { Text(message) }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Spacer(modifier = Modifier.weight(1f))
                TextButton(
                    onClick = { showCreateForm = false },
                    enabled = !creating,
                ) {
                    Text("取消")
                }
                Button(
                    onClick = onCreateProject,
                    enabled = !creating && draftName.isNotBlank(),
                ) {
                    Text("创建")
                }
            }
        }
    }
}

/** GTD 清单五项：ENDED 显示为禁用项并附说明（CMP-35）。 */
@Composable
internal fun ChecklistMenuContent(
    selected: GtdPosition,
    onSelect: (GtdPosition) -> Unit,
    entryEnabled: Boolean = true,
    disabledSupporting: String? = null,
) {
    GtdPosition.entries.forEach { position ->
        val ended = position == GtdPosition.ENDED
        AttributeMenuItem(
            text = position.title,
            description = if (ended) {
                "已结束，已结束不可直接移入"
            } else {
                "移动到 GTD 清单：${position.title}"
            },
            selected = selected == position,
            enabled = !ended && entryEnabled,
            supporting = if (ended) "已结束不可直接移入" else disabledSupporting,
            onClick = { onSelect(position) },
            leading = { MenuLeadingIcon(R.drawable.ic_checklist) },
        )
    }
}

/**
 * G9 视图选项菜单（CMP-39）：两组单选，当前项打勾；不提供标签分类，也没有“应用”按钮。
 * 选择立即回调；[error] 非 null 时在菜单底部提示保存失败。
 */
@Composable
internal fun ViewOptionsMenuContent(
    options: ViewOptions,
    error: String?,
    onClassificationSelected: (ViewClassification) -> Unit,
    onSortSelected: (ViewSort) -> Unit,
) {
    MenuGroupTitle("分类")
    ViewClassification.entries.forEach { classification ->
        val label = classification.menuLabel()
        AttributeMenuItem(
            text = label,
            description = "分类：$label",
            selected = options.classification == classification,
            onClick = { onClassificationSelected(classification) },
            leading = { MenuLeadingIcon(classification.menuIconRes()) },
        )
    }
    MenuGroupTitle("排序")
    // R4 G6：手动排序入口隐藏（CMP-40.3、NO-19）；枚举与数据保留，恢复时去掉过滤即可。
    ViewSort.entries.filter { it != ViewSort.MANUAL }.forEach { sort ->
        val label = sort.menuLabel()
        AttributeMenuItem(
            text = label,
            description = "排序：$label",
            selected = options.sort == sort,
            onClick = { onSortSelected(sort) },
            leading = { MenuLeadingIcon(sort.menuIconRes()) },
        )
    }
    if (error != null) {
        NautileInlineError(
            message = error,
            modifier = Modifier.padding(
                start = NautileSpacing.space3,
                end = NautileSpacing.space3,
                top = NautileSpacing.space1,
                bottom = NautileSpacing.space2,
            ),
        )
    }
}

@Composable
private fun MenuGroupTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(
            start = NautileSpacing.space3,
            end = NautileSpacing.space3,
            top = NautileSpacing.space2,
            bottom = NautileSpacing.space1,
        ),
    )
}

internal fun ViewClassification.menuLabel(): String = when (this) {
    ViewClassification.PROJECT -> "项目"
    ViewClassification.PRIORITY -> "优先级"
    ViewClassification.DUE -> "截止日期"
}

internal fun ViewSort.menuLabel(): String = when (this) {
    ViewSort.DUE -> "截止日期"
    ViewSort.PRIORITY -> "优先级"
    ViewSort.CREATED -> "创建时间"
    ViewSort.MANUAL -> "手动"
}

/** CMP-48 图标映射：分类项目/优先级/截止日期用 folder/flag/calendar_today。 */
internal fun ViewClassification.menuIconRes(): Int = when (this) {
    ViewClassification.PROJECT -> R.drawable.ic_folder
    ViewClassification.PRIORITY -> R.drawable.ic_flag
    ViewClassification.DUE -> R.drawable.ic_calendar_today
}

/** CMP-48 图标映射：排序截止日期/优先级/创建时间用 calendar_today/flag/schedule。 */
internal fun ViewSort.menuIconRes(): Int = when (this) {
    ViewSort.DUE -> R.drawable.ic_calendar_today
    ViewSort.PRIORITY -> R.drawable.ic_flag
    ViewSort.CREATED -> R.drawable.ic_schedule
    // 手动项本轮不显示，仅保留映射以便恢复入口。
    ViewSort.MANUAL -> R.drawable.ic_schedule
}

/** 菜单项前导图标：24dp、装饰性，语义由条目合并描述承担（CMP-48）。 */
@Composable
private fun MenuLeadingIcon(iconRes: Int) {
    Icon(
        painter = painterResource(iconRes),
        contentDescription = null,
        modifier = Modifier.size(24.dp),
    )
}

@Composable
internal fun PriorityFlag(
    priority: Priority,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    size: Dp = 24.dp,
) {
    val colors = MaterialTheme.colorScheme
    val tint = when (priority) {
        Priority.NONE -> PriorityFlagBlack
        Priority.LOW -> colors.primary
        Priority.MEDIUM -> colors.priorityFlagYellow
        Priority.HIGH -> colors.error
    }
    val badge = if (priority == Priority.NONE) colors.priorityFlagNeutralBadge else null
    Icon(
        painter = painterResource(R.drawable.ic_flag),
        contentDescription = contentDescription,
        tint = tint,
        modifier = modifier.size(size).then(
            if (badge != null) Modifier.background(badge, CircleShape).padding(3.dp) else Modifier,
        ),
    )
}

internal fun Priority.chineseLabel(): String = when (this) {
    Priority.HIGH -> "高"
    Priority.MEDIUM -> "中"
    Priority.LOW -> "低"
    Priority.NONE -> "无"
}

/** 日期摘要：今天/明天/“M月d日”，有时刻追加“ HH:mm”（CMP-32）。 */
internal fun dueSummaryText(dueDate: LocalDate?, dueTime: LocalTime?): String? =
    TaskTimeRules.formatTaskDueLabel(dueDate = dueDate, dueTime = dueTime, today = LocalDate.now())
