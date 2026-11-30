package io.github.mazilin.nautile.data.db

import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase

/** 按系统键补种；保留已有标签及其关联，由 SQLite 分配新标签 ID。 */
internal fun seedCourseTag(db: SupportSQLiteDatabase) {
    db.execSQL(
        """
        INSERT INTO schedule_tags (name, system_key, sort_order, created_at, updated_at)
        SELECT '课程表', 'COURSE', 0, 0, 0
        WHERE NOT EXISTS (SELECT 1 FROM schedule_tags WHERE system_key = 'COURSE')
        """.trimIndent(),
    )
}

internal val COURSE_TAG_CREATE_CALLBACK = object : RoomDatabase.Callback() {
    override fun onCreate(db: SupportSQLiteDatabase) {
        seedCourseTag(db)
    }
}
