package io.github.mazilin.nautile.verification

import androidx.lifecycle.viewModelScope
import io.github.mazilin.nautile.domain.model.ScheduleEvent
import io.github.mazilin.nautile.domain.model.ScheduleId
import io.github.mazilin.nautile.domain.model.ScheduleSource
import io.github.mazilin.nautile.domain.model.ScheduleTag
import io.github.mazilin.nautile.domain.model.ScheduleTagId
import io.github.mazilin.nautile.domain.port.Clock
import io.github.mazilin.nautile.domain.usecase.ScheduleTagCommandResult
import io.github.mazilin.nautile.domain.usecase.ScheduleTagCommands
import io.github.mazilin.nautile.domain.usecase.ScheduleTagError
import io.github.mazilin.nautile.testing.InMemoryScheduleRepository
import io.github.mazilin.nautile.ui.screen.settings.TagEditMode
import io.github.mazilin.nautile.ui.screen.settings.TagManagementViewModel
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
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
 * R7-G3 独立验证 JVM 单测：设置 > 标签管理（Q2 / DS-06）。
 *
 * 覆盖：系统 COURSE 标签加载与计数、禁止改名/删除系统标签、新建/改名用户标签（空名/重名拒绝、
 * 成功发“已保存标签”）、删除带关联日程的用户标签解绑日程为无标签并发“已删除标签”。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TagManagementViewModelR7G3Test {

    private val dispatcher = UnconfinedTestDispatcher()
    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val today: LocalDate = LocalDate.of(2026, 11, 29)
    private val fixedNow: Instant = today.atTime(10, 0).atZone(zone).toInstant()

    private val courseTag = ScheduleTag(ScheduleTagId(1L), "课程表", "COURSE", 0)
    private val workTag = ScheduleTag(ScheduleTagId(2L), "工作", null, 1)

    private lateinit var repository: InMemoryScheduleRepository
    private lateinit var commands: ScheduleTagCommands
    private val viewModels = mutableListOf<TagManagementViewModel>()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        repository = InMemoryScheduleRepository(
            initialEvents = listOf(
                event(1L, "高数课", 8, 9, ScheduleSource.IMPORTED, courseTag.id),
                event(2L, "产品评审", 10, 11, ScheduleSource.MANUAL, workTag.id),
                event(3L, "代码走查", 14, 15, ScheduleSource.MANUAL, workTag.id),
            ),
            initialTags = listOf(courseTag, workTag),
        )
        commands = ScheduleTagCommands(repository, Clock { fixedNow })
    }

    @After
    fun tearDown() {
        viewModels.forEach { it.viewModelScope.cancel() }
        Dispatchers.resetMain()
    }

    private fun event(
        id: Long,
        title: String,
        startHour: Int,
        endHour: Int,
        source: ScheduleSource,
        tagId: ScheduleTagId?,
    ): ScheduleEvent {
        val start = today.atTime(startHour, 0).atZone(zone).toInstant()
        val end = today.atTime(endHour, 0).atZone(zone).toInstant()
        return ScheduleEvent(
            id = ScheduleId(id),
            title = title,
            note = null,
            startAt = start,
            endAt = end,
            source = source,
            tagId = tagId,
            seriesId = null,
            originalStartAt = null,
            createdAt = start,
            updatedAt = start,
        )
    }

    private fun newViewModel(): TagManagementViewModel =
        TagManagementViewModel(repository, commands).also { viewModels += it }

    @Test
    fun AC_R7_Q2_loadsSystemCourseTagAndUserTagEventCounts() = runTest(dispatcher) {
        val viewModel = newViewModel()
        val state = viewModel.uiState.first { !it.isLoading && it.rows.size == 2 }

        val courseRow = state.rows.first { it.tag.id == courseTag.id }
        val workRow = state.rows.first { it.tag.id == workTag.id }
        assertTrue("系统 COURSE 标签必须标记 isSystem=true", courseRow.isSystem)
        assertEquals("课程表", courseRow.tag.name)
        assertEquals(1, courseRow.eventCount)
        assertFalse("用户标签 isSystem 必须为 false", workRow.isSystem)
        assertEquals("工作", workRow.tag.name)
        assertEquals(2, workRow.eventCount)
    }

    @Test
    fun AC_R7_Q2_systemTag_cannotBeRenamedOrDeleted_atUiAndCommandLayers() = runTest(dispatcher) {
        val viewModel = newViewModel()
        val state = viewModel.uiState.first { !it.isLoading && it.rows.size == 2 }
        val courseRow = state.rows.first { it.isSystem }

        viewModel.openEdit(courseRow)
        assertNull("点击系统标签不得打开编辑面板", viewModel.uiState.value.edit)

        viewModel.requestDelete(courseRow)
        assertNull("系统标签不得触发删除确认框", viewModel.uiState.value.pendingDelete)

        // 命令层兜底拒绝
        assertEquals(
            ScheduleTagCommandResult.Invalid(ScheduleTagError.SYSTEM_TAG_PROTECTED),
            commands.rename(courseTag.id, "自定义课表"),
        )
        assertEquals(
            ScheduleTagCommandResult.Invalid(ScheduleTagError.SYSTEM_TAG_PROTECTED),
            commands.delete(courseTag.id),
        )
        assertEquals(
            "系统标签名称与存在性不得被修改",
            "课程表",
            repository.listTags().first { it.id == courseTag.id }.name,
        )
    }

    @Test
    fun AC_R7_Q2_createAndRenameUserTag_validatesBlankAndDuplicate_andEmitsSavedFeedback() =
        runTest(dispatcher) {
            val viewModel = newViewModel()
            val feedbacks = mutableListOf<String>()
            val collectJob = launch(dispatcher) {
                viewModel.feedbackEvents.collect { feedbacks += it }
            }
            viewModel.uiState.first { !it.isLoading && it.rows.size == 2 }

            // 新建：空名称拦截
            viewModel.openCreate()
            assertEquals(TagEditMode.CREATE, viewModel.uiState.value.edit?.mode)
            viewModel.onNameChanged("   ")
            viewModel.save()
            assertEquals("名称不能为空", viewModel.uiState.value.edit?.error)
            assertNotNull("非法名称不得关闭编辑面板", viewModel.uiState.value.edit)
            assertTrue(feedbacks.isEmpty())

            // 新建：重名拦截（与已有标签“工作”重名）
            viewModel.onNameChanged(" 工作 ")
            viewModel.save()
            assertEquals("标签名称已存在", viewModel.uiState.value.edit?.error)
            assertNotNull(viewModel.uiState.value.edit)

            // 新建：合法名称落库并发“已保存标签”
            viewModel.onNameChanged("学习")
            viewModel.save()
            val afterCreate = viewModel.uiState.first { it.edit == null && it.rows.size == 3 }
            val studyRow = afterCreate.rows.first { it.tag.name == "学习" }
            assertFalse(studyRow.isSystem)
            assertEquals(0, studyRow.eventCount)
            assertEquals(listOf("已保存标签"), feedbacks)

            // 改名：空名与重名（忽略大小写/已存在）均拒绝
            viewModel.openEdit(studyRow)
            assertEquals(TagEditMode.EDIT, viewModel.uiState.value.edit?.mode)
            viewModel.onNameChanged("")
            viewModel.save()
            assertEquals("名称不能为空", viewModel.uiState.value.edit?.error)

            viewModel.onNameChanged("课程表")
            viewModel.save()
            assertEquals("标签名称已存在", viewModel.uiState.value.edit?.error)

            // 改名：合法改名成功并发“已保存标签”
            viewModel.onNameChanged("科研")
            viewModel.save()
            val afterRename = viewModel.uiState.first {
                it.edit == null && it.rows.any { row -> row.tag.name == "科研" }
            }
            assertTrue(afterRename.rows.none { it.tag.name == "学习" })
            assertEquals(listOf("已保存标签", "已保存标签"), feedbacks)

            collectJob.cancel()
        }

    @Test
    fun AC_R7_Q2_deleteUserTagWithAssociatedEvents_detachesEventsAndEmitsDeletedFeedback() =
        runTest(dispatcher) {
            val viewModel = newViewModel()
            val feedbacks = mutableListOf<String>()
            val collectJob = launch(dispatcher) {
                viewModel.feedbackEvents.collect { feedbacks += it }
            }
            val initial = viewModel.uiState.first { !it.isLoading && it.rows.size == 2 }
            val workRow = initial.rows.first { it.tag.id == workTag.id }
            assertEquals(2, workRow.eventCount)

            // 先点删除弹出确认，取消则保留
            viewModel.requestDelete(workRow)
            assertEquals(workRow, viewModel.uiState.value.pendingDelete)
            viewModel.dismissDeleteConfirm()
            assertNull(viewModel.uiState.value.pendingDelete)
            assertEquals(2, repository.listTags().size)

            // 确认删除：标签移除、原关联 2 条日程转为无标签且不丢失、发“已删除标签”
            viewModel.requestDelete(workRow)
            viewModel.confirmDelete()
            val afterDelete = viewModel.uiState.first { it.rows.size == 1 && it.pendingDelete == null }
            assertTrue(afterDelete.rows.none { it.tag.id == workTag.id })
            assertEquals(listOf("已删除标签"), feedbacks)

            assertEquals("删除标签不得删除关联日程", 3, repository.snapshot.size)
            assertNull("原工作日程 2 应解绑为无标签", repository.get(ScheduleId(2L))?.tagId)
            assertNull("原工作日程 3 应解绑为无标签", repository.get(ScheduleId(3L))?.tagId)
            assertEquals(
                "其他日程标签不受影响",
                courseTag.id,
                repository.get(ScheduleId(1L))?.tagId,
            )

            collectJob.cancel()
        }
}
