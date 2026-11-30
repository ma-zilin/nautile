package io.github.mazilin.nautile.ui.screen.ai

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.mazilin.nautile.R
import io.github.mazilin.nautile.domain.ai.AiPermission
import io.github.mazilin.nautile.domain.model.AiThinking
import io.github.mazilin.nautile.domain.model.AiErrorCode
import io.github.mazilin.nautile.domain.model.AiMessage
import io.github.mazilin.nautile.domain.model.AiMessageStatus
import io.github.mazilin.nautile.domain.model.AiRole
import io.github.mazilin.nautile.ui.designsystem.NautileButton
import io.github.mazilin.nautile.ui.designsystem.NautileEmptyState
import io.github.mazilin.nautile.ui.designsystem.NautileIconButton
import io.github.mazilin.nautile.ui.designsystem.NautilePageHeader
import io.github.mazilin.nautile.ui.theme.NautileMotion

/**
 * AI 一级页面（06 §2—§5、§7—§10；AC-N-23、AC-A-15/18、AC-AN-01/07）。
 *
 * 结构固定为大标题“AI”＋右上设置、消息区、输入栏；页面本身不是全屏子页，
 * 不套 Scaffold、不再加 safeDrawing/imePadding（insets 由 AppRoot 宿主提供）。
 * 不显示搜索、附件、模型名或上下文标签；不展示每条消息时间。
 *
 * @param onScreenVisible 页面（重新）进入组合时回调，用于刷新 Key 存在性；不取消处理中请求。
 */
