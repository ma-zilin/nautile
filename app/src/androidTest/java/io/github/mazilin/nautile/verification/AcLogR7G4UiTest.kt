package io.github.mazilin.nautile.verification

import android.content.ContentValues
import android.graphics.Bitmap
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.mazilin.nautile.data.db.NautileDatabase
import io.github.mazilin.nautile.data.repository.RoomTimeCategoryRepository
import io.github.mazilin.nautile.data.repository.RoomTimeLogRepository
import io.github.mazilin.nautile.domain.model.TimeCategoryId
import io.github.mazilin.nautile.domain.usecase.TimeLogCommands
import io.github.mazilin.nautile.ui.screen.log.LogOverlayHost
import io.github.mazilin.nautile.ui.screen.log.LogScreen
import io.github.mazilin.nautile.ui.screen.log.LogViewModel
import io.github.mazilin.nautile.ui.screen.log.RunningTimerBar
import io.github.mazilin.nautile.ui.theme.NautileTheme
import java.time.LocalDate
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AcLogR7G4UiTest {
    @get:Rule val compose = createComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val clock = G4Clock()
    private lateinit var db: NautileDatabase
    private lateinit var logs: RoomTimeLogRepository
    private lateinit var vm: LogViewModel
    private var study = TimeCategoryId(0)
    private var math = TimeCategoryId(0)
    private var work = TimeCategoryId(0)

    @Before
    fun setUp() {
        db = LogG4.freshDatabase(instrumentation.targetContext)
        logs = RoomTimeLogRepository(db)
        val categories = RoomTimeCategoryRepository(db)
        runBlocking {
            study = LogG4.seedCategory(categories, "学习")
            math = LogG4.seedCategory(categories, "概率论", parentId = study)
            work = LogG4.seedCategory(categories, "工作")
        }
        vm = LogViewModel(logs, categories, G4FakeSettingsRepository(), TimeLogCommands(logs, categories, clock), clock, LogG4.zone)
    }

    @After
    fun tearDown() {
        vm.viewModelScope.cancel()
        db.close()
    }

    private fun launch(onNavigationVisibilityChanged: (Boolean) -> Unit = {}) {
        compose.setContent {
            val state by vm.uiState.collectAsStateWithLifecycle()
            val editor by vm.editor.collectAsStateWithLifecycle()
            val detail by vm.detail.collectAsStateWithLifecycle()
            val snackbar = remember { SnackbarHostState() }
            LaunchedEffect(vm) { vm.feedbackEvents.collect { snackbar.showSnackbar(it) } }
            NautileTheme {
                Surface(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize()) {
                        Column(Modifier.fillMaxSize()) {
                            LogScreen(
                                state = state,
                                onOpenLog = { vm.onOpenLog(it) },
                                onOpenAction = vm::onOpenAction,
                                onToggleMode = vm::onToggleMode,
                                onDateSelected = vm::onDateSelected,
                                onViewModeSelected = vm::onViewModeSelected,
                                onGoToToday = vm::onGoToToday,
                                onNavigationVisibilityChanged = onNavigationVisibilityChanged,
                                modifier = Modifier.weight(1f),
                            )
                            if (state.running.isNotEmpty()) RunningTimerBar(state.running, vm::onRunningTimerTap)
                        }
                        LogOverlayHost(vm, editor, detail, state, {}, {})
                        SnackbarHost(snackbar, Modifier.align(Alignment.TopCenter))
                    }
                }
            }
        }
        compose.waitUntil(5_000) { !vm.uiState.value.isLoading }
        await("log_time_grid")
    }

    private fun node(tag: String) = compose.onNodeWithTag(tag)
    private fun await(tag: String, present: Boolean = true) {
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() == present
        }
        compose.waitForIdle()
    }
    private fun openTimer() {
        node("add_log").performClick()
        await("log_tab_timer")
        node("log_tab_timer").assertIsSelected()
    }
    private fun openManual() {
        openTimer()
        node("log_tab_manual").performClick()
        await("log_manual_save")
        node("log_tab_manual").assertIsSelected()
    }
    private fun tapOutsideSheet() {
        compose.onRoot().performTouchInput { click(Offset(center.x, top + 32f)) }
    }
    private fun snapshot() = runBlocking { logs.observeAllDescending().first() }

    private fun capture(name: String) {
        compose.waitForIdle()
        instrumentation.waitForIdleSync()
        val bitmap = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
        val resolver = instrumentation.targetContext.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, "r7g4_$name.png")
            put(MediaStore.Downloads.MIME_TYPE, "image/png")
            put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/nautile_evidence")
        }
        try {
            val uri = requireNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values))
            requireNotNull(resolver.openOutputStream(uri)).use { out ->
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
            }
            assertTrue(requireNotNull(resolver.openInputStream(uri)).use { it.read() } >= 0)
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun AC_T_20_emptyTimelineHasAllHoursAndOneThreeSevenColumnsAndDirectModeToggle() {
        launch()
        listOf("log_view_button", "log_mode_toggle", "settings_entry", "log_pick_date_button", "log_date_strip", "log_today_button")
            .forEach { node(it).assertIsDisplayed() }
        node("log_empty_state").assertDoesNotExist()
        compose.onNodeWithText("暂无记录").assertDoesNotExist()
        fun count(prefix: String, expected: Int) {
            compose.onAllNodes(SemanticsMatcher("tag starts with $prefix") {
                val tag = it.config.getOrElse(SemanticsProperties.TestTag) { "" }
                tag.startsWith(prefix) && tag.removePrefix(prefix).toIntOrNull() != null
            }, useUnmergedTree = true).assertCountEquals(expected)
        }
        count("log_hour_row_", 24)
        count("log_grid_column_", 1)
        for ((mode, columns) in listOf("THREE_DAY" to 3, "WEEK" to 7, "DAY" to 1)) {
            node("log_view_button").performClick()
            await("log_view_mode_$mode")
            node("log_view_mode_$mode").performClick()
            compose.waitForIdle()
            count("log_grid_column_", columns)
        }
        node("log_mode_toggle").performClick()
        await("stats_content")
        node("log_mode_selector").assertDoesNotExist()
        node("log_view_button").assertDoesNotExist()
        node("stats_period_menu").assertIsDisplayed()
        capture("log_stats_direct_toggle")
        node("log_mode_toggle").performClick()
        await("log_time_grid")
    }

    @Test
    fun recordTopOverscrollKeepsRecordAndTimelineStillScrolls() {
        val navigationVisibility = mutableListOf<Boolean>()
        launch { navigationVisibility += it }
        val scroll = verticalScrollWithin("log_time_grid")
        scroll.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, -100_000f) }
        compose.waitForIdle()
        assertEquals(0f, scrollValue(scroll), 1f)
        scroll.performTouchInput { swipeDown(startY = height * .25f, endY = height * .70f, durationMillis = 700) }
        node("log_time_grid").assertIsDisplayed()
        assertEquals(0f, scrollValue(scroll), 1f)
        scroll.performTouchInput { swipeUp(startY = height * .70f, endY = height * .25f, durationMillis = 700) }
        assertTrue("记录时间轴仍可滚动", scrollValue(scroll) > 0f)
        compose.runOnIdle { assertEquals(false, navigationVisibility.last()) }
        scroll.performTouchInput { swipeDown(startY = height * .25f, endY = height * .70f, durationMillis = 700) }
        compose.runOnIdle { assertEquals(true, navigationVisibility.last()) }
        node("log_mode_toggle").performClick()
        await("stats_content")
    }

    @Test
    fun statisticsBottomOverscrollKeepsStatisticsAndContentStillScrolls() {
        val day = LogG4.today
        runBlocking {
            val categories = RoomTimeCategoryRepository(db)
            repeat(24) { index ->
                val category = LogG4.seedCategory(categories, "分类 $index")
                LogG4.seedLog(logs, category, LogG4.instant(day, 8), LogG4.instant(day, 9))
            }
        }
        launch()
        node("log_mode_toggle").performClick()
        await("stats_pie_chart")
        val scroll = verticalScrollWithin("stats_content")
        scroll.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 100_000f) }
        compose.waitForIdle()
        val bottom = scrollValue(scroll)
        assertTrue("统计内容需足以滚动", bottom > 0f)
        scroll.performTouchInput { swipeUp(startY = height * .70f, endY = height * .25f, durationMillis = 700) }
        node("stats_content").assertIsDisplayed()
        assertEquals(bottom, scrollValue(scroll), 1f)
        scroll.performTouchInput { swipeDown(startY = height * .25f, endY = height * .70f, durationMillis = 700) }
        assertTrue("统计内容仍可滚动", scrollValue(scroll) < bottom)
        node("log_mode_toggle").performClick()
        await("log_time_grid")
    }

    private fun verticalScrollWithin(tag: String) = compose.onNode(
        (hasTestTag(tag) or hasAnyAncestor(hasTestTag(tag))) and
            SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange),
        useUnmergedTree = true,
    )

    private fun scrollValue(node: SemanticsNodeInteraction): Float {
        val range = node.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        return compose.runOnIdle { range.value() }
    }

    @Test
    fun weekDateStrip_canBrowseAndSelectPreviousWeek() {
        val monday = LocalDate.of(2026, 11, 23)
        val sunday = monday.minusDays(1)
        val previous = runBlocking { LogG4.seedLog(logs, study, LogG4.instant(sunday, 10), LogG4.instant(sunday, 11)) }
        launch()
        node("log_view_button").performClick()
        node("log_view_mode_WEEK").performClick()
        compose.runOnIdle { vm.onDateSelected(monday) }
        val rangeBefore = vm.uiState.value.visibleRange
        node("log_block_${previous.value}").assertDoesNotExist()
        node("log_date_strip").performTouchInput {
            swipeRight(startX = width * 0.35f, endX = width * 0.62f, durationMillis = 650)
        }
        compose.waitForIdle()
        assertEquals(monday, vm.uiState.value.selectedDate)
        assertEquals(rangeBefore, vm.uiState.value.visibleRange)
        node("log_date_$sunday").assertIsDisplayed().performClick()
        await("log_block_${previous.value}")
        assertEquals(sunday, vm.uiState.value.selectedDate)
        assertEquals(monday.minusWeeks(1), vm.uiState.value.visibleRange.startInclusive)
    }

    @Test
    fun AC_T_21_and_AC_T_22_expandIsIndependentAndTimersRenderSideBySideAndStop() {
        runBlocking { LogG4.seedLog(logs, math, LogG4.instant(LogG4.today, 8), LogG4.instant(LogG4.today, 9)) }
        launch()
        openTimer()
        node("log_timer_child_${math.value}").assertDoesNotExist()
        node("log_timer_expand_${study.value}").performClick()
        await("log_timer_child_${math.value}")
        node("log_timer_child_${math.value}").assertIsDisplayed()
        assertTrue(snapshot().none { it.isRunning })
        capture("log_action_timer_tab")
        node("log_timer_parent_${study.value}").performClick()
        node("log_timer_start").performClick()
        await("log_action_sheet", present = false)
        await("running_timer_${study.value}")
        node("log_message").assertDoesNotExist()
        compose.onNodeWithText("已开始计时", substring = true).assertDoesNotExist()
        clock.advanceSeconds(60)
        openTimer()
        node("log_timer_parent_${work.value}").performClick()
        node("log_timer_start").performClick()
        await("log_action_sheet", present = false)
        await("running_timer_${work.value}")
        clock.advanceSeconds(120)
        compose.waitUntil(5_000) { vm.uiState.value.now == clock.now() }
        compose.waitForIdle()
        val running = snapshot().filter { it.isRunning }
        assertEquals(2, running.size)
        assertTrue(running.all { it.colorIndex != null })
        assertEquals(2, running.map { it.colorIndex }.toSet().size)
        val studyLog = running.single { it.categoryId == study }
        val workLog = running.single { it.categoryId == work }
        val studyBlock = node("log_block_${studyLog.id.value}").assertIsDisplayed().getUnclippedBoundsInRoot()
        val workBlock = node("log_block_${workLog.id.value}").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue("并行色块必须在同日横向分列：$studyBlock / $workBlock", studyBlock.right <= workBlock.left || workBlock.right <= studyBlock.left)
        capture("log_timeline_blocks")
        node("running_timer_${study.value}").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("已结束并保存：学习，", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        await("running_timer_${study.value}", present = false)
        assertEquals(clock.now(), snapshot().single { it.id == studyLog.id }.endAt)
        assertNull(snapshot().single { it.id == workLog.id }.endAt)
        node("log_block_${studyLog.id.value}").assertIsDisplayed()
        node("running_timer_${work.value}").performClick()
        await("running_timer_${work.value}", present = false)
    }

    @Test
    fun AC_L_02_emptyDraftDismissesAndFutureTimeBlocksSaveAndDetailDismissal() {
        launch()
        openManual()
        node("log_manual_validation").assertDoesNotExist()
        capture("log_action_manual_tab")
        tapOutsideSheet()
        await("log_action_sheet", present = false)
        assertTrue(snapshot().isEmpty())

        openManual()
        node("log_manual_category").performClick()
        await("log_manual_picker_parent_${study.value}")
        node("log_manual_picker_parent_${study.value}").performClick()
        await("log_manual_save")
        compose.setLogDateTime("log_manual_end_datetime", "11:00")
        await("log_manual_validation")
        compose.onNodeWithText("不能补录未来时间", useUnmergedTree = true).assertIsDisplayed()
        node("log_manual_save").assertIsNotEnabled()
        capture("log_manual_future_error")
        tapOutsideSheet()
        await("log_action_sheet", present = false)
        assertTrue(snapshot().isEmpty())

        val log = runBlocking { LogG4.seedLog(logs, study, LogG4.instant(LogG4.today, 9), LogG4.now) }
        await("log_block_${log.value}")
        node("log_block_${log.value}").performScrollTo().performClick()
        await("log_detail_sheet")
        compose.setLogDateTime("log_detail_end_datetime", "11:00")
        await("log_detail_validation")
        compose.onNodeWithText("不能补录未来时间", useUnmergedTree = true).assertIsDisplayed()
        tapOutsideSheet()
        node("log_detail_sheet").assertIsDisplayed()
        assertEquals(LogG4.now, snapshot().single().endAt)
        compose.setLogDateTime("log_detail_end_datetime", "10:00")
        await("log_detail_validation", present = false)
        tapOutsideSheet()
        await("log_detail_sheet", present = false)
    }
}
