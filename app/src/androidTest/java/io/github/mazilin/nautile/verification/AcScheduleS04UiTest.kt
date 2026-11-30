package io.github.mazilin.nautile.verification

import androidx.lifecycle.viewModelScope
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.mazilin.nautile.data.db.NautileDatabase
import io.github.mazilin.nautile.ui.screen.schedule.ScheduleViewModel
import java.time.LocalDate
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * R6-G2-V2 · AC-S-04 部分（模拟器 Compose UI）：无课程数据下的三来源筛选与空态。
 *
 * 已确认口径（D-new1、决定 b、边界 e）：新建只允许普通来源；“课程表”只是标签；
 * 标签不参与筛选。夹具为“无 COURSE 来源数据 + 一条手动标了课程表标签的普通日程”。
 * 预期依据：需求基线 v2.16 AC-S-04（L532）、PhaseA_FR_AC子集 §4.3/§4.5。
 */
@RunWith(AndroidJUnit4::class)
class AcScheduleS04UiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val today: LocalDate = LocalDate.of(2026, 11, 25)

    private lateinit var database: NautileDatabase
    private lateinit var viewModel: ScheduleViewModel
    private var emptyDatabase: NautileDatabase? = null
    private var emptyViewModel: ScheduleViewModel? = null

    @Before
    fun setUp() {
        database = ScheduleG2TestSupport.createDatabase()
        ScheduleG2TestSupport.seedCourseTag(database)
        ScheduleG2TestSupport.seed(
            database,
            listOf(
                ScheduleG2TestSupport.event(
                    id = 1L,
                    title = "标了课程表标签的普通日程",
                    date = today,
                    startHour = 9,
                    endHour = 10,
                    tagId = ScheduleG2TestSupport.COURSE_TAG_ID,
                ),
            ),
        )
        viewModel = ScheduleG2TestSupport.newViewModel(database, today)
    }

    @After
    fun tearDown() {
        viewModel.viewModelScope.cancel()
        emptyViewModel?.viewModelScope?.cancel()
        emptyDatabase?.close()
        database.close()
    }

    private fun launch() {
        composeRule.setContent { ScheduleG2Screen(viewModel) }
        composeRule.waitUntil(5_000) { !viewModel.uiState.value.isLoading }
        composeRule.waitForIdle()
    }

    @Test
    fun acS04_tagFilterHidesAndRestoresEvent_withoutOverlayEmptyState() {
        launch()
        // R7-G3：默认全选，带课程表标签的日程可见且仅展示标签名（不叠加空态、不显示“合并”）。
        composeRule.onNodeWithTag("schedule_event_1").assertIsDisplayed()
        composeRule.onNodeWithText("课程表").assertExists()
        composeRule.onAllNodesWithText("合并").assertCountEquals(0)

        // 打开顶栏多选标签筛选菜单，取消勾选“课程表”。
        composeRule.onNodeWithTag("schedule_tag_filter_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("schedule_tag_filter_menu").assertIsDisplayed()
        composeRule.onNodeWithTag("filter_tag_${ScheduleG2TestSupport.COURSE_TAG_ID}").performClick()
        composeRule.waitForIdle()

        // 过滤后无命中事件：不叠加居中空态遮挡时间轴网格，菜单保持打开支持连续多选。
        composeRule.onNodeWithTag("schedule_tag_filter_menu").assertIsDisplayed()
        composeRule.onNodeWithTag("schedule_empty_state").assertDoesNotExist()
        composeRule.onNodeWithTag("schedule_event_1").assertDoesNotExist()
        composeRule.onNodeWithTag("schedule_hour_row_0").assertExists()
        assertEquals(0, viewModel.uiState.value.events.size)

        // 点击“全选”恢复显示。
        composeRule.onNodeWithTag("schedule_tag_filter_select_all").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("schedule_event_1").assertIsDisplayed()
        assertEquals(1, viewModel.uiState.value.events.size)
    }

    @Test
    fun acS04_topBarUsesMultiSelectTagFilter_withoutLegacySourceRow() {
        launch()

        // R7-G3：移除旧三来源芯片（含“合并”），统一为顶栏多选标签筛选菜单。
        composeRule.onNodeWithTag("schedule_source_course").assertDoesNotExist()
        composeRule.onNodeWithTag("schedule_source_merged").assertDoesNotExist()
        composeRule.onNodeWithTag("schedule_source_regular").assertDoesNotExist()
        composeRule.onNodeWithTag("schedule_tag_filter_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("filter_tag_none").assertIsDisplayed()
        composeRule.onNodeWithTag("filter_tag_${ScheduleG2TestSupport.COURSE_TAG_ID}").assertIsDisplayed()
        composeRule.onAllNodesWithText("合并").assertCountEquals(0)
    }

    @Test
    fun acS04_emptyDatabase_keepsCleanTimelineGridAndUsableControls() {
        val emptyDb = ScheduleG2TestSupport.createDatabase()
        val emptyVm = ScheduleG2TestSupport.newViewModel(emptyDb, today)
        emptyDatabase = emptyDb
        emptyViewModel = emptyVm

        composeRule.setContent { ScheduleG2Screen(emptyVm) }
        composeRule.waitUntil(5_000) { !emptyVm.uiState.value.isLoading }
        composeRule.waitForIdle()

        // R7 #4：无日程时不出现“暂无日程”空态遮挡时间轴网格。
        composeRule.onNodeWithTag("schedule_empty_state").assertDoesNotExist()
        composeRule.onAllNodesWithText("暂无日程").assertCountEquals(0)
        composeRule.onNodeWithTag("schedule_time_grid").assertIsDisplayed()
        composeRule.onNodeWithTag("schedule_hour_row_0").assertExists()
        composeRule.onNodeWithTag("schedule_event_1").assertDoesNotExist()

        // 日期条、视图按钮、标签筛选与新建入口均可用。
        composeRule.onNodeWithTag("schedule_date_strip").assertIsDisplayed()
        composeRule.onNodeWithTag("schedule_view_button").assertIsDisplayed()
        composeRule.onNodeWithTag("schedule_tag_filter_button").assertIsDisplayed()
        composeRule.onNodeWithTag("add_schedule").assertIsDisplayed().assertHasClickAction()
    }
}
