package io.github.mazilin.nautile.ui.screen.ai

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.mazilin.nautile.domain.ai.AiMemoryItem
import io.github.mazilin.nautile.domain.ai.AiPermission
import io.github.mazilin.nautile.ui.designsystem.NautileSettingsRow
import io.github.mazilin.nautile.ui.designsystem.NautileSettingsScaffold

@Composable
fun AiPermissionsScreen(
    exemptions: Set<AiPermission>,
    onBack: () -> Unit,
    onConfirmationRequiredChanged: (AiPermission, Boolean) -> Unit,
) {
    NautileSettingsScaffold(title = "AI 操作确认", onBack = onBack, backTestTag = "ai_permissions_back") {
        LazyColumn(Modifier.fillMaxWidth().testTag("ai_permissions_screen")) {
            item {
                Text(
                    "可重新开启某类操作的确认。免确认只可在完整 AI 页审核操作时授予。",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(16.dp),
                )
            }
            items(AiPermission.all, key = { it.tagSuffix }) { permission ->
                val required = permission !in exemptions
                NautileSettingsRow(
                    title = permission.label,
                    subtitle = if (required) "需要确认" else "已免确认",
                    testTag = "ai_permission_${permission.tagSuffix}",
                    trailing = {
                        Switch(
                            checked = required,
                            enabled = !required,
                            onCheckedChange = { if (it) onConfirmationRequiredChanged(permission, true) },
                            modifier = Modifier.semantics { contentDescription = "${permission.label}需要确认" },
                        )
                    },
                )
            }
        }
    }
}

@Composable
fun AiMemoryScreen(
    memories: List<AiMemoryItem>,
    onBack: () -> Unit,
    onUpdate: (Long, String) -> Unit,
    onDelete: (Long) -> Unit,
) {
    var editingId by rememberSaveable { mutableStateOf<Long?>(null) }
    var deletingId by rememberSaveable { mutableStateOf<Long?>(null) }
    var draft by rememberSaveable { mutableStateOf("") }
    NautileSettingsScaffold(title = "个人记忆", onBack = onBack, backTestTag = "ai_memory_back") {
        LazyColumn(Modifier.fillMaxWidth().imePadding().testTag("ai_memory_screen")) {
            if (memories.isEmpty()) {
                item { Text("暂无已确认的个人记忆", Modifier.padding(16.dp).testTag("ai_memory_empty")) }
            }
            items(memories, key = { it.id }) { memory ->
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag("ai_memory_${memory.id}")) {
                    Text(memory.text, style = MaterialTheme.typography.bodyLarge)
                    Row(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { draft = memory.text; editingId = memory.id }, modifier = Modifier.testTag("ai_memory_edit_${memory.id}")) {
                            Text("修改")
                        }
                        TextButton(onClick = { deletingId = memory.id }, modifier = Modifier.testTag("ai_memory_delete_${memory.id}")) {
                            Text("删除", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }
    memories.firstOrNull { it.id == editingId }?.let { memory ->
        AlertDialog(
            modifier = Modifier.testTag("ai_memory_edit_dialog"),
            onDismissRequest = { editingId = null },
            title = { Text("修改个人记忆") },
            text = {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    label = { Text("记忆内容") },
                    minLines = 2,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth().testTag("ai_memory_edit_input"),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = draft.isNotBlank() && draft.trim() != memory.text,
                    onClick = { onUpdate(memory.id, draft.trim()); editingId = null },
                    modifier = Modifier.testTag("ai_memory_save"),
                ) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { editingId = null }) { Text("取消") } },
        )
    }
    memories.firstOrNull { it.id == deletingId }?.let { memory ->
        AlertDialog(
            modifier = Modifier.testTag("ai_memory_delete_dialog"),
            onDismissRequest = { deletingId = null },
            title = { Text("删除这条个人记忆？") },
            text = { Text(memory.text, maxLines = 6) },
            confirmButton = {
                TextButton(onClick = { onDelete(memory.id); deletingId = null }, modifier = Modifier.testTag("ai_memory_delete_confirm")) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { deletingId = null }) { Text("取消") } },
        )
    }
}
