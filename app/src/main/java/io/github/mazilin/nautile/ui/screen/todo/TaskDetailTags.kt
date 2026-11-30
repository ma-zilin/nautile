package io.github.mazilin.nautile.ui.screen.todo

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.mazilin.nautile.domain.model.TaskId
import io.github.mazilin.nautile.domain.repository.TaskTag
import io.github.mazilin.nautile.domain.repository.TaskTagId
import io.github.mazilin.nautile.domain.repository.TaskTagRepository
import io.github.mazilin.nautile.domain.repository.TaskTagSelectionResult
import io.github.mazilin.nautile.ui.designsystem.NautileInlineError
import io.github.mazilin.nautile.ui.theme.NautileSpacing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun TaskDetailTags(taskId: TaskId, repository: TaskTagRepository) {
    val options by remember(taskId, repository) { repository.observeOptions(taskId) }
        .collectAsState(initial = null)
    val scope = rememberCoroutineScope()
    var draft by remember(taskId) { mutableStateOf<Set<TaskTagId>?>(null) }
    var saving by remember(taskId) { mutableStateOf(false) }
    var error by remember(taskId) { mutableStateOf<String?>(null) }
    val selected = options.orEmpty().filter { it.selected }

    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text("待办标签", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
        TextButton(
            onClick = {
                error = null
                draft = selected.mapTo(mutableSetOf()) { it.tag.id }
            },
            enabled = options != null,
            modifier = Modifier.testTag("task_detail_tags_edit"),
        ) {
            Text(if (selected.isEmpty()) "选择标签" else "编辑标签")
        }
    }
    TaskTagBadges(selected.map { it.tag }, "task_detail_tag")

    val draftIds = draft ?: return
    val available = options.orEmpty()
    val selection = available.mapNotNullTo(mutableSetOf()) { it.tag.id.takeIf(draftIds::contains) }
    val originalSelection = selected.mapTo(mutableSetOf()) { it.tag.id }
    val dismiss = { if (!saving) draft = null }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("选择待办标签") },
        text = {
            if (available.isEmpty()) {
                Text("可在设置的标签管理中添加待办标签。")
            } else {
                LazyColumn(modifier = Modifier.heightIn(max = 280.dp)) {
                    items(available, key = { it.tag.id.value }) { option ->
                        val id = option.tag.id
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(NautileSpacing.space3),
                            modifier = Modifier
                                .fillMaxWidth()
                                .toggleable(value = id in draftIds, enabled = !saving, role = Role.Checkbox) { checked ->
                                    draft = if (checked) draftIds + id else draftIds - id
                                    error = null
                                }
                                .heightIn(min = 48.dp)
                                .testTag("task_detail_tag_option_${id.value}"),
                        ) {
                            Checkbox(checked = id in draftIds, onCheckedChange = null, enabled = !saving)
                            Text(option.tag.name)
                        }
                    }
                    if (error != null) item(key = "error") { NautileInlineError(message = error) }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !saving && selection != originalSelection,
                modifier = Modifier.testTag("task_detail_tags_save"),
                onClick = {
                    saving = true
                    error = null
                    scope.launch {
                        try {
                            when (repository.replaceSelection(taskId, selection)) {
                                TaskTagSelectionResult.SAVED -> draft = null
                                TaskTagSelectionResult.TASK_NOT_FOUND -> error = "这条待办已不存在"
                                TaskTagSelectionResult.TAG_NOT_FOUND -> error = "标签已变更，请重新选择"
                            }
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (_: Exception) {
                            error = "保存失败，请重试"
                        } finally {
                            saving = false
                        }
                    }
                },
            ) { Text("保存") }
        },
        dismissButton = { TextButton(enabled = !saving, onClick = dismiss) { Text("取消") } },
        modifier = Modifier.testTag("task_detail_tags_dialog"),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TaskTagBadges(tags: List<TaskTag>, testTagPrefix: String) {
    if (tags.isEmpty()) return
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(NautileSpacing.space2),
        verticalArrangement = Arrangement.spacedBy(NautileSpacing.space2),
    ) {
        tags.forEach { tag ->
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.testTag("${testTagPrefix}_${tag.id.value}"),
            ) {
                Text(
                    text = tag.name,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = NautileSpacing.space2, vertical = NautileSpacing.space1),
                )
            }
        }
    }
}
