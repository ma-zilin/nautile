package io.github.mazilin.nautile.verification

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.mazilin.nautile.data.ai.RoomAiBusinessPort
import io.github.mazilin.nautile.data.db.NautileDatabase
import io.github.mazilin.nautile.data.db.entity.ScheduleEventEntity
import io.github.mazilin.nautile.data.repository.RoomAiConversationRepository
import io.github.mazilin.nautile.domain.ai.AiObjectDomain
import io.github.mazilin.nautile.domain.ai.AiHarnessOptions
import io.github.mazilin.nautile.domain.ai.AiPermission
import io.github.mazilin.nautile.domain.ai.AiPhase
import io.github.mazilin.nautile.domain.ai.AiWriteAction
import io.github.mazilin.nautile.domain.ai.SendOutcome
import io.github.mazilin.nautile.domain.model.AiMessageStatus
import io.github.mazilin.nautile.domain.model.AiRequest
import io.github.mazilin.nautile.domain.model.AiRole
import io.github.mazilin.nautile.domain.model.AiToolCall
import io.github.mazilin.nautile.domain.model.AiWebResult
import io.github.mazilin.nautile.domain.port.AiGateway
import io.github.mazilin.nautile.domain.port.AiStreamEvent
import io.github.mazilin.nautile.domain.port.Clock
import io.github.mazilin.nautile.domain.usecase.AiChatCoordinator
import io.github.mazilin.nautile.domain.usecase.AiKeyCommands
import io.github.mazilin.nautile.testing.FakeSecretStore
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AiScheduleContinuationTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val today = LocalDate.of(2026, 11, 29)
    private val tomorrow = today.plusDays(1)
    private var now = today.atTime(9, 0).atZone(zone).toInstant()
    private val clock = object : Clock { override fun now(): Instant = this@AiScheduleContinuationTest.now }

    @Test
    fun resultCardSurvivesCoordinatorRestartAndOrdinalShiftWaitsForConfirmation() = verify {
        val second = seed("第二场面试", tomorrow, 11)
        val first = seed("第一场面试", tomorrow, 9)
        val afternoon = seed("下午面试", tomorrow, 14)
        val outside = seed("隔天面试", tomorrow.plusDays(1), 10)
        query("明天上午有什么安排？", "tomorrow", "明天上午有两场面试。", timeWindow = "morning")

        val answer = awaitFinished(2)
        val card = requireNotNull(answer.resultCard)
        assertEquals("明天上午有两场面试。", answer.content)
        assertEquals(AiObjectDomain.SCHEDULE, card.domain)
        assertEquals(listOf(first, second), card.rows.map { it.id })
        assertEquals(listOf("第一场面试", "第二场面试"), card.rows.map { it.title })
        assertEquals(card, RoomAiConversationRepository(db).observeMessages().first().last().resultCard)
        restartCoordinator()
        assertEquals(card, awaitFinished(2).resultCard)

        gateway.apply("update_schedule", """{"target_ordinal":2,"shift_minutes":30}""")
        send("把第二项推迟半小时")
        val plan = withTimeout(5_000) { coordinator.state.first { it.pendingPlan != null }.pendingPlan!! }
        assertEquals(setOf(AiPermission(AiObjectDomain.SCHEDULE, AiWriteAction.UPDATE)), plan.permissions)
        assertTrue(plan.operations.single().title.contains("第二场面试"))
        assertTimes(first, tomorrow, 9, 0, 9, 30)
        assertTimes(second, tomorrow, 11, 0, 11, 30)
        coordinator.confirmPlan()

        awaitFinished(4)
        assertTimes(first, tomorrow, 9, 0, 9, 30)
        assertTimes(second, tomorrow, 11, 30, 12, 0)
        assertTimes(afternoon, tomorrow, 14, 0, 14, 30)
        assertTimes(outside, tomorrow.plusDays(1), 10, 0, 10, 30)
        assertNull(coordinator.state.value.pendingPlan)
        assertEquals(4, gateway.requests.size)
    }

    @Test
    fun ambiguousHourAndShortReplyKeepOriginalDateAndRequireConfirmation() = verify {
        val titleAndDate = """{"title":"面试","start_date":"$tomorrow"}"""
        val periodQuestion = "你说的 8 点是上午还是下午或晚上？"
        gateway.ask(periodQuestion, "create_schedule", titleAndDate)
        send("明天 8 点安排面试")
        val answer = awaitFinished(2)
        assertEquals(periodQuestion, answer.content)
        val conversations = RoomAiConversationRepository(db)
        val draft = requireNotNull(conversations.activeArtifacts(answer.sessionId).batch)
        assertEquals(periodQuestion, draft.question)
        val known = draftArguments(draft.operations)
        assertEquals("面试", known.getString("title"))
        assertEquals(tomorrow.toString(), known.getString("start_date"))
        assertFalse(known.has("start_time"))
        assertTrue(tomorrowEvents().isEmpty())

        restartCoordinator()
        awaitFinished(2)
        assertEquals(draft, conversations.activeArtifacts(answer.sessionId).batch)
        val durationQuestion = "这条日程持续多久？也可以告诉我几点结束。"
        val start = """{"title":"面试","start_date":"$tomorrow","start_time":"20:00"}"""
        gateway.ask(durationQuestion, "create_schedule", start, resume = true)
        send("晚上")
        assertEquals(durationQuestion, awaitFinished(4).content)
        val timedDraft = requireNotNull(conversations.activeArtifacts(answer.sessionId).batch)
        assertEquals("20:00", draftArguments(timedDraft.operations).getString("start_time"))
        assertNull(coordinator.state.value.pendingPlan)

        gateway.apply("create_schedule", interviewArguments(), resume = true)
        send("20:30")
        val plan = withTimeout(5_000) { coordinator.state.first { it.pendingPlan != null }.pendingPlan!! }
        assertEquals(setOf(AiPermission(AiObjectDomain.SCHEDULE, AiWriteAction.CREATE)), plan.permissions)
        assertTrue(plan.operations.single().title.contains("面试"))
        assertTrue(tomorrowEvents().isEmpty())
        coordinator.confirmPlan()

        assertTrue(awaitFinished(6).content.contains("已保存"))
        val event = tomorrowEvents().single()
        assertEquals("面试", event.title)
        assertTimes(event.id, tomorrow, 20, 0, 20, 30)
        assertNull(conversations.activeArtifacts(answer.sessionId).batch)
        assertNull(coordinator.state.value.pendingPlan)
        assertEquals(4, gateway.requests.size)
    }

    @Test
    fun combinedShortReplyCompletesTheFrozenCreateScenarioAfterRestart() = verify {
        val question = "你说的 8 点是上午还是下午或晚上？"
        gateway.ask(question, "create_schedule", """{"title":"面试","start_date":"$tomorrow"}""")
        send("明天 8 点安排面试")
        assertEquals(question, awaitFinished(2).content)
        restartCoordinator()
        awaitFinished(2)

        gateway.apply("create_schedule", interviewArguments(), resume = true)
        send("晚上，半小时")
        val plan = withTimeout(5_000) { coordinator.state.first { it.pendingPlan != null }.pendingPlan!! }
        assertEquals(setOf(AiPermission(AiObjectDomain.SCHEDULE, AiWriteAction.CREATE)), plan.permissions)
        assertTrue(tomorrowEvents().isEmpty())
        coordinator.confirmPlan()
        assertTrue(awaitFinished(4).content.contains("已保存"))

        val event = tomorrowEvents().single()
        assertEquals("面试", event.title)
        assertTimes(event.id, tomorrow, 20, 0, 20, 30)
        assertEquals(3, gateway.requests.size)
    }

    @Test
    fun operationClarificationAsksDirectionThenDurationAndKeepsTheCandidate() = verify {
        val first = seed("读论文", tomorrow, 9)
        val second = seed("概率论刷题", tomorrow, 10)
        query("明早都排了什么日程？", "tomorrow", "明早安排了读论文和概率论刷题。", timeWindow = "morning")
        assertEquals(listOf(first, second), awaitFinished(2).resultCard?.rows?.map { it.id })

        gateway.ask("你想提前还是推迟？", "update_schedule", """{"target_ordinal":1}""")
        send("把第一项读论文挪一下")
        val direction = awaitFinished(4)
        assertEquals("你想提前还是推迟？", direction.content)
        val conversations = RoomAiConversationRepository(db)
        val directionDraft = requireNotNull(conversations.activeArtifacts(direction.sessionId).batch)
        assertEquals(1, draftArguments(directionDraft.operations).getInt("target_ordinal"))
        assertTrue(coordinator.state.value.awaitingDetails)
        assertNull(coordinator.state.value.pendingPlan)
        assertTimes(first, tomorrow, 9, 0, 9, 30)

        gateway.ask("你想移动多久？例如半小时。", "update_schedule", """{"target_ordinal":1}""", resume = true)
        send("往后挪")
        val duration = awaitFinished(6)
        assertEquals("你想移动多久？例如半小时。", duration.content)
        val durationDraft = requireNotNull(conversations.activeArtifacts(duration.sessionId).batch)
        assertEquals(1, draftArguments(durationDraft.operations).getInt("target_ordinal"))
        assertTrue(coordinator.state.value.awaitingDetails)
        assertNull(coordinator.state.value.pendingPlan)
        restartCoordinator()
        awaitFinished(6)
        assertEquals(durationDraft, conversations.activeArtifacts(duration.sessionId).batch)

        gateway.apply("update_schedule", """{"target_ordinal":1,"shift_minutes":30}""", resume = true)
        send("半小时")
        val plan = withTimeout(5_000) { coordinator.state.first { it.pendingPlan != null }.pendingPlan!! }
        val finalRequest = gateway.requests.last()
        assertEquals("半小时", finalRequest.turns.last().content)
        assertTrue(finalRequest.systemPrompt.contains(durationDraft.question))
        assertEquals(setOf(AiPermission(AiObjectDomain.SCHEDULE, AiWriteAction.UPDATE)), plan.permissions)
        assertTrue(plan.operations.single().title.contains("读论文"))
        assertTimes(first, tomorrow, 9, 0, 9, 30)
        assertTimes(second, tomorrow, 10, 0, 10, 30)
        coordinator.confirmPlan()
        awaitFinished(8)
        assertNull(conversations.activeArtifacts(duration.sessionId).batch)
        assertTimes(first, tomorrow, 9, 30, 10, 0)
        assertTimes(second, tomorrow, 10, 0, 10, 30)
        assertEquals(6, gateway.requests.size)
    }

    @Test
    fun explicitCancellationClearsUnfinishedMoveBeforeNewQueryAndShortReply() = verify {
        val original = seed("旧日程", tomorrow, 9)
        val replacement = seed("今天的日程", today, 10)
        query("明天有哪些日程？", "tomorrow", "明天有旧日程。")
        assertEquals(listOf(original), awaitFinished(2).resultCard?.rows?.map { it.id })
        gateway.ask("你想移动多久？例如半小时。", "update_schedule", """{"target_ordinal":1}""")
        send("把第一项推迟")
        val question = awaitFinished(4)
        assertEquals("你想移动多久？例如半小时。", question.content)
        val conversations = RoomAiConversationRepository(db)
        assertEquals(question.content, conversations.activeArtifacts(question.sessionId).batch?.question)

        val cancel = gateway.tool("cancel_draft", "{}")
        gateway.text("已取消。", afterTool = cancel)
        send("取消刚才未完成的日程修改")
        awaitFinished(6)
        assertNull(conversations.activeArtifacts(question.sessionId).batch)

        query("今天有哪些日程？", "today", "今天有一条日程。")
        assertEquals(listOf(replacement), awaitFinished(8).resultCard?.rows?.map { it.id })
        assertNull(conversations.activeArtifacts(question.sessionId).batch)
        assertFalse(coordinator.state.value.awaitingDetails)
        gateway.text("半小时是指哪条日程？")
        send("半小时")
        assertEquals("半小时是指哪条日程？", awaitFinished(10).content)
        assertEquals(8, gateway.requests.size)
        assertNull(coordinator.state.value.pendingPlan)
        assertTimes(original, tomorrow, 9, 0, 9, 30)
        assertTimes(replacement, today, 10, 0, 10, 30)
    }

    @Test
    fun logAnalysisSuggestionCanBecomeATaskAfterRestart() = verify {
        val suggestion = "给论文阅读预留半小时"
        val analysis = "1. $suggestion。\n2. 周末回顾时间分配。"
        val logCall = gateway.tool("query_log_stats", "{}")
        gateway.text(analysis, afterTool = logCall)
        send("分析过去一周的日志，给出两条改进建议。")
        assertEquals(analysis, awaitFinished(2).content)
        assertTrue(JSONObject(gateway.requests.last().turns.last().content).has("covered_seconds"))
        restartCoordinator()

        gateway.apply("create_task", """{"title":"$suggestion"}""")
        send("把你的第一个建议加成待办")
        val plan = withTimeout(5_000) { coordinator.state.first { it.pendingPlan != null }.pendingPlan!! }
        assertTrue(plan.operations.single().title.contains(suggestion))
        assertTrue(db.taskDao().observeAll().first().isEmpty())
        val request = gateway.requests.last()
        assertTrue(request.turns.any { it.role == AiRole.ASSISTANT && it.content == analysis })
        assertTrue(request.turns.none { it.role == AiRole.TOOL || "covered_seconds" in it.content })
        coordinator.confirmPlan()
        awaitFinished(4)
        assertEquals(suggestion, db.taskDao().observeAll().first().single().title)
    }

    @Test
    fun relativeDueDateKeepsItsOriginalDayWhenAnsweredAfterMidnight() = verify {
        gateway.ask("这条记录叫什么？", "create_task", """{"due_date":"$tomorrow"}""")
        send("给我建个明天截止的待办")
        val asked = awaitFinished(2)
        assertEquals("这条记录叫什么？", asked.content)
        val conversations = RoomAiConversationRepository(db)
        val draft = requireNotNull(conversations.activeArtifacts(asked.sessionId).batch)
        assertEquals(today, draft.anchorDate)
        assertEquals(tomorrow.toString(), draftArguments(draft.operations).getString("due_date"))
        now = now.plusSeconds(86_400)
        restartCoordinator()
        awaitFinished(2)
        assertEquals(draft, conversations.activeArtifacts(asked.sessionId).batch)

        gateway.apply("create_task", """{"title":"读论文","due_date":"$tomorrow"}""", resume = true)
        send("读论文")
        withTimeout(5_000) { coordinator.state.first { it.pendingPlan != null } }
        coordinator.confirmPlan()
        awaitFinished(4)
        val task = db.taskDao().observeAll().first().single()
        assertEquals("读论文", task.title)
        assertEquals(tomorrow.toString(), task.dueDate)
    }

    @Test
    fun changedTargetReturnsToolErrorWithoutWriting() = verify {
        val id = seed("读论文", tomorrow, 9)
        query("明早有什么安排？", "tomorrow", "明早有读论文。", timeWindow = "morning")
        awaitFinished(2)
        gateway.ask("你想移动多久？例如半小时。", "update_schedule", """{"target_ordinal":1}""")
        send("把第一项读论文推迟")
        awaitFinished(4)
        val original = requireNotNull(db.scheduleDao().get(id))
        db.scheduleDao().update(original.copy(title = "已更名的安排"))

        val callId = gateway.apply("update_schedule", """{"target_ordinal":1,"shift_minutes":30}""", resume = true, summarize = false)
        gateway.text("日程已变化，请重新查询。", afterTool = callId)
        send("半小时")
        val answer = awaitFinished(6)
        assertEquals("日程已变化，请重新查询。", answer.content)
        val result = JSONObject(gateway.requests.last().turns.last().content)
        assertEquals("invalid_operation", result.getString("code"))
        assertEquals(1, result.getInt("operation_index"))
        assertTrue(result.getString("reason").contains("日程已变化或已删除"))
        assertNull(RoomAiConversationRepository(db).activeArtifacts(answer.sessionId).batch)
        assertNull(coordinator.state.value.pendingPlan)
        assertTimes(id, tomorrow, 9, 0, 9, 30)
    }

    @Test
    fun screenshotQueryUsesModelWithEitherWebSettingAndPublicSearchRequiresAToolCall() = verify {
        val morning = seed("本机上午安排", tomorrow, 9)
        seed("本机下午安排", tomorrow, 14)
        val screenshotQuery = "查一下明天上午的日程"
        val modelReply = "明天上午有一条安排。"
        val conversations = RoomAiConversationRepository(db)

        query(screenshotQuery, "tomorrow", modelReply, timeWindow = "morning")
        val offline = awaitFinished(2)
        val card = requireNotNull(offline.resultCard)
        assertEquals(modelReply, offline.content)
        assertEquals(AiObjectDomain.SCHEDULE, card.domain)
        assertEquals(listOf(morning), card.rows.map { it.id })
        assertEquals(card, conversations.activeArtifacts(offline.sessionId).resultCard)
        assertEquals(2, gateway.requests.size)
        assertEquals(screenshotQuery, gateway.requests[0].turns.last().content)
        assertTrue(gateway.requests[0].tools.none { it.name == "web_search" })
        assertTrue(gateway.requests[1].turns.last().content.contains("本机上午安排"))
        assertTrue(gateway.publicQueries.isEmpty())

        coordinator.setOptions(AiHarnessOptions(publicWeb = true))
        query(screenshotQuery, "tomorrow", modelReply, timeWindow = "morning")
        val online = awaitFinished(4)
        assertEquals(offline.sessionId, online.sessionId)
        assertEquals(modelReply, online.content)
        assertEquals(card, online.resultCard)
        assertEquals(card, conversations.activeArtifacts(online.sessionId).resultCard)
        assertEquals(4, gateway.requests.size)
        assertTrue(gateway.requests[2].tools.map { it.name }.containsAll(listOf("query_schedules", "web_search")))
        assertTrue(gateway.publicQueries.isEmpty())

        val publicQuestion = "请联网查找中国国家博物馆的公开参观信息"
        val queries = listOf("中国国家博物馆 参观信息", "中国国家博物馆 预约须知")
        gateway.publicResults = listOf(AiWebResult("公开搜索夹具", "https://example.invalid/museum", "公开参观信息"))
        val searchCallId = gateway.tool("web_search", """{"queries":["${queries[0]}","${queries[1]}"]}""")
        gateway.text("这是公开参观信息。", afterTool = searchCallId)
        send(publicQuestion)
        val publicAnswer = awaitFinished(6)
        assertEquals(online.sessionId, publicAnswer.sessionId)
        assertEquals("这是公开参观信息。", publicAnswer.content)
        assertNull(publicAnswer.resultCard)
        assertEquals(queries, gateway.publicQueries.toList())
        assertEquals(6, gateway.requests.size)
        val searchResult = gateway.requests.last().turns.last()
        assertEquals(AiRole.TOOL, searchResult.role)
        assertEquals(searchCallId, searchResult.toolCallId)
        assertTrue(searchResult.content.contains("公开搜索夹具"))
        assertTrue(searchResult.content.contains("https://example.invalid/museum"))
        assertTrue(gateway.requests.drop(4).flatMap { it.turns }.none { it.content.contains("本机上午安排") })
    }

    @Test
    fun screenshotQueryAndParaphraseReturnEmptyMorningCardWhenOnlyAfternoonExists() = verify {
        seed("仅下午有日程", tomorrow, 14)
        val prompts = listOf("查一下明天上午的日程", "能帮我看看明天上午有没有日程吗？")
        prompts.forEachIndexed { index, prompt ->
            coordinator.setOptions(AiHarnessOptions(publicWeb = index == 1))
            query(prompt, "tomorrow", "明天上午没有日程。", timeWindow = "morning")
            val answer = awaitFinished((index + 1) * 2)
            val card = requireNotNull(answer.resultCard)
            assertEquals("明天上午没有日程。", answer.content)
            assertEquals(AiObjectDomain.SCHEDULE, card.domain)
            assertTrue(card.rows.isEmpty())
        }
        assertTrue(gateway.publicQueries.isEmpty())
        assertEquals(4, gateway.requests.size)
    }

    @Test
    fun localCardFromWebModeCanBeUsedForOrdinalWriteAfterClosingWeb() = verify {
        val morning = seed("联网时段的上午安排", tomorrow, 9)
        val afternoon = seed("下午安排", tomorrow, 14)
        val conversations = RoomAiConversationRepository(db)
        coordinator.setOptions(AiHarnessOptions(publicWeb = true))
        query("查一下明天上午的日程", "tomorrow", "明天上午有一条安排。", timeWindow = "morning")
        val answer = awaitFinished(2)
        val card = requireNotNull(answer.resultCard)
        assertEquals(listOf(morning), card.rows.map { it.id })
        assertEquals(card, conversations.observeMessages().first().last().resultCard)
        assertEquals(card, conversations.activeArtifacts(answer.sessionId).resultCard)

        coordinator.setOptions(AiHarnessOptions(publicWeb = false))
        gateway.apply("update_schedule", """{"target_ordinal":1,"shift_minutes":30}""")
        send("把第一项推迟半小时")
        val plan = withTimeout(5_000) { coordinator.state.first { it.pendingPlan != null }.pendingPlan!! }
        assertTrue(plan.operations.single().title.contains("联网时段的上午安排"))
        assertTimes(morning, tomorrow, 9, 0, 9, 30)
        coordinator.confirmPlan()
        awaitFinished(4)
        assertTimes(morning, tomorrow, 9, 30, 10, 0)
        assertTimes(afternoon, tomorrow, 14, 0, 14, 30)
        assertTrue(gateway.publicQueries.isEmpty())
        assertEquals(4, gateway.requests.size)
    }

    private fun interviewArguments() =
        """{"title":"面试","start_date":"$tomorrow","start_time":"20:00","end_time":"20:30"}"""

    private fun draftArguments(operations: String): JSONObject =
        JSONArray(operations).getJSONObject(0).getJSONObject("arguments")

    private fun verify(test: suspend Fixture.() -> Unit): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, NautileDatabase::class.java).build()
        val fixture = Fixture(db)
        try {
            fixture.restartCoordinator()
            fixture.test()
            fixture.gateway.assertScriptConsumed()
        } finally {
            fixture.close()
            db.close()
        }
    }

    private inner class Fixture(val db: NautileDatabase) {
        val gateway = ToolGateway()
        lateinit var coordinator: AiChatCoordinator
        private var job = SupervisorJob()
        private val keys = AiKeyCommands(FakeSecretStore(), Dispatchers.Unconfined)

        suspend fun restartCoordinator() {
            job.cancelAndJoin()
            job = SupervisorJob()
            keys.save("synthetic-key")
            coordinator = AiChatCoordinator(
                RoomAiConversationRepository(db), gateway, keys, clock,
                CoroutineScope(job + Dispatchers.Default), business = RoomAiBusinessPort(db, clock), zoneId = zone,
            )
        }

        suspend fun close() = job.cancelAndJoin()

        suspend fun send(text: String) {
            assertEquals(SendOutcome.Started, withTimeout(5_000) { coordinator.trySend(text) })
        }

        suspend fun query(prompt: String, period: String, reply: String, timeWindow: String? = null) {
            val arguments = JSONObject().put("period", period)
            timeWindow?.let { arguments.put("time_window", it) }
            val queryCallId = gateway.tool("query_schedules", arguments.toString())
            gateway.text(reply, afterTool = queryCallId)
            send(prompt)
        }

        suspend fun awaitFinished(messageCount: Int) = withTimeout(5_000) {
            val state = coordinator.state.first {
                it.messages.size == messageCount && it.messages.last().status != AiMessageStatus.STREAMING &&
                    it.phase != AiPhase.Streaming
            }
            val last = state.messages.last()
            assertEquals("模型请求 ${gateway.requests.map { it.tools.map { tool -> tool.name } }}", AiMessageStatus.COMPLETE, last.status)
            assertEquals(AiRole.ASSISTANT, last.role)
            last
        }

        suspend fun seed(title: String, date: LocalDate, hour: Int) = db.scheduleDao().insert(
            ScheduleEventEntity(
                title = title, startAt = millis(date, hour, 0), endAt = millis(date, hour, 30),
                source = "MANUAL", createdAt = now.toEpochMilli(), updatedAt = now.toEpochMilli(),
            ),
        )

        suspend fun tomorrowEvents() = db.scheduleDao().listInRange(millis(tomorrow, 0, 0), millis(tomorrow.plusDays(1), 0, 0))

        suspend fun assertTimes(id: Long, date: LocalDate, startHour: Int, startMinute: Int, endHour: Int, endMinute: Int) {
            val event = requireNotNull(db.scheduleDao().get(id))
            assertEquals(millis(date, startHour, startMinute), event.startAt)
            assertEquals(millis(date, endHour, endMinute), event.endAt)
        }
    }

    private fun millis(date: LocalDate, hour: Int, minute: Int) = date.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()

    private class ToolGateway : AiGateway {
        private data class Step(val event: AiStreamEvent, val afterTool: String? = null)

        private val script = Channel<Step>(Channel.UNLIMITED)
        private val callIds = AtomicInteger()
        val requests = CopyOnWriteArrayList<AiRequest>()
        val publicQueries = CopyOnWriteArrayList<String>()
        @Volatile var publicResults: List<AiWebResult> = emptyList()

        override suspend fun searchPublic(query: String): List<AiWebResult> {
            publicQueries += query
            return publicResults
        }

        override fun stream(request: AiRequest) = flow {
            requests += request
            val step = script.tryReceive().getOrNull() ?: error("未安排模型请求 #${requests.size}")
            step.afterTool?.let { callId ->
                assertEquals(AiRole.TOOL, request.turns.last().role)
                assertEquals(callId, request.turns.last().toolCallId)
            }
            val event = step.event
            if (event is AiStreamEvent.ToolCalls) {
                val name = event.calls.single().name
                assertTrue("模型工具列表缺少 $name", request.tools.any { it.name == name })
            }
            emit(event)
            emit(AiStreamEvent.Completed)
        }

        fun tool(name: String, arguments: String): String {
            val id = "script-${callIds.incrementAndGet()}"
            val event = AiStreamEvent.ToolCalls(listOf(AiToolCall(id, name, arguments)), reasoning = null)
            check(script.trySend(Step(event)).isSuccess)
            return id
        }

        fun apply(operation: String, arguments: String, resume: Boolean = false, summarize: Boolean = true): String {
            val payload = JSONObject().put("operations", operations(operation, arguments))
            if (resume) payload.put("resume", true)
            val callId = tool("apply_changes", payload.toString())
            if (summarize) text("本轮操作已处理。", afterTool = callId)
            return callId
        }

        fun ask(question: String, operation: String, arguments: String, resume: Boolean = false) {
            val payload = JSONObject().put("question", question).put("operations", operations(operation, arguments))
            if (resume) payload.put("resume", true)
            tool("ask_user", payload.toString())
        }

        private fun operations(operation: String, arguments: String) = JSONArray().put(
            JSONObject().put("operation", operation).put("arguments", JSONObject(arguments)),
        )

        fun text(text: String, afterTool: String? = null) {
            check(script.trySend(Step(AiStreamEvent.Delta(text), afterTool)).isSuccess)
        }

        fun assertScriptConsumed() {
            assertTrue("有未消费的模型响应", script.tryReceive().isFailure)
        }
    }
}