@Composable
fun AiScreen(
    state: AiUiState,
    onDraftChange: (String) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    onScreenVisible: () -> Unit = {},
    onThinkingChanged: (AiThinking) -> Unit = {},
    onPublicWebChanged: (Boolean) -> Unit = {},
    onConfirmPlan: (Set<AiPermission>) -> Unit = {},
    onCancelPlan: () -> Unit = {},
    showInput: Boolean = true,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val listState = rememberLazyListState()
    val nearBottomThreshold = with(LocalDensity.current) { 8.dp.roundToPx() }
    var initialScrollDone by remember { mutableStateOf(false) }
    var forceFollowOnce by remember { mutableStateOf(false) }
    var previousStreaming by remember { mutableStateOf(false) }

    // 进入页面时刷新 Key 存在性；只读状态，不触发网络、不取消处理中请求。
    LaunchedEffect(Unit) { onScreenVisible() }

    // 键盘打开时隐藏底部导航由宿主按 activeTab==AI && imeVisible 处理；
    // 离开 AI 页（切 tab、打开设置/Key 全屏页）时收键盘，返回不主动弹键盘（06 §9.1/§9.2）。
    DisposableEffect(Unit) {
        onDispose { keyboard?.hide() }
    }

    // 发送被接受（进入流式）后收键盘，并让下一条消息无条件贴底（06 §4.4）。
    LaunchedEffect(state.streaming) {
        if (state.streaming && !previousStreaming) {
            keyboard?.hide()
            forceFollowOnce = true
        }
        previousStreaming = state.streaming
    }

    // 初始/恢复会话直接贴底（不播动画）；发送后强制跟随；其余仅在接近底部时跟随。
    LaunchedEffect(state.messages.size, state.pendingPlan, state.pendingMemory) {
        if (state.awaitingConfirmation) {
            listState.scrollToItem(state.messages.size)
            initialScrollDone = true
            forceFollowOnce = false
            return@LaunchedEffect
        }
        val count = state.messages.size
        if (count == 0) return@LaunchedEffect
        val lastIndex = count - 1
        when {
            forceFollowOnce -> {
                listState.animateScrollToItem(lastIndex)
                forceFollowOnce = false
            }

            !initialScrollDone -> {
                listState.scrollToItem(lastIndex)
                initialScrollDone = true
            }

            listState.isNearBottom(nearBottomThreshold) -> {
                listState.animateScrollToItem(lastIndex)
            }
        }
    }

    // 流式增量：接近底部时立即贴底，不逐 token 播滚动动画（06 §4.4、MOT-13）。
    LaunchedEffect(state.streamingText, state.streamingMessageId) {
        if (!state.awaitingConfirmation && state.streamingText.isNotEmpty() &&
            state.messages.isNotEmpty() &&
            listState.isNearBottom(nearBottomThreshold)
        ) {
            listState.scrollToItem(state.messages.lastIndex)
        }
    }

    Surface(
        modifier = modifier
            .fillMaxSize()
            .testTag("ai_screen"),
        color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            NautilePageHeader(
                title = "AI",
                subtitle = when {
                    state.keyMissing -> "未配置"
                    state.awaitingConfirmation -> "等待确认"
                    state.streaming || state.stopping -> "正在运行"
                    else -> "空闲"
                },
                titleModifier = Modifier.testTag("ai_title"),
                actions = {
                    NautileIconButton(
                        iconRes = R.drawable.ic_settings,
                        contentDescription = "设置",
                        onClick = onOpenSettings,
                        testTag = "ai_settings_entry",
                    )
                },
            )

            Box(modifier = Modifier.weight(1f)) {
                // 空态 ↔ 消息列表交叉淡入（AI-ANIM-07）；首次进入不播放。
                Crossfade(
                    targetState = state.messages.isEmpty() && !state.awaitingConfirmation,
                    animationSpec = NautileMotion.StandardEffects,
                    label = "ai_empty_message_switch",
                ) { empty ->
                    if (empty) {
                        AiEmptyState(
                            keyMissing = state.keyMissing,
                            onOpenSettings = onOpenSettings,
                        )
                    } else {
                        MessageList(
                            state = state,
                            listState = listState,
                            onConfirmPlan = onConfirmPlan,
                            onCancelPlan = onCancelPlan,
                        )
                    }
                }
            }

            // 发送前失败（请求未开始、不建失败消息）提示；错误用文字与 error 色，不只靠颜色。
            AnimatedVisibility(
                visible = state.sendError != null,
                enter = fadeIn(animationSpec = NautileMotion.StandardEffects),
                exit = fadeOut(animationSpec = NautileMotion.StandardEffects),
            ) {
                val code = state.sendError
                if (code != null) {
                    Text(
                        text = aiErrorMessage(code),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                            .testTag("ai_error_banner")
                            .semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }

            // 有历史消息但无 Key：输入栏上方提示条；空消息时由空态承担（06 §5.1）。
            AnimatedVisibility(
                visible = state.keyMissing && state.messages.isNotEmpty(),
                enter = fadeIn(animationSpec = NautileMotion.StandardEffects),
                exit = fadeOut(animationSpec = NautileMotion.StandardEffects),
            ) {
                AiKeyMissingBanner(onOpenSettings = onOpenSettings)
            }

            if (showInput) AiInputBar(
                state = state,
                onDraftChange = onDraftChange,
                onSend = onSend,
                onStop = onStop,
                requestOptions = {
                    AiRequestOptions(state.options, onThinkingChanged, onPublicWebChanged, onOpen = { keyboard?.hide() })
                },
            )
        }
    }
}

/** 头部：大标题“AI”＋右上设置；无搜索/附件/模型名（06 §2.1、AC-N-23）。 */
/** 消息列表：稳定 key = message.id；内容内边距 16dp/8dp；不显示时间（06 §2.1、§3）。 */
@Composable
private fun MessageList(
    state: AiUiState,
    listState: LazyListState,
    onConfirmPlan: (Set<AiPermission>) -> Unit,
    onCancelPlan: () -> Unit,
) {
    val messages = state.messages
    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .testTag("ai_message_list"),
        contentPadding = PaddingValues(
            horizontal = 16.dp,
            vertical = 8.dp,
        ),
    ) {
        itemsIndexed(
            items = messages,
            key = { _, message -> message.id.value },
        ) { index, message ->
            val topPadding = when {
                index == 0 -> 0.dp
                messages[index - 1].role != message.role -> 12.dp
                else -> 8.dp
            }
            val streamingText = if (message.id == state.streamingMessageId) {
                state.streamingText
            } else {
                null
            }
            AiMessageItem(
                message = message,
                streamingText = streamingText,
                stopping = state.stopping,
                querying = state.querying,
                topPadding = topPadding,
                modifier = Modifier.animateItem(
                    fadeInSpec = NautileMotion.StandardEffects,
                    placementSpec = NautileMotion.ListItemPlacement,
                    fadeOutSpec = NautileMotion.StandardEffects,
                ),
            )
        }
        if (state.awaitingConfirmation) {
            item(key = "ai_confirmation") {
                Box(Modifier.padding(top = 12.dp)) {
                    AiConfirmationCard(state.pendingPlan, state.pendingMemory, state.exemptions, onConfirmPlan, onCancelPlan)
                }
            }
        }
    }
}

