package io.github.mazilin.nautile.verification

import android.view.KeyEvent
import androidx.activity.OnBackPressedCallback
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.activity.ComponentActivity
import androidx.lifecycle.viewModelScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.mazilin.nautile.data.db.NautileDatabase
import io.github.mazilin.nautile.data.repository.RoomScheduleRepository
import io.github.mazilin.nautile.domain.model.ScheduleEvent
import io.github.mazilin.nautile.domain.model.ScheduleId
import io.github.mazilin.nautile.domain.model.ScheduleSource
import io.github.mazilin.nautile.domain.model.ScheduleSourceFilter
import io.github.mazilin.nautile.domain.model.TimeRange
import io.github.mazilin.nautile.domain.port.Clock
import io.github.mazilin.nautile.domain.repository.ScheduleRepository
import io.github.mazilin.nautile.domain.usecase.ScheduleCommands
import io.github.mazilin.nautile.interaction.AppTab
import io.github.mazilin.nautile.interaction.NavigationCoordinator
import io.github.mazilin.nautile.interaction.Overlay
import io.github.mazilin.nautile.interaction.OverlayBackResult
import io.github.mazilin.nautile.interaction.OverlayBackStack
import io.github.mazilin.nautile.ui.AppRoot
import io.github.mazilin.nautile.ui.screen.schedule.ScheduleOverlayHost
import io.github.mazilin.nautile.ui.screen.schedule.ScheduleScreen
import io.github.mazilin.nautile.ui.screen.schedule.ScheduleViewModel
import io.github.mazilin.nautile.ui.theme.NautileTheme
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * R6-G3-V1 · 模拟器 Compose UI：日程新建/详情（AC-D-06/07/08、AC-S-04 剩余、AC-M-01 辅助）。
 *
 * 装配与 `MainActivity` 同构：AppRoot + 真实 OverlayBackStack + ScheduleViewModel + 覆盖层宿主；
 * 系统返回由一个 OnBackPressedCallback 调 OverlayBackStack.back()，与 BackDispatcher 的覆盖层分支一致。
 * 数据库为内存 Room，时钟/时区固定，不污染实际数据。
 */
