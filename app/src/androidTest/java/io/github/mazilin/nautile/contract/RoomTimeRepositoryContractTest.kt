package io.github.mazilin.nautile.contract

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.mazilin.nautile.data.db.NautileDatabase
import io.github.mazilin.nautile.data.repository.RoomTimeCategoryRepository
import io.github.mazilin.nautile.data.repository.RoomTimeLogRepository
import io.github.mazilin.nautile.domain.repository.TimeCategoryRepository
import io.github.mazilin.nautile.domain.repository.TimeLogRepository
import io.github.mazilin.nautile.domain.model.TimeLog
import io.github.mazilin.nautile.domain.model.TimeLogId
import io.github.mazilin.nautile.domain.repository.StartTimerOutcome
import io.github.mazilin.nautile.verification.LogG4
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.Before
import org.junit.runner.RunWith

/**
 * Room 日志仓库契约实现（R6-G4-V2；AC-L-02、AC-T-21/22）。
 *
 * 与内存替身共享同一组断言；使用内存库，不污染实际数据库。
 * 开始/结束计时的 `withTransaction` 原子性由真实 Room 实现验证。
 */
@RunWith(AndroidJUnit4::class)
class RoomTimeLogRepositoryContractTest : TimeLogRepositoryContract() {

    private lateinit var database: NautileDatabase

    override lateinit var logs: TimeLogRepository

    override lateinit var categories: TimeCategoryRepository

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            NautileDatabase::class.java,
        ).allowMainThreadQueries().build()
        logs = RoomTimeLogRepository(database)
        categories = RoomTimeCategoryRepository(database)
    }

    @Test
    fun batchStartRollsBackAnEarlierInsertAndPreservesAlreadyRunningRows() = runBlocking {
        val existing = LogG4.seedCategory(categories, "运行中")
        val first = LogG4.seedCategory(categories, "第一项")
        val second = LogG4.seedCategory(categories, "第二项")
        val originalStart = Instant.parse("2026-06-01T08:00:00Z")
        val newStart = originalStart.plusSeconds(60)
        val originalId = LogG4.seedLog(logs, existing, originalStart, null)
        val before = logs.observeAllDescending().first()
        val failure = IllegalStateException("第二条草稿故障")
        val batch = linkedSetOf(existing, first, second)
        val draftsPrepared = mutableListOf<Long>()
        val result = runCatching {
            logs.startTimers(batch) { category ->
                draftsPrepared += category.value
                if (category == second) throw failure
                TimeLog(TimeLogId(0), category, newStart, null, newStart, newStart)
            }
        }
        assertSame(failure, result.exceptionOrNull())
        assertEquals(listOf(first.value, second.value), draftsPrepared)
        assertEquals(before, logs.observeAllDescending().first())

        val committed = logs.startTimers(batch) { category ->
            TimeLog(TimeLogId(0), category, newStart, null, newStart, newStart)
        }
        assertEquals(StartTimerOutcome.AlreadyRunning(originalId), committed.first())
        val rows = logs.observeAllDescending().first().associateBy { it.categoryId }
        assertEquals(batch, rows.keys)
        assertEquals(before.single(), rows.getValue(existing))
        assertEquals(listOf(newStart, newStart), listOf(first, second).map { rows.getValue(it).startAt })
    }

    override fun close() {
        database.close()
    }
}

/**
 * Room 分类仓库契约实现（R6-G4-V2；AC-L-10、AC-L-18）。
 *
 * 删除守卫在同一事务内查子级/日志；与内存替身共享同一组断言。
 */
@RunWith(AndroidJUnit4::class)
class RoomTimeCategoryRepositoryContractTest : TimeCategoryRepositoryContract() {

    private lateinit var database: NautileDatabase

    override lateinit var logs: TimeLogRepository

    override lateinit var categories: TimeCategoryRepository

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            NautileDatabase::class.java,
        ).allowMainThreadQueries().build()
        logs = RoomTimeLogRepository(database)
        categories = RoomTimeCategoryRepository(database)
    }

    override fun close() {
        database.close()
    }
}
