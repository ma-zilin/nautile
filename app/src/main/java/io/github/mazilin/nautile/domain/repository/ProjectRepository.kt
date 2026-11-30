package io.github.mazilin.nautile.domain.repository

import io.github.mazilin.nautile.domain.model.Project
import io.github.mazilin.nautile.domain.model.ProjectId
import io.github.mazilin.nautile.domain.model.ProjectStatus
import io.github.mazilin.nautile.domain.model.Task
import io.github.mazilin.nautile.domain.model.TaskId
import kotlinx.coroutines.flow.Flow

/**
 * 项目仓库；只暴露领域模型，不返回 entity。
 *
 * 项目与其子任务的批量结项事务由实现保证（AC-T-17）。
 */
interface ProjectRepository {

    fun observeAll(): Flow<List<Project>>

    suspend fun get(id: ProjectId): Project?

    /** 插入项目并返回仓库分配的 ID。 */
    suspend fun insert(project: Project): ProjectId

    suspend fun update(project: Project)

    /** 用当前项目计算更新，返回写入后的值。持久化实现应将读写放在同一事务。 */
    suspend fun updateCurrent(id: ProjectId, transform: (Project) -> Project): Project? {
        val current = get(id) ?: return null
        val changed = transform(current)
        if (changed != current) update(changed)
        return changed
    }

    suspend fun delete(id: ProjectId)

    /**
     * 同一事务写入项目与其子任务（批量结项/重开，AC-T-17、07 §2.2）。
     * T03 按 08 的失败处理补充此方法；T05 用 Room `withTransaction` 实现。
     */
    suspend fun updateWithTasks(project: Project, tasks: List<Task>)

    /** 结项时基于当前项目写入状态，避免覆盖确认期间保存的详情字段。 */
    suspend fun closeWithTasks(project: Project, tasks: List<Task>): Project? {
        val current = get(project.id) ?: return null
        if (current.status != ProjectStatus.ACTIVE) return current
        val closed = current.copy(status = project.status, updatedAt = project.updatedAt)
        updateWithTasks(closed, tasks)
        return closed
    }

    /**
     * 同一事务删除项目与其子任务（删除项目级联，X-03）。
     * T05 用 Room `withTransaction` 实现；S1 无日程/日志表。
     */
    suspend fun deleteWithTasks(id: ProjectId, taskIds: List<TaskId>)
}
