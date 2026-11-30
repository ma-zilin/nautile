package io.github.mazilin.nautile.ui.designsystem

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.mazilin.nautile.R
import io.github.mazilin.nautile.domain.model.ScheduleViewMode
import io.github.mazilin.nautile.ui.theme.NautileMotion
import io.github.mazilin.nautile.ui.theme.NautileSpacing

/**
 * 视图切换菜单选项数据（泛型轻量结构，避免组件反向耦合具体业务枚举）。
 */
@Immutable
data class CalendarViewOption<T>(
    val value: T,
    val label: String,
    val iconRes: Int,
    val testTag: String? = null,
)

/**
 * 顶栏紧凑视图切换触发按钮 + 无遮罩锚定下拉菜单（DS-02；06_R7统一视觉与交互规格 §1.2、§2.3）。
 *
 * 默认展示当前视图名及展开箭头；[iconOnly] 模式在右侧操作区展示当前选项的图标。
 * 下拉菜单当前项尾部带 `ic_check`，点选后立即回调并收起。
 */
@Composable
fun <T> NautileCalendarViewMenu(
    selectedValue: T,
    options: List<CalendarViewOption<T>>,
    onSelected: (T) -> Unit,
    modifier: Modifier = Modifier,
    buttonContentDescription: (CalendarViewOption<T>) -> String = { "切换视图，当前：${it.label}" },
    buttonTestTag: String? = null,
    minButtonHeight: Dp = NautileSpacing.space12,
    iconOnly: Boolean = false,
) {
    var expanded by remember { mutableStateOf(false) }
    val currentOption = options.firstOrNull { it.value == selectedValue } ?: options.firstOrNull()
    Box(modifier = modifier) {
        if (currentOption != null && iconOnly) {
            NautileIconButton(
                iconRes = currentOption.iconRes,
                contentDescription = buttonContentDescription(currentOption),
                onClick = { expanded = true },
                testTag = buttonTestTag,
            )
        } else if (currentOption != null) {
            val arrowRotation by animateFloatAsState(
                targetValue = if (expanded) 180f else 0f,
                animationSpec = NautileMotion.StandardSpatial,
                label = "calendar_view_menu_arrow",
            )
            Row(
                modifier = Modifier
                    .heightIn(min = minButtonHeight)
                    .clickable { expanded = true }
                    .clip(CircleShape)
                    .semantics(mergeDescendants = true) {
                        contentDescription = buttonContentDescription(currentOption)
                        role = Role.Button
                    }
                    .then(if (buttonTestTag != null) Modifier.testTag(buttonTestTag) else Modifier)
                    .padding(horizontal = NautileSpacing.space2),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(NautileSpacing.space1),
            ) {
                Text(
                    text = currentOption.label,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                Icon(
                    painter = painterResource(R.drawable.ic_expand_more),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .size(VIEW_ARROW_ICON_SIZE)
                        .graphicsLayer { rotationZ = arrowRotation },
                )
            }
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            options.forEach { option ->
                val isSelected = option.value == selectedValue
                DropdownMenuItem(
                    text = { Text(option.label) },
                    leadingIcon = {
                        Icon(
                            painter = painterResource(option.iconRes),
                            contentDescription = null,
                        )
                    },
                    trailingIcon = if (isSelected) {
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
                    onClick = {
                        expanded = false
                        onSelected(option.value)
                    },
                    modifier = Modifier
                        .semantics { this.selected = isSelected }
                        .then(if (option.testTag != null) Modifier.testTag(option.testTag) else Modifier),
                )
            }
        }
    }
}

/**
 * 面向日/三天/周 [ScheduleViewMode] 的便捷视图切换菜单（日程与日志记录模式直接复用）。
 */
@Composable
fun NautileCalendarViewMenu(
    viewMode: ScheduleViewMode,
    onViewModeSelected: (ScheduleViewMode) -> Unit,
    modifier: Modifier = Modifier,
    accessibilityPrefix: String = "日程视图",
    buttonTestTag: String? = null,
    optionTestTagPrefix: String? = null,
    iconOnly: Boolean = false,
) {
    val options = remember(optionTestTagPrefix) {
        listOf(
            CalendarViewOption(
                value = ScheduleViewMode.DAY,
                label = "日",
                iconRes = R.drawable.ic_calendar_view_day,
                testTag = optionTestTagPrefix?.let { "${it}${ScheduleViewMode.DAY.name}" },
            ),
            CalendarViewOption(
                value = ScheduleViewMode.THREE_DAY,
                label = "三天",
                iconRes = R.drawable.ic_date_range,
                testTag = optionTestTagPrefix?.let { "${it}${ScheduleViewMode.THREE_DAY.name}" },
            ),
            CalendarViewOption(
                value = ScheduleViewMode.WEEK,
                label = "周",
                iconRes = R.drawable.ic_view_week,
                testTag = optionTestTagPrefix?.let { "${it}${ScheduleViewMode.WEEK.name}" },
            ),
        )
    }
    NautileCalendarViewMenu(
        selectedValue = viewMode,
        options = options,
        onSelected = onViewModeSelected,
        modifier = modifier,
        buttonContentDescription = { "切换$accessibilityPrefix，当前：${it.label}" },
        buttonTestTag = buttonTestTag,
        minButtonHeight = NautileSpacing.space8,
        iconOnly = iconOnly,
    )
}

private val VIEW_ARROW_ICON_SIZE = 18.dp
