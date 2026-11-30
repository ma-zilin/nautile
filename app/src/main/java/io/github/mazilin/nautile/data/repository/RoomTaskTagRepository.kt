package io.github.mazilin.nautile.data.repository

import io.github.mazilin.nautile.data.db.dao.TaskTagDao
import io.github.mazilin.nautile.domain.model.TaskId
import io.github.mazilin.nautile.domain.port.Clock
import io.github.mazilin.nautile.domain.repository.TaskTag
import io.github.mazilin.nautile.domain.repository.TaskTagFact
import io.github.mazilin.nautile.domain.repository.TaskTagId
import io.github.mazilin.nautile.domain.repository.TaskTagOption
import io.github.mazilin.nautile.domain.repository.TaskTagRepository
import io.github.mazilin.nautile.domain.repository.TaskTagUsage
import java.time.LocalDate
import kotlinx.coroutines.flow.map

class RoomTaskTagRepository(
    private val dao: TaskTagDao,
    private val clock: Clock,
) : TaskTagRepository {
    override fun observeUsage() = dao.observeUsage().map { rows ->
        rows.map { TaskTagUsage(TaskTag(TaskTagId(it.id), it.name), it.taskCount) }
    }

    override fun observeAssignments() = dao.observeAssignments().map { rows ->
        rows.groupBy({ TaskId(it.taskId) }, { TaskTag(TaskTagId(it.id), it.name) })
    }

    override fun observeOptions(taskId: TaskId) = dao.observeOptions(taskId.value).map { rows ->
        rows.map { TaskTagOption(TaskTag(TaskTagId(it.id), it.name), it.selected) }
    }

    override suspend fun saveTag(id: TaskTagId?, name: String) =
        dao.saveTag(id?.value, name, clock.now().toEpochMilli())

    override suspend fun deleteTag(id: TaskTagId) = dao.deleteTag(id.value) != 0

    override suspend fun replaceSelection(taskId: TaskId, tagIds: Set<TaskTagId>) =
        dao.replaceSelection(taskId.value, tagIds.mapTo(mutableSetOf()) { it.value })

    override suspend fun readFacts(startInclusive: LocalDate, endInclusive: LocalDate) =
        dao.readFacts(startInclusive.toString(), endInclusive.toString()).map { row ->
            val tag = if (row.tagId != null && row.tagName != null) {
                TaskTag(TaskTagId(row.tagId), row.tagName)
            } else {
                null
            }
            TaskTagFact(TaskId(row.taskId), row.isOpen, tag)
        }
}
