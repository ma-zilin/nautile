package io.github.mazilin.nautile.ui.screen.ai

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.mazilin.nautile.R
import io.github.mazilin.nautile.domain.ai.AiHarnessOptions
import io.github.mazilin.nautile.domain.ai.AiPendingPlan
import io.github.mazilin.nautile.domain.ai.AiPermission
import io.github.mazilin.nautile.domain.model.AiThinking
import io.github.mazilin.nautile.ui.designsystem.NautileIconButton

internal const val AI_SCOPE_EXPLANATION =
    "AI 使用当前对话及回答所需的待办、日程或时间日志摘要。当前页面、日期和筛选不会自动附带。"

internal val AiPermission.tagSuffix: String get() = "${domain.name.lowercase()}_${action.name.lowercase()}"

private val AiThinking.label: String get() = when (this) {
    AiThinking.OFF -> "关闭"
    AiThinking.LOW -> "低"
    AiThinking.HIGH -> "高"
}

@Composable
internal fun AiRequestOptions(
    options: AiHarnessOptions,
    onThinkingChanged: (AiThinking) -> Unit,
    onPublicWebChanged: (Boolean) -> Unit,
    onOpen: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        NautileIconButton(
            iconRes = R.drawable.ic_settings,
            contentDescription = "请求选项，思考${options.thinking.label}，联网${if (options.publicWeb) "开启" else "关闭"}",
            onClick = {
                onOpen()
                expanded = true
            },
            testTag = "ai_request_options",
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            Text("思考强度", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(12.dp))
            AiThinking.entries.forEach { thinking ->
                DropdownMenuItem(
                    text = { Text(thinking.label) },
                    leadingIcon = { RadioButton(selected = thinking == options.thinking, onClick = null) },
                    onClick = { onThinkingChanged(thinking) },
                    modifier = Modifier.testTag("ai_thinking_${thinking.name.lowercase()}"),
                )
            }
            HorizontalDivider()
            Row(
                Modifier.fillMaxWidth()
                    .toggleable(options.publicWeb, role = Role.Switch, onValueChange = onPublicWebChanged)
                    .testTag("ai_public_web_switch")
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("联网搜索")
                Switch(checked = options.publicWeb, onCheckedChange = null)
            }
            Text(
                "开启后，助手可把搜索词发送给公开搜索服务。\n$AI_SCOPE_EXPLANATION",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(12.dp).testTag("ai_request_scope"),
            )
        }
    }
}

@Composable
internal fun AiConfirmationCard(
    plan: AiPendingPlan?,
    memory: String?,
    exemptions: Set<AiPermission>,
    onConfirm: (Set<AiPermission>) -> Unit,
    onCancel: () -> Unit,
) {
    if (plan == null && memory == null) return
    var selected by remember(plan, memory) { mutableStateOf(emptySet<AiPermission>()) }
    val conflicts = plan?.let { it.hasConflict || it.operations.any { operation -> operation.conflict != null } } == true
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("ai_confirmation_card"),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                if (plan != null) "确认操作" else "保存个人记忆？",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            if (plan != null) {
                plan.operations.forEachIndexed { index, operation ->
                    Column(Modifier.testTag("ai_operation_$index")) {
                        Text(operation.title, style = MaterialTheme.typography.titleSmall)
                        Text(operation.detail, style = MaterialTheme.typography.bodyMedium)
                        operation.conflict?.let {
                            Text("冲突：$it", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
                if (conflicts && plan.operations.none { it.conflict != null }) {
                    Text("方案包含冲突，请核对上方预览。", color = MaterialTheme.colorScheme.error)
                }
                plan.permissions.sortedBy { AiPermission.all.indexOf(it) }.forEach { permission ->
                    if (permission in exemptions) {
                        Text("${permission.label} · 已免确认", style = MaterialTheme.typography.bodySmall)
                    } else if (conflicts) {
                        Text("${permission.label} · 此次须确认", style = MaterialTheme.typography.bodySmall)
                    } else {
                        Row(
                            Modifier.fillMaxWidth()
                                .toggleable(permission in selected, role = Role.Checkbox) { checked ->
                                    selected = if (checked) selected + permission else selected - permission
                                }
                                .testTag("ai_exempt_${permission.tagSuffix}"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = permission in selected, onCheckedChange = null, modifier = Modifier.padding(8.dp))
                            Text("以后无需确认（${permission.label}）")
                        }
                    }
                }
            } else if (memory != null) {
                Text(memory, modifier = Modifier.testTag("ai_pending_memory"))
                Text("可在设置的个人记忆中修改或删除。", style = MaterialTheme.typography.bodySmall)
            }
            Row(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onCancel, modifier = Modifier.testTag("ai_cancel_plan")) { Text("取消") }
                Button(
                    onClick = { onConfirm(if (conflicts || plan == null) emptySet() else selected intersect (plan.permissions - exemptions)) },
                    modifier = Modifier.testTag("ai_confirm_plan"),
                ) { Text(if (plan == null) "保存记忆" else "确认执行") }
            }
        }
    }
}
