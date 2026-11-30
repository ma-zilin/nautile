package io.github.mazilin.nautile.domain.usecase

import io.github.mazilin.nautile.domain.ai.AiBusinessPort
import io.github.mazilin.nautile.domain.ai.AiChatState
import io.github.mazilin.nautile.domain.ai.AiHarnessOptions
import io.github.mazilin.nautile.domain.ai.AiPendingPlan
import io.github.mazilin.nautile.domain.ai.AiPermission
import io.github.mazilin.nautile.domain.ai.AiPersonalStore
import io.github.mazilin.nautile.domain.ai.AiToolContext
import io.github.mazilin.nautile.domain.ai.AiTurnRunner
import io.github.mazilin.nautile.domain.ai.AiTurnArtifacts
import io.github.mazilin.nautile.domain.ai.AiDiagnostics
import io.github.mazilin.nautile.domain.ai.AiRequestBudget
import io.github.mazilin.nautile.domain.ai.recordSafely
import io.github.mazilin.nautile.domain.ai.toPendingBatch
import io.github.mazilin.nautile.domain.ai.AiPhase
import io.github.mazilin.nautile.domain.ai.AiSystemPrompt
import io.github.mazilin.nautile.domain.ai.SendOutcome
import io.github.mazilin.nautile.domain.model.AiErrorCode
import io.github.mazilin.nautile.domain.model.AiGatewayException
import io.github.mazilin.nautile.domain.model.AiMessage
import io.github.mazilin.nautile.domain.model.AiMessageId
import io.github.mazilin.nautile.domain.model.AiMessageStatus
import io.github.mazilin.nautile.domain.model.AiRequest
import io.github.mazilin.nautile.domain.model.AiRole
import io.github.mazilin.nautile.domain.model.AiTurn
import io.github.mazilin.nautile.domain.model.toErrorCode
import io.github.mazilin.nautile.domain.port.AiGateway
import io.github.mazilin.nautile.domain.port.Clock
import io.github.mazilin.nautile.domain.repository.AiConversationRepository
import io.github.mazilin.nautile.domain.repository.AiTurnIds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * 进程级 AI 对话协调器（架构 §2.4）。
 *
 * 确定性职责：
 * 1. 单请求互斥：`sendGate` 从发送准备持有到终态写入完成，重复发送返回 [SendOutcome.Busy] 且不排队；
 * 2. 先查 Key：缺失直接返回 [SendOutcome.KeyMissing]，不写 Room、不清草稿、不发网络；
 * 3. 只有 `beginTurn` 成功才返回 [SendOutcome.Started]；
 * 4. 流式增量只更新内存 `streamingText`，终态一次性 `finishAssistant`；
 * 5. 停止取消 job，`NonCancellable` 写入 STOPPED；门闩在终态写入后才释放，已 COMPLETE 不被覆盖；
 * 6. 清除先停止并等待 job 结束，再事务删除；清除期间拒绝新发送；
 * 7. 启动先 `markInterruptedAsStopped()` 再观察消息，避免长期停留 STREAMING；
 * 8. 错误映射为 FAILED + 短码；`CancellationException` 不映射为业务错误；不自动重试。
 *
 * 生命周期：切页、打开设置/Key 页、收起键盘都不取消处理中请求；只有 [stop]、
 * [clearConversation] 或进程死亡终止。
 */
