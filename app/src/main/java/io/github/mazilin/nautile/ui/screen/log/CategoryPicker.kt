package io.github.mazilin.nautile.ui.screen.log

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.mazilin.nautile.R
import io.github.mazilin.nautile.domain.model.TimeCategory
import io.github.mazilin.nautile.domain.model.TimeCategoryId
import io.github.mazilin.nautile.ui.designsystem.NautileDateTimeRow
import io.github.mazilin.nautile.ui.designsystem.NautileEmptyState
import io.github.mazilin.nautile.ui.designsystem.NautileIconButton
import io.github.mazilin.nautile.ui.theme.EventColorPalette
import io.github.mazilin.nautile.ui.theme.NautileMotion
import io.github.mazilin.nautile.ui.theme.NautileSpacing

@Composable
internal fun LogCategoryList(
    categories: List<TimeCategory>,
    running: Set<TimeCategoryId> = emptySet(),
    selected: TimeCategoryId? = null,
    tagPrefix: String,
    onSelect: (TimeCategoryId) -> Unit,
    onNavigateToCategoryManagement: () -> Unit,
    onBack: (() -> Unit)? = null,
    checkedIds: Set<TimeCategoryId>? = null,
    enabled: Boolean = true,
) {
    var expanded by remember { mutableStateOf(emptySet<TimeCategoryId>()) }
    val groups = remember(categories) { categories.sortedBy { it.sortOrder }.groupBy { it.parentId } }
    Column(Modifier.fillMaxWidth().testTag("${tagPrefix}_categories")) {
        if (onBack != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                NautileIconButton(R.drawable.ic_arrow_back, "返回", onBack, testTag = "${tagPrefix}_back")
                Text("选择分类", style = MaterialTheme.typography.titleMedium)
            }
        }
        if (categories.isEmpty()) {
            NautileEmptyState(
                title = "还没有分类",
                description = if (onBack == null) "请先添加时间分类后再开始计时" else "请先添加时间分类",
                iconRes = R.drawable.ic_category,
            )
            OutlinedButton(
                onClick = onNavigateToCategoryManagement,
                modifier = Modifier.align(Alignment.CenterHorizontally).testTag("${tagPrefix}_go_categories"),
            ) { Text("前往分类管理") }
        }
        groups[null].orEmpty().forEach { parent ->
            val children = groups[parent.id].orEmpty()
            val open = parent.id in expanded
            Row(verticalAlignment = Alignment.CenterVertically) {
                CategoryChoice(
                    parent, false, parent.id in running, parent.id == selected, tagPrefix, onSelect,
                    modifier = Modifier.weight(1f), checked = checkedIds?.contains(parent.id), enabled = enabled,
                )
                if (children.isNotEmpty()) {
                    val angle by animateFloatAsState(if (open) 180f else 0f, NautileMotion.StandardSpatial, label = "展开分类")
                    NautileIconButton(
                        R.drawable.ic_expand_more,
                        if (open) "收起 ${parent.name} 的子分类" else "展开 ${parent.name} 的子分类",
                        onClick = { expanded = if (open) expanded - parent.id else expanded + parent.id },
                        modifier = Modifier.rotate(angle),
                        testTag = "${tagPrefix}_expand_${parent.id.value}",
                    )
                }
            }
            AnimatedVisibility(
                visible = open,
                enter = expandVertically(animationSpec = NautileMotion.ContainerExpand),
                exit = shrinkVertically(animationSpec = NautileMotion.ContainerExpand),
            ) {
                Column {
                    children.forEach { child ->
                        CategoryChoice(
                            child, true, child.id in running, child.id == selected, tagPrefix, onSelect,
                            checked = checkedIds?.contains(child.id), enabled = enabled,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CategoryChoice(
    category: TimeCategory,
    child: Boolean,
    running: Boolean,
    selected: Boolean,
    tagPrefix: String,
    onSelect: (TimeCategoryId) -> Unit,
    modifier: Modifier = Modifier,
    checked: Boolean? = null,
    enabled: Boolean = true,
) {
    val level = if (child) "child" else "parent"
    val choiceAction = if (checked != null) {
        Modifier.toggleable(checked, enabled = enabled && !running, role = Role.Checkbox) { onSelect(category.id) }
    } else {
        Modifier.clickable(enabled = enabled) { onSelect(category.id) }
    }
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = NautileSpacing.space12)
            .then(choiceAction)
            .testTag("${tagPrefix}_${level}_${category.id.value}")
            .padding(start = if (child) NautileSpacing.space8 else NautileSpacing.space2, end = NautileSpacing.space2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!child) {
            Icon(
                painter = painterResource(R.drawable.ic_category),
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = EventColorPalette.resolve(null, category.id.value).accent,
            )
        }
        Text(
            category.name,
            modifier = Modifier.weight(1f).padding(start = if (child) 0.dp else NautileSpacing.space2),
            style = if (child) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (checked != null) {
            Checkbox(checked = checked && !running, onCheckedChange = null, enabled = enabled && !running)
        } else if (selected) {
            Icon(painterResource(R.drawable.ic_check), "已选中")
        }
        if (running) {
            Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.primaryContainer) {
                Text("计时中", Modifier.padding(horizontal = NautileSpacing.space2), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
internal fun LogCategoryRow(path: String, testTag: String, onClick: () -> Unit) {
    NautileDateTimeRow(
        label = "分类",
        valueText = path.ifEmpty { "请选择分类" },
        onClick = onClick,
        leadingIconRes = R.drawable.ic_category,
        contentDescription = "分类：${path.ifEmpty { "请选择分类" }}",
        isPlaceholder = path.isEmpty(),
        testTag = testTag,
    )
}
