package io.github.mazilin.nautile.domain.usecase

import io.github.mazilin.nautile.domain.ai.AiBusinessPort
import io.github.mazilin.nautile.domain.ai.AiHarnessOptions
import io.github.mazilin.nautile.domain.ai.AiMemoryItem
import io.github.mazilin.nautile.domain.ai.AiObjectDomain
import io.github.mazilin.nautile.domain.ai.AiPermission
import io.github.mazilin.nautile.domain.ai.AiPersonalStore
import io.github.mazilin.nautile.domain.ai.AiRequestBudget
import io.github.mazilin.nautile.domain.ai.AiToolAnswer
import io.github.mazilin.nautile.domain.ai.AiToolContext
import io.github.mazilin.nautile.domain.ai.AiWriteAction
import io.github.mazilin.nautile.domain.ai.AiWriteOperation
import io.github.mazilin.nautile.domain.ai.AiWritePlan
import io.github.mazilin.nautile.domain.ai.AiWritePreview
import io.github.mazilin.nautile.domain.ai.AiWriteReceipt
import io.github.mazilin.nautile.domain.ai.SendOutcome
import io.github.mazilin.nautile.domain.model.AiError
import io.github.mazilin.nautile.domain.model.AiErrorCode
import io.github.mazilin.nautile.domain.model.AiGatewayException
import io.github.mazilin.nautile.domain.model.AiMessageStatus
import io.github.mazilin.nautile.domain.model.AiRequest
import io.github.mazilin.nautile.domain.model.AiRole
import io.github.mazilin.nautile.domain.model.AiThinking
import io.github.mazilin.nautile.domain.model.AiToolCall
import io.github.mazilin.nautile.domain.model.AiToolDefinition
import io.github.mazilin.nautile.domain.model.AiWebResult
import io.github.mazilin.nautile.domain.port.AiGateway
import io.github.mazilin.nautile.domain.port.AiStreamEvent
import io.github.mazilin.nautile.testing.FakeClock
import io.github.mazilin.nautile.testing.InMemoryAiConversationRepository
import io.github.mazilin.nautile.testing.InMemorySecretStore
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AiHarnessCoordinatorTest {
    private val create = AiPermission(AiObjectDomain.TASK, AiWriteAction.CREATE)
    private val delete = AiPermission(AiObjectDomain.TASK, AiWriteAction.DELETE)
    private val scheduleCreate = AiPermission(AiObjectDomain.SCHEDULE, AiWriteAction.CREATE)
    private val readCall = AiToolCall("r1", "test_read", "{}")
    private val writeCall = changes("w1", listOf(operation(create)))

    private fun operationName(permission: AiPermission) =
        "${permission.action.name.lowercase()}_${permission.domain.name.lowercase()}"

    private fun changes(id: String, operations: List<AiWriteOperation>) = AiToolCall(
        id, "apply_changes", operations.joinToString(",", prefix = """{"operations":[""", postfix = "]}") {
            """{"operation":"${operationName(it.permission)}","arguments":${it.payload}}"""
        },
    )

    @Test
    fun toolResultsAndReasoningAreReplayedInOrderButNeverBecomeHistoryRows() = verify {
        coordinator.setOptions(AiHarnessOptions(thinking = AiThinking.HIGH))
        runCurrent()
        gateway.calls(readCall, reasoning = "test reasoning")
        val second = readCall.copy(id = "r2")
        gateway.calls(second, reasoning = "more reasoning")
        gateway.reply("核对完毕")
        send("先查再分析")

        assertEquals(listOf(readCall, second), business.invocations)
        assertEquals(3, gateway.requests.size)
        assertTrue(gateway.requests.all { it.thinking == AiThinking.HIGH })
        val last = gateway.requests.last().turns
        assertEquals(listOf(AiRole.USER, AiRole.ASSISTANT, AiRole.TOOL, AiRole.ASSISTANT, AiRole.TOOL), last.map { it.role })
        assertEquals(listOf(readCall), last[1].toolCalls)
        assertEquals("test reasoning", last[1].reasoning)
        assertEquals("r1", last[2].toolCallId)
        assertTrue(last[2].content.contains("fixture-r1"))
        assertEquals(listOf(second), last[3].toolCalls)
        assertEquals("r2", last[4].toolCallId)
        assertEquals(listOf("先查再分析", "核对完毕"), repository.storedMessages().map { it.content })

        gateway.reply("下一轮")
        send("继续")
        assertEquals(listOf(AiRole.USER, AiRole.USER), gateway.requests.last().turns.map { it.role })
        assertTrue(gateway.requests.last().turns.all { it.reasoning == null && it.toolCalls.isEmpty() && it.toolCallId == null })
    }

    @Test
    fun unadvertisedToolIsRejectedBeforeDispatch() = verify {
        val forged = AiToolCall("forged", "not_an_advertised_tool", "{}")
        gateway.calls(forged)
        gateway.reply("无法执行")
        send("尝试不存在的工具")

        assertTrue(gateway.toolResult(forged.id).contains("unknown_tool"))
        assertEquals("无法执行", repository.storedMessages().last().content)

        assertTrue(business.invocations.isEmpty())
        assertTrue(business.executions.isEmpty())
        assertNull(coordinator.state.value.pendingPlan)
    }

    @Test
    fun structuredWriteAfterReadWaitsForConsentAndReplaysLocalReceipt() = verify {
        business.operations = listOf(operation(delete))
        val apply = changes("delete", business.operations)
        gateway.calls(readCall)
        gateway.calls(apply)
        val followup = readCall.copy(id = "verify-deletion")
        gateway.calls(followup)
        gateway.reply("删除操作已处理。")
        send("删除待办「夹具」")

        assertEquals(2, gateway.requests.size)
        assertEquals(listOf("test_read", "delete_task"), business.invocations.map { it.name })
        assertNotNull(coordinator.state.value.pendingPlan)
        assertTrue(business.executions.isEmpty())
        coordinator.confirmPlan()
        runCurrent()
        assertEquals(listOf(0), business.executions)
        assertEquals(4, gateway.requests.size)
        assertEquals(followup, business.invocations.last())
        assertTrue(gateway.toolResult(apply.id).contains("测试保存成功"))
        assertTrue(gateway.toolResult(followup.id).contains("fixture-${followup.id}"))
        assertTrue(repository.storedMessages().last().content.contains("测试保存成功"))
    }

    @Test
    fun textualConfirmationDoesNotExecuteAndStructuredQuestionNeedsNoConfirmation() = verify {
        gateway.reply("要按这个计划创建吗？")
        send("明天 09:00—09:30 夹具")
        assertEquals(1, gateway.requests.size)
        assertNull(coordinator.state.value.pendingPlan)
        assertTrue(business.plans.isEmpty())
        assertTrue(business.executions.isEmpty())

        val question = "请告诉我具体开始和结束时间。"
        gateway.calls(AiToolCall("ask", "ask_user", """{"question":"$question"}"""))
        send("明天上午安排复习")
        assertEquals(2, gateway.requests.size)
        assertEquals(question, repository.storedMessages().last().content)
        assertNull(coordinator.state.value.pendingPlan)
    }

    @Test
    fun finalTextAtLastModelCallDoesNotGetASeventhCall() = verify {
        repeat(5) { gateway.calls(readCall.copy(id = "read-$it")) }
        val reply = "已查到要删除的候选。"
        gateway.reply(reply)
        send("删除待办「夹具」")

        assertEquals(6, gateway.requests.size)
        assertEquals(5, business.invocations.size)
        assertNull(coordinator.state.value.pendingPlan)
        assertTrue(business.plans.isEmpty())
        assertTrue(business.executions.isEmpty())
        assertEquals(reply, repository.storedMessages().last().content)

        gateway.reply("新一轮可用")
        send("继续聊天")
        assertEquals(7, gateway.requests.size)
        assertEquals("新一轮可用", repository.storedMessages().last().content)
    }

    @Test
    fun cumulativeToolBudgetRejectsOverflowBatchBeforeAnyOfItsToolsRun() = verify {
        val allowed = List(11) { readCall.copy(id = "allowed-$it") }
        gateway.calls(*allowed.toTypedArray())
        gateway.calls(readCall.copy(id = "would-be-twelfth"), writeCall.copy(id = "too-many"))
        send("删除待办「夹具」")

        assertEquals(2, gateway.requests.size)
        assertEquals(allowed, business.invocations)
        assertTrue(business.plans.isEmpty())
        assertTrue(business.executions.isEmpty())
        assertNull(coordinator.state.value.pendingPlan)
        val terminal = repository.storedMessages().last()
        assertEquals(AiMessageStatus.FAILED, terminal.status)
        assertEquals(AiErrorCode.REQUEST_REJECTED, terminal.errorCode)
    }

    @Test
    fun providerOverflowRetriesOnceAndKeepsCurrentToolExchange() = verify {
        gateway.reply("早期答复")
        send("早期问题")
        gateway.calls(readCall)
        gateway.script { throw AiGatewayException(AiError.ContextTooLong) }
        val followupTool = readCall.copy(id = "read-after-resize")
        gateway.calls(followupTool)
        gateway.reply("重试后的答复")
        send("请查询待办")

        val rejected = gateway.requests[2]
        val retried = gateway.requests[3]
        assertEquals(rejected.turns.drop(2), retried.turns)
        assertEquals(listOf(AiRole.USER, AiRole.ASSISTANT, AiRole.TOOL), retried.turns.map { it.role })
        assertEquals(readCall.id, retried.turns.last().toolCallId)
        assertEquals(retried.turns, gateway.requests[4].turns.dropLast(2))
        assertEquals(followupTool.id, gateway.requests[4].turns.last().toolCallId)
        assertEquals(listOf(readCall, followupTool), business.invocations)
        assertEquals("重试后的答复", repository.storedMessages().last().content)

        gateway.script { throw AiGatewayException(AiError.ContextTooLong) }
        gateway.script { throw AiGatewayException(AiError.ContextTooLong) }
        send("再次查询")
        assertEquals(7, gateway.requests.size)
        assertEquals(AiErrorCode.CONTEXT_TOO_LONG, repository.storedMessages().last().errorCode)
    }

    @Test
    fun providerRetryConsumesOneOfSixModelCalls() = verify {
        gateway.reply("可裁剪的旧答复")
        send("旧问题")
        gateway.script { throw AiGatewayException(AiError.ContextTooLong) }
        repeat(4) { gateway.calls(readCall.copy(id = "read-$it")) }
        gateway.reply("已查到删除候选。")
        send("删除待办「夹具」")

        assertEquals(6, gateway.requests.size - 1)
        assertEquals(4, business.invocations.size)
        assertNull(coordinator.state.value.pendingPlan)
        assertEquals("已查到删除候选。", repository.storedMessages().last().content)
    }

    @Test
    fun truncatedWriteReplyDoesNotDispatchOrPersistInModelHistory() = verify {
        gateway.script {
            emit(AiStreamEvent.Delta("还需要待办截止日期"))
            throw AiGatewayException(AiError.OutputTruncated)
        }
        send("新建待办")
        val safeReply = repository.storedMessages().last()
        assertEquals(AiMessageStatus.FAILED, safeReply.status)
        assertEquals(AiErrorCode.OUTPUT_TRUNCATED, safeReply.errorCode)

        gateway.script {
            emit(AiStreamEvent.Delta("已成功创建待办"))
            throw AiGatewayException(AiError.OutputTruncated)
        }
        send("请创建另一项待办")
        assertEquals(AiErrorCode.OUTPUT_TRUNCATED, repository.storedMessages().last().errorCode)
        assertTrue(business.plans.isEmpty())
        assertFalse(gateway.requests.last().turns.any { it.content.contains("还需要待办截止日期") })
        assertTrue(business.executions.isEmpty())
    }

    @Test
    fun closedTaskStatisticsAndPlainTextCannotDispatchWrites() = verify {
        gateway.calls(readCall)
        gateway.reply("过去一周的已结项待办有 2 项，学习标签占 50%。")
        send("分析过去一周结项待办的标签占比")
        assertTrue(repository.storedMessages().last().content.contains("学习标签占 50%"))

        gateway.reply("已将该待办结项。")
        send("完成待办「夹具」")
        assertEquals(listOf(readCall), business.invocations)
        assertTrue(business.executions.isEmpty())
        assertTrue(business.plans.isEmpty())
    }

    @Test
    fun firstWriteWaitsAndConcurrentConfirmationExecutesOnceAndCannotGrantUnrelatedPermission() = verify {
        propose(listOf(operation(create)))
        assertEquals(setOf(create), coordinator.state.value.pendingPlan?.permissions)
        assertTrue(business.plans.isEmpty())
        assertTrue(business.executions.isEmpty())

        val gate = CompletableDeferred<Unit>()
        business.executionGate = gate
        coordinator.confirmPlan(setOf(create, delete, scheduleCreate))
        runCurrent()
        coordinator.confirmPlan(setOf(create, delete, scheduleCreate))
        runCurrent()
        assertEquals(listOf(0), business.executions)
        gateway.reply("保存操作已处理。")
        gate.complete(Unit)
        runCurrent()
        coordinator.confirmPlan()
        runCurrent()

        assertEquals(listOf(0), business.executions)
        assertEquals(1, business.plans.size)
        assertEquals(setOf(create), business.allowed)
        assertNull(coordinator.state.value.pendingPlan)

        propose(listOf(operation(delete)))
        assertEquals(setOf(delete), coordinator.state.value.pendingPlan?.permissions)
        gateway.reply("已取消操作。")
        coordinator.cancelPlan()
        runCurrent()
        assertNull(coordinator.state.value.pendingPlan)
        assertEquals(listOf(0), business.executions)
    }

    @Test
    fun ownExemptionAllowsClearPlanButCannotBypassConflictAndCanBeRevoked() = verify {
        propose(listOf(operation(create)))
        gateway.reply("保存操作已处理。")
        coordinator.confirmPlan(setOf(create))
        runCurrent()
        propose(listOf(operation(create)), automaticallyExecutes = true)
        assertNull(coordinator.state.value.pendingPlan)
        assertEquals(listOf(0, 0), business.executions)

        propose(listOf(operation(create, conflict = "与旧日程冲突")))
        assertEquals(true, coordinator.state.value.pendingPlan?.hasConflict)
        assertEquals(listOf(0, 0), business.executions)
        gateway.reply("已取消操作。")
        coordinator.cancelPlan()
        runCurrent()
        coordinator.setConfirmationRequired(create, true)
        runCurrent()
        assertFalse(create in business.allowed)
        propose(listOf(operation(create)))
        assertNotNull(coordinator.state.value.pendingPlan)
        assertEquals(listOf(0, 0), business.executions)
    }

    @Test
    fun followUpFailureAndStopDoNotExecuteAndDoNotPoisonNextRequest() = verify {
        gateway.calls(readCall)
        gateway.script { throw AiGatewayException(AiError.Network) }
        send("触发故障")
        assertEquals(AiMessageStatus.FAILED, repository.storedMessages().last().status)
        assertEquals(2, gateway.requests.size)

        gateway.calls(readCall.copy(id = "stop-read"))
        gateway.script {
            emit(AiStreamEvent.Delta("中途停止"))
            awaitCancellation()
        }
        send("触发中止")
        assertEquals(SendOutcome.Busy, coordinator.trySend("处理中不得排队"))
        coordinator.stop()
        runCurrent()
        assertEquals(AiMessageStatus.STOPPED, repository.storedMessages().last().status)
        assertEquals(4, gateway.requests.size)
        assertTrue(business.executions.isEmpty())

        gateway.reply("恢复成功")
        send("请再回答一次")
        assertEquals(AiMessageStatus.COMPLETE, repository.storedMessages().last().status)
        assertEquals("恢复成功", repository.storedMessages().last().content)
    }

    @Test
    fun failedLocalReceiptStopsTheBatchAndSurvivesSummaryFailure() = verify {
        business.executeSaved = false
        propose(listOf(operation(create), operation(create).copy(payload = """{"title":"第二项"}""")))
        gateway.script { throw AiGatewayException(AiError.Network) }
        coordinator.confirmPlan()
        runCurrent()

        assertEquals(listOf(0), business.executions)
        val reply = repository.storedMessages().last().content
        assertEquals(2, gateway.requests.size)
        assertTrue(gateway.toolResult(writeCall.id).contains("测试拒绝保存"))
        assertTrue(reply.contains("测试拒绝保存"))
        assertTrue(reply.contains("1 项未执行"))
        assertEquals(AiMessageStatus.COMPLETE, repository.storedMessages().last().status)
    }

    @Test
    fun memoryCandidateCanBeCancelledAndOnlyConfirmationSavesIt() = verify {
        val memory = AiToolCall("m1", "propose_memory", """{"text":"偏好上午学习"}""")
        gateway.calls(memory)
        send("记住我的学习偏好")
        assertEquals("偏好上午学习", coordinator.state.value.pendingMemory)
        assertTrue(personal.saved.isEmpty())
        coordinator.cancelPlan()
        runCurrent()
        assertNull(coordinator.state.value.pendingMemory)
        assertTrue(personal.saved.isEmpty())

        gateway.calls(memory.copy(id = "m2"))
        send("记住我的学习偏好")
        coordinator.confirmPlan()
        coordinator.confirmPlan()
        runCurrent()
        assertEquals(listOf("偏好上午学习"), personal.saved.map { it.text })
        assertNull(coordinator.state.value.pendingMemory)
        assertTrue(business.executions.isEmpty())
    }

    @Test
    fun webSearchUsesOnlyDistinctToolArgumentsAndReplaysResultsAlongsideBusinessTools() = verify {
        val previous = "旧会话专用标记 8D719"
        val memory = "私密记忆专用标记 36DAB"
        val prompt = "请查公开参观信息并对照本机日程"
        val museum = "国家博物馆 参观"
        val hours = "国家博物馆 开放时间"
        val webCall = AiToolCall("web1", "web_search", """{"queries":[" $museum ","$museum","$hours"]}""")
        personal.addMemory(memory)
        gateway.reply("普通对话")
        send(previous)

        coordinator.setOptions(AiHarnessOptions(publicWeb = true))
        runCurrent()
        gateway.calls(webCall, readCall)
        gateway.reply("已核对公开信息和本机安排。")
        send(prompt)

        assertEquals(listOf(museum, hours), gateway.publicQueries)
        assertEquals(listOf(readCall), business.invocations)
        assertTrue(business.executions.isEmpty())
        assertEquals(3, gateway.requests.size)
        val firstRequest = gateway.requests[1]
        val followUp = gateway.requests[2]
        assertTrue(firstRequest.tools.map { it.name }.containsAll(listOf(webCall.name, readCall.name, writeCall.name)))
        assertEquals(firstRequest.tools, followUp.tools)
        assertEquals(prompt, firstRequest.turns.last().content)
        val exchange = followUp.turns.takeLast(3)
        assertEquals(listOf(AiRole.ASSISTANT, AiRole.TOOL, AiRole.TOOL), exchange.map { it.role })
        assertEquals(listOf(webCall, readCall), exchange[0].toolCalls)
        assertEquals(webCall.id, exchange[1].toolCallId)
        assertTrue(exchange[1].content.contains("公开测试内容"))
        assertEquals(readCall.id, exchange[2].toolCallId)
        assertTrue(exchange[2].content.contains("fixture-r1"))
        val answer = repository.storedMessages().last()
        assertEquals(AiMessageStatus.COMPLETE, answer.status)
        assertEquals("已核对公开信息和本机安排。", answer.content)
    }

    @Test
    fun webSearchIsUnregisteredAndRejectedWhenWebIsOff() = verify {
        val webCall = AiToolCall("web1", "web_search", """{"queries":["国家博物馆 参观"]}""")
        gateway.calls(webCall)
        gateway.reply("联网功能当前不可用。")
        send("请查公开参观信息")

        val tools = gateway.requests.first().tools.map { it.name }
        assertFalse(webCall.name in tools)
        assertTrue(tools.containsAll(listOf(readCall.name, writeCall.name)))
        assertTrue(gateway.publicQueries.isEmpty())
        assertTrue(business.invocations.isEmpty())
        assertTrue(gateway.toolResult(webCall.id).contains("unknown_tool"))
        assertEquals("联网功能当前不可用。", repository.storedMessages().last().content)
    }

    @Test
    fun malformedWebSearchArgumentsAreRejectedBeforeAnySearch() = verify {
        coordinator.setOptions(AiHarnessOptions(publicWeb = true))
        runCurrent()
        val malformed = listOf(
            "{",
            """{"queries":"国家博物馆 参观"}""",
            """{"queries":["合法的首项",42]}""",
            """{"queries":["合法的首项","  "]}""",
            """{"queries":["合法的首项"],"extra":true}""",
        )
        for ((index, arguments) in malformed.withIndex()) {
            val call = AiToolCall("bad-web-$index", "web_search", arguments)
            gateway.calls(call)
            gateway.reply("搜索参数有误。")
            send("请查公开参观信息")

            assertEquals(arguments, 2 * (index + 1), gateway.requests.size)
            assertTrue(gateway.requests.last().tools.any { it.name == "web_search" })
            assertTrue(arguments, gateway.publicQueries.isEmpty())
            assertTrue(business.invocations.isEmpty())
            val answer = repository.storedMessages().last()
            assertTrue(arguments, gateway.toolResult(call.id).contains("invalid_arguments"))
            assertEquals(arguments, AiMessageStatus.COMPLETE, answer.status)
        }
    }

    private fun operation(permission: AiPermission, conflict: String? = null) = AiWriteOperation(
        permission, AiWritePreview("测试对象", "测试操作", conflict), "{}", requiresExplicitConfirmation = conflict != null,
    )

    private fun verify(block: suspend Fixture.() -> Unit) = runTest {
        val fixture = Fixture(this)
        fixture.keys.save("synthetic-key")
        runCurrent()
        fixture.block()
        assertTrue("有未消费的模型响应", fixture.gateway.scripts.isEmpty())
    }

    private inner class Fixture(private val scope: TestScope) {
        val gateway = ScriptedGateway()
        val repository = InMemoryAiConversationRepository()
        val business = RecordingBusiness()
        val personal = RecordingPersonal()
        val keys = AiKeyCommands(InMemorySecretStore(), Dispatchers.Unconfined)
        val coordinator = AiChatCoordinator(
            repository, gateway, keys, FakeClock(Instant.parse("2026-11-29T08:00:00Z")),
            scope.backgroundScope, business = business, personal = personal, zoneId = ZoneOffset.UTC,
            requestBudget = AiRequestBudget(wireBytes = { 100 }),
        )

        fun runCurrent() = scope.runCurrent()

        suspend fun send(text: String) {
            assertEquals(SendOutcome.Started, coordinator.trySend(text))
            runCurrent()
        }

        suspend fun propose(operations: List<AiWriteOperation>, automaticallyExecutes: Boolean = false) {
            business.operations = operations
            business.nextOperation = 0
            gateway.calls(changes(writeCall.id, operations))
            if (automaticallyExecutes) gateway.reply("处理完成")
            send("新建或删除指定待办")
        }
    }

    private inner class RecordingBusiness : AiBusinessPort {
        override val tools = listOf(readCall.name, "create_task", "delete_task", "create_schedule").map { AiToolDefinition(it, "测试工具", "{\"type\":\"object\"}") }
        val invocations = mutableListOf<AiToolCall>()
        val plans = mutableListOf<AiWritePlan>()
        val executions = mutableListOf<Int>()
        val allowed = mutableSetOf<AiPermission>()
        var operations = emptyList<AiWriteOperation>()
        var nextOperation = 0
        var executionGate: CompletableDeferred<Unit>? = null
        var executeSaved = true

        override suspend fun invoke(call: AiToolCall, context: AiToolContext): AiToolAnswer {
            invocations += call
            if (call.name == readCall.name) return AiToolAnswer.Data("{\"synthetic\":\"fixture-${call.id}\"}")
            val operation = operations[nextOperation++]
            assertEquals(operationName(operation.permission), call.name)
            return AiToolAnswer.Proposed(AiWritePlan(context.requestId, listOf(operation)))
        }

        override suspend fun savePlan(plan: AiWritePlan) { plans += plan }
        override suspend fun execute(plan: AiWritePlan, index: Int): AiWriteReceipt {
            executions += index
            executionGate?.await()
            return AiWriteReceipt(index, executeSaved, if (executeSaved) "测试保存成功" else "测试拒绝保存")
        }

        override suspend fun exemptions(): Set<AiPermission> = allowed.toSet()
        override suspend fun setExemptions(permissions: Set<AiPermission>, exempt: Boolean) {
            if (exempt) allowed.addAll(permissions) else allowed.removeAll(permissions)
        }
    }

    private class RecordingPersonal : AiPersonalStore {
        var persistedOptions = AiHarnessOptions()
        val saved = mutableListOf<AiMemoryItem>()
        override suspend fun options() = persistedOptions
        override suspend fun saveOptions(options: AiHarnessOptions) { persistedOptions = options }
        override suspend fun memories() = saved.toList()
        override fun decodeMemoryProposal(arguments: String): String? =
            arguments.takeIf { it == """{"text":"偏好上午学习"}""" }?.let { "偏好上午学习" }

        override suspend fun addMemory(text: String) { saved += AiMemoryItem(saved.size.toLong() + 1, text) }
    }

    private class ScriptedGateway : AiGateway {
        val requests = mutableListOf<AiRequest>()
        val publicQueries = mutableListOf<String>()
        val scripts = ArrayDeque<suspend FlowCollector<AiStreamEvent>.() -> Unit>()
        override fun stream(request: AiRequest): Flow<AiStreamEvent> = flow {
            requests += request
            val next = scripts.removeFirstOrNull() ?: throw AssertionError("未预期的模型往返 #${requests.size}")
            next()
        }

        override suspend fun searchPublic(query: String): List<AiWebResult> {
            publicQueries += query
            return listOf(AiWebResult("公共结果", "https://example.invalid/result", "公开测试内容"))
        }

        fun toolResult(callId: String): String = requests.last().turns.single {
            it.role == AiRole.TOOL && it.toolCallId == callId
        }.content

        fun script(block: suspend FlowCollector<AiStreamEvent>.() -> Unit) { scripts.addLast(block) }
        fun calls(vararg calls: AiToolCall, reasoning: String? = null) = script {
            emit(AiStreamEvent.ToolCalls(calls.toList(), reasoning))
            emit(AiStreamEvent.Completed)
        }

        fun reply(text: String) = script {
            emit(AiStreamEvent.Delta(text))
            emit(AiStreamEvent.Completed)
        }
    }
}