class AiChatCoordinator(
    private val repository: AiConversationRepository,
    private val gateway: AiGateway,
    private val keyCommands: AiKeyCommands,
    private val clock: Clock,
    private val scope: CoroutineScope,
    private val business: AiBusinessPort? = null,
    private val personal: AiPersonalStore? = null,
    private val zoneId: ZoneId? = null,
    requestBudget: AiRequestBudget? = null,
    private val diagnostics: AiDiagnostics = AiDiagnostics.None,
) {

    private val _state = MutableStateFlow(AiChatState())
    val state: StateFlow<AiChatState> = _state.asStateFlow()

    /** 单请求门闩：发送准备时获取，终态落库后由流处理 job 释放。 */
    private val sendGate = Mutex()
    private val startup = CompletableDeferred<Unit>()
    private val runner = AiTurnRunner(gateway, business, personal, requestBudget, diagnostics)
    private val consent = AtomicReference<CompletableDeferred<Set<AiPermission>?>?>(null)
    private val excludedMessages = ConcurrentHashMap.newKeySet<AiMessageId>()
    private val settingsGate = Mutex()

    /** 串行化“发送准备”和“清除会话”，避免清除与 `beginTurn` 交叉。 */
    private val lifecycleGate = Mutex()

    /** 清除互斥；同一时刻只执行一次清除（重复调用串行后为无操作删除）。 */
    private val clearGate = Mutex()

    /** 清除进行中标记；发送入口先看它，避免清除期间启动新请求。 */
    private val clearing = AtomicBoolean(false)

    @Volatile
    private var currentJob: Job? = null

    /** 当前轮是否已写入终态；用于防止停止覆盖 COMPLETE，并保证只落库一次。 */
    @Volatile
    private var terminalWritten = false

    /** 当前轮的内存增量文本；只有流处理 job 写入。 */
    private var streamingText = ""

    init {
        scope.launch {
            // 崩溃恢复先于观察：把仍为 STREAMING 的助手行改为 STOPPED，再开始收集消息。
            try {
                if (business != null) {
                    for (message in repository.observeMessages().first()) {
                        if (message.status != AiMessageStatus.STREAMING) continue
                        val receipts = business.recover(message.id)
                        if (receipts.isNotEmpty()) {
                            repository.finishAssistant(
                                message.id,
                                AiTurnRunner.formatReceipts(receipts) + "\n会话已中断，未开始的操作没有继续执行。",
                                AiMessageStatus.STOPPED,
                                null,
                                clock.now(),
                            )
                        }
                    }
                }
                repository.markInterruptedAsStopped()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // 恢复失败不阻塞消息观察；下次启动再试，避免整页不可用。
            }
            if (personal != null || business != null) {
                try {
                    settingsGate.withLock {
                        val options = personal?.options() ?: AiHarnessOptions()
                        val memories = personal?.memories().orEmpty()
                        val exemptions = business?.exemptions().orEmpty()
                        _state.update { it.copy(options = options, memories = memories, exemptions = exemptions) }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // Settings remain closed by default when unavailable.
                }
            }
            startup.complete(Unit)
            repository.observeMessages().collect { messages ->
                val waiting = messages.lastOrNull()?.let {
                    val active = repository.activeArtifacts(it.sessionId)
                    active.batch != null || active.scheduleDraft != null || active.clarification != null
                } ?: false
                _state.update { it.copy(messages = messages, awaitingDetails = waiting) }
            }
        }
    }

    /**
     * 尝试发送一条消息。
     *
     * 返回 [SendOutcome.Started] 前已完成 `beginTurn`；UI 只有看到它才能清草稿、收键盘。
     */
    suspend fun trySend(text: String): SendOutcome {
        if (text.isBlank() || text.length > AiTurnRunner.MAX_USER_CHARS) {
            return SendOutcome.Failed(AiErrorCode.REQUEST_REJECTED)
        }
        if (business != null || personal != null) startup.await()
        if (clearing.get()) return SendOutcome.Busy
        return lifecycleGate.withLock {
            if (clearing.get()) return@withLock SendOutcome.Busy
            // 单请求门闩：已有请求（含停止收尾）时直接 Busy，不排队。
            if (!sendGate.tryLock()) return@withLock SendOutcome.Busy

            var handedToJob = false
            try {
                if (clearing.get()) return@withLock SendOutcome.Busy

                if (!keyCommands.hasKey()) {
                    _state.update { it.copy(keyMissing = true) }
                    return@withLock SendOutcome.KeyMissing
                }
                _state.update { it.copy(keyMissing = false) }

                val now = clock.now()
                val options = _state.value.options
                val ids = try {
                    repository.beginTurn(text, now)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    diagnostics.recordSafely(AiDiagnostics.Event(AiDiagnostics.Kind.SAVE_FAILED,
                        error = AiErrorCode.UNKNOWN, exceptionType = failure.javaClass.name))
                    // 请求开始前落库失败：不创建失败消息，保持当前阶段，草稿由 UI 保留。
                    return@withLock SendOutcome.Failed(AiErrorCode.UNKNOWN)
                }

                streamingText = ""
                terminalWritten = false
                _state.update {
                    it.copy(
                        phase = AiPhase.Streaming,
                        streamingMessageId = ids.assistantMessageId,
                        streamingText = "",
                        unread = false,
                    )
                }

                // UNDISPATCHED 保证 job 体立即进入 try/finally，避免“启动前被停止”导致
                // 终态不写、门闩不释放；真实网关在首次 collect 时挂起，不阻塞调用方。
                val job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    runTurn(
                        ids, AiToolContext(ids.assistantMessageId, text, now, zoneId ?: ZoneId.systemDefault()),
                        options,
                    )
                }
                // 无论正常完成、取消还是未执行，都在 job 完成（含终态落库）后释放门闩；
                // Mutex 的 unlock 不绑定线程，可与 job 体在不同线程完成。
                job.invokeOnCompletion { sendGate.unlock() }
                currentJob = job
                handedToJob = true
                SendOutcome.Started
            } finally {
                // 交给 job 后由 job 在终态写入完成后释放；其余路径在此释放。
                if (!handedToJob) sendGate.unlock()
            }
        }
    }

    /**
     * 停止当前请求：取消流处理 job，由 job 在 `NonCancellable` 中把部分文本写为 STOPPED。
     *
     * 停止完成前门闩不释放，期间新发送返回 Busy；已 COMPLETE 的终态不会被覆盖。
     */
    fun stop() {
        currentJob?.cancel()
    }

    /**
     * 清除会话：先停止并等待当前 job 结束，再在同一事务内删除消息与会话。
     *
     * 清除期间拒绝新发送；失败向调用方抛出，由调用方给出失败反馈，不假成功。
     */
    suspend fun clearConversation() {
        clearGate.withLock {
            clearing.set(true)
            try {
                lifecycleGate.withLock {
                    // 等待终态写入与门闩释放；随后删除不会与终态写回竞态。
                    currentJob?.cancelAndJoin()
                    currentJob = null
                    repository.clearConversation()
                    excludedMessages.clear()
                    streamingText = ""
                    terminalWritten = false
                    _state.update {
                        it.copy(
                            messages = emptyList(),
                            phase = AiPhase.Idle,
                            streamingMessageId = null,
                            streamingText = "",
                            // 自增后由 AI 页观察并清空本地草稿（不改变请求与落库语义）。
                            clearGeneration = it.clearGeneration + 1,
                            pendingPlan = null,
                            awaitingDetails = false,
                            pendingMemory = null,
                            unread = false,
                        )
                    }
                }
            } finally {
                clearing.set(false)
            }
        }
    }

    fun setOptions(options: AiHarnessOptions) {
        _state.update { it.copy(options = options) }
        saveSettings {
            personal?.saveOptions(_state.value.options)
            _state.update { it.copy(settingsError = false) }
        }
    }

    fun setConfirmationRequired(permission: AiPermission, required: Boolean) {
        if (!required) return // 只有当前计划的确认流程能授予免确认。
        saveSettings {
            business?.setExemptions(setOf(permission), false)
            refreshExemptions()
        }
    }

    fun updateMemory(id: Long, text: String) = saveSettings {
        val value = text.trim().takeIf { it.length in 1..300 } ?: return@saveSettings
        personal?.updateMemory(id, value)
        refreshMemories()
    }

    fun deleteMemory(id: Long) = saveSettings {
        personal?.deleteMemory(id)
        refreshMemories()
    }

    fun acknowledgeResponse() {
        _state.update { it.copy(unread = false) }
    }

    fun confirmPlan(exemptions: Set<AiPermission> = emptySet()) {
        consent.get()?.complete(exemptions)
    }

    fun cancelPlan() {
        consent.get()?.complete(null)
    }

    private fun saveSettings(block: suspend () -> Unit) {
        scope.launch {
            try {
                startup.await()
                settingsGate.withLock { block() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _state.update { it.copy(settingsError = true) }
            }
        }
    }

    private suspend fun refreshExemptions() {
        val exemptions = business?.exemptions().orEmpty()
        _state.update { it.copy(exemptions = exemptions, settingsError = false) }
    }

    private suspend fun refreshMemories() {
        val memories = personal?.memories().orEmpty()
        _state.update { it.copy(memories = memories, settingsError = false) }
    }

    private suspend fun waitForConfirmation(plan: AiPendingPlan?, memory: String?): Set<AiPermission>? {
        val reply = CompletableDeferred<Set<AiPermission>?>()
        consent.set(reply)
        _state.update { it.copy(pendingPlan = plan, pendingMemory = memory) }
        try {
            return reply.await()
        } finally {
            consent.compareAndSet(reply, null)
            _state.update { it.copy(pendingPlan = null, pendingMemory = null) }
        }
    }

    /** 重新读取 Key 是否存在；设置页保存/清除后由界面调用。 */
    suspend fun refreshKeyPresence() {
        val present = keyCommands.hasKey()
        _state.update { it.copy(keyMissing = !present) }
    }

    /** 界面可见时触发 Key 存在性刷新（不取消处理中请求）。 */
    fun markScreenVisible() {
        scope.launch { refreshKeyPresence() }
    }

    /**
     * 流处理主循环：增量只更新内存，终态只写一次。
     *
     * 门闩由 `trySend` 注册的完成回调在 job 结束（终态写入完成）后释放，
     * 因此停止收尾完成前始终不能被新发送抢占。
     */
    private suspend fun runTurn(
        ids: AiTurnIds,
        context: AiToolContext,
        options: AiHarnessOptions,
    ) {
        val assistantId = ids.assistantMessageId
        var nextPhase: AiPhase = AiPhase.Streaming
        var artifacts = AiTurnArtifacts()
        suspend fun exclude(ids: List<AiMessageId>) {
            excludedMessages.addAll(ids)
            repository.excludeFromModelContext(ids)
        }
        suspend fun finish(status: AiMessageStatus, code: AiErrorCode? = null) = withContext(NonCancellable) {
            if (status != AiMessageStatus.COMPLETE && business != null) {
                val receipts = try { business.recover(assistantId) } catch (_: Exception) { emptyList() }
                if (receipts.isNotEmpty()) {
                    streamingText = AiTurnRunner.formatReceipts(receipts) + "\n会话已中断，未开始的操作没有继续执行。"
                }
            }
            val visibleArtifacts = if (status == AiMessageStatus.COMPLETE) artifacts
            else AiTurnArtifacts(clearDraft = artifacts.clearDraft)
            finishOnce(assistantId, streamingText, status, code, visibleArtifacts)
        }
        try {
            diagnostics.recordSafely(AiDiagnostics.Event(AiDiagnostics.Kind.TURN_START,
                thinking = options.thinking, publicWeb = options.publicWeb))
            val active = repository.activeArtifacts(ids.sessionId)
            val priorMessages = repository.modelHistory(ids.sessionId, ids.userMessageId, limit = 24)
            val request = buildRequest(context.prompt, priorMessages)
            val toolContext = AiToolContext(context.requestId, context.prompt, context.now, context.zoneId, active.resultCard)
            streamingText = runner.run(
                request, toolContext, options,
                publish = { text ->
                    streamingText = text
                    _state.update { state ->
                        if (state.streamingMessageId == assistantId) state.copy(streamingText = text) else state
                    }
                },
                excludeFromHistory = { exclude(listOf(assistantId)) },
                confirm = ::waitForConfirmation,
                onExemptionsChanged = ::refreshExemptions,
                onMemoryChanged = ::refreshMemories,
                onResultCard = { artifacts = artifacts.copy(resultCard = it) },
                pendingBatch = active.toPendingBatch(context.now.atZone(context.zoneId).toLocalDate()),
                onPendingBatch = { artifacts = artifacts.copy(batch = it, clearDraft = it == null) },
                onQuerying = { querying -> _state.update { it.copy(querying = querying) } },
            )
            finish(AiMessageStatus.COMPLETE)
            nextPhase = AiPhase.Idle
            diagnostics.recordSafely(AiDiagnostics.Event(AiDiagnostics.Kind.TURN_DONE))
        } catch (cancelled: CancellationException) {
            finish(AiMessageStatus.STOPPED)
            nextPhase = AiPhase.Stopped
            throw cancelled
        } catch (failure: Exception) {
            val code = (failure as? AiGatewayException)?.error?.toErrorCode() ?: AiErrorCode.UNKNOWN
            diagnostics.recordSafely(AiDiagnostics.Event(AiDiagnostics.Kind.TURN_FAILED,
                error = code, exceptionType = failure.javaClass.name))
            finish(AiMessageStatus.FAILED, code)
            nextPhase = AiPhase.Failed(code)
        } finally {
            _state.update {
                it.copy(phase = nextPhase, streamingMessageId = null, streamingText = "", unread = true, querying = false)
            }
        }
    }

    /**
     * 写入助手终态；只允许一次。
     *
     * 成功或非取消失败后置位 [terminalWritten]，避免重复写入；调用方用 `NonCancellable`
     * 保证终态写入不被停止/清除打断。若写入被取消打断（未置位），停止分支会以 STOPPED 兜底。
     */
    private suspend fun finishOnce(
        assistantId: AiMessageId,
        content: String,
        status: AiMessageStatus,
        errorCode: AiErrorCode?,
        artifacts: AiTurnArtifacts,
    ) {
        if (terminalWritten) return
        try {
            repository.finishAssistantWithArtifacts(
                messageId = assistantId,
                content = content,
                status = status,
                errorCode = errorCode,
                at = clock.now(),
                artifacts = artifacts,
            )
            terminalWritten = true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // 终态落库失败：保留内存终态展示，重启后由 markInterruptedAsStopped 兜底，
            // 不因写库异常重复尝试或卡住门闩释放。
            terminalWritten = true
        }
    }

    /**
     * 构造请求：保留近期公开对话文本，省略仅供本轮的工具内容。
     *
     * 不含 STOPPED/FAILED 助手的部分文本，也不含页面、筛选、日期或可见内容。
     */
    private fun buildRequest(userText: String, priorMessages: List<AiMessage>): AiRequest {
        val historyTurns = priorMessages
            .filter { it.id !in excludedMessages }
            .sortedBy { it.id.value }
            .dropWhile { it.role != AiRole.USER }
            .map { message ->
                val limit = if (message.role == AiRole.ASSISTANT) 800 else 4_000
                val content = if (message.content.length > limit) "${message.content.take(limit)}…" else message.content
                AiTurn(role = message.role, content = content)
            }

        return AiRequest(
            systemPrompt = AiSystemPrompt.TEXT,
            turns = historyTurns + AiTurn(role = AiRole.USER, content = userText),
        )
    }

}
