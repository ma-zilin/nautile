package io.github.mazilin.nautile.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import io.github.mazilin.nautile.data.db.entity.TaskTagEntity
import io.github.mazilin.nautile.data.db.entity.TaskTagLinkEntity
import io.github.mazilin.nautile.domain.repository.TaskTagSaveResult
import io.github.mazilin.nautile.domain.repository.TaskTagSelectionResult
import kotlinx.coroutines.flow.Flow

data class TaskTagUsageRow(val id: Long, val name: String, val taskCount: Int)
data class TaskTagAssignmentRow(val taskId: Long, val id: Long, val name: String)
data class TaskTagOptionRow(val id: Long, val name: String, val selected: Boolean)
data class TaskTagFactRow(val taskId: Long, val isOpen: Boolean, val tagId: Long?, val tagName: String?)

@Dao
abstract class TaskTagDao {
    @Query(
        """
        SELECT tag.id, tag.name, COUNT(link.task_id) AS taskCount
        FROM task_tags AS tag LEFT JOIN task_tag_links AS link ON link.tag_id = tag.id
        GROUP BY tag.id, tag.name ORDER BY tag.id
        """,
    )
    abstract fun observeUsage(): Flow<List<TaskTagUsageRow>>

    @Query(
        """
        SELECT link.task_id AS taskId, tag.id, tag.name
        FROM task_tag_links AS link JOIN task_tags AS tag ON tag.id = link.tag_id
        ORDER BY link.task_id, tag.id
        """,
    )
    abstract fun observeAssignments(): Flow<List<TaskTagAssignmentRow>>

    @Query(
        """
        SELECT tag.id, tag.name, link.task_id IS NOT NULL AS selected
        FROM task_tags AS tag
        LEFT JOIN task_tag_links AS link ON link.tag_id = tag.id AND link.task_id = :taskId
        ORDER BY tag.id
        """,
    )
    abstract fun observeOptions(taskId: Long): Flow<List<TaskTagOptionRow>>

    @Query(
        """
        SELECT task.id AS taskId, task.closed_outcome IS NULL AS isOpen,
            tag.id AS tagId, tag.name AS tagName
        FROM tasks AS task
        LEFT JOIN task_tag_links AS link ON link.task_id = task.id
        LEFT JOIN task_tags AS tag ON tag.id = link.tag_id
        WHERE task.closed_outcome IS NULL OR task.closed_on BETWEEN :startInclusive AND :endInclusive
        """,
    )
    abstract suspend fun readFacts(startInclusive: String, endInclusive: String): List<TaskTagFactRow>

    @Query("SELECT * FROM task_tags")
    protected abstract suspend fun listTags(): List<TaskTagEntity>

    @Insert
    protected abstract suspend fun insertTag(tag: TaskTagEntity)

    @Query("UPDATE task_tags SET name = :name, updated_at = :now WHERE id = :id")
    protected abstract suspend fun updateName(id: Long, name: String, now: Long)

    @Query("DELETE FROM task_tags WHERE id = :id")
    abstract suspend fun deleteTag(id: Long): Int

    @Transaction
    open suspend fun saveTag(id: Long?, rawName: String, now: Long): TaskTagSaveResult {
        val name = rawName.trim()
        if (name.isEmpty()) return TaskTagSaveResult.BLANK_NAME
        val tags = listTags()
        if (id != null && tags.none { it.id == id }) return TaskTagSaveResult.NOT_FOUND
        if (tags.any { it.id != id && it.name.equals(name, ignoreCase = true) }) {
            return TaskTagSaveResult.DUPLICATE_NAME
        }
        if (id == null) {
            insertTag(TaskTagEntity(name = name, createdAt = now, updatedAt = now))
        } else {
            updateName(id, name, now)
        }
        return TaskTagSaveResult.SAVED
    }

    @Query("SELECT EXISTS(SELECT 1 FROM tasks WHERE id = :taskId)")
    protected abstract suspend fun taskExists(taskId: Long): Boolean

    @Query("DELETE FROM task_tag_links WHERE task_id = :taskId")
    protected abstract suspend fun deleteLinks(taskId: Long)

    @Insert
    protected abstract suspend fun insertLinks(links: List<TaskTagLinkEntity>)

    @Transaction
    open suspend fun replaceSelection(taskId: Long, tagIds: Set<Long>): TaskTagSelectionResult {
        if (!taskExists(taskId)) return TaskTagSelectionResult.TASK_NOT_FOUND
        if (tagIds.isNotEmpty() && !listTags().mapTo(mutableSetOf()) { it.id }.containsAll(tagIds)) {
            return TaskTagSelectionResult.TAG_NOT_FOUND
        }
        deleteLinks(taskId)
        if (tagIds.isNotEmpty()) insertLinks(tagIds.map { TaskTagLinkEntity(taskId, it) })
        return TaskTagSelectionResult.SAVED
    }
}
