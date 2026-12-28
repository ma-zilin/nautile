package io.github.mazilin.nautile.ui.screen.schedule

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.mazilin.nautile.R
import io.github.mazilin.nautile.domain.model.ScheduleId
import io.github.mazilin.nautile.domain.model.ScheduleTag
import io.github.mazilin.nautile.domain.model.ScheduleTagId
import io.github.mazilin.nautile.domain.model.ScheduleViewMode
import io.github.mazilin.nautile.domain.rule.ScheduleTagFilter
import io.github.mazilin.nautile.ui.designsystem.NautileCalendarViewMenu
import io.github.mazilin.nautile.ui.designsystem.NautileDatePickerDialog
import io.github.mazilin.nautile.ui.designsystem.NautileDateStrip
import io.github.mazilin.nautile.ui.designsystem.NautileIconButton
import io.github.mazilin.nautile.ui.designsystem.NautilePageHeader
import io.github.mazilin.nautile.ui.theme.NautileSpacing
import java.time.LocalDate

/**
 * 日程页 P-05（R7-G3；设计 06 §2、§5）。
 *
 * - 顶栏复用 `NautilePageHeader`，右侧显示视图切换、标签筛选和设置；
 * - 日期条 100% 复用 DS-02 `NautileDateStrip` + DS-03 `NautileDatePickerDialog`；
 * - 时间轴 100% 复用 DS-04 `NautileTimelineGrid` + `NautileTimelineBlock`（8 色深框块，无日程不遮挡网格）；
 * - 移除旧红字消息横幅与 `SourceFilterRow`，页面通知统一走全局 `NautileSnackbarHost`。
 */
@Composable
fun ScheduleScreen(
    state: ScheduleUiState = ScheduleUiState(),
    onOpenSettings: () -> Unit = {},
    onDateSelected: (LocalDate) -> Unit = {},
    onToday: () -> Unit = {},
    onViewModeSelected: (ScheduleViewMode) -> Unit = {},
    onToggleTagFilter: (ScheduleTagId) -> Unit = {},
    onToggleUntaggedFilter: () -> Unit = {},
    onSelectAllTagFilters: () -> Unit = {},
    onOpenNew: () -> Unit = {},
    onOpenDetail: (ScheduleId) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var datePickerOpen by remember { mutableStateOf(false) }
    var scrollToNowTick by remember { mutableIntStateOf(0) }

    Box(modifier = modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            NautilePageHeader(
                title = "日程",
                subtitle = state.rangeTitle.takeIf { it.isNotEmpty() },
                subtitleMaxLines = 2,
                actions = {
                    NautileCalendarViewMenu(
                        viewMode = state.viewMode,
                        onViewModeSelected = onViewModeSelected,
                        accessibilityPrefix = "日程视图",
                        buttonTestTag = "schedule_view_button",
                        optionTestTagPrefix = "schedule_view_mode_",
                        iconOnly = true,
                    )
                    ScheduleTagFilterAction(
                        tags = state.tags,
                        tagFilter = state.tagFilter,
                        isFilterActive = state.isFilterActive,
                        selectedCount = state.selectedFilterCount,
                        onToggleTag = onToggleTagFilter,
                        onToggleUntagged = onToggleUntaggedFilter,
                        onSelectAll = onSelectAllTagFilters,
                    )
                    NautileIconButton(
                        iconRes = R.drawable.ic_settings,
                        contentDescription = "设置",
                        onClick = onOpenSettings,
                        testTag = "settings_entry",
                    )
                },
            )
            NautileDateStrip(
                selectedDate = state.selectedDate,
                today = state.today,
                onDateSelected = onDateSelected,
                onPickDateClick = { datePickerOpen = true },
                onTodayClick = {
                    scrollToNowTick++
                    onToday()
                },
                pickDateTestTag = "schedule_pick_date_button",
                stripTestTag = "schedule_date_strip",
                todayTestTag = "schedule_today_button",
                onPreviousDay = onDateSelected,
                onNextDay = onDateSelected,
                stepByWeek = state.viewMode == ScheduleViewMode.WEEK,
                previousDayTestTag = "schedule_previous_day_button",
                nextDayTestTag = "schedule_next_day_button",
                dateCellTestTag = { date -> "schedule_date_cell_$date" },
            )
            ScheduleTimeGrid(
                dates = state.columnDates,
                today = state.today,
                now = state.now,
                zoneId = state.zoneId,
                blocks = state.events,
                tagNames = state.tags.associate { it.id.value to it.name },
                onEventClick = onOpenDetail,
                autoScrollToNowKey = scrollToNowTick,
                columnHeaderFormatter = { date, columnCount ->
                    if (columnCount == 1) "${date.monthValue}月${date.dayOfMonth}日"
                    else "${date.monthValue}/${date.dayOfMonth}"
                },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            )
        }
        FloatingActionButton(
            onClick = onOpenNew,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(NautileSpacing.space4)
                .testTag("add_schedule"),
            shape = MaterialTheme.shapes.large,
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_add),
                contentDescription = "新建日程",
            )
        }
    }

    NautileDatePickerDialog(
        visible = datePickerOpen,
        initialDate = state.selectedDate,
        onDateSelected = onDateSelected,
        onDismissRequest = { datePickerOpen = false },
        testTag = "schedule_date_picker_dialog",
    )
}

