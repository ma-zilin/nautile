package io.github.mazilin.nautile.verification

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.mazilin.nautile.data.repository.RoomTimeCategoryRepository
import io.github.mazilin.nautile.data.repository.RoomTimeLogRepository
import io.github.mazilin.nautile.domain.model.TimeCategoryId
import io.github.mazilin.nautile.domain.model.TimeLogId
import io.github.mazilin.nautile.domain.usecase.TimeLogCommands
import io.github.mazilin.nautile.ui.screen.log.LogOverlayHost
import io.github.mazilin.nautile.ui.screen.log.LogScreen
import io.github.mazilin.nautile.ui.screen.log.LogViewModel
import io.github.mazilin.nautile.ui.theme.NautileTheme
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
 * AC-L-02 补录昨天的记录并从三天视图打开详情，验证日期列、时刻坐标和编辑持久化。
 */
@RunWith(AndroidJUnit4::class)
class AcLogL02UiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var database: io.github.mazilin.nautile.data.db.NautileDatabase
    private lateinit var logRepository: RoomTimeLogRepository
    private lateinit var categoryRepository: RoomTimeCategoryRepository
    private lateinit var clock: G4Clock
    private lateinit var viewModel: LogViewModel

    private var study: TimeCategoryId = TimeCategoryId(0)
    private var work: TimeCategoryId = TimeCategoryId(0)

    @Before
    fun setUp() {
        database = LogG4.freshDatabase(context)
        logRepository = RoomTimeLogRepository(database)
        categoryRepository = RoomTimeCategoryRepository(database)
        clock = G4Clock()
        val commands = TimeLogCommands(logRepository, categoryRepository, clock)
        runBlocking {
            study = LogG4.seedCategory(categoryRepository, "学习")
            work = LogG4.seedCategory(categoryRepository, "工作")
            LogG4.seedLog(
                logRepository,
                work,
                LogG4.instant(LogG4.today, 9),
                LogG4.instant(LogG4.today, 10),
            )
        }
        viewModel = LogViewModel(
            logRepository = logRepository,
            categoryRepository = categoryRepository,
            settingsRepository = G4FakeSettingsRepository(),
            commands = commands,
            clock = clock,
            zoneId = LogG4.zone,
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Composable
    private fun Host() {
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        val editor by viewModel.editor.collectAsStateWithLifecycle()
        val detail by viewModel.detail.collectAsStateWithLifecycle()

        NautileTheme {
            Surface(modifier = Modifier.fillMaxSize()) {
                Box(modifier = Modifier.fillMaxSize()) {
                    LogScreen(
                        state = state,
                        onOpenLog = { viewModel.onOpenLog(it) },
                        onOpenAction = viewModel::onOpenAction,
                        onDateSelected = viewModel::onDateSelected,
                        onViewModeSelected = viewModel::onViewModeSelected,
                        onToggleMode = viewModel::onToggleMode,
                    )
                    LogOverlayHost(
                        viewModel = viewModel,
                        editor = editor,
                        detail = detail,
                        uiState = state,
                        onNavigateToCategoryManagement = {},
                        onOverlayClosed = {},
                    )
                }
            }
        }
    }

    private fun awaitTag(tag: String, present: Boolean = true) {
        composeRule.waitUntil(5_000) {
            val exists = composeRule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
            exists == present
        }
        composeRule.waitForIdle()
    }

    @Test
    fun AC_L_02_backfillYesterday_thenEditCategoryAndRange() {
        composeRule.setContent { Host() }
        awaitTag("log_block_1")
        composeRule.onNodeWithTag("log_block_1").assertIsDisplayed()
        // 夜间之外的固定夹具时钟保证昨天 14:00 记录确实是历史补录。
        val yesterday = LogG4.today.minusDays(1)
        composeRule.onNodeWithTag("log_date_strip").performScrollToKey(yesterday.toEpochDay())
        composeRule.onNodeWithTag("log_date_$yesterday").performClick()
        awaitTag("log_block_1", present = false)

        // 打开补录面板。
        composeRule.onNodeWithTag("add_log").performClick()
        awaitTag("log_action_sheet")
        composeRule.onNodeWithTag("log_tab_manual").performClick()
        awaitTag("log_manual_category")

        // 分类：两级选择器点父级“学习”。
        composeRule.onNodeWithTag("log_manual_category").performClick()
        awaitTag("log_manual_picker_parent_${study.value}")
        composeRule.onNodeWithTag("log_manual_picker_parent_${study.value}").performClick()
        awaitTag("log_manual_category")
        composeRule.onAllNodesWithText("学习").onFirst().assertIsDisplayed()

        composeRule.setLogDateTime("log_manual_start_datetime", "14:00")
        composeRule.setLogDateTime("log_manual_end_datetime", "15:00")

        composeRule.onNodeWithTag("log_manual_save").assertIsDisplayed().performClick()
        awaitTag("log_action_sheet", present = false)

        // 两条记录在三天视图分别落在昨天与今天，纵向位置对应其开始时刻。
        composeRule.onNodeWithTag("log_view_button").performClick()
        awaitTag("log_view_mode_THREE_DAY")
        composeRule.onNodeWithTag("log_view_mode_THREE_DAY").performClick()
        awaitTag("log_block_2")
        awaitTag("log_block_1")
        val today = composeRule.onNodeWithTag("log_block_1").getUnclippedBoundsInRoot()
        val backfilled = composeRule.onNodeWithTag("log_block_2").getUnclippedBoundsInRoot()
        assertTrue("昨天记录在今天列左侧", backfilled.left < today.left)
        assertTrue("14:00 显示在 09:00 以下", backfilled.top > today.top)

        // 不产生重复记录；分类型保留。
        val allLogs = runBlocking { logRepository.observeAllDescending().first() }
        assertEquals("补录后应为 2 条记录（不产生重复）", 2, allLogs.size)
        assertEquals(
            "补录归属所选分类",
            study,
            runBlocking { logRepository.get(TimeLogId(2)) }?.categoryId,
        )

        // 编辑：改分类为“工作”、起止改为 13:00—16:00。
        composeRule.onNodeWithTag("log_block_2").performScrollTo().assertIsDisplayed().performClick()
        awaitTag("log_detail_sheet")
        composeRule.onNodeWithTag("log_detail_category").performClick()
        awaitTag("log_detail_picker_parent_${work.value}")
        composeRule.onNodeWithTag("log_detail_picker_parent_${work.value}").performClick()
        awaitTag("log_detail_category")
        composeRule.setLogDateTime("log_detail_start_datetime", "13:00")
        composeRule.setLogDateTime("log_detail_end_datetime", "16:00")

        composeRule.waitUntil(5_000) {
            val log = runBlocking { logRepository.get(TimeLogId(2)) }
            log?.categoryId == work &&
                log.endAt == LogG4.instant(LogG4.today.minusDays(1), 16) &&
                log.startAt == LogG4.instant(LogG4.today.minusDays(1), 13)
        }
        val edited = runBlocking { logRepository.get(TimeLogId(2)) }
        assertNotNull(edited)
        assertEquals(
            "改分类后仍只有一条记录",
            2,
            runBlocking { logRepository.observeAllDescending().first().size },
        )
        assertEquals(work, edited?.categoryId)
    }
}
