package io.github.mazilin.nautile.ui.screen.settings

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.password
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.mazilin.nautile.domain.ai.AiBuiltInProviders
import io.github.mazilin.nautile.domain.ai.AiProviderEndpoints
import io.github.mazilin.nautile.domain.ai.AiProviderProtocol
import io.github.mazilin.nautile.ui.designsystem.NautileButton
import io.github.mazilin.nautile.ui.designsystem.NautileSettingsScaffold
import io.github.mazilin.nautile.ui.theme.NautileMotion
import io.github.mazilin.nautile.ui.theme.NautileSpacing

/**
 * AI 供应商与 Key 配置全屏子页（升级自原 DeepSeek Key 页，保留原组件名与关键 testTag）。
 *
 * 硬规则：
 * - Key 输入始终掩码（[PasswordVisualTransformation] + password 语义），不读取/回显已保存 Key；
 * - 不做联网探测；Key 输入不写入 savedInstanceState（仅使用普通 remember）；
 * - 支持切换内置供应商（DeepSeek、OpenAI、Anthropic 等）、覆写 Base URL/模型、恢复默认及添加/删除自定义供应商。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DeepSeekKeyScreen(
    state: AiSettingsUiState,
    onBack: () -> Unit,
    onSaveKey: (String) -> Unit,
    onClearKey: () -> Unit,
    onSelectProvider: (String) -> Unit = {},
    onSaveProviderConfig: (baseUrl: String, model: String, rawKey: String) -> Unit = { _, _, key ->
        if (key.trim().isNotEmpty()) onSaveKey(key)
    },
    onResetBuiltInProvider: (String) -> Unit = {},
    onAddCustomProvider: (
        name: String,
        protocol: AiProviderProtocol,
        baseUrl: String,
        model: String,
        rawKey: String,
    ) -> Unit = { _, _, _, _, _ -> },
    onDeleteCustomProvider: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val active = state.activeProvider

    var baseUrlInput by remember(active.id, active.baseUrl) { mutableStateOf(active.baseUrl) }
    var modelInput by remember(active.id, active.model) { mutableStateOf(active.model) }
    // Key 输入只在内存中保留，不经 rememberSaveable，避免写入 savedInstanceState。
    var keyInput by remember(active.id) { mutableStateOf("") }
    var showAddDialog by remember { mutableStateOf(false) }

    // 保存成功后清空掩码输入；失败保留输入以便重试。
    LaunchedEffect(state.keyFeedback) {
        if (state.keyFeedback == AiSettingsFeedback.KeySaved) keyInput = ""
    }

    val preset = if (active.isBuiltIn) AiBuiltInProviders.byId(active.id) else null
    val isModifiedBuiltIn = preset != null &&
        (active.baseUrl != preset.baseUrl || active.model != preset.model)
    val configChanged = baseUrlInput.trim() != active.baseUrl || modelInput.trim() != active.model
    val hasValidConfig = AiProviderEndpoints.isValidBaseUrl(baseUrlInput) && modelInput.trim().isNotEmpty()
    val canSave = hasValidConfig &&
        (keyInput.trim().isNotEmpty() || configChanged) &&
        !state.savingKey &&
        !state.savingProvider

    NautileSettingsScaffold(
        title = "AI 供应商",
        onBack = onBack,
        backTestTag = "ai_key_back",
        modifier = modifier.testTag("ai_key_screen"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = NautileSpacing.space4, vertical = NautileSpacing.space3),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "选择供应商",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                TextButton(
                    onClick = { showAddDialog = true },
                    shape = CircleShape,
                    modifier = Modifier.testTag("ai_provider_add"),
                ) {
                    Text("+ 自定义")
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                state.providers.forEach { provider ->
                    val selected = provider.id == active.id
                    val configured = provider.id in state.configuredProviderIds
                    val label = if (configured) "${provider.name} ✓" else provider.name
                    FilterChip(
                        selected = selected,
                        onClick = { onSelectProvider(provider.id) },
                        label = { Text(label) },
                        shape = CircleShape,
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        ),
                        modifier = Modifier.testTag("ai_provider_chip_${provider.id}"),
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = active.name,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "协议：${active.protocol.label}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            text = "当前状态：${if (state.keyConfigured) "已保存" else "未配置"}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (state.keyConfigured) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier
                                .testTag("ai_key_status")
                                .semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedTextField(
                        value = baseUrlInput,
                        onValueChange = { baseUrlInput = it },
                        label = { Text("Base URL") },
                        placeholder = { Text("https://api.example.com/v1") },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ai_provider_base_url"),
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "实际请求地址：${AiProviderEndpoints.chatEndpoint(active.protocol, baseUrlInput)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedTextField(
                        value = modelInput,
                        onValueChange = { modelInput = it },
                        label = { Text("模型名称") },
                        placeholder = { Text("例如 gpt-4o-mini / claude-sonnet-4-5") },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ai_provider_model"),
                    )

                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedTextField(
                        value = keyInput,
                        onValueChange = { keyInput = it },
                        label = { Text("${active.name} API Key") },
                        placeholder = {
                            Text(if (state.keyConfigured) "留空则保留已保存的 Key" else "输入新的 Key 以保存")
                        },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                if (canSave) onSaveProviderConfig(baseUrlInput, modelInput, keyInput)
                            },
                        ),
                        textStyle = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ai_key_input")
                            .semantics { password() },
                    )

                    Spacer(modifier = Modifier.height(16.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        NautileButton(
                            text = "保存",
                            onClick = { onSaveProviderConfig(baseUrlInput, modelInput, keyInput) },
                            enabled = canSave,
                            modifier = Modifier.testTag("ai_key_save"),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        TextButton(
                            onClick = onClearKey,
                            enabled = state.keyConfigured && !state.clearingKey,
                            colors = ButtonDefaults.textButtonColors(
                                contentColor = MaterialTheme.colorScheme.error,
                            ),
                            modifier = Modifier.testTag("ai_key_clear"),
                        ) {
                            Text("清除 Key")
                        }
                    }

                    if (isModifiedBuiltIn || !active.isBuiltIn) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (isModifiedBuiltIn) {
                                TextButton(
                                    onClick = { onResetBuiltInProvider(active.id) },
                                    modifier = Modifier.testTag("ai_provider_reset"),
                                ) {
                                    Text("恢复默认地址与模型")
                                }
                            }
                            if (!active.isBuiltIn) {
                                TextButton(
                                    onClick = { onDeleteCustomProvider(active.id) },
                                    colors = ButtonDefaults.textButtonColors(
                                        contentColor = MaterialTheme.colorScheme.error,
                                    ),
                                    modifier = Modifier.testTag("ai_provider_delete"),
                                ) {
                                    Text("删除此自定义供应商")
                                }
                            }
                        }
                    }
                }
            }

            Crossfade(
                targetState = keyFeedbackText(state.keyFeedback),
                animationSpec = NautileMotion.StandardEffects,
                label = "ai_key_feedback_crossfade",
            ) { message ->
                if (message != null) {
                    Column {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (keyFeedbackIsError(state.keyFeedback)) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            modifier = Modifier
                                .testTag("ai_key_feedback")
                                .semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = "API Key 仅加密保存在本机安全存储，不会明文回显。仅 DeepSeek 预设支持内置公网搜索工具。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    if (showAddDialog) {
        AddCustomProviderDialog(
            onDismiss = { showAddDialog = false },
            onConfirm = { name, protocol, baseUrl, model, rawKey ->
                showAddDialog = false
                onAddCustomProvider(name, protocol, baseUrl, model, rawKey)
            },
        )
    }
}

@Composable
private fun AddCustomProviderDialog(
    onDismiss: () -> Unit,
    onConfirm: (
        name: String,
        protocol: AiProviderProtocol,
        baseUrl: String,
        model: String,
        rawKey: String,
    ) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var protocol by remember { mutableStateOf(AiProviderProtocol.OPENAI_COMPATIBLE) }
    var baseUrl by remember { mutableStateOf("") }
    var model by remember { mutableStateOf("") }
    var apiKey by remember { mutableStateOf("") }

    val valid = name.trim().isNotEmpty() &&
        AiProviderEndpoints.isValidBaseUrl(baseUrl) &&
        model.trim().isNotEmpty()

    AlertDialog(
        shape = MaterialTheme.shapes.extraLarge,
        onDismissRequest = onDismiss,
        title = { Text("添加自定义供应商") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("名称") },
                    placeholder = { Text("例如 我的中转站") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AiProviderProtocol.entries.forEach { option ->
                        FilterChip(
                            selected = protocol == option,
                            onClick = { protocol = option },
                            label = { Text(option.label) },
                            shape = CircleShape,
                        )
                    }
                }
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    label = { Text("Base URL") },
                    placeholder = {
                        Text(
                            if (protocol == AiProviderProtocol.ANTHROPIC) {
                                "https://api.anthropic.com"
                            } else {
                                "https://api.example.com/v1"
                            },
                        )
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = model,
                    onValueChange = { model = it },
                    label = { Text("模型名称") },
                    placeholder = {
                        Text(
                            if (protocol == AiProviderProtocol.ANTHROPIC) {
                                "claude-sonnet-4-5"
                            } else {
                                "gpt-4o-mini"
                            },
                        )
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text("API Key（可选）") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics { password() },
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(name, protocol, baseUrl, model, apiKey) },
                enabled = valid,
            ) {
                Text("添加")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        },
    )
}

/** 供应商页一次性反馈文案；不包含 Key 值。 */
internal fun keyFeedbackText(feedback: AiSettingsFeedback?): String? = when (feedback) {
    AiSettingsFeedback.KeySaved -> "已保存"
    AiSettingsFeedback.KeyCleared -> "已清除"
    AiSettingsFeedback.KeySaveFailed -> "保存失败，请重试"
    AiSettingsFeedback.KeyClearFailed -> "清除失败，请重试"
    AiSettingsFeedback.ProviderSaved -> "供应商配置已保存"
    AiSettingsFeedback.ProviderDeleted -> "自定义供应商已删除"
    AiSettingsFeedback.ProviderReset -> "已恢复默认地址与模型"
    AiSettingsFeedback.InvalidProviderInput -> "请填写有效的 Base URL（http/https）和模型名称"
    AiSettingsFeedback.ConversationCleared,
    AiSettingsFeedback.ConversationClearFailed,
    null -> null
}

private fun keyFeedbackIsError(feedback: AiSettingsFeedback?): Boolean = when (feedback) {
    AiSettingsFeedback.KeySaveFailed,
    AiSettingsFeedback.KeyClearFailed,
    AiSettingsFeedback.InvalidProviderInput -> true
    else -> false
}
