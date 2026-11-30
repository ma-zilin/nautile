package io.github.mazilin.nautile.data.db

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.mazilin.nautile.data.repository.RoomProjectRepository
import io.github.mazilin.nautile.data.repository.RoomTaskRepository
import io.github.mazilin.nautile.domain.model.Priority
import io.github.mazilin.nautile.domain.model.ProjectId
import io.github.mazilin.nautile.domain.usecase.ProjectCommands
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

@RunWith(AndroidJUnit4::class)
class ProjectMetadataUpgradeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val name = "project-metadata-7-to-8.db"

    @get:Rule
    val helper = MigrationTestHelper(instrumentation, NautileDatabase::class.java, emptyList(), FrameworkSQLiteOpenHelperFactory())

    @Test
    fun v7ToV8PreservesAllLegacyRowsAndPersistsOptionalProjectFields() = runBlocking<Unit> {
        context.deleteDatabase(name)
        try {
            val fixtures = mapOf(
                "projects" to "INSERT INTO projects VALUES (17, '旧项目', 'ACTIVE', 100, 200)",
                "tasks" to "INSERT INTO tasks (id,title,detail,project_id,position,priority,created_at,updated_at) VALUES (23,'旧待办','旧正文',17,'NEXT_ACTION','LOW',101,202)",
                "schedule_tags" to "INSERT INTO schedule_tags VALUES (11,'课程表','COURSE',0,100,200)",
                "schedule_series" to "INSERT INTO schedule_series VALUES (12,'FREQ=WEEKLY','2026-11-29',NULL,100,200)",
                "schedule_events" to "INSERT INTO schedule_events VALUES (13,'旧日程',NULL,100,200,'MANUAL',11,12,100,100,200,2)",
                "schedule_exceptions" to "INSERT INTO schedule_exceptions VALUES (14,12,100,'CANCELLED',NULL,100,200)",
                "time_categories" to "INSERT INTO time_categories VALUES (15,'旧分类',NULL,0,100,200)",
                "time_logs" to "INSERT INTO time_logs VALUES (16,15,100,200,100,200,3)",
                "ai_sessions" to "INSERT INTO ai_sessions VALUES (18,100,200)",
                "ai_messages" to "INSERT INTO ai_messages VALUES (19,18,'USER','旧消息','COMPLETED',NULL,100)",
            )
            val legacy = helper.createDatabase(name, 7).use { db ->
                fixtures.values.forEach { db.execSQL(it) }
                fixtures.keys.associateWith { table ->
                    val columns = db.rows("PRAGMA table_info(`$table`)").map { it[1]!! }
                    columns to db.tableRows(table, columns)
                }
            }
            helper.runMigrationsAndValidate(name, 8, true, MIGRATION_7_8).use { db ->
                legacy.forEach { (table, data) ->
                    assertEquals(table, data.second, db.tableRows(table, data.first))
                    val actual = db.rows("PRAGMA table_info(`$table`)").map { it[1]!! }
                    assertEquals(table, data.first + if (table == "projects") listOf("priority", "due_date", "due_time") else emptyList(), actual)
                }
                assertEquals(listOf(listOf("NONE", null, null)), db.rows("SELECT priority,due_date,due_time FROM projects WHERE id=17"))
                assertEquals(listOf(listOf("ok")), db.rows("PRAGMA quick_check"))
                assertTrue(db.rows("PRAGMA foreign_key_check").isEmpty())
            }
            val id = ProjectId(17)
            val date = LocalDate.of(2026, 12, 1)
            val time = LocalTime.of(8, 45)
            withRoom { db ->
                val repo = RoomProjectRepository(db)
                val commands = ProjectCommands(repo, RoomTaskRepository(db), { Instant.ofEpochMilli(900) })
                commands.updatePriority(id, Priority.HIGH)
                commands.updateDueDateTime(id, date, time)
            }
            withRoom { db ->
                val repo = RoomProjectRepository(db)
                val saved = requireNotNull(repo.get(id))
                assertEquals("旧项目", saved.name)
                assertEquals(Priority.HIGH, saved.priority)
                assertEquals(date, saved.dueDate)
                assertEquals(time, saved.dueTime)
                val commands = ProjectCommands(repo, RoomTaskRepository(db), { Instant.ofEpochMilli(1000) })
                commands.updateDueDateTime(id, date, null)
                assertEquals(date, repo.get(id)?.dueDate)
                assertNull(repo.get(id)?.dueTime)
                commands.updateDueDateTime(id, null, time)
                assertNull(repo.get(id)?.dueDate)
                assertNull(repo.get(id)?.dueTime)
            }
            withRoom { db ->
                val saved = requireNotNull(RoomProjectRepository(db).get(id))
                assertEquals(Priority.HIGH, saved.priority)
                assertNull(saved.dueDate)
                assertNull(saved.dueTime)
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    private suspend fun withRoom(block: suspend (NautileDatabase) -> Unit) {
        val db = Room.databaseBuilder(context, NautileDatabase::class.java, name)
            .addMigrations(MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10_TASK_TAGS, MIGRATION_10_11)
            .build()
        try {
            block(db)
        } finally {
            db.close()
        }
    }

    private fun SupportSQLiteDatabase.tableRows(table: String, columns: List<String>) =
        rows("SELECT ${columns.joinToString(",") { "`$it`" }} FROM `$table` ORDER BY id")

    private fun SupportSQLiteDatabase.rows(sql: String): List<List<String?>> = query(sql).use { cursor ->
        buildList {
            while (cursor.moveToNext()) add(List(cursor.columnCount) { if (cursor.isNull(it)) null else cursor.getString(it) })
        }
    }
}
