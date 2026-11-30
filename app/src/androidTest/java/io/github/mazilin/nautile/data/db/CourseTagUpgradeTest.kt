package io.github.mazilin.nautile.data.db

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CourseTagUpgradeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @get:Rule
    val helper = MigrationTestHelper(
        instrumentation,
        NautileDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory(),
    )

    @Test fun missingCourseOnV4_isSeeded() = verifyUpgrade(4, false)
    @Test fun missingCourseOnV5_isSeeded() = verifyUpgrade(5, false)
    @Test fun missingCourseOnV6_isSeeded() = verifyUpgrade(6, false)
    @Test fun existingCourseOnV6_preservesFieldsAndEventAssociation() = verifyUpgrade(6, true)

    @Test
    fun freshDatabase_seedsSingleCourseTag() {
        val room = Room.inMemoryDatabaseBuilder(instrumentation.targetContext, NautileDatabase::class.java)
            .addCallback(COURSE_TAG_CREATE_CALLBACK)
            .allowMainThreadQueries()
            .build()
        try {
            val db = room.openHelper.writableDatabase
            assertEquals(11, db.version)
            assertEquals(listOf("课程表"), db.rows("SELECT name FROM schedule_tags WHERE system_key = 'COURSE'"))
        } finally {
            room.close()
        }
    }

    private fun verifyUpgrade(from: Int, hasCourse: Boolean) {
        val name = "course-gate-$from-$hasCourse.db"
        val ctx = instrumentation.targetContext
        ctx.deleteDatabase(name)
        try {
            helper.createDatabase(name, from).use { db ->
                db.execSQL("INSERT INTO schedule_tags (id, name, sort_order, created_at, updated_at) VALUES (1, '自定义', 3, 10, 20)")
                if (hasCourse) {
                    db.execSQL("INSERT INTO schedule_tags VALUES (88, '旧课程表', 'COURSE', 4, 30, 40)")
                }
                db.execSQL(
                    "INSERT INTO schedule_events (id, title, note, start_at, end_at, source, tag_id, created_at, updated_at) " +
                        "VALUES (12, '旧日程', '备注', 1000, 2000, 'MANUAL', ${if (hasCourse) 88 else 1}, 10, 20)",
                )
            }
            helper.runMigrationsAndValidate(
                name, 7, true, MIGRATION_4_5, MIGRATION_4_6, MIGRATION_5_6, MIGRATION_6_7,
            ).use { db ->
                val courses = db.rows("SELECT id, name, sort_order, created_at, updated_at FROM schedule_tags WHERE system_key = 'COURSE'")
                assertEquals("系统标签恰好一条", 1, courses.size)
                if (hasCourse) {
                    assertEquals("88|旧课程表|4|30|40", courses.single())
                } else {
                    assertTrue("自动 ID 不得与旧标签冲突", courses.single().substringBefore('|').toLong() > 1)
                    assertEquals("课程表|0|0|0", courses.single().substringAfter('|'))
                }
                assertEquals(listOf("1|自定义|3|10|20"), db.rows("SELECT id, name, sort_order, created_at, updated_at FROM schedule_tags WHERE system_key IS NULL"))
                assertEquals(listOf("12|旧日程|备注|1000|2000|${if (hasCourse) 88 else 1}"), db.rows("SELECT id, title, note, start_at, end_at, tag_id FROM schedule_events"))
                assertEquals(listOf("ok"), db.rows("PRAGMA quick_check"))
                assertTrue(db.rows("PRAGMA foreign_key_check").isEmpty())
            }
        } finally {
            ctx.deleteDatabase(name)
        }
    }

    private fun SupportSQLiteDatabase.rows(sql: String): List<String> = query(sql).use { cursor ->
        buildList {
            while (cursor.moveToNext()) add((0 until cursor.columnCount).joinToString("|") { cursor.getString(it) })
        }
    }
}
