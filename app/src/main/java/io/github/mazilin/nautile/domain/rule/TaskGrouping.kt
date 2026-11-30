package io.github.mazilin.nautile.domain.rule

import io.github.mazilin.nautile.domain.model.GtdPosition
import io.github.mazilin.nautile.domain.model.Priority
import io.github.mazilin.nautile.domain.model.Project
import io.github.mazilin.nautile.domain.model.ProjectId
import io.github.mazilin.nautile.domain.model.ProjectStatus
import io.github.mazilin.nautile.domain.model.Task
import io.github.mazilin.nautile.domain.model.ViewClassification
import io.github.mazilin.nautile.domain.model.ViewOptions
import io.github.mazilin.nautile.domain.model.ViewSort
import java.time.LocalDate

/**
 * 分组结果（FR-V-01、CMP-39）。
 *
 * [project] 非 null 时是项目组（可滑动结项、点入详情）；为 null 时是“单独任务”组
 * （优先级/截止日期分类的组也走这里，用 [title] 提供组头文案）。
 * [stableKey] 供列表稳定复用；未提供时由项目或“单独任务”推导。
 */
data class TaskGroup(
    val project: Project?,
    val tasks: List<Task>,
    val title: String? = null,
    val stableKey: String? = null,
    val sectionProjectCount: Int = 0,
) {
    val isUngrouped: Boolean get() = project == null

    /** 组头文案：项目名 > 分类组标题 > “单独任务”。 */
    val headerTitle: String get() = project?.name ?: title ?: "单独任务"

    /** 列表 key：项目组沿用 project_<id>，其余由分类提供稳定文本。 */
    val key: String
        get() = stableKey ?: project?.let { "project_${it.id.value}" } ?: "ungrouped_header"
}

/**
 * 默认按项目分组（FR-V-01、D-10）：项目任务只出现在所属项目组，不重复进入单独任务组；
 * 无项目或项目不在给定列表内的任务进入末尾的单独任务组。
 */
object TaskGrouping {

    /** 旧语义：只输出有任务的项目组与（非空时）单独任务组，保持既有调用与单测不变。 */
    fun byProject(tasks: List<Task>, projects: List<Project>): List<TaskGroup> =
        groupByProject(tasks, projects, includeEmptyProjects = false)

    /**
     * 按当前 GTD 清单筛选应参与分组展示的项目集合（R7 #26、架构 §7.1）。
     *
     * - 非 [GtdPosition.ENDED] 清单（收件箱 / 进行中 / 等待中 / 将来／也许）：仅返回活跃项目（[ProjectStatus.ACTIVE]）；
     * - [GtdPosition.ENDED] 清单（已结束）：返回所有已结束项目（非 ACTIVE，含 0 子任务空项目）
     *   ∪ 含有已结束子任务的活跃项目（防止活跃项目下已结束子任务丢失归属误入“单独任务”）；
     *   活跃空项目绝不出现在已结束清单。
     * 输出保持原 [allProjects] 相对顺序。
     */
    fun visibleProjectsFor(
        position: GtdPosition,
        allProjects: List<Project>,
        tasksInPosition: List<Task>,
    ): List<Project> {
        if (position != GtdPosition.ENDED) {
            return allProjects.filter { it.status == ProjectStatus.ACTIVE }
        }
        val projectIdsWithTasks = tasksInPosition.mapNotNullTo(HashSet()) { it.projectId }
        return allProjects.filter { project ->
            project.status != ProjectStatus.ACTIVE || project.id in projectIdsWithTasks
        }
    }

    /**
     * 分组卡片视图：按 [projects] 顺序输出所有项目组（0 任务也保留），
     * 供待办列表显示空项目并点入项目详情（SHP-07、SPC-07）；任务顺序与 [byProject] 一致。
     */
    fun byProjectIncludingEmpty(tasks: List<Task>, projects: List<Project>): List<TaskGroup> =
        groupByProject(tasks, projects, includeEmptyProjects = true)

