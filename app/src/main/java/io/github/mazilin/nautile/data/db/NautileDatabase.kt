package io.github.mazilin.nautile.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import io.github.mazilin.nautile.data.db.dao.AiBusinessDao
import io.github.mazilin.nautile.data.db.dao.AiConversationDao
import io.github.mazilin.nautile.data.db.dao.AiMemoryDao
import io.github.mazilin.nautile.data.db.dao.ProjectDao
import io.github.mazilin.nautile.data.db.dao.ScheduleDao
import io.github.mazilin.nautile.data.db.dao.TaskDao
import io.github.mazilin.nautile.data.db.dao.TaskTagDao
import io.github.mazilin.nautile.data.db.dao.TimeCategoryDao
import io.github.mazilin.nautile.data.db.dao.TimeLogDao
import io.github.mazilin.nautile.data.db.entity.AiMemoryEntity
import io.github.mazilin.nautile.data.db.entity.AiMessageArtifactEntity
import io.github.mazilin.nautile.data.db.entity.AiMessageEntity
import io.github.mazilin.nautile.data.db.entity.AiSessionEntity
import io.github.mazilin.nautile.data.db.entity.AiWriteExemptionEntity
import io.github.mazilin.nautile.data.db.entity.AiWritePlanEntity
import io.github.mazilin.nautile.data.db.entity.AiWriteReceiptEntity
import io.github.mazilin.nautile.data.db.entity.ProjectEntity
import io.github.mazilin.nautile.data.db.entity.ScheduleEventEntity
import io.github.mazilin.nautile.data.db.entity.ScheduleExceptionEntity
import io.github.mazilin.nautile.data.db.entity.ScheduleSeriesEntity
import io.github.mazilin.nautile.data.db.entity.ScheduleTagEntity
import io.github.mazilin.nautile.data.db.entity.TaskEntity
import io.github.mazilin.nautile.data.db.entity.TaskTagEntity
import io.github.mazilin.nautile.data.db.entity.TaskTagLinkEntity
import io.github.mazilin.nautile.data.db.entity.TimeCategoryEntity
import io.github.mazilin.nautile.data.db.entity.TimeLogEntity

/**
 * Nautile 数据库（v11）。v11 增加 AI 消息附件。
 *
 * v4 保留既有 tasks/projects 并建齐 6 张日程/日志表；
 * v5 为 `schedule_events` 与 `time_logs` 各增量增加可空色槽列 `color_index`。
 * v6 增加 AI 会话和消息表；v7 补齐系统“课程表”标签。v9 增加 AI 确认计划、回执和权限。schema 导出到 `app/schemas`，
 * 不关闭导出、不使用 destructive fallback。
 */
@Database(
    entities = [
        TaskEntity::class,
        ProjectEntity::class,
        ScheduleSeriesEntity::class,
        ScheduleEventEntity::class,
        ScheduleExceptionEntity::class,
        ScheduleTagEntity::class,
        TimeCategoryEntity::class,
        TimeLogEntity::class,
        AiSessionEntity::class,
        AiMessageEntity::class,
        AiMessageArtifactEntity::class,
        AiWritePlanEntity::class,
        AiWriteReceiptEntity::class,
        AiWriteExemptionEntity::class,
        AiMemoryEntity::class,
        TaskTagEntity::class,
        TaskTagLinkEntity::class,
    ],
    version = 11,
    exportSchema = true,
)
abstract class NautileDatabase : RoomDatabase() {

    abstract fun taskDao(): TaskDao

    abstract fun projectDao(): ProjectDao

    abstract fun scheduleDao(): ScheduleDao

    abstract fun timeLogDao(): TimeLogDao

    abstract fun timeCategoryDao(): TimeCategoryDao

    abstract fun aiConversationDao(): AiConversationDao

    abstract fun aiBusinessDao(): AiBusinessDao

    abstract fun aiMemoryDao(): AiMemoryDao

    abstract fun taskTagDao(): TaskTagDao
}
