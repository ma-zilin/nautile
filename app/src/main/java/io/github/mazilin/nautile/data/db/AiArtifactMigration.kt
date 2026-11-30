package io.github.mazilin.nautile.data.db

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

val MIGRATION_10_11 = object : Migration(10, 11) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS `ai_message_artifacts` (
                `assistant_message_id` INTEGER NOT NULL, `result_card` TEXT, `schedule_draft` TEXT,
                `clear_card` INTEGER NOT NULL, `clear_draft` INTEGER NOT NULL,
                PRIMARY KEY(`assistant_message_id`),
                FOREIGN KEY(`assistant_message_id`) REFERENCES `ai_messages`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
            )""".trimIndent(),
        )
    }
}
