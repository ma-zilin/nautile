package io.github.mazilin.nautile.ui.screen.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.mazilin.nautile.R
import io.github.mazilin.nautile.domain.model.AppPage
import io.github.mazilin.nautile.domain.model.UserSettings
import io.github.mazilin.nautile.ui.designsystem.NautileSettingsRow
import io.github.mazilin.nautile.ui.designsystem.NautileSettingsScaffold
import io.github.mazilin.nautile.ui.theme.NautileSpacing

/**
 * 根设置页 P-13（R7-G3；设计 06 §5.5，DS-06）。
 *
 * 在同一滚动页面内按常规、管理、AI 分组，复用统一设置行。
 */
@Composable
fun SettingsScreen(
    settings: UserSettings,
    onBack: () -> Unit,
    onOpenDefaultPage: () -> Unit,
    onPredictiveBackChanged: (Boolean) -> Unit,
    onOpenCategoryManagement: () -> Unit = {},
    onOpenTagManagement: () -> Unit = {},
    modifier: Modifier = Modifier,
    aiSettings: AiSettingsUiState = AiSettingsUiState(),
    onOpenDeepSeekKey: () -> Unit = {},
    onClearAiConversation: () -> Unit = {},
    onOpenAiPermissions: () -> Unit = {},
    onOpenAiMemory: () -> Unit = {},
    aiNotificationsEnabled: Boolean = false,
    onOpenAiNotifications: () -> Unit = {},
) {
    var showClearDialog by remember { mutableStateOf(false) }

    NautileSettingsScaffold(
        title = "设置",
        onBack = onBack,
        backTestTag = "settings_back",
        modifier = modifier,
    ) {
        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
            SettingsSection(title = "常规", testTag = "settings_group_general") {
                NautileSettingsRow(
                    title = "默认页",
                    trailingSummary = appPageLabel(settings.defaultPage),
                    onClick = onOpenDefaultPage,
                    showChevron = true,
                    showDivider = true,
                    testTag = "settings_default_page",
                )
                NautileSettingsRow(
                    title = "预测性返回",
                    testTag = "settings_predictive_back",
                    trailing = {
                        Switch(
                            checked = settings.predictiveBackEnabled,
                            onCheckedChange = onPredictiveBackChanged,
                            modifier = Modifier.testTag("predictive_back_switch"),
                        )
                    },
                )
            }
            SettingsSection(title = "管理", testTag = "settings_group_management") {
                NautileSettingsRow(
                    title = "标签管理",
                    onClick = onOpenTagManagement,
                    showChevron = true,
                    showDivider = true,
                    testTag = "settings_tag_management",
                )
                NautileSettingsRow(
                    title = "分类管理",
                    onClick = onOpenCategoryManagement,
                    showChevron = true,
                    testTag = "settings_category_management",
                )
            }
            SettingsSection(title = "AI", testTag = "settings_group_ai") {
                NautileSettingsRow(
                    title = "AI 供应商与 Key",
                    subtitle = "${aiSettings.activeProvider.name} · ${if (aiSettings.keyConfigured) "已保存" else "未配置"}",
                    onClick = onOpenDeepSeekKey,
                    leading = {
                        Icon(painterResource(R.drawable.ic_key), contentDescription = null)
                    },
                    showChevron = true,
                    showDivider = true,
                    testTag = "settings_deepseek_key",
                )
                NautileSettingsRow(
                    title = "AI 操作确认",
                    onClick = onOpenAiPermissions,
                    showChevron = true,
                    showDivider = true,
                    testTag = "settings_ai_permissions",
                )
                NautileSettingsRow(
                    title = "个人记忆",
                    onClick = onOpenAiMemory,
                    showChevron = true,
                    showDivider = true,
                    testTag = "settings_ai_memory",
                )
                NautileSettingsRow(
                    title = "AI 消息通知",
                    subtitle = if (aiNotificationsEnabled) "已开启" else "未开启",
                    onClick = onOpenAiNotifications,
                    showChevron = true,
                    showDivider = true,
                    testTag = "settings_ai_notifications",
                )
                NautileSettingsRow(
                    title = "清除 AI 会话",
                    subtitle = if (aiSettings.clearingConversation) {
                        "正在清除…"
                    } else {
                        "删除本机 AI 消息，不影响待办、日程、日志"
                    },
                    onClick = { showClearDialog = true },
                    enabled = !aiSettings.clearingConversation,
                    testTag = "settings_clear_ai_conversation",
                )
                conversationFeedbackText(aiSettings.conversationFeedback)?.let { message ->
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (conversationFeedbackIsError(aiSettings.conversationFeedback)) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                            .testTag("settings_clear_ai_feedback")
                            .semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
        }
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            modifier = Modifier.testTag("settings_clear_ai_dialog"),
            title = {
                Text("清除 AI 会话？", style = MaterialTheme.typography.titleMedium)
            },
            text = {
                Text(
                    text = "将删除本机保存的全部 AI 消息，且无法恢复；待办、日程、日志不受影响。",
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearDialog = false
                        onClearAiConversation()
                    },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                    modifier = Modifier.testTag("settings_clear_ai_confirm"),
                ) {
                    Text("清除")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showClearDialog = false },
                    modifier = Modifier.testTag("settings_clear_ai_cancel"),
                ) {
                    Text("取消")
                }
            },
        )
    }
}

@Composable
private fun SettingsSection(
    title: String,
    testTag: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().testTag(testTag)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .padding(
                    start = NautileSpacing.space4,
                    end = NautileSpacing.space4,
                    top = NautileSpacing.space4,
                    bottom = NautileSpacing.space1,
                )
                .semantics { heading() },
        )
        content()
    }
}

internal fun conversationFeedbackText(feedback: AiSettingsFeedback?): String? = when (feedback) {
    AiSettingsFeedback.ConversationCleared -> "AI 会话已清除"
    AiSettingsFeedback.ConversationClearFailed -> "清除失败，请重试"
    else -> null
}

internal fun conversationFeedbackIsError(feedback: AiSettingsFeedback?): Boolean =
    feedback == AiSettingsFeedback.ConversationClearFailed

/** 默认页显示名；仅四个一级页面（FR-N-20）。 */
fun appPageLabel(page: AppPage): String = when (page) {
    AppPage.TODO -> "待办"
    AppPage.SCHEDULE -> "日程"
    AppPage.LOG -> "日志"
    AppPage.AI -> "AI"
}