@RunWith(AndroidJUnit4::class)
class AcScheduleG3SheetsUiTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val today: LocalDate = LocalDate.of(2026, 11, 25)
    private val fixedNow: Instant = today.atTime(10, 0).atZone(zone).toInstant()

    private val navigation = NavigationCoordinator()
    private val overlays = OverlayBackStack()

    private lateinit var database: NautileDatabase
    private lateinit var repository: ScheduleRepository
    private lateinit var viewModel: ScheduleViewModel

    private val workTagId: Long = 2L

    @Before
    fun setUp() {
        database = ScheduleG2TestSupport.createDatabase()
        ScheduleG2TestSupport.seedCourseTag(database)
        database.openHelper.writableDatabase.execSQL(
            "INSERT INTO schedule_tags (id, name, system_key, sort_order, created_at, updated_at) " +
                "VALUES ($workTagId, '工作', NULL, 1, 0, 0)",
        )
        repository = RoomScheduleRepository(database)
        val start = today.atTime(9, 0).atZone(zone).toInstant()
        val end = today.atTime(10, 0).atZone(zone).toInstant()
        runBlocking {
            repository.insert(
                ScheduleEvent(
                    id = ScheduleId(0),
                    title = "原日程",
                    note = null,
                    startAt = start,
                    endAt = end,
                    source = ScheduleSource.MANUAL,
                    tagId = null,
                    seriesId = null,
                    originalStartAt = null,
                    createdAt = start,
                    updatedAt = start,
                ),
            )
        }
        viewModel = ScheduleViewModel(
            repository = repository,
            clock = Clock { fixedNow },
            zoneId = zone,
            commands = ScheduleCommands(repository, Clock { fixedNow }),
        )
    }

    @After
    fun tearDown() {
        viewModel.viewModelScope.cancel()
        database.close()
    }

    private fun launch() {
        // OnBackPressedDispatcher 必须在主线程注册（测试夹具错误修正，非业务问题）。
        composeRule.runOnUiThread {
            composeRule.activity.onBackPressedDispatcher.addCallback(
                composeRule.activity,
                object : OnBackPressedCallback(true) {
                    override fun handleOnBackPressed() {
                        // 与 MainActivity 的覆盖层分支一致：Blocked 已消费但保留面板。
                        if (overlays.back() == OverlayBackResult.NoOverlay) {
                            isEnabled = false
                            composeRule.activity.onBackPressedDispatcher.onBackPressed()
                            isEnabled = true
                        }
                    }
                },
            )
        }
        composeRule.setContent { G3Harness(viewModel, overlays, navigation) }
        composeRule.runOnIdle { navigation.selectTab(AppTab.SCHEDULE) }
        composeRule.waitUntil(5_000) { !viewModel.uiState.value.isLoading }
        composeRule.waitForIdle()
    }

    private fun pressBack() {
        composeRule.runOnIdle { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        composeRule.waitForIdle()
    }

    private fun dismissTagFilter() {
        composeRule.onNodeWithTag("schedule_tag_filter_menu").assertIsDisplayed()
        // 返回键先交给具有焦点的 Popup 窗口处理。
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("schedule_tag_filter_menu").assertDoesNotExist()
    }

    private fun openNew() {
        composeRule.onNodeWithTag("add_schedule").performClick()
        composeRule.waitUntil(5_000) { viewModel.editor.value != null }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("new_schedule_sheet").assertIsDisplayed()
    }

    private fun openDetail() {
        // 时间网格初始停在 00:00；先滚动到事件块，避免点击落在视口外。
        composeRule.onNodeWithTag("schedule_time_grid")
            .performScrollToNode(hasTestTag("schedule_event_1"))
        composeRule.onNodeWithTag("schedule_event_1").performClick()
        composeRule.waitUntil(5_000) { viewModel.editor.value != null }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("schedule_detail_sheet").assertIsDisplayed()
    }

    private fun stored(): ScheduleEvent? = runBlocking { repository.get(ScheduleId(1L)) }

    private fun storedCount(): Int = runBlocking {
        repository.observeInRange(anyRange(), ScheduleSourceFilter.MERGED).first().size
    }

    private fun anyRange(): TimeRange = TimeRange(
        startInclusive = today.minusDays(30).atStartOfDay(zone).toInstant(),
        endExclusive = today.plusDays(30).atStartOfDay(zone).toInstant(),
    )

    private fun waitForStored(description: String, predicate: (ScheduleEvent?) -> Boolean) {
        composeRule.waitUntil(5_000) { predicate(stored()) }
    }

    // ---------- AC-D-06：详情半屏、编辑即保存、导航隐藏、草稿保留 ----------

    @Test
    fun acD06_detailSheet_hidesNavigation_andEachFieldSavesImmediately() {
        launch()
        composeRule.onNodeWithTag("tab_SCHEDULE").assertExists()

        openDetail()
        composeRule.onNodeWithTag("tab_SCHEDULE").assertDoesNotExist()

        // 标题：改后切到备注字段（切换字段即保存）。
        composeRule.onNodeWithTag("schedule_title_field").performTextClearance()
        composeRule.onNodeWithTag("schedule_title_field").performTextInput("改后标题")
        composeRule.onNodeWithTag("schedule_note_field").performClick()
        waitForStored("标题切换字段即保存") { it?.title == "改后标题" }
        // 备注：输入后切回标题字段即保存。
        composeRule.onNodeWithTag("schedule_note_field").performTextInput("备注草稿")
        composeRule.onNodeWithTag("schedule_title_field").performClick()
        waitForStored("备注切换字段即保存") { it?.note == "备注草稿" }

        // 标签：选择用户标签“工作”，来源仍手动创建（R7 #8 普通日程不显示系统“课程表”标签）。
        composeRule.onNodeWithTag("schedule_tag_$workTagId").performClick()
        waitForStored("标签选择即保存") { it?.tagId?.value == workTagId }
        composeRule.onNodeWithText("手动创建").assertIsDisplayed()

        // 结束时间：单行按钮切入共享 NautileDateTimePanel → 点时间行 → 24h 直输 11:30 并确认。
        composeRule.onNodeWithTag("schedule_end_datetime").performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithTag("unified_dt_calendar").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("unified_dt_time_row").performScrollTo().performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithTag("unified_dt_time_picker").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("unified_dt_time_input").performScrollTo().performTextReplacement("11:30")
        composeRule.onNodeWithTag("unified_dt_time_input").assertTextContains("11:30", substring = true)
        composeRule.onNodeWithTag("unified_dt_time_confirm").performScrollTo().performClick()
        composeRule.onNodeWithTag("unified_dt_confirm").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(
            "日历确定应回填结束时间",
            LocalTime.of(11, 30),
            viewModel.editor.value?.endTime,
        )
        waitForStored("时间确认即保存") {
            it?.endAt?.atZone(zone)?.toLocalTime() == LocalTime.of(11, 30)
        }
        // 日历确定后回表单，再验证开始时间行。
        composeRule.onNodeWithTag("schedule_detail_sheet").assertIsDisplayed()

        // 开始时间单行按钮打开日历面板，返回回到表单（日期落库由 JVM 用例覆盖）。
        composeRule.onNodeWithTag("schedule_start_datetime").performScrollTo().performClick()
        composeRule.onNodeWithTag("unified_dt_calendar").assertIsDisplayed()
        pressBack()
        composeRule.onNodeWithTag("schedule_title_field").assertIsDisplayed()

        // 关闭后重开，草稿已保存为新值（导航隐藏不丢草稿）。
        composeRule.onNodeWithTag("schedule_close").performClick()
        composeRule.waitUntil(5_000) { viewModel.editor.value == null }
        composeRule.onNodeWithTag("tab_SCHEDULE").assertExists()

        openDetail()
        composeRule.onNodeWithTag("schedule_title_field").assertTextContains("改后标题", substring = true)
        composeRule.onNodeWithTag("tab_SCHEDULE").assertDoesNotExist()
    }

    @Test
    fun acD06_deleteConfirm_cancelKeeps_thenConfirmRemovesAndCloses() {
        launch()
        openDetail()

        composeRule.onNodeWithTag("schedule_delete").performClick()
        composeRule.onNodeWithText("删除后不可恢复").assertIsDisplayed()
        composeRule.onNodeWithText("取消").performClick()
        composeRule.onNodeWithTag("schedule_detail_sheet").assertIsDisplayed()
        assertNotNull("取消删除后记录仍在", stored())

        composeRule.onNodeWithTag("schedule_delete").performClick()
        composeRule.onNodeWithTag("schedule_delete_confirm").performClick()
        composeRule.waitUntil(5_000) { viewModel.editor.value == null }
        composeRule.onNodeWithTag("schedule_detail_sheet").assertDoesNotExist()
        composeRule.onNodeWithTag("tab_SCHEDULE").assertExists()
        assertEquals(0, storedCount())
    }

    @Test
    fun acD06_writeFailure_showsErrorAndNoSuccessText() {
        launch()
        openDetail()
        // 制造写入失败的真实分支：记录在面板打开后被删除 → updateField 返回 NotFound。
        runBlocking { repository.delete(ScheduleId(1L)) }

        composeRule.onNodeWithTag("schedule_title_field").performTextClearance()
        composeRule.onNodeWithTag("schedule_title_field").performTextInput("失败分支标题")
        composeRule.onNodeWithTag("schedule_note_field").performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("日程不存在").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("日程不存在").performScrollTo().assertIsDisplayed()
        composeRule.onAllNodesWithText("已保存").assertCountEquals(0)
        composeRule.onAllNodesWithText("保存成功").assertCountEquals(0)
        composeRule.onNodeWithTag("schedule_detail_sheet").assertIsDisplayed()
    }

    // ---------- AC-D-08：无效字段两次都被阻止，修正后可离开 ----------

    @Test
    fun acD08_invalidTitle_blocksSwitchAndTwoCloses_thenCorrectionAllowsLeave() {
        launch()
        openDetail()

        composeRule.onNodeWithTag("schedule_title_field").performTextClearance()
        composeRule.onNodeWithTag("schedule_note_field").performClick()
        // 字段下方提示与“阻止关闭”提示可能同时存在，至少一条可见即满足“提示”。
        composeRule.onAllNodesWithText("标题不能为空").onFirst().assertIsDisplayed()

        pressBack()
        composeRule.onNodeWithTag("schedule_detail_sheet").assertIsDisplayed()
        // 字段下方提示与“阻止关闭”提示可能同时存在，至少一条可见即满足“提示”。
        composeRule.onAllNodesWithText("标题不能为空").onFirst().assertIsDisplayed()

        pressBack()
        composeRule.onNodeWithTag("schedule_detail_sheet").assertIsDisplayed()
        // 字段下方提示与“阻止关闭”提示可能同时存在，至少一条可见即满足“提示”。
        composeRule.onAllNodesWithText("标题不能为空").onFirst().assertIsDisplayed()
        assertEquals("无效值不得写库", "原日程", stored()?.title)

        // 字段保持可编辑，修正后可离开。
        composeRule.onNodeWithTag("schedule_title_field").performTextInput("修正后标题")
        composeRule.onNodeWithTag("schedule_title_field").assertTextContains("修正后标题", substring = true)
        pressBack()
        composeRule.waitUntil(5_000) { viewModel.editor.value == null }
        composeRule.onNodeWithTag("schedule_detail_sheet").assertDoesNotExist()
        waitForStored("修正值应保存") { it?.title == "修正后标题" }
        composeRule.onNodeWithTag("tab_SCHEDULE").assertExists()
    }

    @Test
    fun acD08_invalidTimeRange_blocksCloseWithoutWriting_thenFixAndLeave() {
        launch()
        openDetail()

        // 结束 08:00 早于开始 09:00：确认后内联报错，不写库。
        composeRule.onNodeWithTag("schedule_end_datetime").performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithTag("unified_dt_calendar").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("unified_dt_time_row").performScrollTo().performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithTag("unified_dt_time_picker").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("unified_dt_time_input").performScrollTo().performTextReplacement("08:00")
        composeRule.onNodeWithTag("unified_dt_time_input").assertTextContains("08:00", substring = true)
        composeRule.onNodeWithTag("unified_dt_time_confirm").performScrollTo().performClick()
        composeRule.onNodeWithTag("unified_dt_confirm").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(
            "日历确定应回填结束时间（非法起止不写库）",
            LocalTime.of(8, 0),
            viewModel.editor.value?.endTime,
        )
        composeRule.onAllNodesWithText("结束时间必须晚于开始时间").onFirst().assertIsDisplayed()
        pressBack() // 关闭被阻止
        composeRule.onNodeWithTag("schedule_detail_sheet").assertIsDisplayed()
        assertEquals(
            "非法起止不得写库",
            LocalTime.of(10, 0),
            stored()?.endAt?.atZone(zone)?.toLocalTime(),
        )

        // 修正为 10:30 后可关闭。
        composeRule.onNodeWithTag("schedule_end_datetime").performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithTag("unified_dt_calendar").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("unified_dt_time_row").performScrollTo().performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithTag("unified_dt_time_picker").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("unified_dt_time_input").performScrollTo().performTextReplacement("10:30")
        composeRule.onNodeWithTag("unified_dt_time_confirm").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("unified_dt_confirm").performScrollTo().performClick()
        pressBack() // 表单 → 关闭（有效）
        composeRule.waitUntil(5_000) { viewModel.editor.value == null }
        waitForStored("修正后应保存") {
            it?.endAt?.atZone(zone)?.toLocalTime() == LocalTime.of(10, 30)
        }
    }

    // ---------- AC-D-07：新建入口、取消、无效阻止、原位插入 ----------

    @Test
    fun acD07_entryAboveNavigation_andCancelGeneratesNothing() {
        launch()

        val fab = composeRule.onNodeWithTag("add_schedule").getUnclippedBoundsInRoot()
        val nav = composeRule.onNodeWithTag("tab_SCHEDULE").getUnclippedBoundsInRoot()
        assertTrue(
            "新建入口应位于导航上方（FAB 底 ${fab.bottom} 应不高于导航项顶 ${nav.top}）",
            fab.bottom.value <= nav.top.value,
        )

        openNew()
        // R7 #13：新建刚打开空标题不标红，导航隐藏。
        composeRule.onAllNodesWithTag("schedule_title_error", useUnmergedTree = true).assertCountEquals(0)
        composeRule.onNodeWithTag("tab_SCHEDULE").assertDoesNotExist()

        composeRule.onNodeWithTag("schedule_cancel").assertIsDisplayed().performClick()
        composeRule.waitUntil(5_000) { viewModel.editor.value == null }
        composeRule.onNodeWithTag("new_schedule_sheet").assertDoesNotExist()
        composeRule.onNodeWithTag("tab_SCHEDULE").assertExists()
        assertEquals("取消不生成半成品（AC-D-07）", 1, storedCount())
    }

    @Test
    fun acD07_invalidCreateStaysAndShowsError_thenCreateInsertsInPlaceKeepingFilter() {
        launch()
        // R7 #5：先通过顶栏多选标签筛选取消勾选“课程表”，保留“无标签”。
        composeRule.onNodeWithTag("schedule_tag_filter_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("filter_tag_${ScheduleG2TestSupport.COURSE_TAG_ID}").performClick()
        composeRule.waitForIdle()
        dismissTagFilter()
        composeRule.onNodeWithTag("schedule_tag_filter_badge").assertIsDisplayed()

        openNew()
        // 显式点“创建”时标红空标题，不关闭面板且不写库。
        composeRule.onNodeWithTag("schedule_create").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("new_schedule_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("schedule_title_error", useUnmergedTree = true).assertIsDisplayed()
        assertEquals("无效信息不得生成记录", 1, storedCount())

        composeRule.onNodeWithTag("schedule_title_field").performTextInput("新建日程A")
        composeRule.onNodeWithTag("schedule_create").assertIsDisplayed().performClick()
        composeRule.waitUntil(5_000) { viewModel.editor.value == null }
        composeRule.onNodeWithTag("new_schedule_sheet").assertDoesNotExist()
        val created = runBlocking { repository.observeInRange(anyRange(), ScheduleSourceFilter.MERGED).first() }
            .first { it.title == "新建日程A" }
        composeRule.waitUntil(5_000) {
            viewModel.uiState.value.events.any { it.event.id.value == created.id.value }
        }
        // 不跳页、不改多选标签筛选（AC-D-07 / R7 #5）。
        composeRule.onNodeWithTag("schedule_tag_filter_badge").assertIsDisplayed()
        assertEquals(2, storedCount())
        assertEquals("新建来源固定手动创建", ScheduleSource.MANUAL, created.source)
    }

    // ---------- AC-M-01：严格 24h 输入与分层返回（辅助核对） ----------

    @Test
    fun acM01_strict24hInputs_showInlineErrorBlockConfirmWithoutSilentFix() {
        launch()
        openNew()
        composeRule.onNodeWithTag("schedule_start_datetime").performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithTag("unified_dt_calendar").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("unified_dt_time_row").performScrollTo().performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithTag("unified_dt_time_picker").fetchSemanticsNodes().isNotEmpty()
        }

        listOf("25:00", "12:60", "abc").forEach { value ->
            composeRule.onNodeWithTag("unified_dt_time_input").performScrollTo().performTextReplacement(value)
            composeRule.waitForIdle()
            composeRule.onNodeWithText("请输入 00:00–23:59 的 24 小时制时间").assertIsDisplayed()
            composeRule.onNodeWithTag("unified_dt_time_confirm").assertIsNotEnabled()
            // 不静默修正：输入框仍保留原文本。
            composeRule.onNodeWithTag("unified_dt_time_input").assertTextContains(value)
        }

        composeRule.onNodeWithTag("unified_dt_time_input").performScrollTo().performTextReplacement("08:15")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("unified_dt_time_confirm").assertIsEnabled()
        composeRule.onNodeWithTag("unified_dt_time_confirm").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText("08:15").assertCountEquals(1)
    }

    @Test
    fun acM01_systemBackClosesTimeDial_thenCalendar_thenSheet() {
        launch()
        openNew()
        // 直接写入标题，避免测试输入焦点/IME 干扰分层返回断言（非交互断言项）。
        composeRule.runOnIdle { viewModel.onEditorTitleChanged("分层返回") }

        composeRule.onNodeWithTag("schedule_start_datetime").performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithTag("unified_dt_calendar").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("unified_dt_time_row").performScrollTo().performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithTag("unified_dt_time_picker").fetchSemanticsNodes().isNotEmpty()
        }

        pressBack()
        composeRule.onNodeWithTag("unified_dt_calendar").assertIsDisplayed()
        composeRule.onAllNodesWithTag("unified_dt_time_picker").assertCountEquals(0)

        pressBack()
        composeRule.onNodeWithTag("schedule_title_field").assertIsDisplayed()
        composeRule.onNodeWithTag("unified_dt_calendar").assertDoesNotExist()

        pressBack()
        composeRule.waitUntil(5_000) { viewModel.editor.value == null }
        composeRule.onNodeWithTag("new_schedule_sheet").assertDoesNotExist()
        composeRule.onNodeWithTag("tab_SCHEDULE").assertExists()
        assertEquals("仅返回关闭不生成记录", 1, storedCount())
    }

    // ---------- AC-S-04 / R7 #5/#8/#10/#11：新建隐藏来源与系统标签、用户标签不改来源 ----------

    @Test
    fun acS04_tagChipChangesTagOnly_andMultiSelectTagFilterWorks() {
        launch()
        openNew()
        composeRule.onNodeWithTag("schedule_tag_none").assertIsSelected()
        // R7 #10：新建面板隐藏来源行，隐藏系统“课程表”标签。
        composeRule.onNodeWithTag("schedule_source_value").assertDoesNotExist()
        composeRule.onNodeWithTag("schedule_tag_${ScheduleG2TestSupport.COURSE_TAG_ID}").assertDoesNotExist()

        composeRule.onNodeWithTag("schedule_tag_$workTagId").performClick()
        composeRule.onNodeWithTag("schedule_tag_$workTagId").assertIsSelected()

        composeRule.onNodeWithTag("schedule_title_field").performTextInput("带工作标签的日程")
        composeRule.onNodeWithTag("schedule_create").assertIsDisplayed().performClick()
        composeRule.waitUntil(5_000) { viewModel.editor.value == null }
        val created = runBlocking { repository.observeInRange(anyRange(), ScheduleSourceFilter.MERGED).first() }
            .first { it.title == "带工作标签的日程" }
        composeRule.waitUntil(5_000) {
            viewModel.uiState.value.events.any { it.event.id.value == created.id.value }
        }
        assertEquals("标签不改变来源（AC-S-04）", ScheduleSource.MANUAL, created.source)
        assertEquals(workTagId, created.tagId?.value)

        // 顶栏多选标签筛选：取消勾选“工作”标签，新日程隐藏且不叠空态；恢复勾选后重新可见。
        composeRule.onNodeWithTag("schedule_tag_filter_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("filter_tag_$workTagId").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("schedule_empty_state").assertDoesNotExist()
        composeRule.onNodeWithTag("schedule_event_${created.id.value}").assertDoesNotExist()

        composeRule.onNodeWithTag("schedule_tag_filter_select_all").performClick()
        composeRule.waitForIdle()
        dismissTagFilter()
        composeRule.onNodeWithTag("schedule_time_grid")
            .performScrollToNode(hasTestTag("schedule_event_${created.id.value}"))
        composeRule.onNodeWithTag("schedule_event_${created.id.value}").assertIsDisplayed()
    }
}

/** 与 MainActivity 同构的最小装配：AppRoot + 真实覆盖层宿主。 */
@Composable
private fun G3Harness(
    viewModel: ScheduleViewModel,
    overlays: OverlayBackStack,
    navigation: NavigationCoordinator,
) {
    NautileTheme {
        val state by viewModel.uiState.collectAsState()
        val editor by viewModel.editor.collectAsState()
        AppRoot(
            navigation = navigation,
            overlays = overlays,
            tabContent = { tab ->
                if (tab == AppTab.SCHEDULE) {
                    ScheduleScreen(
                        state = state,
                        onDateSelected = viewModel::onDateSelected,
                        onToday = viewModel::onToday,
                        onViewModeSelected = viewModel::onViewModeSelected,
                        onToggleTagFilter = viewModel::onToggleTagFilter,
                        onToggleUntaggedFilter = viewModel::onToggleUntaggedFilter,
                        onSelectAllTagFilters = viewModel::onSelectAllTagFilters,
                        onOpenNew = {
                            viewModel.onOpenNew()
                            val opened = overlays.open(
                                Overlay.NewSchedule,
                                canDismiss = { viewModel.dismissEditor() },
                            )
                            if (!opened) viewModel.closeEditor()
                        },
                        onOpenDetail = { id ->
                            viewModel.onOpenDetail(id)
                            val opened = overlays.open(
                                Overlay.ScheduleDetail(id.value),
                                canDismiss = { viewModel.dismissEditor() },
                            )
                            if (!opened) viewModel.closeEditor()
                        },
                    )
                } else {
                    Text("其他页")
                }
            },
            fullScreenContent = {},
            overlayContent = {
                ScheduleOverlayHost(
                    viewModel = viewModel,
                    editor = editor,
                    onOverlayClosed = { overlays.close() },
                )
            },
        )
    }
}
