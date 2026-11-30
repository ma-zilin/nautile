package io.github.mazilin.nautile.domain.repository

import io.github.mazilin.nautile.domain.model.TaskId
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow

@JvmInline
value class TaskTagId(val value: Long)

data class TaskTag(val id: TaskTagId, val name: String)
data class TaskTagUsage(val tag: TaskTag, val taskCount: Int)
data class TaskTagOption(val tag: TaskTag, val selected: Boolean)

enum class TaskTagSaveResult { SAVED, BLANK_NAME, DUPLICATE_NAME, NOT_FOUND }

enum class TaskTagSelectionResult { SAVED, TASK_NOT_FOUND, TAG_NOT_FOUND }

/** 每条符合条件的任务至少返回一行。无标签时 tag 为 null。 */
data class TaskTagFact(val taskId: TaskId, val isOpen: Boolean, val tag: TaskTag?)

interface TaskTagRepository {
    fun observeUsage(): Flow<List<TaskTagUsage>>
    fun observeAssignments(): Flow<Map<TaskId, List<TaskTag>>>
    fun observeOptions(taskId: TaskId): Flow<List<TaskTagOption>>

    /** id 为 null 时创建。名称在待办标签范围内去空白并忽略大小写判重。 */
    suspend fun saveTag(id: TaskTagId?, name: String): TaskTagSaveResult
    suspend fun deleteTag(id: TaskTagId): Boolean
    suspend fun replaceSelection(taskId: TaskId, tagIds: Set<TaskTagId>): TaskTagSelectionResult

    /** 查询当前未结项与起止日期内（含两端）结项的任务标签事实。 */
    suspend fun readFacts(startInclusive: LocalDate, endInclusive: LocalDate): List<TaskTagFact>
}