/**
 * 单条消息（06 §3）：用户右对齐 primaryContainer，AI 左对齐 surfaceContainerHigh；
 * 角色标签“你/AI”与内容合并朗读，状态行单独成节点便于定位与播报。
 */
@Composable
private fun AiMessageItem(
    message: AiMessage,
    streamingText: String?,
    stopping: Boolean,
    querying: Boolean,
    topPadding: Dp,
    modifier: Modifier = Modifier,
) {
    val isUser = message.role == AiRole.USER
    val isStreaming = streamingText != null
    val content = streamingText ?: message.content
    val horizontalAlignment = if (isUser) Alignment.End else Alignment.Start

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = topPadding)
            .testTag("ai_message_${message.id.value}"),
    ) {
        val bubbleMaxWidth = maxWidth * 0.82f
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = horizontalAlignment,
        ) {
            // 角色标签 + 气泡合并为一个语义节点，朗读为“你/AI：{内容}”。
            Column(
                modifier = Modifier
                    .widthIn(max = bubbleMaxWidth)
                    .semantics(mergeDescendants = true) {
                        if (isStreaming) stateDescription = "正在生成"
                    },
                horizontalAlignment = horizontalAlignment,
            ) {
                Text(
                    text = if (isUser) "你" else "AI",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = if (isUser) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    contentColor = if (isUser) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                ) {
                    if (content.isEmpty()) {
                        // 空助手占位气泡最小高 48dp（24dp 内容 + 上下 12dp 内边距）。
                        Box(
                            modifier = Modifier
                                .padding(horizontal = 16.dp, vertical = 12.dp)
                                .defaultMinSize(minWidth = 16.dp, minHeight = 24.dp),
                        )
                    } else {
                        Text(
                            text = content,
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        )
                    }
                }
            }

            message.resultCard?.takeIf { it.rows.isNotEmpty() }?.let { card ->
                Surface(
                    modifier = Modifier.widthIn(max = bubbleMaxWidth).padding(top = 6.dp)
                        .testTag("ai_result_card_${message.id.value}"),
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        card.rows.forEachIndexed { index, row ->
                            Column {
                                Text("${index + 1}. ${row.title}", style = MaterialTheme.typography.titleSmall)
                                Text(row.detail, style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        if (card.truncated) Text("结果较多，请缩小查询范围。", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            val statusText = when {
                isStreaming && stopping -> "正在停止…"
                isStreaming && querying -> "正在查询…"
                isStreaming -> "正在生成…"
                message.status == AiMessageStatus.STREAMING -> "正在生成…"
                message.status == AiMessageStatus.STOPPED -> "已停止"
                message.status == AiMessageStatus.FAILED -> aiErrorMessage(message.errorCode)
                else -> null
            }
            // 状态行只在消息边界变化：首次出现淡入（AI-ANIM-03）；
            // “正在停止…”→“已停止”等文字切换用 Crossfade（AI-ANIM-13）；流式增量不触发。
            AnimatedVisibility(
                visible = statusText != null,
                enter = fadeIn(animationSpec = NautileMotion.StandardEffects),
                exit = fadeOut(animationSpec = NautileMotion.StandardEffects),
            ) {
                Column {
                    Spacer(modifier = Modifier.height(4.dp))
                    Crossfade(
                        targetState = statusText,
                        animationSpec = NautileMotion.StandardEffects,
                        label = "ai_message_status_crossfade",
                    ) { text ->
                        if (text != null) {
                            val isError =
                                !isStreaming && message.status == AiMessageStatus.FAILED
                            // 终态/错误用 liveRegion 播报一次；流式过程不逐 token 播报（§10.1）。
                            val announce = !isStreaming &&
                                (message.status == AiMessageStatus.STOPPED ||
                                    message.status == AiMessageStatus.FAILED)
                            Text(
                                text = text,
                                style = if (isError) {
                                    MaterialTheme.typography.bodySmall
                                } else {
                                    MaterialTheme.typography.labelSmall
                                },
                                color = if (isError) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier
                                    .testTag("ai_message_status_${message.id.value}")
                                    .then(
                                        if (announce) {
                                            Modifier.semantics {
                                                liveRegion = LiveRegionMode.Polite
                                            }
                                        } else {
                                            Modifier
                                        },
                                    ),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 无历史消息时解释请求范围。 */
@Composable
private fun AiEmptyState(
    keyMissing: Boolean,
    onOpenSettings: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("ai_empty_state"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        NautileEmptyState(
            title = if (keyMissing) "尚未配置 DeepSeek Key" else "开始和 AI 对话",
            description = if (keyMissing) {
                "在设置中配置后即可开始对话。\n$AI_SCOPE_EXPLANATION"
            } else {
                "输入消息开始对话。\n$AI_SCOPE_EXPLANATION"
            },
            iconRes = if (keyMissing) R.drawable.ic_key else R.drawable.ic_auto_awesome,
        )
        if (keyMissing) {
            NautileButton(
                text = "去设置",
                onClick = onOpenSettings,
            )
        }
    }
}

/** 无 Key 且有历史消息时的输入栏上方提示条（06 §5.1）。 */
@Composable
private fun AiKeyMissingBanner(onOpenSettings: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 8.dp)
            .testTag("ai_key_missing_banner")
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "尚未配置 DeepSeek Key，无法发送",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onOpenSettings) {
            Text("去设置")
        }
    }
}

/**
 * 输入栏（06 §4）：OutlinedTextField 1—5 行 + 48dp 发送/停止切换；
 * 发送条件见 [AiUiState.sendEnabled]；流式中仍可编辑草稿但不能发送。
 */
@Composable
private fun AiInputBar(
    state: AiUiState,
    onDraftChange: (String) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    requestOptions: @Composable () -> Unit,
    leading: (@Composable () -> Unit)? = null,
    focusRequester: FocusRequester? = null,
    compact: Boolean = false,
) {
    Surface(color = MaterialTheme.colorScheme.background) {
        Column(modifier = Modifier.fillMaxWidth()) {
            HorizontalDivider(
                thickness = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant,
            )
            Row(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .padding(horizontal = if (compact) 4.dp else 24.dp, vertical = 8.dp)
                    .widthIn(max = 560.dp)
                    .fillMaxWidth()
                    .testTag(if (compact) "ai_quick_input_bar" else "ai_input_bar"),
                verticalAlignment = Alignment.Bottom,
            ) {
                leading?.invoke()
                OutlinedTextField(
                    value = state.draft,
                    onValueChange = onDraftChange,
                    placeholder = {
                        Text(
                            text = if (compact) "问 AI" else "给 AI 发消息",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                    // 多行可换行，不把 IME 回车当作发送（06 §4.1/§4.2）。
                    singleLine = false,
                    minLines = 1,
                    maxLines = if (compact) 3 else 5,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Text,
                        imeAction = ImeAction.Default,
                    ),
                    textStyle = MaterialTheme.typography.bodyLarge,
                    enabled = !state.clearing,
                    modifier = Modifier
                        .weight(1f)
                        .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                        .testTag(if (compact) "ai_quick_input" else "ai_input"),
                )
                requestOptions()
                // 发送/停止同一位置切换，尺寸不变（AI-ANIM-04）；减少动态效果时直接切换。
                Crossfade(
                    targetState = state.stopVisible,
                    animationSpec = NautileMotion.StandardEffects,
                    label = "ai_send_stop_switch",
                ) { showStop ->
                    if (showStop) {
                        NautileIconButton(
                            iconRes = R.drawable.ic_stop,
                            contentDescription = if (state.stopEnabled) {
                                "停止"
                            } else {
                                "停止，正在停止"
                            },
                            onClick = onStop,
                            enabled = state.stopEnabled,
                            testTag = if (compact) "ai_quick_stop" else "ai_stop_button",
                        )
                    } else {
                        NautileIconButton(
                            iconRes = R.drawable.ic_send,
                            contentDescription = if (state.sendEnabled) {
                                "发送"
                            } else {
                                "发送，当前不可用"
                            },
                            onClick = onSend,
                            enabled = state.sendEnabled,
                            testTag = if (compact) "ai_quick_send" else "ai_send_button",
                        )
                    }
                }
            }
        }
    }
}

/** 判定“接近底部”：最后一个可见项是列表末项，且底部距视口 ≤ 8dp（06 §4.4）。 */
private fun LazyListState.isNearBottom(thresholdPx: Int): Boolean {
    val info = layoutInfo
    val lastVisible = info.visibleItemsInfo.lastOrNull() ?: return true
    if (info.totalItemsCount == 0) return true
    return lastVisible.index == info.totalItemsCount - 1 &&
        lastVisible.offset + lastVisible.size <= info.viewportEndOffset + thresholdPx
}

/**
 * 持久化错误码 → UI 文案（06 §5.3）；不显示 HTTP 数字、Key、模型名或服务端原文。
 *
 * 重启后只按落库短码映射；未知或缺失时回落通用“请求失败”。
 */
internal fun aiErrorMessage(code: AiErrorCode?): String = when (code) {
    AiErrorCode.KEY_MISSING -> "尚未配置 DeepSeek Key，无法发送"
    AiErrorCode.INVALID_KEY -> "发送失败：DeepSeek Key 无效，请在设置中更新"
    AiErrorCode.INSUFFICIENT_BALANCE -> "发送失败：账户余额不足"
    AiErrorCode.RATE_LIMITED -> "发送失败：请求过于频繁，请稍后重试"
    AiErrorCode.CONTEXT_TOO_LONG -> "上下文过长，请缩短问题或查询范围后重试"
    AiErrorCode.OUTPUT_TRUNCATED -> "回复达到长度限制，已保留已收到的内容"
    AiErrorCode.REQUEST_REJECTED -> "发送失败：请求未被接受"
    AiErrorCode.SERVER_ERROR -> "发送失败：服务暂时不可用"
    AiErrorCode.NETWORK -> "发送失败：网络不可用，请检查网络后重试"
    AiErrorCode.TIMEOUT -> "发送失败：请求超时，请稍后重试"
    AiErrorCode.STREAM_INTERRUPTED -> "发送失败：回复中断，已保留已收到的内容"
    AiErrorCode.HTTP_ERROR -> "发送失败：请求失败"
    AiErrorCode.UNKNOWN -> "发送失败：未知错误"
    null -> "发送失败：请求失败"
}


@Composable
internal fun AiQuickInput(
    state: AiUiState,
    onDraftChange: (String) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onClose: () -> Unit,
    onOpenChat: () -> Unit,
    onThinkingChanged: (AiThinking) -> Unit,
    onPublicWebChanged: (Boolean) -> Unit,
    requestInitialFocus: Boolean,
    onFocusRequested: () -> Unit,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(requestInitialFocus) {
        if (requestInitialFocus) {
            focusRequester.requestFocus()
            keyboard?.show()
            onFocusRequested()
        }
    }
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("ai_quick_input_panel"),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(Modifier.navigationBarsPadding().imePadding()) {
            val status = state.sendError?.let(::aiErrorMessage)
                ?: state.navigationStatus
                ?: if (state.keyMissing) "尚未配置 DeepSeek Key" else null
            Row(
                Modifier.fillMaxWidth().padding(start = 12.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.End,
            ) {
                if (status != null) {
                    Text(
                        text = status,
                        modifier = Modifier.weight(1f).testTag("ai_quick_status")
                            .semantics { liveRegion = LiveRegionMode.Polite },
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                TextButton(onClick = onOpenChat, modifier = Modifier.testTag("ai_quick_open_chat")) {
                    Text("完整对话")
                }
            }
            AiInputBar(
                state = state,
                onDraftChange = onDraftChange,
                onSend = onSend,
                onStop = onStop,
                requestOptions = {
                    AiRequestOptions(state.options, onThinkingChanged, onPublicWebChanged, onOpen = { keyboard?.hide() })
                },
                leading = {
                    NautileIconButton(
                        iconRes = R.drawable.ic_chevron_right,
                        contentDescription = "收起快捷输入",
                        onClick = onClose,
                        testTag = "ai_quick_close",
                    )
                },
                focusRequester = focusRequester,
                compact = true,
            )
        }
    }
}
