package io.github.mazilin.nautile.verification

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.mazilin.nautile.data.ai.RoomAiBusinessPort
import io.github.mazilin.nautile.data.db.NautileDatabase
import io.github.mazilin.nautile.data.db.entity.ScheduleEventEntity
import io.github.mazilin.nautile.data.repository.RoomAiConversationRepository
import io.github.mazilin.nautile.domain.ai.AiObjectDomain
import io.github.mazilin.nautile.domain.ai.AiPendingPlan
import io.github.mazilin.nautile.domain.ai.AiPermission
import io.github.mazilin.nautile.domain.ai.AiPhase
import io.github.mazilin.nautile.domain.ai.AiWriteAction
import io.github.mazilin.nautile.domain.ai.SendOutcome
import io.github.mazilin.nautile.domain.model.AiMessage
import io.github.mazilin.nautile.domain.model.AiMessageStatus
import io.github.mazilin.nautile.domain.model.AiRequest
import io.github.mazilin.nautile.domain.model.AiRole
import io.github.mazilin.nautile.domain.model.AiToolCall
import io.github.mazilin.nautile.domain.port.AiGateway
import io.github.mazilin.nautile.domain.port.AiStreamEvent
import io.github.mazilin.nautile.domain.port.Clock
import io.github.mazilin.nautile.domain.usecase.AiChatCoordinator
import io.github.mazilin.nautile.domain.usecase.AiKeyCommands
import io.github.mazilin.nautile.testing.FakeSecretStore
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AiApplyChangesInstrumentedTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val tomorrow = LocalDate.of(2026, 11, 30)
    private val clock = Clock { Instant.parse("2026-11-29T01:00:00Z") }
    private val taskCreate = AiPermission(AiObjectDomain.TASK, AiWriteAction.CREATE)
    private val scheduleCreate = AiPermission(AiObjectDomain.SCHEDULE, AiWriteAction.CREATE)
    private val both = setOf(taskCreate, scheduleCreate)
    private val batchPrompt = "明天 09:00 到 09:30 安排读论文，同时新建待办整理笔记。"
    private val task = """{"operation":"create_task","arguments":{"title":"整理笔记"}}"""

    @Test
    fun mixedBatchWaitsForBothPermissionsThenReturnsTwoReceipts() = verify {
        val call = gateway.apply(schedule(), task, prompt = batchPrompt)
        gateway.replyAfter(call)
        send(batchPrompt)

        val plan = awaitPlan()
        assertEquals(both, plan.permissions)
        assertEquals(2, plan.operations.size)
        assertNoWrites()
        coordinator.confirmPlan()

        val answer = awaitFinished(2)
        assertBatchSaved(answer)
        assertTrue("空总结时应展示本机回执", answer.content.contains("读论文") && answer.content.contains("整理笔记"))
    }

    @Test
    fun oneExemptionDoesNotAuthorizeTheOtherOperationInABatch() = verify(setOf(taskCreate)) {
        gateway.replyCancelled(gateway.apply(schedule(), task))
        send(batchPrompt)

        assertEquals(setOf(scheduleCreate), awaitPlan().permissions)
        assertNoWrites()
        coordinator.cancelPlan()
        awaitFinished(2)
        assertNoWrites()
    }

    @Test
    fun twoExemptionsAllowAnExplicitMixedBatchAndReturnReceiptsForSummary() = verify(both) {
        val call = gateway.apply(schedule(), task)
        val summary = "已为明早安排读论文，并添加整理笔记。"
        gateway.replyAfter(call, summary)
        send(batchPrompt)

        val answer = awaitFinished(2)
        assertNull(coordinator.state.value.pendingPlan)
        assertBatchSaved(answer)
        assertTrue(answer.content.contains("读论文") && answer.content.contains("整理笔记"))
    }

    @Test
    fun invalidBatchReturnsToolFeedbackAndCorrectedBatchWritesExactlyOnce() = verify(both) {
        val invalid = gateway.apply(task, schedule(end = "08:30"))
        val fixed = gateway.apply(schedule(), task, after = invalid) { feedback ->
            val error = JSONObject(feedback)
            assertEquals("error", error.optString("status"))
            assertTrue("模型应收到可修正的错误原因", error.optString("reason").isNotBlank())
            assertNoWrites()
        }
        gateway.replyAfter(fixed)
        send(batchPrompt)

        assertBatchSaved(awaitFinished(2))
    }

    @Test
    fun overlappingScheduleStillRequiresConfirmationWithExemptions() = verify(both) {
        val existing = db.scheduleDao().insert(
            ScheduleEventEntity(
                title = "已有会议", startAt = millis(9, 15), endAt = millis(9, 45), source = "MANUAL",
                createdAt = clock.now().toEpochMilli(), updatedAt = clock.now().toEpochMilli(),
            ),
        )
        gateway.replyCancelled(gateway.apply(schedule(), task))
        send(batchPrompt)

        assertTrue(awaitPlan().hasConflict)
        assertEquals(listOf(existing), events().map { it.id })
        assertTrue(tasks().isEmpty())
        coordinator.cancelPlan()
        awaitFinished(2)
        assertEquals(listOf(existing), events().map { it.id })
        assertTrue(tasks().isEmpty())
    }

    @Test
    fun modelSelectedTimeStillRequiresConfirmationWithExemptions() = verify(both) {
        gateway.replyCancelled(gateway.apply(schedule(needsTimeSelection = true), task))
        send("明天上午找个空档安排半小时读论文，同时新建待办整理笔记。")

        val plan = awaitPlan()
        assertTrue(plan.permissions.isEmpty())
        assertEquals(2, plan.operations.size)
        assertTrue(plan.operations.any { it.title.contains("读论文") })
        assertNoWrites()
        coordinator.cancelPlan()
        awaitFinished(2)
        assertNoWrites()
    }

    @Test
    fun partialOperationCanBeClarifiedAndCancelledWithoutWriting() = verify(both) {
        val question = "读论文安排在几点？"
        gateway.tool("ask_user", """{"question":"$question","operations":[{"operation":"create_schedule","arguments":{"title":"读论文","start_date":"$tomorrow"}}]}""")
        send("明天安排读论文。")
        assertTrue(awaitFinished(2).content.contains(question))
        withTimeout(5_000) { coordinator.state.first { it.awaitingDetails } }
        assertNoWrites()

        gateway.replyCancelled(gateway.tool("cancel_draft", "{}"))
        send("取消刚才这份草稿。")
        awaitFinished(4)
        withTimeout(5_000) { coordinator.state.first { !it.awaitingDetails } }
        assertNull(coordinator.state.value.pendingPlan)
        assertNoWrites()
    }

    private fun schedule(end: String = "09:30", needsTimeSelection: Boolean = false): String {
        val timeSelection = if (needsTimeSelection) ",\"needs_time_selection\":true" else ""
        return """{"operation":"create_schedule","arguments":{"title":"读论文","start_date":"$tomorrow","start_time":"09:00","end_time":"$end"$timeSelection}}"""
    }

    private fun millis(hour: Int, minute: Int = 0) = tomorrow.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()

    private fun verify(exemptions: Set<AiPermission> = emptySet(), test: suspend Fixture.() -> Unit): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, NautileDatabase::class.java).build()
        val job = SupervisorJob()
        try {
            val business = RoomAiBusinessPort(db, clock)
            if (exemptions.isNotEmpty()) business.setExemptions(exemptions, true)
            val keys = AiKeyCommands(FakeSecretStore(), Dispatchers.Unconfined)
            keys.save("synthetic-key")
            val gateway = ScriptedGateway()
            val coordinator = AiChatCoordinator(
                RoomAiConversationRepository(db), gateway, keys, clock,
                CoroutineScope(job + Dispatchers.Default), business = business, zoneId = zone,
            )
            Fixture(db, gateway, coordinator).test()
            gateway.assertConsumed()
        } finally {
            job.cancelAndJoin()
            db.close()
        }
    }

    private inner class Fixture(val db: NautileDatabase, val gateway: ScriptedGateway, val coordinator: AiChatCoordinator) {
        suspend fun send(text: String) {
            val outcome = withTimeout(5_000) {
                var result = coordinator.trySend(text)
                while (result == SendOutcome.Busy) {
                    delay(10)
                    result = coordinator.trySend(text)
                }
                result
            }
            assertEquals(SendOutcome.Started, outcome)
        }

        suspend fun awaitPlan(): AiPendingPlan = withTimeout(5_000) {
            requireNotNull(coordinator.state.first { it.pendingPlan != null }.pendingPlan)
        }

        suspend fun awaitFinished(count: Int): AiMessage = withTimeout(5_000) {
            val state = coordinator.state.first {
                it.messages.size == count && it.messages.last().status != AiMessageStatus.STREAMING && it.phase != AiPhase.Streaming
            }
            val answer = state.messages.last()
            assertEquals(AiRole.ASSISTANT, answer.role)
            assertEquals("回复：${answer.content}，错误：${answer.errorCode}", AiMessageStatus.COMPLETE, answer.status)
            answer
        }

        suspend fun tasks() = db.taskDao().observeAll().first()
        suspend fun events() = db.scheduleDao().listInRange(millis(0), millis(23, 59) + 60_000)

        suspend fun assertNoWrites() {
            assertTrue(tasks().isEmpty())
            assertTrue(events().isEmpty())
        }

        suspend fun assertBatchSaved(answer: AiMessage) {
            val event = events().single()
            assertEquals("读论文", event.title)
            assertEquals(millis(9), event.startAt)
            assertEquals(millis(9, 30), event.endAt)
            assertEquals("整理笔记", tasks().single().title)
            val receipts = db.aiBusinessDao().receipts(answer.id.value)
            assertEquals(listOf(0, 1), receipts.map { it.operationIndex })
            assertTrue(receipts.all { it.saved })
        }
    }

    private class ScriptedGateway : AiGateway {
        private data class Step(
            val event: AiStreamEvent,
            val after: String? = null,
            val checkResult: suspend (String) -> Unit = {},
            val prompt: String? = null,
        )

        private val steps = Channel<Step>(Channel.UNLIMITED)
        private val failures = Channel<AssertionError>(Channel.UNLIMITED)
        private val ids = AtomicInteger()

        override fun stream(request: AiRequest) = flow {
            try {
                val step = steps.tryReceive().getOrNull() ?: throw AssertionError("未安排的模型往返")
                step.prompt?.let { expected ->
                    assertEquals(expected, request.turns.lastOrNull { it.role == AiRole.USER }?.content)
                }
                step.after?.let { id ->
                    val result = request.turns.lastOrNull { it.role == AiRole.TOOL }
                        ?: throw AssertionError("模型没有收到 TOOL 回执 $id")
                    assertEquals(id, result.toolCallId)
                    step.checkResult(result.content)
                }
                if (step.event is AiStreamEvent.ToolCalls) {
                    val name = step.event.calls.single().name
                    assertTrue("模型工具列表缺少 $name", request.tools.any { it.name == name })
                }
                emit(step.event)
                emit(AiStreamEvent.Completed)
            } catch (failure: AssertionError) {
                failures.trySend(failure)
                throw IllegalStateException("脚本网关断言失败", failure)
            }
        }

        fun apply(
            vararg operations: String,
            after: String? = null,
            prompt: String? = null,
            checkResult: suspend (String) -> Unit = {},
        ) = tool("apply_changes", """{"operations":[${operations.joinToString(",")}]}""", after, checkResult, prompt)

        fun tool(
            name: String,
            args: String,
            after: String? = null,
            checkResult: suspend (String) -> Unit = {},
            prompt: String? = null,
        ): String {
            val id = "script-${ids.incrementAndGet()}"
            val event = AiStreamEvent.ToolCalls(listOf(AiToolCall(id, name, args)), null)
            check(steps.trySend(Step(event, after, checkResult, prompt)).isSuccess)
            return id
        }

        fun replyAfter(call: String, text: String = "") {
            val step = Step(AiStreamEvent.Delta(text), call, checkResult = { result ->
                val payload = JSONObject(result)
                assertEquals("saved", payload.optString("status"))
                assertEquals(2, payload.optJSONArray("receipts")?.length())
                assertTrue("工具回执应包含已提交的日程", result.contains("读论文"))
                assertTrue("工具回执应包含已提交的待办", result.contains("整理笔记"))
            })
            check(steps.trySend(step).isSuccess)
        }

        fun replyCancelled(call: String) {
            val step = Step(AiStreamEvent.Delta(""), call, checkResult = { result ->
                assertEquals("cancelled", JSONObject(result).optString("status"))
            })
            check(steps.trySend(step).isSuccess)
        }

        fun assertConsumed() {
            failures.tryReceive().getOrNull()?.let { throw it }
            assertTrue("有未消费的模型响应", steps.tryReceive().isFailure)
        }
    }
}
