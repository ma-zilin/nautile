package io.github.mazilin.nautile.ui.screen.ai

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import io.github.mazilin.nautile.ui.theme.NautileSpacing

@Composable
fun AiPermissionsScreen(
    exemptions: Set<AiPermission>,
    onBack: () -> Unit,
    onConfirmationRequiredChanged: (AiPermission, Boolean) -> Unit,
) {
    NautileSettingsScaffold(title = "AI 操作确认", onBack = onBack, backTestTag = "ai_permissions_back") {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("ai_permissions_screen"),
            contentPadding = PaddingValues(
                horizontal = NautileSpacing.space4,
                vertical = NautileSpacing.space3,
            ),
            verticalArrangement = Arrangement.spacedBy(NautileSpacing.space3),
        ) {
            item {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        "可重新开启某类操作的确认。免确认只可在完整 AI 页审核操作时授予。",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(NautileSpacing.space4),
                    )
                }
            }
            item {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column {
                        AiPermission.all.forEachIndexed { index, permission ->
                            val required = permission !in exemptions
                            NautileSettingsRow(
                                title = permission.label,
                                subtitle = if (required) "需要确认" else "已免确认",
                                testTag = "ai_permission_${permission.tagSuffix}",
                                showDivider = false,
                                trailing = {
                                    Switch(
                                        checked = required,
                                        enabled = !required,
                                        onCheckedChange = { if (it) onConfirmationRequiredChanged(permission, true) },
                                        modifier = Modifier.semantics { contentDescription = "${permission.label}需要确认" },
                                    )
                                },
                            )
                            if (index < AiPermission.all.lastIndex) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(start = NautileSpacing.space4),
                                    thickness = 1.dp,
                                    color = MaterialTheme.colorScheme.outlineVariant,
                                )
                            }
                        }
                    }
                }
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
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .testTag("ai_memory_screen"),
            contentPadding = PaddingValues(
                horizontal = NautileSpacing.space4,
                vertical = NautileSpacing.space3,
            ),
            verticalArrangement = Arrangement.spacedBy(NautileSpacing.space3),
        ) {
            if (memories.isEmpty()) {
                item {
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ai_memory_empty"),
                    ) {
                        Column(
                            modifier = Modifier.padding(NautileSpacing.space6),
                            verticalArrangement = Arrangement.spacedBy(NautileSpacing.space1),
                        ) {
                            Text(
                                text = "暂无已确认的个人记忆",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "在对话中让 AI 记住偏好或作息，经你确认后会保存在这里。",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            items(memories, key = { it.id }) { memory ->
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ai_memory_${memory.id}"),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                start = NautileSpacing.space4,
                                end = NautileSpacing.space2,
                                top = NautileSpacing.space4,
                                bottom = NautileSpacing.space2,
                            ),
                    ) {
                        Text(
                            text = memory.text,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(end = NautileSpacing.space2),
                        )
                        Row(
                            modifier = Modifier.align(Alignment.End),
                            horizontalArrangement = Arrangement.spacedBy(NautileSpacing.space1),
                        ) {
                            TextButton(
                                onClick = {
                                    draft = memory.text
                                    editingId = memory.id
                                },
                                shape = CircleShape,
                                modifier = Modifier.testTag("ai_memory_edit_${memory.id}"),
                            ) {
                                Text("修改")
                            }
                            TextButton(
                                onClick = { deletingId = memory.id },
                                shape = CircleShape,
                                modifier = Modifier.testTag("ai_memory_delete_${memory.id}"),
                            ) {
                                Text("删除", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }
    }
    memories.firstOrNull { it.id == editingId }?.let { memory ->
        AlertDialog(
            shape = MaterialTheme.shapes.extraLarge,
            modifier = Modifier.testTag("ai_memory_edit_dialog"),
            onDismissRequest = { editingId = null },
            title = { Text("修改个人记忆") },
            text = {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    label = { Text("记忆内容") },
                    shape = MaterialTheme.shapes.medium,
                    minLines = 2,
                    maxLines = 6,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ai_memory_edit_input"),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = draft.isNotBlank() && draft.trim() != memory.text,
                    onClick = {
                        onUpdate(memory.id, draft.trim())
                        editingId = null
                    },
                    shape = CircleShape,
                    modifier = Modifier.testTag("ai_memory_save"),
                ) { Text("保存") }
            },
            dismissButton = {
                TextButton(
                    onClick = { editingId = null },
                    shape = CircleShape,
                ) { Text("取消") }
            },
        )
    }
    memories.firstOrNull { it.id == deletingId }?.let { memory ->
        AlertDialog(
            shape = MaterialTheme.shapes.extraLarge,
            modifier = Modifier.testTag("ai_memory_delete_dialog"),
            onDismissRequest = { deletingId = null },
            title = { Text("删除这条个人记忆？") },
            text = { Text(memory.text, maxLines = 6) },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDelete(memory.id)
                        deletingId = null
                    },
                    shape = CircleShape,
                    modifier = Modifier.testTag("ai_memory_delete_confirm"),
                ) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { deletingId = null },
                    shape = CircleShape,
                ) { Text("取消") }
            },
        )
    }
}