/**
 * 顶栏标签多选筛选入口与无遮罩锚定菜单（R7 #5 / #14；设计 06 §2.3、§5.3）。
 *
 * - 非全选态高亮点亮按钮并在右上角显示 6dp `primary` 提示圆点；
 * - 点击任一项立即切换勾选态并刷新时间轴，不自动关闭菜单以支持连续多选；
 * - 顶行提供“全选”快捷恢复按钮，菜单内不出现旧“合并”文案。
 */
@Composable
private fun ScheduleTagFilterAction(
    tags: List<ScheduleTag>,
    tagFilter: ScheduleTagFilter,
    isFilterActive: Boolean,
    selectedCount: Int,
    onToggleTag: (ScheduleTagId) -> Unit,
    onToggleUntagged: () -> Unit,
    onSelectAll: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val description = if (isFilterActive) {
        "按标签筛选，已选 $selectedCount 项"
    } else {
        "按标签筛选，当前全部显示"
    }

    Box {
        NautileIconButton(
            iconRes = R.drawable.ic_filter_list,
            contentDescription = description,
            onClick = { expanded = true },
            selected = isFilterActive,
            testTag = "schedule_tag_filter_button",
        )
        if (isFilterActive) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = FILTER_BADGE_OFFSET, end = FILTER_BADGE_OFFSET)
                    .size(FILTER_BADGE_SIZE)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary)
                    .testTag("schedule_tag_filter_badge"),
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier
                .widthIn(min = FILTER_MENU_MIN_WIDTH, max = FILTER_MENU_MAX_WIDTH)
                .testTag("schedule_tag_filter_menu"),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = FILTER_HEADER_MIN_HEIGHT)
                    .padding(start = NautileSpacing.space4, end = NautileSpacing.space2),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "标签筛选",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = onSelectAll,
                    enabled = isFilterActive,
                    modifier = Modifier.testTag("schedule_tag_filter_select_all"),
                ) {
                    Text("全选")
                }
            }
            HorizontalDivider(
                thickness = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant,
            )
            TagFilterMenuItem(
                label = "无标签",
                checked = tagFilter.includeUntagged,
                onClick = onToggleUntagged,
                testTag = "filter_tag_none",
            )
            tags.forEach { tag ->
                TagFilterMenuItem(
                    label = tag.name,
                    checked = tagFilter.isTagSelected(tag.id),
                    onClick = { onToggleTag(tag.id) },
                    testTag = "filter_tag_${tag.id.value}",
                )
            }
        }
    }
}

@Composable
private fun TagFilterMenuItem(
    label: String,
    checked: Boolean,
    onClick: () -> Unit,
    testTag: String,
) {
    DropdownMenuItem(
        text = { Text(label) },
        trailingIcon = if (checked) {
            {
                Icon(
                    painter = painterResource(R.drawable.ic_check),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        } else {
            null
        },
        onClick = onClick,
        modifier = Modifier
            .semantics { selected = checked }
            .testTag(testTag),
    )
}

private val FILTER_BADGE_SIZE = 6.dp
private val FILTER_BADGE_OFFSET = 10.dp
private val FILTER_MENU_MIN_WIDTH = 200.dp
private val FILTER_MENU_MAX_WIDTH = 248.dp
private val FILTER_HEADER_MIN_HEIGHT = 44.dp