    /**
     * G9 视图分组：先按 [options] 的排序得到组内顺序，再按分类分组（CMP-39/CMP-40）。
     *
     * 项目及其子任务始终保留同一张卡。按优先级或截止日期分类时，项目按自身字段归类，
     * 独立待办按各自字段归类。搜索态由调用方传 false，避免显示空项目。
     */
    fun byView(
        tasks: List<Task>,
        projects: List<Project>,
        options: ViewOptions,
        includeEmptyProjects: Boolean,
    ): List<TaskGroup> {
        val sorted = sort(tasks, options.sort)
        val projectGroups = groupByProject(sorted, projects, includeEmptyProjects)
        val standalone = projectGroups.lastOrNull()?.takeIf { it.project == null }
        val sortedProjects = TaskSorting.sortProjects(projectGroups.filter { it.project != null }, options.sort)
        return when (options.classification) {
            ViewClassification.PROJECT -> sortedProjects + listOfNotNull(standalone)
            ViewClassification.PRIORITY -> {
                val tasksByPriority = standalone?.tasks.orEmpty().groupBy { it.priority }
                val projectsByPriority = sortedProjects.groupBy { checkNotNull(it.project).priority }
                priorityOrder.flatMap { level ->
                    section(priorityTitle(level), "priority_${level.name}", tasksByPriority[level], projectsByPriority[level])
                }
            }

            ViewClassification.DUE -> {
                val tasksByDate = standalone?.tasks.orEmpty().groupBy { it.dueDate }
                val projectsByDate = sortedProjects.groupBy { checkNotNull(it.project).dueDate }
                val dates = (tasksByDate.keys + projectsByDate.keys).filterNotNull().sorted()
                (dates + listOf(null)).flatMap { date ->
                    section(
                        title = date?.let(::dueTitle) ?: "无截止日期",
                        key = date?.let { "due_$it" } ?: "due_none",
                        tasks = tasksByDate[date],
                        projects = projectsByDate[date],
                    )
                }
            }
        }
    }

    /** 组内排序分派；未知组合不会出现，枚举已固定。 */
    fun sort(tasks: List<Task>, sort: ViewSort): List<Task> = when (sort) {
        ViewSort.DUE -> TaskSorting.byDue(tasks)
        ViewSort.PRIORITY -> TaskSorting.byPriority(tasks)
        ViewSort.CREATED -> TaskSorting.byCreated(tasks)
        ViewSort.MANUAL -> TaskSorting.byManual(tasks)
    }

    private fun section(
        title: String,
        key: String,
        tasks: List<Task>?,
        projects: List<TaskGroup>?,
    ): List<TaskGroup> {
        if (tasks.isNullOrEmpty() && projects.isNullOrEmpty()) return emptyList()
        return listOf(
            TaskGroup(
                project = null,
                tasks = tasks.orEmpty(),
                title = title,
                stableKey = key,
                sectionProjectCount = projects.orEmpty().size,
            ),
        ) + projects.orEmpty()
    }

    private val priorityOrder = listOf(
        Priority.HIGH,
        Priority.MEDIUM,
        Priority.LOW,
        Priority.NONE,
    )

    private fun priorityTitle(level: Priority): String = when (level) {
        Priority.HIGH -> "高优先级"
        Priority.MEDIUM -> "中优先级"
        Priority.LOW -> "低优先级"
        Priority.NONE -> "无优先级"
    }

    private fun dueTitle(date: LocalDate): String = "${date.monthValue}月${date.dayOfMonth}日"

    private fun groupByProject(
        tasks: List<Task>,
        projects: List<Project>,
        includeEmptyProjects: Boolean,
    ): List<TaskGroup> {
        val projectById: Map<ProjectId, Project> = projects.associateBy { it.id }
        val grouped = LinkedHashMap<ProjectId, MutableList<Task>>()
        val ungrouped = mutableListOf<Task>()

        tasks.forEach { task ->
            val projectId = task.projectId
            if (projectId != null && projectById.containsKey(projectId)) {
                grouped.getOrPut(projectId) { mutableListOf() }.add(task)
            } else {
                ungrouped.add(task)
            }
        }

        val projectGroups = projects.mapNotNull { project ->
            val memberTasks = grouped[project.id]
            when {
                includeEmptyProjects -> TaskGroup(project, memberTasks.orEmpty().toList())
                memberTasks != null -> TaskGroup(project, memberTasks.toList())
                else -> null
            }
        }
        return if (ungrouped.isEmpty()) projectGroups else projectGroups + TaskGroup(null, ungrouped)
    }
}
