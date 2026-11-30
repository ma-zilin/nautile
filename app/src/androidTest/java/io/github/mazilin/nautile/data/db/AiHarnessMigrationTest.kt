package io.github.mazilin.nautile.data.db

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.mazilin.nautile.data.ai.AiTagStatisticsPort
import io.github.mazilin.nautile.data.ai.RoomAiBusinessPort
import io.github.mazilin.nautile.data.db.entity.AiMemoryEntity
import io.github.mazilin.nautile.data.db.entity.AiWriteExemptionEntity
import io.github.mazilin.nautile.data.db.entity.AiWritePlanEntity
import io.github.mazilin.nautile.data.db.entity.AiWriteReceiptEntity
import io.github.mazilin.nautile.data.repository.RoomAiConversationRepository
import io.github.mazilin.nautile.data.repository.RoomTaskTagRepository
import io.github.mazilin.nautile.domain.ai.AiToolAnswer
import io.github.mazilin.nautile.domain.ai.AiToolContext
import io.github.mazilin.nautile.domain.ai.AiWritePlan
import io.github.mazilin.nautile.domain.model.AiToolCall
import io.github.mazilin.nautile.domain.port.Clock
import io.github.mazilin.nautile.domain.usecase.TaskTagStatistics
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AiHarnessMigrationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @get:Rule
    val helper = MigrationTestHelper(
        instrumentation,
        NautileDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory(),
    )

    @Test
    fun v8UpgradePreservesConversationAndProjectAndPersistsRuleAndReceiptsAcrossReopen() = runBlocking {
        val name = "ai-harness-v8-upgrade.db"
        context.deleteDatabase(name)
        try {
            helper.createDatabase(name, 8).use { v8 ->
                v8.execSQL("INSERT INTO ai_sessions (id, created_at, updated_at) VALUES (9, 10, 20)")
                v8.execSQL(
                    "INSERT INTO ai_messages (id, session_id, role, content, status, created_at) VALUES " +
                        "(20, 9, 'USER', '历史问题', 'COMPLETE', 10), " +
                        "(21, 9, 'ASSISTANT', '历史回答', 'COMPLETE', 20)",
                )
                v8.execSQL(
                    "INSERT INTO projects (id, name, status, created_at, updated_at, priority, due_date) " +
                        "VALUES (5, '已有项目', 'ACTIVE', 10, 20, 'HIGH', '2026-12-01')",
                )
            }
            helper.runMigrationsAndValidate(name, 9, true, MIGRATION_8_9).close()
            val plan = AiWritePlanEntity(21, "{\"operations\":[]}")
            val saved = AiWriteReceiptEntity("21:0", 21, 0, true, "已保存")
            val failed = AiWriteReceiptEntity("21:1", 21, 1, false, "已变化")
            val exempt = AiWriteExemptionEntity("TASK", "CREATE")
            withDatabase(name) { db ->
                val sql = db.openHelper.writableDatabase
                assertEquals(11, sql.version)
                sql.query("SELECT content, model_context FROM ai_messages ORDER BY id").use { rows ->
                    assertEquals(2, rows.count)
                    assertTrue(rows.moveToNext())
                    assertEquals("历史问题", rows.getString(0))
                    assertTrue(rows.moveToNext())
                    assertEquals("历史回答", rows.getString(0))
                    assertEquals(1, rows.getInt(1))
                }
                sql.query("SELECT name, priority, due_date FROM projects WHERE id = 5").use { rows ->
                    assertTrue(rows.moveToFirst())
                    assertEquals(listOf("已有项目", "HIGH", "2026-12-01"), (0..2).map(rows::getString))
                }
                val dao = db.aiBusinessDao()
                assertTrue(dao.hasAssistantMessage(21))
                assertFalse(dao.hasAssistantMessage(20))
                assertNull(dao.plan(21))
                assertTrue(dao.exemptions().isEmpty())
                dao.insertPlan(plan)
                dao.insertReceipt(failed)
                dao.insertReceipt(saved)
                dao.exempt(listOf(exempt))
                assertTrue(db.aiMemoryDao().list().isEmpty())
                db.aiMemoryDao().insert(AiMemoryEntity(text = "已确认偏好"))
                sql.execSQL("UPDATE ai_messages SET model_context = 0 WHERE id = 21")
            }
            withDatabase(name) { db ->
                val dao = db.aiBusinessDao()
                assertEquals(plan, dao.plan(21))
                assertEquals(listOf(saved, failed), dao.receipts(21))
                assertEquals("已确认偏好", db.aiMemoryDao().list().single().text)
                db.openHelper.writableDatabase.query("SELECT model_context FROM ai_messages WHERE id = 21").use { rows ->
                    assertTrue(rows.moveToFirst())
                    assertEquals(0, rows.getInt(0))
                }
                assertEquals(listOf(exempt), dao.exemptions())
                db.openHelper.writableDatabase.execSQL("DELETE FROM ai_messages WHERE id = 21")
                assertNull(dao.plan(21))
                assertTrue(dao.receipts(21).isEmpty())
                assertEquals(listOf(exempt), dao.exemptions())
                dao.revoke("TASK", "CREATE")
                assertTrue(dao.exemptions().isEmpty())
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun v10ToV11PreservesRelatedRowsAndCascadesOnlyTheDeletedMessageArtifacts() = runBlocking {
        val name = "ai-artifacts-v10-upgrade.db"
        context.deleteDatabase(name)
        try {
            helper.createDatabase(name, 10).use { db ->
                db.execSQL("INSERT INTO ai_sessions VALUES (9, 10, 20)")
                db.execSQL("INSERT INTO ai_messages (id, session_id, role, content, status, created_at, model_context) VALUES " +
                    "(20, 9, 'USER', '旧问题', 'COMPLETE', 10, 1), (21, 9, 'ASSISTANT', '旧回答', 'COMPLETE', 20, 0)")
                db.execSQL("INSERT INTO ai_write_plans VALUES (21, '旧计划')")
                db.execSQL("INSERT INTO ai_write_receipts VALUES ('21:0', 21, 0, 1, '旧回执')")
                db.execSQL("INSERT INTO ai_write_exemptions VALUES ('TASK', 'CREATE')")
                db.execSQL("INSERT INTO ai_memories VALUES (2, '旧记忆')")
                db.execSQL("INSERT INTO tasks (id, title, position, priority, created_at, updated_at) VALUES (3, '旧待办', 'INBOX', 'NONE', 10, 20)")
                db.execSQL("INSERT INTO task_tags VALUES (4, '旧标签', 10, 20)")
                db.execSQL("INSERT INTO task_tag_links VALUES (3, 4)")
                db.execSQL("INSERT INTO schedule_events (id, title, start_at, end_at, source, created_at, updated_at) " +
                    "VALUES (5, '旧日程', 1000, 2000, 'MANUAL', 10, 20)")
            }
            helper.runMigrationsAndValidate(name, 11, true, MIGRATION_10_11).close()
            withDatabase(name) { room ->
                val sql = room.openHelper.writableDatabase
                val repository = RoomAiConversationRepository(room)
                val messages = repository.observeMessages().first()
                assertEquals(listOf("旧问题", "旧回答"), messages.map { it.content })
                assertEquals(listOf(true, false), messages.map { it.modelContext })
                assertTrue(messages.all { it.resultCard == null })
                assertNull(repository.activeArtifacts(messages.first().sessionId).scheduleDraft)
                assertEquals(AiWritePlanEntity(21, "旧计划"), room.aiBusinessDao().plan(21))
                assertEquals(listOf(AiWriteReceiptEntity("21:0", 21, 0, true, "旧回执")), room.aiBusinessDao().receipts(21))
                assertEquals(listOf(AiWriteExemptionEntity("TASK", "CREATE")), room.aiBusinessDao().exemptions())
                assertEquals("旧记忆", room.aiMemoryDao().list().single().text)
                assertEquals("旧日程", room.scheduleDao().get(5)?.title)
                sql.query("SELECT t.title, g.name FROM task_tag_links l JOIN tasks t ON t.id=l.task_id JOIN task_tags g ON g.id=l.tag_id").use {
                    assertEquals(1, it.count)
                    assertTrue(it.moveToFirst())
                    assertEquals(listOf("旧待办", "旧标签"), listOf(it.getString(0), it.getString(1)))
                }
                val newTurn = repository.beginTurn("迁移后问题", Instant.parse("2026-11-29T09:00:00Z"))
                val newId = newTurn.assistantMessageId.value
                sql.execSQL("INSERT INTO ai_message_artifacts (assistant_message_id, clear_card, clear_draft) VALUES (21, 1, 0), (?, 0, 1)", arrayOf(newId))
                sql.execSQL("DELETE FROM ai_messages WHERE id = 21")
                sql.query("SELECT assistant_message_id, clear_card, clear_draft FROM ai_message_artifacts").use {
                    assertEquals(1, it.count)
                    assertTrue(it.moveToFirst())
                    assertEquals(newId, it.getLong(0))
                    assertEquals(0, it.getInt(1))
                    assertEquals(1, it.getInt(2))
                }
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun handoffAndConcurrentReplayCommitExactlyOneBusinessRowAndDurableReceipt() = runBlocking {
        val name = "ai-harness-receipt-replay.db"
        val title = "离线回执测试待办"
        val now = Instant.parse("2026-11-29T09:00:00Z")
        val clock = object : Clock { override fun now() = now }
        context.deleteDatabase(name)
        try {
            val (confirmedPlan, savedReceipt) = withDatabase(name) { db ->
                val history = RoomAiConversationRepository(db)
                val ids = history.beginTurn("新建$title", now)
                val toolContext = AiToolContext(ids.assistantMessageId, "新建$title", now, ZoneOffset.UTC)
                val local = RoomAiBusinessPort(db, clock)
                val deleteWithoutReference = local.invoke(AiToolCall("forged", "delete_task", """{"ref":"1"}"""), toolContext)
                assertTrue(deleteWithoutReference is AiToolAnswer.Clarification)
                val proposed = local.invoke(AiToolCall("create", "create_task", """{"title":"$title"}"""), toolContext)
                assertTrue(proposed is AiToolAnswer.Proposed)
                val plan = (proposed as AiToolAnswer.Proposed).plan
                assertFalse(local.execute(plan, 0).saved)
                assertTrue(db.taskDao().observeAll().first().filter { it.title == title }.isEmpty())
                assertTrue(local.recover(plan.requestId).isEmpty())

                local.savePlan(plan)
                val first = async { local.execute(plan, 0) }
                val replay = async { local.execute(plan, 0) }
                val receipt = first.await()
                assertTrue(receipt.saved)
                assertEquals(receipt, replay.await())
                assertEquals(title, db.taskDao().observeAll().first().filter { it.title == title }.single().title)
                assertEquals(listOf(receipt), local.recover(plan.requestId))
                plan to receipt
            }
            withDatabase(name) { db ->
                val local = RoomAiBusinessPort(db, clock)
                assertEquals(listOf(savedReceipt), local.recover(confirmedPlan.requestId))
                assertEquals(savedReceipt, local.execute(confirmedPlan, 0))
                assertEquals(title, db.taskDao().observeAll().first().filter { it.title == title }.single().title)
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun structuredScheduleAndLocalStatisticsReadTheExpectedRoomRows() = runBlocking {
        val name = "ai-harness-grounded-tools.db"
        val now = Instant.parse("2026-11-29T16:00:00Z")
        val clock = object : Clock { override fun now() = now }
        context.deleteDatabase(name)
        try {
            withDatabase(name) { db ->
                val sql = db.openHelper.writableDatabase
                sql.execSQL("INSERT INTO schedule_tags (id, name, system_key, sort_order, created_at, updated_at) VALUES (5, '课程表', 'COURSE', 0, 0, 0)")
                sql.execSQL("INSERT INTO schedule_events (title, note, start_at, end_at, source, tag_id, created_at, updated_at) VALUES (?, ?, ?, ?, 'IMPORTED', 5, 0, 0)",
                    arrayOf<Any>("课程标题夹具", "不应进入空档结果", Instant.parse("2026-11-30T14:00:00Z").toEpochMilli(), Instant.parse("2026-11-30T15:00:00Z").toEpochMilli()))
                sql.execSQL("INSERT INTO time_categories (id, name, sort_order, created_at, updated_at) VALUES (6, '学习', 0, 0, 0)")
                sql.execSQL("INSERT INTO time_logs (category_id, start_at, end_at, created_at, updated_at) VALUES (6, ?, ?, 0, 0)",
                    arrayOf(Instant.parse("2026-11-29T09:00:00Z").toEpochMilli(), Instant.parse("2026-11-29T09:30:00Z").toEpochMilli()))
                sql.execSQL("INSERT INTO tasks (title, position, priority, closed_outcome, closed_on, created_at, updated_at) VALUES ('已完成样本', 'INBOX', 'NONE', 'COMPLETED', '2026-11-29', 0, 0), ('已放弃样本', 'INBOX', 'NONE', 'ABANDONED', '2026-11-29', 0, 0), ('窗口外样本', 'INBOX', 'NONE', 'COMPLETED', '2026-11-10', 0, 0)")

                val local = RoomAiBusinessPort(db, clock)
                suspend fun invoke(prompt: String, tool: String, args: String): AiToolAnswer {
                    val ids = RoomAiConversationRepository(db).beginTurn(prompt, now)
                    return local.invoke(AiToolCall("fixture", tool, args), AiToolContext(ids.assistantMessageId, prompt, now, ZoneOffset.UTC))
                }
                val exactPrompt = "明天 8:00—8:30 概率论刷题"
                val exactArgs = """{"title":"概率论刷题","start_date":"2026-11-30","start_time":"08:00","end_time":"08:30"}"""
                val exact = (invoke(exactPrompt, "create_schedule", exactArgs) as AiToolAnswer.Proposed).plan
                assertFalse(exact.requiresExplicitConfirmation)
                local.savePlan(exact)
                assertTrue(local.execute(exact, 0).saved)
                val selection = """{"title":"自由时段","start_date":"2026-11-30","start_time":"09:00","duration_minutes":30,"needs_time_selection":true}"""
                val selected = (invoke("structured", "create_schedule", selection) as AiToolAnswer.Proposed).plan
                assertTrue(selected.requiresExplicitConfirmation)
                assertNull(selected.operations.single().preview.conflict)
                assertTrue(invoke("structured", "create_schedule", selection.replace("true", "\"true\"")) is AiToolAnswer.Clarification)
                assertTrue((invoke(exactPrompt, "create_schedule", exactArgs) as AiToolAnswer.Proposed).plan.requiresExplicitConfirmation)

                val free = JSONObject((invoke("明天下午哪里有空档？", "query_free_slots", """{"period":"tomorrow","time_window":"afternoon"}""") as AiToolAnswer.Data).json)
                assertEquals("12:00", free.getString("daily_start"))
                assertEquals("18:00", free.getString("daily_end"))
                val slots = free.getJSONArray("slots")
                assertEquals(2, slots.length())
                assertEquals(listOf(120, 180), (0..1).map { slots.getJSONObject(it).getInt("minutes") })
                assertFalse(free.toString().contains("课程标题夹具"))
                assertFalse(free.toString().contains("不应进入空档结果"))
                sql.query("SELECT event.title, tag.system_key, event.start_at, event.end_at FROM schedule_events event LEFT JOIN schedule_tags tag ON event.tag_id = tag.id ORDER BY event.start_at").use { rows ->
                    assertEquals(2, rows.count)
                    assertTrue(rows.moveToNext())
                    assertEquals("概率论刷题", rows.getString(0))
                    assertEquals(Instant.parse("2026-11-30T08:00:00Z").toEpochMilli(), rows.getLong(2))
                    assertEquals(Instant.parse("2026-11-30T08:30:00Z").toEpochMilli(), rows.getLong(3))
                    assertTrue(rows.moveToNext())
                    assertEquals("COURSE", rows.getString(1))
                }

                val stats = JSONObject((invoke("统计过去一周的日志和待办", "query_log_stats", "{}") as AiToolAnswer.Data).json)
                assertEquals(1800, stats.getInt("accumulated_seconds"))
                assertEquals(1, stats.getInt("completed_count"))
                assertEquals(1, stats.getInt("abandoned_count"))
                val category = stats.getJSONArray("categories").getJSONObject(0)
                assertEquals("学习", category.getString("category"))
                assertEquals(1, category.getInt("count"))
                assertEquals(1800, category.getInt("seconds"))
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun structuredBatchReconcilesApprovedScheduleWritesAcrossReopenAndRejectsExternalDrift() = runBlocking {
        val name = "ai-harness-structured-batch.db"
        val now = Instant.parse("2026-11-29T09:00:00Z")
        val clock = Clock { now }
        context.deleteDatabase(name)
        try {
            val plan = withDatabase(name) { db ->
                val port = RoomAiBusinessPort(db, clock)
                val request = RoomAiConversationRepository(db).beginTurn("structured", now)
                val toolContext = AiToolContext(request.assistantMessageId, "structured", now, ZoneOffset.UTC)
                suspend fun invoke(tool: String, args: String) = port.invoke(AiToolCall("fixture", tool, args), toolContext)
                val seed = (invoke("create_schedule", """{"title":"原日程","start_date":"2026-11-30","start_time":"07:00","duration_minutes":30}""") as AiToolAnswer.Proposed).plan
                port.savePlan(seed)
                assertTrue(port.execute(seed, 0).saved)

                val batchRequest = RoomAiConversationRepository(db).beginTurn("structured", now)
                val query = invoke("query_schedules", """{"keyword":"原日程"}""") as AiToolAnswer.Data
                val ref = JSONObject(query.json).getJSONArray("matches").getJSONObject(0).getString("ref")
                val batchContext = AiToolContext(batchRequest.assistantMessageId, "structured", now, ZoneOffset.UTC, query.resultCard)
                suspend fun call(tool: String, args: String) = port.invoke(AiToolCall("fixture", tool, args), batchContext)
                assertTrue(call("update_schedule", """{"ref":"forged","target_ordinal":1,"title":"不允许"}""") is AiToolAnswer.Clarification)
                assertTrue(call("update_schedule", """{"ref":"$ref","title":"可用引用"}""") is AiToolAnswer.Proposed)
                val changes = listOf(
                    "update_schedule" to """{"ref":"$ref","target_ordinal":1,"start_time":"08:00","duration_minutes":60}""",
                    "create_schedule" to """{"title":"重叠日程","start_date":"2026-11-30","start_time":"08:30","duration_minutes":"45"}""",
                    "create_schedule" to """{"title":"稍后日程","start_date":"2026-11-30","start_time":"09:10","duration_minutes":30}""",
                )
                val operations = changes.map { (tool, args) -> (call(tool, args) as AiToolAnswer.Proposed).plan.operations.single() }
                assertTrue(operations.none { it.requiresExplicitConfirmation })
                val prepared = port.prepareBatch(AiWritePlan(batchRequest.assistantMessageId, operations))
                assertTrue(prepared.operations.all { it.requiresExplicitConfirmation && it.preview.conflict != null })
                port.savePlan(prepared)
                assertTrue(port.execute(prepared, 0).saved)
                val stale = call("update_schedule", """{"ref":"$ref","title":"过期引用"}""") as AiToolAnswer.Clarification
                assertTrue(stale.invalidatesDraft)
                prepared
            }
            withDatabase(name) { db ->
                val port = RoomAiBusinessPort(db, clock)
                val receipt = port.execute(plan, 1)
                assertTrue(receipt.message, receipt.saved)
                assertEquals(receipt, port.execute(plan, 1))
                db.openHelper.writableDatabase.execSQL("UPDATE schedule_events SET title = '外部编辑' WHERE title = '重叠日程'")
                assertFalse(port.execute(plan, 2).saved)
                assertEquals(listOf(true, true, false), port.recover(plan.requestId).map { it.saved })
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun logStatisticsDefaultsToSevenLocalDays() = runBlocking {
        withStatisticsFixture { invoke, _ ->
            val prompt = "统计过去一周的日志和待办标签。"
            val args = "{}"
            assertLogStatistics(invoke("query_log_stats", prompt, args), "2026-11-23", "2026-11-29", 7, "本周内")
        }
    }

    @Test
    fun taskTagStatisticsDefaultsToSevenLocalDays() = runBlocking {
        withStatisticsFixture { invoke, _ ->
            val prompt = "统计过去一周的日志和待办标签。"
            val args = "{}"
            assertTagStatistics(invoke("query_task_tag_stats", prompt, args), "2026-11-23", "2026-11-29", 7, "本周内")
        }
    }

    @Test
    fun explicitUserDatesCanSelectRowsOutsideTheDefaultWeekForBothStatisticsTools() = runBlocking {
        withStatisticsFixture { invoke, _ ->
            val prompt = "统计 2026-11-21 到 2026-11-22 的日志和待办标签。"
            val args = """{"start_date":"2026-11-21","end_date":"2026-11-22"}"""
            assertLogStatistics(invoke("query_log_stats", prompt, args), "2026-11-21", "2026-11-22", 2, "本周外")
            assertTagStatistics(invoke("query_task_tag_stats", prompt, args), "2026-11-21", "2026-11-22", 2, "本周外")
        }
    }

    @Test
    fun statisticsToolsRejectPartialReversedFutureAndOversizedRanges() = runBlocking {
        withStatisticsFixture { invoke, _ ->
            val invalidRanges = listOf(
                """{"start_date":"2026-11-21"}""",
                """{"start_date":"2026-11-29","end_date":"2026-11-21"}""",
                """{"start_date":"2026-11-21","end_date":"2026-11-30"}""",
                """{"start_date":"2025-11-28","end_date":"2026-11-29"}""",
            )
            for (tool in listOf("query_log_stats", "query_task_tag_stats")) {
                for (range in invalidRanges) assertTrue("$tool $range", invoke(tool, "structured", range) is AiToolAnswer.Clarification)
            }
        }
    }

    @Test
    fun taskTagToolIsAlwaysOfferedAndUsesTheDefaultSevenDayWindow() = runBlocking {
        withStatisticsFixture { invoke, toolNamesFor ->
            val tagTool = "query_task_tag_stats"
            val logTools = toolNamesFor("统计过去一周的日志。")
            assertTrue("日志统计工具应仍可用", "query_log_stats" in logTools)
            assertTrue("标签统计工具应常驻", tagTool in logTools)
            assertTrue(tagTool in toolNamesFor("什么是待办标签？"))

            val prompt = "看看我最近主要在忙什么。"
            assertTrue(tagTool in toolNamesFor(prompt))
            assertTagStatistics(invoke(tagTool, prompt, "{}"), "2026-11-23", "2026-11-29", 7, "本周内")
        }
    }

    @Test
    fun taskTagStatisticsBoundsBothGroupsWithoutReducingTheirDenominators() = runBlocking {
        withStatisticsFixture(seedManyTags = true) { invoke, _ ->
            val answer = invoke("query_task_tag_stats", "看看我最近主要在忙什么。", "{}")
            assertTrue("待办标签统计应返回数据，实际为 $answer", answer is AiToolAnswer.Data)
            val stats = JSONObject((answer as AiToolAnswer.Data).json)
            assertEquals("2026-11-29", stats.getString("open_as_of"))
            assertEquals("2026-11-23", stats.getString("closed_start"))
            assertEquals("2026-11-29", stats.getString("closed_end"))
            for ((group, denominator) in listOf("open" to 1, "closed" to 7)) {
                val result = stats.getJSONObject(group)
                assertEquals(group, denominator, result.getInt("denominator"))
                assertTrue(group, result.getBoolean("tags_truncated"))
                val tags = result.getJSONArray("tags")
                assertEquals(group, 30, tags.length())
                val labels = (0 until tags.length()).map { tags.getJSONObject(it).getString("label") }
                assertTrue(group, labels.all { it.length <= 100 })
                assertTrue(group, labels.any { it.length == 100 })
                assertFalse(group, "本周外" in labels)
            }
        }
    }

    private suspend fun withStatisticsFixture(
        seedManyTags: Boolean = false,
        verify: suspend (
            invoke: suspend (tool: String, prompt: String, args: String) -> AiToolAnswer,
            toolNamesFor: suspend (prompt: String) -> Set<String>,
        ) -> Unit,
    ) {
        // 上海已进入 11 月 29 日，UTC 仍是 11 月 28 日。
        val now = Instant.parse("2026-11-28T17:00:00Z")
        val zone = ZoneId.of("Asia/Shanghai")
        val clock = Clock { now }
        val db = Room.inMemoryDatabaseBuilder(context, NautileDatabase::class.java).build()
        try {
            val sql = db.openHelper.writableDatabase
            val taskTags = RoomTaskTagRepository(db.taskTagDao(), clock)
            sql.execSQL("INSERT INTO task_tags (id, name, created_at, updated_at) VALUES (1, '本周内', 0, 0), (2, '本周外', 0, 0)")
            sql.execSQL("INSERT INTO time_categories (id, name, sort_order, created_at, updated_at) VALUES (1, '本周内', 0, 0, 0), (2, '本周外', 1, 0, 0)")
            for (day in 21..29) {
                val date = LocalDate.of(2026, 11, day)
                val insideWeek = day >= 23
                val start = date.atStartOfDay(zone).toInstant().plusSeconds(600)
                sql.execSQL(
                    "INSERT INTO time_logs (category_id, start_at, end_at, created_at, updated_at) VALUES (?, ?, ?, 0, 0)",
                    arrayOf(if (insideWeek) 1 else 2, start.toEpochMilli(), start.plusSeconds(600).toEpochMilli()),
                )
                sql.execSQL(
                    "INSERT INTO tasks (id, title, position, priority, closed_outcome, closed_on, created_at, updated_at) " +
                        "VALUES (?, ?, 'INBOX', 'NONE', 'COMPLETED', ?, 0, 0)",
                    arrayOf<Any>(day, "结项夹具 $date", date.toString()),
                )
                sql.execSQL(
                    "INSERT INTO task_tag_links (task_id, tag_id) VALUES (?, ?)",
                    arrayOf(day, if (insideWeek) 1 else 2),
                )
            }

            if (seedManyTags) {
                sql.execSQL(
                    "INSERT INTO tasks (id, title, position, priority, created_at, updated_at) " +
                        "VALUES (100, '未结项夹具', 'INBOX', 'NONE', 0, 0)",
                )
                for (tag in 3..33) {
                    sql.execSQL(
                        "INSERT INTO task_tags (id, name, created_at, updated_at) VALUES (?, ?, 0, 0)",
                        arrayOf<Any>(tag, "长标签 $tag ${"甲".repeat(110)}"),
                    )
                    sql.execSQL(
                        "INSERT INTO task_tag_links (task_id, tag_id) VALUES (100, ?), (29, ?)",
                        arrayOf(tag, tag),
                    )
                }
            }

            val tools = AiTagStatisticsPort(RoomAiBusinessPort(db, clock), TaskTagStatistics(taskTags, clock, zone))
            val conversations = RoomAiConversationRepository(db)
            suspend fun turnContext(prompt: String): AiToolContext {
                val turn = conversations.beginTurn(prompt, now)
                return AiToolContext(turn.assistantMessageId, prompt, now, zone)
            }
            verify(
                { tool, prompt, args -> tools.invoke(AiToolCall("stats-fixture", tool, args), turnContext(prompt)) },
                { prompt -> tools.toolsFor(turnContext(prompt)).map { it.name }.toSet() },
            )
        } finally {
            db.close()
        }
    }

    private fun assertLogStatistics(answer: AiToolAnswer, start: String, end: String, count: Int, label: String) {
        assertTrue("日志统计应返回数据，实际为 $answer", answer is AiToolAnswer.Data)
        val stats = JSONObject((answer as AiToolAnswer.Data).json)
        assertEquals(start, stats.getString("start_date"))
        assertEquals(end, stats.getString("end_date"))
        assertEquals(count * 600, stats.getInt("accumulated_seconds"))
        assertEquals(count, stats.getInt("completed_count"))
        val categories = stats.getJSONArray("categories")
        assertEquals(1, categories.length())
        assertEquals(label, categories.getJSONObject(0).getString("category"))
        assertEquals(count, categories.getJSONObject(0).getInt("count"))
    }

    private fun assertTagStatistics(answer: AiToolAnswer, start: String, end: String, count: Int, label: String) {
        assertTrue("待办标签统计应返回数据，实际为 $answer", answer is AiToolAnswer.Data)
        val stats = JSONObject((answer as AiToolAnswer.Data).json)
        assertEquals(start, stats.getString("closed_start"))
        assertEquals(end, stats.getString("closed_end"))
        val closed = stats.getJSONObject("closed")
        assertEquals(count, closed.getInt("denominator"))
        assertEquals(0, closed.getInt("untagged_tasks"))
        val tags = closed.getJSONArray("tags")
        assertEquals(1, tags.length())
        assertEquals(label, tags.getJSONObject(0).getString("label"))
        assertEquals(count, tags.getJSONObject(0).getInt("tasks"))
    }

    private suspend fun <T> withDatabase(name: String, block: suspend (NautileDatabase) -> T): T {
        val db = Room.databaseBuilder(context, NautileDatabase::class.java, name)
            .addMigrations(MIGRATION_8_9, MIGRATION_9_10_TASK_TAGS, MIGRATION_10_11)
            .build()
        try {
            return block(db)
        } finally {
            db.close()
        }
    }
}
