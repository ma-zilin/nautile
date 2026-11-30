package io.github.mazilin.nautile.domain.ai

import io.github.mazilin.nautile.domain.model.AiError
import io.github.mazilin.nautile.domain.model.AiGatewayException
import io.github.mazilin.nautile.domain.model.AiRequest
import io.github.mazilin.nautile.domain.model.AiRole
import io.github.mazilin.nautile.domain.model.AiToolCall
import io.github.mazilin.nautile.domain.model.AiToolDefinition
import io.github.mazilin.nautile.domain.model.AiTurn
import io.github.mazilin.nautile.domain.port.AiGateway
import io.github.mazilin.nautile.domain.port.AiStreamEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.time.TimeSource

/** 一轮只允许一次写入计划。写入回执由本机生成，工具结果供模型继续推理。 */
internal class AiTurnRunner(
    private val gateway: AiGateway,
    private val business: AiBusinessPort?,
    private val personal: AiPersonalStore?,
    private val requestBudget: AiRequestBudget?,
    private val diagnostics: AiDiagnostics,
) {
    suspend fun run(
        request: AiRequest,
        context: AiToolContext,
        options: AiHarnessOptions,
        publish: (String) -> Unit,
        excludeFromHistory: suspend () -> Unit,
        confirm: suspend (AiPendingPlan?, String?) -> Set<AiPermission>?,
        onExemptionsChanged: suspend () -> Unit,
        onMemoryChanged: suspend () -> Unit,
        onResultCard: (AiResultCard) -> Unit = {},
        pendingBatch: AiPendingBatch? = null,
        onPendingBatch: (AiPendingBatch?) -> Unit = {},
        onQuerying: (Boolean) -> Unit = {},
    ): String {
        val budget = ActiveBudget()
        val window = requestBudget?.newTurn()
        suspend fun read(request: AiRequest, streamText: Boolean): Reply {
            suspend fun send(fitted: AiRequest): Reply {
                if (!budget.canCallModel) reject()
                budget.modelCalls++
                val stream = publish.takeIf { streamText }
                return readStream(fitted, stream, onTruncated = stream)
            }
            return window?.execute(request, canRetry = { budget.canCallModel }, send = ::send) ?: send(request)
        }

        val businessTools = business?.toolsFor(context).orEmpty()
        val writeTools = businessTools.filter { it.name in AiAgentTools.writeNames }
        val writeNames = writeTools.mapTo(hashSetOf()) { it.name }
        val tools = businessTools.filterNot { it.name in writeNames } + listOfNotNull(
            AiAgentTools.apply(writeTools).takeIf { writeTools.isNotEmpty() },
            AiAgentTools.ask.takeIf { business != null || personal != null },
            AiAgentTools.cancelDraft.takeIf { pendingBatch != null },
            MEMORY_TOOL.takeIf { personal != null }, AiAgentTools.recall.takeIf { personal != null },
            AiAgentTools.web.takeIf { options.publicWeb },
        )
        val names = tools.mapTo(hashSetOf()) { it.name }
        val turns = request.turns.toMutableList()
        val seen = mutableSetOf<String>()
        val today = context.now.atZone(context.zoneId).toLocalDate()
        val cardInPrompt = context.priorCard?.takeUnless { it.rows.isEmpty() }
        val hasPrivateContinuation = cardInPrompt != null || pendingBatch != null
        var modelSawLogStats = false
        var modelSawOtherPrivateToolData = false
        var shownCard: AiResultCard? = null
        var localOutcome: String? = null
        var pending = pendingBatch
        var writeSettled = false
        val system = buildString {
            append(if (tools.isEmpty()) request.systemPrompt else AI_HARNESS_PROMPT)
            if (tools.isEmpty()) return@buildString
            append("\n本轮的本地日期为 $today（${context.zoneId.id}）。")
            if (cardInPrompt != null) {
                append("\n上一张结果卡仅供参考。用户指向卡中某项时使用 target_ordinal，从 1 开始。\n")
                cardInPrompt.rows.forEachIndexed { index, row ->
                    append("${index + 1}. ${row.title.take(120)} ${row.detail.take(160)}\n")
                }
            }
            pendingBatch?.let { draft ->
                append("\n以下为待补答的操作数据。仅当用户正在回答它时才传 resume=true，提交完整批次。")
                append("旧日期基准为 ${draft.anchorDate}，补答中新增的相对日期以本轮为准。")
                append("\n操作：${draft.operations}\n上次问题：${draft.question}")
                if (draft.card != null && draft.card != cardInPrompt) {
                    append("\n草稿引用的卡片（续接时按这张卡的序号）：\n")
                    draft.card.rows.forEachIndexed { index, row -> append("${index + 1}. ${row.title.take(120)}\n") }
                }
            }
        }

        fun toolContext(resume: Boolean): AiToolContext {
            val draft = if (resume) pending ?: reject() else null
            return AiToolContext(context.requestId, context.prompt, context.now, context.zoneId,
                if (draft != null) draft.card else context.priorCard).also {
                it.references.putAll(context.references)
                if (draft != null) it.references.putAll(draft.references)
            }
        }

        fun toolResult(call: AiToolCall, result: String) {
            if (result.length > MAX_RESULT_CHARS) reject()
            turns += AiTurn(AiRole.TOOL, result, toolCallId = call.id)
        }

        fun failTool(call: AiToolCall, code: String, reason: String, operationIndex: Int? = null, field: String? = null) {
            toolResult(call, buildJsonObject {
                put("status", "error")
                put("code", code)
                put("reason", reason.take(500))
                if (operationIndex != null) put("operation_index", operationIndex)
                if (field != null) put("field", field)
            }.toString())
        }

        fun clearPending() {
            if (pending != null) onPendingBatch(null)
            pending = null
        }

        // 先验证整批，失败时保留工具循环，模型可以修正后重新提交。
        suspend fun applyBatch(call: AiToolCall) {
            if (writeSettled) {
                failTool(call, "batch_already_settled", "本轮写入已有结果，请使用真实回执。")
                return
            }
            val port = business ?: reject()
            val batch = AiAgentTools.batch(call.arguments, writeNames, ask = false)
            val evidence = toolContext(batch.resume)
            val operations = mutableListOf<AiWriteOperation>()
            for ((index, change) in batch.changes.withIndex()) {
                val operation = AiToolCall(call.id, change.operation, change.arguments.toString())
                when (val answer = budget.use { port.invoke(operation, evidence) }) {
                    is AiToolAnswer.Proposed -> {
                        if (answer.plan.requestId != context.requestId || answer.plan.operations.size != 1) reject()
                        operations += answer.plan.operations.single()
                    }
                    is AiToolAnswer.Clarification -> {
                        if (answer.invalidatesDraft && batch.resume) clearPending()
                        failTool(call, "invalid_operation", answer.question, index + 1, answer.field)
                        return
                    }
                    is AiToolAnswer.Data -> reject()
                }
            }
            if (operations.map { it.permission to it.payload }.toSet().size != operations.size) {
                failTool(call, "duplicate_operation", "批次含重复操作。请去重并重新提交完整批次。")
                return
            }
            val plan = budget.use { port.prepareBatch(AiWritePlan(context.requestId, operations.toList())) }
            val approvals = budget.use { port.exemptions() }
            val required = plan.permissions - approvals
            if (plan.needsConfirmation(approvals)) {
                val preview = plan.confirmationPreview(required)
                val chosen = confirm(preview, null)
                currentCoroutineContext().ensureActive()
                if (chosen == null) {
                    writeSettled = true
                    clearPending()
                    localOutcome = "已取消，本机未执行写入。"
                    toolResult(call, """{"status":"cancelled"}""")
                    return
                }
                val granted = chosen.intersect(required)
                if (granted.isNotEmpty()) {
                    budget.use { port.setExemptions(granted, true) }
                    onExemptionsChanged()
                }
            } else if (plan.needsConfirmation(budget.use { port.exemptions() })) {
                failTool(call, "permission_changed", "授权已变化。请重新提交计划以请求确认。")
                return
            }
            excludeFromHistory()
            budget.use { port.savePlan(plan) }
            writeSettled = true
            clearPending()
            val receipts = mutableListOf<AiWriteReceipt>()
            for (index in plan.operations.indices) {
                currentCoroutineContext().ensureActive()
                val receipt = try {
                    budget.use { port.execute(plan, index) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    port.recover(plan.requestId).firstOrNull { it.index == index }
                        ?: AiWriteReceipt(index, false, "${plan.operations[index].preview.title}未提交。")
                }
                receipts += receipt
                localOutcome = formatReceipts(receipts, plan.operations.size)
                publish(checkNotNull(localOutcome))
                if (!receipt.saved) break
            }
            toolResult(call, buildJsonObject {
                put("status", if (receipts.all { it.saved }) "saved" else "failed")
                put("not_executed", plan.operations.size - receipts.size)
                put("receipts", JsonArray(receipts.map { receipt -> buildJsonObject {
                    put("operation_index", receipt.index + 1)
                    put("saved", receipt.saved)
                    put("message", receipt.message.take(300))
                } }))
            }.toString())
        }

        suspend fun excludePrivateReply() {
            if (modelSawOtherPrivateToolData || (hasPrivateContinuation && !modelSawLogStats)) excludeFromHistory()
        }

        suspend fun loop(): String {
            while (budget.canCallModel) {
                val response = budget.use {
                    read(AiRequest(system, turns.toList(), tools, options.thinking), streamText = tools.isEmpty())
                }
                if (response.calls.isEmpty()) {
                    val result = localOutcome ?: response.text.ifBlank {
                        shownCard?.let { if (it.rows.isEmpty()) "没有找到匹配的记录。" else "查询结果如下。" }
                            ?: "助手没有返回可显示的答复。"
                    }
                    excludePrivateReply()
                    publish(result)
                    return result
                }
                if (seen.size + response.calls.size > MAX_TOOL_CALLS || response.calls.any {
                        it.id.isBlank() || !seen.add(it.id) || it.arguments.length > MAX_ARGUMENT_CHARS
                    }) reject()
                turns += AiTurn(AiRole.ASSISTANT, response.text, response.calls, reasoning = response.reasoning)
                val exclusive = setOf(AiAgentTools.APPLY, AiAgentTools.ASK, AiAgentTools.cancelDraft.name, MEMORY_TOOL.name)
                if (response.calls.size > 1 && response.calls.any { it.name in exclusive }) {
                    response.calls.forEach { failTool(it, "exclusive_call", "写入、澄清、取消和记忆确认工具必须单独调用。请先完成查询，再提交完整操作批次。") }
                    continue
                }
                for (call in response.calls) {
                    if (call.name !in names) {
                        failTool(call, "unknown_tool", "该工具当前不可用。请使用本轮提供的工具。")
                        continue
                    }
                    try {
                        when (call.name) {
                            AiAgentTools.APPLY -> applyBatch(call)
                            AiAgentTools.ASK -> {
                                if (writeSettled) {
                                    failTool(call, "batch_already_settled", "本轮写入已有结果，请使用真实回执。")
                                    continue
                                }
                                val batch = AiAgentTools.batch(call.arguments, writeNames, ask = true)
                                val question = checkNotNull(batch.question)
                                val evidence = toolContext(batch.resume)
                                if (batch.changes.isNotEmpty()) {
                                    val usedRefs = batch.changes.mapNotNull { (it.arguments["ref"] as? JsonPrimitive)?.content }.toSet()
                                    if (!evidence.references.keys.containsAll(usedRefs)) {
                                        failTool(call, "unknown_reference", "草稿包含无法识别的目标引用，请重新查询或使用结果卡序号。")
                                        continue
                                    }
                                    val draft = AiPendingBatch(batch.operationsJson(), question,
                                        if (batch.resume) checkNotNull(pending).anchorDate else today,
                                        evidence.priorCard, evidence.references.filterKeys { it in usedRefs })
                                    onPendingBatch(draft)
                                } else if (batch.resume) {
                                    onPendingBatch(checkNotNull(pending).copy(question = question))
                                }
                                diagnostics.recordSafely(AiDiagnostics.Event(AiDiagnostics.Kind.TOOL_CLARIFICATION))
                                excludePrivateReply()
                                return question
                            }
                            AiAgentTools.cancelDraft.name -> {
                                AiAgentTools.requireEmpty(call.arguments)
                                clearPending()
                                localOutcome = "已取消待补充的操作。"
                                writeSettled = true
                                toolResult(call, """{"status":"cancelled"}""")
                            }
                            MEMORY_TOOL.name -> {
                                val store = personal ?: reject()
                                val proposal = store.decodeMemoryProposal(call.arguments) ?: reject()
                                excludeFromHistory()
                                if (confirm(null, proposal) == null) return "已取消保存记忆。"
                                currentCoroutineContext().ensureActive()
                                store.addMemory(proposal)
                                onMemoryChanged()
                                return "已保存这条个人记忆。"
                            }
                            else -> {
                                onQuerying(true)
                                try {
                                    when (call.name) {
                                        AiAgentTools.web.name -> {
                                            val queries = AiAgentTools.webQueries(call.arguments)
                                            toolResult(call, AiAgentTools.webResult(queries.flatMap { query -> budget.use { gateway.searchPublic(query) } }))
                                        }
                                        AiAgentTools.recall.name -> {
                                            modelSawOtherPrivateToolData = true
                                            toolResult(call, AiAgentTools.memoryResult(call.arguments, budget.use { (personal ?: reject()).memories() }))
                                        }
                                        else -> when (val answer = budget.use { (business ?: reject()).invoke(call, context) }) {
                                            is AiToolAnswer.Data -> {
                                                if (call.name == "query_log_stats") modelSawLogStats = true else modelSawOtherPrivateToolData = true
                                                answer.resultCard?.let {
                                                    shownCard = it
                                                    onResultCard(it)
                                                }
                                                toolResult(call, answer.json)
                                            }
                                            is AiToolAnswer.Clarification -> failTool(call, "invalid_query", answer.question)
                                            is AiToolAnswer.Proposed -> reject()
                                        }
                                    }
                                } finally {
                                    onQuerying(false)
                                }
                            }
                        }
                    } catch (failure: AiGatewayException) {
                        if (failure.error != AiError.RequestRejected) throw failure
                        failTool(call, "invalid_arguments", "工具参数无效。按工具定义修正参数。有歧义时使用 ask_user。")
                    }
                }
            }
            return localOutcome ?: if (turns.lastOrNull()?.role == AiRole.TOOL) {
                "助手未能在本轮完成请求，本机没有执行写入。"
            } else reject()
        }
        return try {
            loop()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            localOutcome ?: throw failure
        }
    }

    private suspend fun readStream(
        request: AiRequest,
        publish: ((String) -> Unit)?,
        onTruncated: ((String) -> Unit)?,
    ): Reply {
        val text = StringBuilder()
        val reasoning = StringBuilder()
        var done = false
        var calls: List<AiToolCall>? = null
        var toolReasoning: String? = null
        val events = gateway.stream(request).catch { failure ->
            if (failure is AiGatewayException && failure.error == AiError.OutputTruncated && text.isNotBlank()) {
                onTruncated?.invoke(text.toString())
            }
            throw failure
        }
        events.takeWhile { event ->
            when (event) {
                is AiStreamEvent.Delta -> {
                    if (text.length + event.text.length > MAX_TEXT_CHARS) reject()
                    text.append(event.text)
                    publish?.invoke(text.toString())
                }
                is AiStreamEvent.Reasoning -> {
                    if (reasoning.length + event.text.length > MAX_REASONING_CHARS) reject()
                    reasoning.append(event.text)
                }
                is AiStreamEvent.ToolCalls -> {
                    if (calls != null || event.calls.isEmpty()) reject()
                    calls = event.calls
                    toolReasoning = event.reasoning?.takeIf { it.length <= MAX_REASONING_CHARS }
                }
                AiStreamEvent.Completed -> done = true
            }
            !done
        }.collect { }
        if (!done) throw AiGatewayException(AiError.StreamInterrupted)
        return Reply(text.toString(), calls.orEmpty(), toolReasoning ?: reasoning.toString().takeIf { it.isNotEmpty() })
    }

    private data class Reply(val text: String, val calls: List<AiToolCall>, val reasoning: String?)

    private class ActiveBudget {
        private var remaining = 120_000L
        var modelCalls = 0
        val canCallModel: Boolean get() = modelCalls < MAX_MODEL_CALLS
        suspend fun <T : Any> use(block: suspend () -> T): T {
            val started = TimeSource.Monotonic.markNow()
            try {
                return withTimeoutOrNull(remaining) { block() } ?: throw AiGatewayException(AiError.Timeout)
            } finally {
                remaining -= started.elapsedNow().inWholeMilliseconds
            }
        }
    }

    companion object {
        const val MAX_USER_CHARS = 4_000
        private const val MAX_MODEL_CALLS = 6
        private const val MAX_TOOL_CALLS = 12
        private const val MAX_ARGUMENT_CHARS = 8_192
        private const val MAX_RESULT_CHARS = 12_000
        private const val MAX_TEXT_CHARS = 48_000
        private const val MAX_REASONING_CHARS = 96_000
        private val MEMORY_TOOL = AiToolDefinition(
            "propose_memory", "建议保存一条用户可确认的长期偏好",
            """{"type":"object","properties":{"text":{"type":"string","maxLength":300}},"required":["text"],"additionalProperties":false}""",
        )

        fun formatReceipts(receipts: List<AiWriteReceipt>, total: Int = receipts.size): String = buildString {
            append("本机执行结果：\n")
            receipts.sortedBy { it.index }.forEach { receipt ->
                append("${receipt.index + 1}. ${if (receipt.saved) "已保存" else "失败"} · ${receipt.message}\n")
            }
            if (receipts.size < total) append("另有 ${total - receipts.size} 项未执行。")
        }.trimEnd()

        private fun reject(): Nothing = throw AiGatewayException(AiError.RequestRejected)
    }
}
