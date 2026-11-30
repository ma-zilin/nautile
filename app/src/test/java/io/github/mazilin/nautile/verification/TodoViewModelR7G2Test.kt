package io.github.mazilin.nautile.verification

import androidx.lifecycle.viewModelScope
import io.github.mazilin.nautile.domain.model.ClosedOutcome
import io.github.mazilin.nautile.domain.model.GtdPosition
import io.github.mazilin.nautile.domain.model.Project
import io.github.mazilin.nautile.domain.model.ProjectId
import io.github.mazilin.nautile.domain.model.ProjectStatus
import io.github.mazilin.nautile.domain.model.Task
import io.github.mazilin.nautile.domain.model.TaskId
import io.github.mazilin.nautile.domain.rule.ProjectProgress
import io.github.mazilin.nautile.domain.usecase.ProjectCommands
import io.github.mazilin.nautile.domain.usecase.TaskCommands
import io.github.mazilin.nautile.testing.FakeClock
import io.github.mazilin.nautile.testing.FakeSettingsRepository
import io.github.mazilin.nautile.testing.InMemoryProjectRepository
import io.github.mazilin.nautile.testing.InMemoryTaskRepository
import io.github.mazilin.nautile.ui.screen.todo.TodoViewModel
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * R7-G2 独立验证（JVM 单测）：TodoViewModel 项目分流、跨清单完成进度、详情动作与反馈流。
 *
 * 预期严格从《需求基线》v2.17（4.28 / C-38）、`06_R7统一视觉与交互规格.md`（§4.1–§4.4、§7.1）
 * 与 `R7_架构提案与迁移边界.md`（§7）独立派生：
 * - #26：项目结项后立刻从活跃清单消失并进入已结束清单；已结束清单包含已结项空项目与含已结束子任务的活跃项目，不含活跃空项目；
 * - #24：`projectProgress` 基于全量任务跨 GTD 清单统计完成百分比（仅 COMPLETED 计分子，ABANDONED 计分母，0 子任务为 null）；
 * - #2/#25：详情页完成/放弃/删除/恢复、项目删除二次确认与列表恢复的状态流转、`feedbackEvents` 精确提示文案与异常拒绝分支。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TodoViewModelR7G2Test {

    private val dispatcher = UnconfinedTestDispatcher()
    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val today: LocalDate = LocalDate.of(2026, 11, 28)
    private val now: Instant = today.atTime(10, 0).atZone(zone).toInstant()

    private lateinit var clock: FakeClock
    private lateinit var taskStore: InMemoryTaskRepository
    private lateinit var projectStore: InMemoryProjectRepository
    private lateinit var settingsStore: FakeSettingsRepository
    private lateinit var taskCommands: TaskCommands
    private lateinit var projectCommands: ProjectCommands
    private val viewModels = mutableListOf<TodoViewModel>()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        clock = FakeClock(now)
        taskStore = InMemoryTaskRepository()
        projectStore = InMemoryProjectRepository(taskStore)
        settingsStore = FakeSettingsRepository()
        taskCommands = TaskCommands(taskStore, projectStore, clock)
        projectCommands = ProjectCommands(projectStore, taskStore, clock)
    }

    @After
    fun tearDown() {
        viewModels.forEach { it.viewModelScope.cancel() }
        viewModels.clear()
        Dispatchers.resetMain()
    }

    private fun createViewModel(): TodoViewModel = TodoViewModel(
        taskRepository = taskStore,
        projectRepository = projectStore,
        settingsRepository = settingsStore,
        taskCommands = taskCommands,
        projectCommands = projectCommands,
        clock = clock,
        zoneId = zone,
    ).also { viewModels += it }

    private suspend fun seedProject(
        name: String,
        status: ProjectStatus = ProjectStatus.ACTIVE,
    ): ProjectId = projectStore.insert(
        Project(
            id = ProjectId(0L),
            name = name,
            status = status,
            createdAt = now,
            updatedAt = now,
        ),
    )

    private suspend fun seedTask(
        title: String,
        position: GtdPosition = GtdPosition.INBOX,
        projectId: ProjectId? = null,
        closedOutcome: ClosedOutcome? = null,
        positionBeforeClose: GtdPosition? = null,
    ): TaskId = taskStore.insert(
        Task(
            id = TaskId(0L),
            title = title,
            projectId = projectId,
            position = if (closedOutcome != null) GtdPosition.ENDED else position,
            positionBeforeClose = positionBeforeClose,
            closedOutcome = closedOutcome,
            closedAt = if (closedOutcome != null) now else null,
            closedOn = if (closedOutcome != null) today else null,
            createdAt = now,
            updatedAt = now,
        ),
    )

    // ==================== #26：项目按活跃 / 已结束精确分流 ====================

    @Test
    fun AC_R7_26_closed_project_vanishes_from_active_lists_and_enters_ended() = runTest(dispatcher) {
        val projectId = seedProject("课程重构")
        val childId = seedTask("编写迁移脚本", position = GtdPosition.INBOX, projectId = projectId)

        val vm = createViewModel()
        val uiJob = backgroundScope.launch(dispatcher) { vm.uiState.collect() }
        val feedbacks = mutableListOf<String>()
        val fbJob = backgroundScope.launch(dispatcher) { vm.feedbackEvents.collect { feedbacks += it } }

        // 结项前：四个活跃清单均展示该项目。
        for (pos in listOf(
            GtdPosition.INBOX,
            GtdPosition.NEXT_ACTION,
            GtdPosition.WAITING,
            GtdPosition.SOMEDAY,
        )) {
            vm.selectPosition(pos)
            assertTrue(
                "活跃清单 $pos 应显示活跃项目",
                vm.uiState.value.groups.any { it.project?.id == projectId },
            )
        }

        // 在收件箱发起项目结项（有 1 个活跃子任务 → 弹出确认框 → 确认结项）。
        vm.selectPosition(GtdPosition.INBOX)
        vm.requestProjectClose(projectId, ClosedOutcome.COMPLETED)
        val confirm = vm.uiState.value.projectConfirmation
        assertNotNull("存在活跃子任务时应弹出结项确认", confirm)
        assertEquals(1, confirm?.taskCount)

        vm.confirmProjectClose()
        assertEquals(ProjectStatus.COMPLETED, projectStore.get(projectId)?.status)
        assertEquals(ClosedOutcome.COMPLETED, taskStore.get(childId)?.closedOutcome)
        assertEquals(listOf("已完成"), feedbacks)

        // 结项后：四个活跃清单均立刻消失，且进入已结束清单。
        for (pos in listOf(
            GtdPosition.INBOX,
            GtdPosition.NEXT_ACTION,
            GtdPosition.WAITING,
            GtdPosition.SOMEDAY,
        )) {
            vm.selectPosition(pos)
            assertFalse(
                "已结项项目绝不应留在活跃清单 $pos",
                vm.uiState.value.groups.any { it.project?.id == projectId },
            )
        }

        vm.selectPosition(GtdPosition.ENDED)
        val endedGroup = vm.uiState.value.groups.firstOrNull { it.project?.id == projectId }
        assertNotNull("已结项项目必须进入已结束清单", endedGroup)
        assertEquals(listOf(childId), endedGroup?.tasks?.map { it.id })

        uiJob.cancel()
        fbJob.cancel()
    }

    @Test
    fun AC_R7_26_ended_list_contains_closed_empty_and_active_container_never_active_empty() =
        runTest(dispatcher) {
            val activeEmptyId = seedProject("活跃空项目", ProjectStatus.ACTIVE)
            val activeWithEndedChildId = seedProject("活跃容器项目", ProjectStatus.ACTIVE)
            val closedEmptyId = seedProject("已结项空项目", ProjectStatus.COMPLETED)
            val abandonedEmptyId = seedProject("已放弃空项目", ProjectStatus.ABANDONED)

            val endedChildId = seedTask(
                title = "已完成子任务",
                projectId = activeWithEndedChildId,
                closedOutcome = ClosedOutcome.COMPLETED,
                positionBeforeClose = GtdPosition.NEXT_ACTION,
            )

            val vm = createViewModel()
            val uiJob = backgroundScope.launch(dispatcher) { vm.uiState.collect() }

            // 活跃清单：仅包含活跃项目（含空活跃项目），不含已结项/已放弃项目。
            vm.selectPosition(GtdPosition.INBOX)
            val inboxProjectIds = vm.uiState.value.groups.mapNotNull { it.project?.id }.toSet()
            assertEquals(setOf(activeEmptyId, activeWithEndedChildId), inboxProjectIds)

            // 已结束清单：包含已结项空项目、已放弃空项目、拥有已结束子任务的活跃项目，绝不含活跃空项目。
            vm.selectPosition(GtdPosition.ENDED)
            val endedGroups = vm.uiState.value.groups
            val endedProjectIds = endedGroups.mapNotNull { it.project?.id }.toSet()
            assertEquals(
                setOf(activeWithEndedChildId, closedEmptyId, abandonedEmptyId),
                endedProjectIds,
            )
            assertFalse("已结束清单绝不能包含活跃空项目", activeEmptyId in endedProjectIds)
            assertEquals(
                listOf(endedChildId),
                endedGroups.first { it.project?.id == activeWithEndedChildId }.tasks.map { it.id },
            )
            assertTrue(
                "已结项空项目在已结束清单应保留 0 任务分组",
                endedGroups.first { it.project?.id == closedEmptyId }.tasks.isEmpty(),
            )

            // 搜索态：无命中时不保留空项目组；关闭搜索恢复完整已结束项目分组。
            vm.openSearch()
            vm.onSearchQueryChanged("已完成子任务")
            assertEquals(
                listOf(activeWithEndedChildId),
                vm.uiState.value.groups.mapNotNull { it.project?.id },
            )
            vm.closeSearch()
            assertEquals(
                setOf(activeWithEndedChildId, closedEmptyId, abandonedEmptyId),
                vm.uiState.value.groups.mapNotNull { it.project?.id }.toSet(),
            )

            uiJob.cancel()
        }

    // ==================== #24：跨 GTD 清单项目完成百分比 ====================

    @Test
    fun AC_R7_24_project_progress_counts_across_gtd_positions_completed_only_abandoned_in_denominator() =
        runTest(dispatcher) {
            val mixedProjectId = seedProject("跨清单研发项目")
            val emptyProjectId = seedProject("空项目")
            val allDoneProjectId = seedProject("全完成项目", ProjectStatus.COMPLETED)

            // mixedProjectId 共 4 个子任务分散在不同 GTD 清单：
            // 1 个 INBOX 活跃 + 1 个 NEXT_ACTION 活跃 + 1 个 COMPLETED + 1 个 ABANDONED → 1/4 = 25%。
            seedTask("收件箱任务", position = GtdPosition.INBOX, projectId = mixedProjectId)
            seedTask("进行中任务", position = GtdPosition.NEXT_ACTION, projectId = mixedProjectId)
            seedTask(
                title = "已完成任务",
                projectId = mixedProjectId,
                closedOutcome = ClosedOutcome.COMPLETED,
                positionBeforeClose = GtdPosition.INBOX,
            )
            seedTask(
                title = "已放弃任务",
                projectId = mixedProjectId,
                closedOutcome = ClosedOutcome.ABANDONED,
                positionBeforeClose = GtdPosition.WAITING,
            )
            // allDoneProjectId：2 个 COMPLETED → 2/2 = 100%。
            seedTask(
                title = "完结任务1",
                projectId = allDoneProjectId,
                closedOutcome = ClosedOutcome.COMPLETED,
                positionBeforeClose = GtdPosition.INBOX,
            )
            seedTask(
                title = "完结任务2",
                projectId = allDoneProjectId,
                closedOutcome = ClosedOutcome.COMPLETED,
                positionBeforeClose = GtdPosition.NEXT_ACTION,
            )

            val vm = createViewModel()
            val uiJob = backgroundScope.launch(dispatcher) { vm.uiState.collect() }
            val detailJob = backgroundScope.launch(dispatcher) { vm.projectDetail.collect() }

            // 在 INBOX 查看：跨清单进度为 1/4 = 25%，空项目为 0/0 (percent == null)。
            vm.selectPosition(GtdPosition.INBOX)
            val inboxProgress = vm.uiState.value.projectProgress
            assertEquals(ProjectProgress(completedCount = 1, totalCount = 4), inboxProgress[mixedProjectId])
            assertEquals(25, inboxProgress[mixedProjectId]?.percent)
            assertEquals(ProjectProgress(completedCount = 0, totalCount = 0), inboxProgress[emptyProjectId])
            assertNull("0 子任务项目 percent 必须为 null", inboxProgress[emptyProjectId]?.percent)

            // 切到 WAITING（当前清单下 mixedProjectId 可见任务为 0）：跨清单进度仍为 25%！
            vm.selectPosition(GtdPosition.WAITING)
            assertEquals(25, vm.uiState.value.projectProgress[mixedProjectId]?.percent)

            // 切到 ENDED：mixedProjectId（活跃容器）仍为 25%，allDoneProjectId 为 100%。
            vm.selectPosition(GtdPosition.ENDED)
            assertEquals(25, vm.uiState.value.projectProgress[mixedProjectId]?.percent)
            assertEquals(100, vm.uiState.value.projectProgress[allDoneProjectId]?.percent)

            // 与 ProjectDetailUiState 口径 100% 一致。
            vm.openProjectDetail(mixedProjectId)
            assertEquals(25, vm.projectDetail.value?.completionPercent)
            assertEquals(1, vm.projectDetail.value?.completedChildCount)
            assertEquals(4, vm.projectDetail.value?.totalChildCount)

            vm.openProjectDetail(emptyProjectId)
            assertNull(vm.projectDetail.value?.completionPercent)

            uiJob.cancel()
            detailJob.cancel()
        }

    // ==================== #2 / #25：详情动作、列表恢复与反馈提示文案 ====================

    @Test
    fun AC_R7_02_25_task_detail_complete_abandon_delete_update_state_and_emit_exact_feedback() =
        runTest(dispatcher) {
            val tComplete = seedTask("详情完成任务", position = GtdPosition.INBOX)
            val tAbandon = seedTask("详情放弃任务", position = GtdPosition.NEXT_ACTION)
            val tDelete = seedTask("详情删除任务", position = GtdPosition.WAITING)

            val vm = createViewModel()
            val detailJob = backgroundScope.launch(dispatcher) { vm.taskDetail.collect() }
            val feedbacks = mutableListOf<String>()
            val fbJob = backgroundScope.launch(dispatcher) { vm.feedbackEvents.collect { feedbacks += it } }

            // 1. 详情完成：落库 ENDED + COMPLETED，关闭详情，回调 onClosed，发“已完成”。
            var closedCalls = 0
            vm.openTaskDetail(tComplete)
            assertNotNull(vm.taskDetail.value)
            vm.completeTaskFromDetail(tComplete) { closedCalls += 1 }
            assertEquals(1, closedCalls)
            assertNull("详情完成后应自动关闭详情状态", vm.taskDetail.value)
            val savedComplete = taskStore.get(tComplete)
            assertEquals(GtdPosition.ENDED, savedComplete?.position)
            assertEquals(ClosedOutcome.COMPLETED, savedComplete?.closedOutcome)

            // 2. 详情放弃：落库 ENDED + ABANDONED，关闭详情，回调 onClosed，发“已移入已结束”。
            vm.openTaskDetail(tAbandon)
            vm.abandonTaskFromDetail(tAbandon) { closedCalls += 1 }
            assertEquals(2, closedCalls)
            assertNull("详情放弃后应自动关闭详情状态", vm.taskDetail.value)
            val savedAbandon = taskStore.get(tAbandon)
            assertEquals(GtdPosition.ENDED, savedAbandon?.position)
            assertEquals(ClosedOutcome.ABANDONED, savedAbandon?.closedOutcome)

            // 3. 详情删除：从仓库物理删除，关闭详情，回调 onDeleted，发“已删除待办”。
            var deletedCalls = 0
            vm.openTaskDetail(tDelete)
            vm.deleteTask(tDelete) { deletedCalls += 1 }
            assertEquals(1, deletedCalls)
            assertNull("详情删除后应自动关闭详情状态", vm.taskDetail.value)
            assertNull("删除后仓库中不应再存在该任务", taskStore.get(tDelete))

            assertEquals(listOf("已完成", "已移入已结束", "已删除待办"), feedbacks)

            detailJob.cancel()
            fbJob.cancel()
        }

    @Test
    fun AC_R7_02_25_project_delete_confirmation_cancel_and_confirm_flow_with_feedback() =
        runTest(dispatcher) {
            val projectId = seedProject("待删除项目")
            val c1 = seedTask("子任务1", position = GtdPosition.INBOX, projectId = projectId)
            val c2 = seedTask(
                title = "子任务2",
                projectId = projectId,
                closedOutcome = ClosedOutcome.COMPLETED,
                positionBeforeClose = GtdPosition.INBOX,
            )

            val vm = createViewModel()
            val uiJob = backgroundScope.launch(dispatcher) { vm.uiState.collect() }
            val detailJob = backgroundScope.launch(dispatcher) { vm.projectDetail.collect() }
            val feedbacks = mutableListOf<String>()
            val fbJob = backgroundScope.launch(dispatcher) { vm.feedbackEvents.collect { feedbacks += it } }

            vm.openProjectDetail(projectId)
            vm.requestProjectDelete(projectId)

            val dialog = vm.uiState.value.projectDeleteConfirmation
            assertNotNull("请求删除项目应弹出二次确认", dialog)
            assertEquals(projectId, dialog?.projectId)
            assertEquals("待删除项目", dialog?.projectName)
            assertEquals("应统计该项目全部子任务数（含已结项）", 2, dialog?.taskCount)

            // 取消删除：保留项目与全部子任务，不发反馈。
            vm.cancelProjectDelete()
            assertNull(vm.uiState.value.projectDeleteConfirmation)
            assertNotNull(projectStore.get(projectId))
            assertNotNull(taskStore.get(c1))
            assertNotNull(taskStore.get(c2))
            assertTrue(feedbacks.isEmpty())

            // 再次请求并确认删除：项目与子任务全部删除、详情关闭、发“已删除项目”。
            var deletedCallbacks = 0
            vm.requestProjectDelete(projectId)
            vm.confirmProjectDelete { deletedCallbacks += 1 }
            assertEquals(1, deletedCallbacks)
            assertNull(vm.uiState.value.projectDeleteConfirmation)
            assertNull("删除成功后应自动关闭项目详情", vm.projectDetail.value)
            assertNull(projectStore.get(projectId))
            assertNull(taskStore.get(c1))
            assertNull(taskStore.get(c2))
            assertEquals(listOf("已删除项目"), feedbacks)

            uiJob.cancel()
            detailJob.cancel()
            fbJob.cancel()
        }

    @Test
    fun AC_R7_25_project_reopen_from_list_and_task_reopen_emit_exact_restore_feedback() =
        runTest(dispatcher) {
            val closedProjectId = seedProject("已结项项目A", ProjectStatus.COMPLETED)
            val childInClosedProject = seedTask(
                title = "项目内已完成子任务",
                projectId = closedProjectId,
                closedOutcome = ClosedOutcome.COMPLETED,
                positionBeforeClose = GtdPosition.NEXT_ACTION,
            )
            val standaloneEnded = seedTask(
                title = "独立已放弃任务",
                closedOutcome = ClosedOutcome.ABANDONED,
                positionBeforeClose = GtdPosition.WAITING,
            )

            val vm = createViewModel()
            val uiJob = backgroundScope.launch(dispatcher) { vm.uiState.collect() }
            val detailJob = backgroundScope.launch(dispatcher) { vm.taskDetail.collect() }
            val feedbacks = mutableListOf<String>()
            val fbJob = backgroundScope.launch(dispatcher) { vm.feedbackEvents.collect { feedbacks += it } }

            // 1. 独立已结束任务在详情内恢复未结束状态：恢复至原清单 WAITING，关闭详情，发“已恢复”。
            var reopenedCallbacks = 0
            vm.openTaskDetail(standaloneEnded)
            vm.reopenTask(standaloneEnded) { reopenedCallbacks += 1 }
            assertEquals(1, reopenedCallbacks)
            assertNull(vm.taskDetail.value)
            val restoredStandalone = taskStore.get(standaloneEnded)
            assertEquals(GtdPosition.WAITING, restoredStandalone?.position)
            assertNull(restoredStandalone?.closedOutcome)

            // 2. 所属项目已结项的任务触发恢复：先出 ProjectReopenPrompt，取消不写库；确认后同时恢复项目与任务。
            vm.reopenTask(childInClosedProject)
            val prompt = vm.uiState.value.projectReopenPrompt
            assertNotNull("归属已结项项目的任务恢复前必须先提示重开项目", prompt)
            assertEquals(closedProjectId, prompt?.projectId)
            assertEquals(ClosedOutcome.COMPLETED, taskStore.get(childInClosedProject)?.closedOutcome)

            vm.cancelProjectReopen()
            assertNull(vm.uiState.value.projectReopenPrompt)
            assertEquals(ProjectStatus.COMPLETED, projectStore.get(closedProjectId)?.status)

            // 3. 已结项项目列表左滑恢复：只恢复项目为 ACTIVE，子任务保持 COMPLETED，发“已恢复”。
            vm.requestProjectReopenFromList(closedProjectId)
            assertEquals(ProjectStatus.ACTIVE, projectStore.get(closedProjectId)?.status)
            assertEquals(
                "列表恢复项目不得自动改写子任务结项态（AC-T-28）",
                ClosedOutcome.COMPLETED,
                taskStore.get(childInClosedProject)?.closedOutcome,
            )

            assertEquals(listOf("已恢复", "已恢复"), feedbacks)

            uiJob.cancel()
            detailJob.cancel()
            fbJob.cancel()
        }

    @Test
    fun AC_R7_02_25_missing_entities_rejected_without_fake_success_feedback() = runTest(dispatcher) {
        val missingTask = TaskId(9999L)
        val missingProject = ProjectId(8888L)

        val vm = createViewModel()
        val feedbacks = mutableListOf<String>()
        val fbJob = backgroundScope.launch(dispatcher) { vm.feedbackEvents.collect { feedbacks += it } }

        var callbacks = 0
        vm.completeTaskFromDetail(missingTask) { callbacks += 1 }
        vm.abandonTaskFromDetail(missingTask) { callbacks += 1 }
        vm.deleteTask(missingTask) { callbacks += 1 }
        vm.requestProjectDelete(missingProject)
        vm.requestProjectReopenFromList(missingProject)

        assertEquals("不存在的实体不得触发成功回调", 0, callbacks)
        assertNull("不存在的项目不应弹出删除确认框", vm.uiState.value.projectDeleteConfirmation)
        assertEquals(listOf("项目不存在"), feedbacks)

        fbJob.cancel()
    }
}
