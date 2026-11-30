package io.github.mazilin.nautile.verification

import androidx.lifecycle.viewModelScope
import io.github.mazilin.nautile.domain.model.ScheduleEvent
import io.github.mazilin.nautile.domain.model.ScheduleId
import io.github.mazilin.nautile.domain.model.ScheduleSource
import io.github.mazilin.nautile.domain.model.ScheduleTag
import io.github.mazilin.nautile.domain.model.ScheduleTagId
import io.github.mazilin.nautile.domain.port.Clock
import io.github.mazilin.nautile.testing.InMemoryScheduleRepository
import io.github.mazilin.nautile.ui.screen.schedule.ScheduleEditorMode
import io.github.mazilin.nautile.ui.screen.schedule.ScheduleUiState
import io.github.mazilin.nautile.ui.screen.schedule.ScheduleViewModel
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
 * R7-G3 独立验证 JVM 单测：日程页多选标签筛选、新建空标题退出/显式提交标红、
 * 系统 COURSE 标签隐藏与只读来源保护、删除日程全局 Snackbar 反馈。
 *
 * 权威依据：需求基线 v2.17、06_R7统一视觉与交互规格 §5.1–§5.3、架构提案 §2–§3。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ScheduleViewModelR7G3Test {

    private val dispatcher = UnconfinedTestDispatcher()
    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val today: LocalDate = LocalDate.of(2026, 11, 29)
    private val fixedNow: Instant = today.atTime(10, 0).atZone(zone).toInstant()

    private val courseTag = ScheduleTag(ScheduleTagId(1L), "课程表", "COURSE", 0)
    private val workTag = ScheduleTag(ScheduleTagId(2L), "工作", null, 1)
    private val lifeTag = ScheduleTag(ScheduleTagId(3L), "生活", null, 2)

    private lateinit var repository: InMemoryScheduleRepository
    private val viewModels = mutableListOf<ScheduleViewModel>()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        repository = InMemoryScheduleRepository(
            initialEvents = listOf(
                event(1L, "概率论课", 8, 9, ScheduleSource.IMPORTED, courseTag.id),
                event(2L, "周例会", 10, 11, ScheduleSource.MANUAL, workTag.id),
                event(3L, "无标签待办日程", 13, 14, ScheduleSource.MANUAL, null),
                event(4L, "AI规划复习", 15, 16, ScheduleSource.AI, lifeTag.id),
            ),
            initialTags = listOf(courseTag, workTag, lifeTag),
        )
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

    private fun newViewModel(): ScheduleViewModel =
        ScheduleViewModel(repository, Clock { fixedNow }, zone).also { viewModels += it }

    private suspend fun ScheduleViewModel.awaitState(
        predicate: (ScheduleUiState) -> Boolean,
    ): ScheduleUiState = uiState.first(predicate)

    @Test
    fun AC_R7_05_tagFilter_defaultsToSelectAll_toggleAndSelectAllWorkRealtime() = runTest(dispatcher) {
        val viewModel = newViewModel()
        val initial = viewModel.awaitState { !it.isLoading && it.tags.size == 3 }

        assertFalse("默认全选时不应处于筛选激活态", initial.isFilterActive)
        assertTrue("默认包含无标签", initial.tagFilter.includeUntagged)
        assertEquals("默认全选应显示全部 4 条日程", 4, initial.events.size)
        assertEquals("全选计数值 = 无标签(1) + 3标签 = 4", 4, initial.selectedFilterCount)

        // 取消勾选“课程表”标签
        viewModel.onToggleTagFilter(courseTag.id)
        val withoutCourse = viewModel.awaitState { !it.tagFilter.isTagSelected(courseTag.id) }
        assertTrue("取消任一标签后筛选指示器应亮起", withoutCourse.isFilterActive)
        assertEquals(3, withoutCourse.selectedFilterCount)
        assertEquals(
            setOf("周例会", "无标签待办日程", "AI规划复习"),
            withoutCourse.events.map { it.event.title }.toSet(),
        )

        // 继续取消勾选“无标签”
        viewModel.onToggleUntaggedFilter()
        val withoutCourseAndUntagged = viewModel.awaitState { !it.tagFilter.includeUntagged }
        assertEquals(2, withoutCourseAndUntagged.selectedFilterCount)
        assertEquals(
            setOf("周例会", "AI规划复习"),
            withoutCourseAndUntagged.events.map { it.event.title }.toSet(),
        )

        // 再取消“工作”与“生活”：全取消应显示 0 条，但不修改底层数据
        viewModel.onToggleTagFilter(workTag.id)
        viewModel.onToggleTagFilter(lifeTag.id)
        val noneSelected = viewModel.awaitState { it.events.isEmpty() }
        assertEquals(0, noneSelected.selectedFilterCount)
        assertEquals("底层日程数据不得丢失", 4, repository.snapshot.size)

        // 重新单独勾选“工作”标签
        viewModel.onToggleTagFilter(workTag.id)
        val onlyWork = viewModel.awaitState { it.events.size == 1 }
        assertEquals("周例会", onlyWork.events.single().event.title)

        // 点击“全选”恢复默认全显示态
        viewModel.onSelectAllTagFilters()
        val restored = viewModel.awaitState { !it.isFilterActive && it.events.size == 4 }
        assertTrue(restored.tagFilter.includeUntagged)
        assertEquals(4, restored.selectedFilterCount)
        assertEquals(0, repository.writeCount)
    }

    @Test
    fun AC_R7_13_newSchedule_emptyTitleNotRedOnOpen_dismissesCleanly_andMarksRedOnExplicitCreate() =
        runTest(dispatcher) {
            val viewModel = newViewModel()
            viewModel.onOpenNew()

            val opened = viewModel.editor.value
            assertNotNull(opened)
            assertEquals(ScheduleEditorMode.CREATE, opened!!.mode)
            assertEquals("", opened.title)
            assertFalse("新建刚打开 showTitleError 必须为 false", opened.showTitleError)
            assertNull("新建刚打开 visibleTitleError 必须为 null（不标红）", opened.visibleTitleError)
            assertTrue("新建空标题允许直接退出（canDismiss）", opened.canDismiss)
            assertTrue("canDismissEditor() 必须放行", viewModel.canDismissEditor())

            // 直接退出应丢弃草稿、返回 true 且零写库
            assertTrue("新建空标题 dismissEditor() 必须返回 true", viewModel.dismissEditor())
            assertNull("退出后编辑器必须关闭", viewModel.editor.value)
            assertEquals("丢弃草稿不得写库", 0, repository.writeCount)

            // 重新打开新建并显式点击“创建”：空标题才标红且停留不落库
            viewModel.onOpenNew()
            var created = false
            viewModel.createNew { created = true }

            val afterSubmit = viewModel.editor.value
            assertNotNull("空标题点创建不得关闭面板", afterSubmit)
            assertFalse("不得触发创建成功回调", created)
            assertTrue("显式点创建后 showTitleError 应变为 true", afterSubmit!!.showTitleError)
            assertEquals("标题不能为空", afterSubmit.visibleTitleError)
            assertEquals(0, repository.writeCount)

            // 输入非空标题后清除标题错误
            viewModel.onEditorTitleChanged("补齐标题")
            assertNull(viewModel.editor.value?.visibleTitleError)
            assertFalse(viewModel.editor.value!!.showTitleError)
        }

    @Test
    fun AC_R7_08_10_11_newHidesCourseTag_andDetailPreservesRealSourceAndExistingCourseTag() =
        runTest(dispatcher) {
            val viewModel = newViewModel()
            viewModel.awaitState { !it.isLoading }

            // 1. 新建模式隐藏系统 COURSE 标签且拒绝通过回调选中它
            viewModel.onOpenNew()
            val createEditor = viewModel.editor.value!!
            assertEquals(
                "新建 userTags 不得包含系统 COURSE 标签",
                listOf(workTag, lifeTag),
                createEditor.userTags,
            )
            assertNull("新建模式 preservedSystemTag 必须为 null", createEditor.preservedSystemTag)
            viewModel.onTagSelected(courseTag.id)
            assertNull("新建模式选择系统 COURSE 标签必须被忽略", viewModel.editor.value?.tagId)

            viewModel.onTagSelected(workTag.id)
            assertEquals("新建模式允许选择用户自定义标签", workTag.id, viewModel.editor.value?.tagId)
            viewModel.closeEditor()

            // 2. 导入课程日程详情：只读来源为“导入”且保留展示原关联的“课程表”标签
            viewModel.onOpenDetail(ScheduleId(1L))
            val importedDetail = viewModel.editor.value!!
            assertEquals(ScheduleSource.IMPORTED, importedDetail.source)
            assertEquals("导入", importedDetail.sourceLabel)
            assertEquals(courseTag, importedDetail.preservedSystemTag)
            viewModel.closeEditor()

            // 3. AI 来源日程详情：只读来源为“AI创建”，不允许普通/AI 日程新选系统 COURSE 标签
            viewModel.onOpenDetail(ScheduleId(4L))
            val aiDetail = viewModel.editor.value!!
            assertEquals(ScheduleSource.AI, aiDetail.source)
            assertEquals("AI创建", aiDetail.sourceLabel)
            assertNull(aiDetail.preservedSystemTag)
            viewModel.onTagSelected(courseTag.id)
            assertEquals(
                "原本未挂系统标签的日程不得新选 COURSE 标签",
                lifeTag.id,
                viewModel.editor.value?.tagId,
            )
            viewModel.closeEditor()

            // 4. 手动创建日程详情：只读来源为“手动创建”
            viewModel.onOpenDetail(ScheduleId(2L))
            assertEquals("手动创建", viewModel.editor.value?.sourceLabel)
        }

    @Test
    fun AC_R7_19_deleteSchedule_emitsSnackbarFeedback_andRemovesRecord() = runTest(dispatcher) {
        val viewModel = newViewModel()
        val feedbacks = mutableListOf<String>()
        val collectJob = launch(dispatcher) {
            viewModel.feedbackEvents.collect { feedbacks += it }
        }

        viewModel.onOpenDetail(ScheduleId(2L))
        assertNotNull(viewModel.editor.value)
        var deletedCallback = false
        viewModel.deleteSchedule { deletedCallback = true }

        assertTrue("删除成功应触发回调", deletedCallback)
        assertNull("删除成功应关闭编辑器", viewModel.editor.value)
        assertEquals(listOf("已删除日程"), feedbacks)
        assertNull("数据库中该日程应被移除", repository.get(ScheduleId(2L)))
        assertEquals(3, repository.snapshot.size)

        collectJob.cancel()
    }
}
