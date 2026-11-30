package io.github.mazilin.nautile.verification

import android.content.ContentValues
import android.graphics.Bitmap
import android.os.Environment
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.mazilin.nautile.data.db.NautileDatabase
import io.github.mazilin.nautile.data.repository.RoomScheduleRepository
import io.github.mazilin.nautile.domain.model.ScheduleEvent
import io.github.mazilin.nautile.domain.model.ScheduleId
import io.github.mazilin.nautile.domain.model.ScheduleSource
import io.github.mazilin.nautile.domain.model.ScheduleTag
import io.github.mazilin.nautile.domain.model.ScheduleTagId
import io.github.mazilin.nautile.domain.model.UserSettings
import io.github.mazilin.nautile.domain.port.Clock
import io.github.mazilin.nautile.domain.usecase.ScheduleCommands
import io.github.mazilin.nautile.domain.usecase.ScheduleTagCommands
import io.github.mazilin.nautile.interaction.AppTab
import io.github.mazilin.nautile.interaction.FullScreenPage
import io.github.mazilin.nautile.interaction.NavigationCoordinator
import io.github.mazilin.nautile.interaction.Overlay
import io.github.mazilin.nautile.interaction.OverlayBackStack
import io.github.mazilin.nautile.ui.AppRoot
import io.github.mazilin.nautile.ui.designsystem.showNautileSnackbar
import io.github.mazilin.nautile.ui.screen.schedule.ScheduleOverlayHost
import io.github.mazilin.nautile.ui.screen.schedule.ScheduleScreen
import io.github.mazilin.nautile.ui.screen.schedule.ScheduleViewModel
import io.github.mazilin.nautile.ui.screen.settings.SettingsScreen
import io.github.mazilin.nautile.ui.screen.settings.TagManagementScreen
import io.github.mazilin.nautile.ui.screen.settings.TagManagementViewModel
import io.github.mazilin.nautile.ui.theme.NautileTheme
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * R7-G3 独立验收（模拟器 UI 测试，真实 Room + Compose）：
 *
 * 覆盖《需求基线》v2.17、`.plans/设计/06_R7统一视觉与交互规格.md`（§2–§3、§5.1–§5.5、§7–§9）
 * 与 `.plans/架构/R7_架构提案与迁移边界.md`（§2–§5）：
 * - #4/#6/#14/#23：顶栏标题左留白 ≥ 12dp、视图按钮在标题右侧切日/三天/周、无搜索按钮、无“合并”、
 *   无日程不叠 `schedule_empty_state`（“暂无日程”）、左侧选日按钮弹 `schedule_date_picker_dialog`；
 * - #5：多选标签筛选菜单默认全选、取消勾选不自动关菜单且实时过滤、点亮 `schedule_tag_filter_badge`、点“全选”恢复；
 * - #8/#9/#10/#11/#12/#13/#15/#16/#22：新建空标题不标红/无来源/隐藏课程表/单行日期时间切入 `unified_dt_*`、
 *   底栏 `[取消][创建]` 与详情 `[删除日程]` 严格位于内容下方且右对齐（坐标断言证明 #12 重叠根治）、
 *   空标题点遮罩直接退出不保存、显式点创建标红、连续建两条相邻日程异色渲染、详情只读来源与删除 Snackbar“已删除日程”；
 * - Q2 / DS-06：设置页首行进“标签管理”、系统“课程表”带“系统”徽标无删除按钮、新建/改名/删除带关联日程的用户标签解绑不丢日程。
 *
 * 同步落盘 5 张视觉核对证据图至模拟器 `Download/nautile_evidence/`（不提交进 git）。
 */
@RunWith(AndroidJUnit4::class)
class AcScheduleAndTagR7G3UiTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val today: LocalDate = LocalDate.of(2026, 11, 29)
    private val fixedNow: Instant = today.atTime(9, 30).atZone(zone).toInstant()
    private val courseTagId: Long = 1L
    private val workTagId: Long = 2L
    private val studyTagId: Long = 3L

    private lateinit var database: NautileDatabase
    private lateinit var repository: RoomScheduleRepository
    private lateinit var scheduleCommands: ScheduleCommands
    private lateinit var tagCommands: ScheduleTagCommands
    private lateinit var scheduleViewModel: ScheduleViewModel
    private lateinit var tagViewModel: TagManagementViewModel
    private lateinit var navigation: NavigationCoordinator
    private lateinit var overlays: OverlayBackStack

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        database = Room.inMemoryDatabaseBuilder(context, NautileDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = RoomScheduleRepository(database)
        val clock = Clock { fixedNow }
        scheduleCommands = ScheduleCommands(repository, clock, zone)
        tagCommands = ScheduleTagCommands(repository, clock)
        navigation = NavigationCoordinator()
        overlays = OverlayBackStack()
    }

    @After
    fun tearDown() {
        if (::scheduleViewModel.isInitialized) {
            scheduleViewModel.viewModelScope.cancel()
        }
        if (::tagViewModel.isInitialized) {
            tagViewModel.viewModelScope.cancel()
        }
        database.close()
    }

    private fun seedSystemCourseTag() {
        database.openHelper.writableDatabase.execSQL(
            "INSERT INTO schedule_tags (id, name, system_key, sort_order, created_at, updated_at) " +
                "VALUES ($courseTagId, '课程表', 'COURSE', 0, 0, 0)",
        )
    }

    private fun seedUserTag(id: Long, name: String, sortOrder: Int) {
        database.openHelper.writableDatabase.execSQL(
            "INSERT INTO schedule_tags (id, name, system_key, sort_order, created_at, updated_at) " +
                "VALUES ($id, '$name', NULL, $sortOrder, 0, 0)",
        )
    }

    private fun seedEvent(
        title: String,
        startHour: Int,
        startMinute: Int = 0,
        endHour: Int,
        endMinute: Int = 0,
        source: ScheduleSource = ScheduleSource.MANUAL,
        tagId: Long? = null,
        colorIndex: Int? = null,
        note: String? = null,
    ): ScheduleId = runBlocking {
        val start = today.atTime(startHour, startMinute).atZone(zone).toInstant()
        val end = today.atTime(endHour, endMinute).atZone(zone).toInstant()
        repository.insert(
            ScheduleEvent(
                id = ScheduleId(0L),
                title = title,
                note = note,
                startAt = start,
                endAt = end,
                source = source,
                tagId = tagId?.let(::ScheduleTagId),
                seriesId = null,
                originalStartAt = null,
                colorIndex = colorIndex,
                createdAt = start,
                updatedAt = start,
            ),
        )
    }

    private fun launchHost() {
        val clock = Clock { fixedNow }
        scheduleViewModel = ScheduleViewModel(
            repository = repository,
            clock = clock,
            zoneId = zone,
            commands = scheduleCommands,
        )
        tagViewModel = TagManagementViewModel(
            scheduleRepository = repository,
            commands = tagCommands,
        )
        composeRule.setContent {
            R7G3Harness(
                scheduleViewModel = scheduleViewModel,
                tagViewModel = tagViewModel,
                navigation = navigation,
                overlays = overlays,
            )
        }
        composeRule.runOnIdle { navigation.selectTab(AppTab.SCHEDULE) }
        composeRule.waitUntil(5_000) { !scheduleViewModel.uiState.value.isLoading }
        composeRule.waitForIdle()
    }

    private fun saveEvidenceScreenshot(fileName: String) {
        composeRule.waitForIdle()
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        composeRule.waitForIdle()
        // 等待完整窗口（含 Popup/遮罩/底部面板）稳定绘制一帧再截图。
        Thread.sleep(300)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val bitmap: Bitmap = instrumentation.uiAutomation.takeScreenshot()
            ?: error("uiAutomation.takeScreenshot 返回 null：$fileName")
        val context = instrumentation.targetContext
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
            put(MediaStore.Downloads.MIME_TYPE, "image/png")
            put(
                MediaStore.Downloads.RELATIVE_PATH,
                Environment.DIRECTORY_DOWNLOADS + "/nautile_evidence",
            )
        }
        val resolver = context.contentResolver
        val uri = requireNotNull(
            resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values),
        ) { "无法创建截图输出：$fileName" }
        resolver.openOutputStream(uri)!!.use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        val firstByte = resolver.openInputStream(uri)?.use { it.read() } ?: -1
        assertTrue("截图应写入且非空：$fileName ($uri)", firstByte >= 0)
        println("R7G3_SCREENSHOT file=$fileName uri=$uri")
    }

    @Test
    fun AC_R7_04_06_14_23_headerAlignment_viewSwitch_noSearchNoEmptyOverlay_andDatePickerDialog() {
        seedSystemCourseTag()
        launchHost()

        // 1. 顶栏大标题“日程”左留白 ≥ 12dp（规范 16dp），并带有 heading() 无障碍语义
        val density = composeRule.density.density
        val titleBounds = composeRule.onNode(hasText("日程") and isHeading())
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .boundsInRoot
        val titleLeftDp = titleBounds.left / density
        assertTrue(
            "日程顶栏大标题左留白必须 ≥ 12dp（实测 ${titleLeftDp}dp）",
            titleLeftDp >= 12f,
        )

        // 2. 视图切换按钮位于大标题右侧，且可切换日 / 三天 / 周
        val viewButtonBounds = composeRule.onNodeWithTag("schedule_view_button")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .boundsInRoot
        assertTrue(
            "视图按钮必须位于“日程”大标题右侧（viewButton.left=${viewButtonBounds.left}, title.right=${titleBounds.right}）",
            viewButtonBounds.left >= titleBounds.right - 2f,
        )

        composeRule.onNodeWithTag("schedule_view_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("schedule_view_mode_THREE_DAY").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("schedule_grid_column_2").assertExists()
        composeRule.onNodeWithTag("schedule_grid_column_3").assertDoesNotExist()

        composeRule.onNodeWithTag("schedule_view_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("schedule_view_mode_WEEK").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("schedule_grid_column_6").assertExists()
        composeRule.onNodeWithTag("schedule_grid_column_7").assertDoesNotExist()

        composeRule.onNodeWithTag("schedule_view_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("schedule_view_mode_DAY").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("schedule_grid_column_0").assertExists()
        composeRule.onNodeWithTag("schedule_grid_column_1").assertDoesNotExist()

        // 3. 无搜索按钮、无“合并”字样、无日程时不出现 schedule_empty_state（“暂无日程”）
        composeRule.onAllNodesWithContentDescription("搜索").assertCountEquals(0)
        composeRule.onAllNodesWithContentDescription("搜索日程").assertCountEquals(0)
        composeRule.onAllNodesWithText("合并").assertCountEquals(0)
        composeRule.onNodeWithTag("schedule_empty_state").assertDoesNotExist()
        composeRule.onAllNodesWithText("暂无日程").assertCountEquals(0)
        composeRule.onNodeWithTag("schedule_time_grid").assertIsDisplayed()
        composeRule.onNodeWithTag("schedule_hour_row_0").assertExists()

        // 4. 左侧日期选择按钮弹出 schedule_date_picker_dialog
        composeRule.onNodeWithTag("schedule_pick_date_button").assertIsDisplayed().performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithTag("schedule_date_picker_dialog").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("schedule_date_picker_dialog").assertIsDisplayed()
        composeRule.onNodeWithText("取消").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("schedule_date_picker_dialog").assertDoesNotExist()
    }

    @Test
    fun AC_R7_05_15_16_22_multiSelectTagFilterMenu_andTimelineColorBlocksEvidence() {
        seedSystemCourseTag()
        seedUserTag(workTagId, "工作", 1)
        seedUserTag(studyTagId, "学习", 2)

        val courseEventId = seedEvent(
            title = "概率论与数理统计",
            startHour = 8,
            endHour = 9,
            endMinute = 30,
            source = ScheduleSource.IMPORTED,
            tagId = courseTagId,
            colorIndex = 0,
        )
        val workEventId = seedEvent(
            title = "具身算法组会",
            startHour = 9,
            startMinute = 30,
            endHour = 11,
            source = ScheduleSource.MANUAL,
            tagId = workTagId,
            colorIndex = 1,
        )
        val overlapEventId = seedEvent(
            title = "实验室设备校准",
            startHour = 10,
            endHour = 11,
            endMinute = 30,
            source = ScheduleSource.MANUAL,
            tagId = studyTagId,
            colorIndex = 2,
        )
        val untaggedEventId = seedEvent(
            title = "午间散步",
            startHour = 11,
            startMinute = 30,
            endHour = 12,
            startMinute2Unused = Unit,
            source = ScheduleSource.MANUAL,
            tagId = null,
            colorIndex = 3,
        )

        launchHost()

        // 滚到 08:00 附近完整展示相邻与重叠 8 色槽深框日程块并留证截图 1
        composeRule.onNodeWithTag("schedule_time_grid")
            .performScrollToNode(hasTestTag("schedule_event_${courseEventId.value}"))
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("schedule_event_${courseEventId.value}").assertIsDisplayed()
        composeRule.onNodeWithTag("schedule_event_${workEventId.value}").assertIsDisplayed()
        composeRule.onNodeWithTag("schedule_event_${overlapEventId.value}").assertIsDisplayed()
        composeRule.onNodeWithTag("schedule_event_${untaggedEventId.value}").assertIsDisplayed()
        saveEvidenceScreenshot("r7g3_schedule_timeline_colors.png")

        // 默认全选：筛选徽标未亮起
        composeRule.onNodeWithTag("schedule_tag_filter_badge").assertDoesNotExist()

        // 打开多选标签筛选菜单：含“无标签”“课程表”“工作”“学习”，无“合并”，留证截图 2
        composeRule.onNodeWithTag("schedule_tag_filter_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("schedule_tag_filter_menu").assertIsDisplayed()
        composeRule.onNodeWithTag("filter_tag_none").assertIsDisplayed().assertIsSelected()
        composeRule.onNodeWithTag("filter_tag_$courseTagId").assertIsDisplayed().assertIsSelected()
        composeRule.onNodeWithTag("filter_tag_$workTagId").assertIsDisplayed().assertIsSelected()
        composeRule.onNodeWithTag("filter_tag_$studyTagId").assertIsDisplayed().assertIsSelected()
        composeRule.onAllNodesWithText("合并").assertCountEquals(0)
        saveEvidenceScreenshot("r7g3_schedule_tag_filter_menu.png")

        // 取消勾选“课程表”：菜单不自动关闭、时间轴实时过滤、筛选按钮亮起 badge
        composeRule.onNodeWithTag("filter_tag_$courseTagId").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("schedule_tag_filter_menu").assertIsDisplayed()
        composeRule.onNodeWithTag("schedule_tag_filter_badge").assertExists()
        composeRule.onNodeWithTag("schedule_event_${courseEventId.value}").assertDoesNotExist()
        composeRule.onNodeWithTag("schedule_event_${workEventId.value}").assertExists()

        // 继续取消“无标签”：菜单依然保持打开，实时隐藏无标签日程
        composeRule.onNodeWithTag("filter_tag_none").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("schedule_tag_filter_menu").assertIsDisplayed()
        composeRule.onNodeWithTag("schedule_event_${untaggedEventId.value}").assertDoesNotExist()

        // 点击“全选”恢复全部显示，badge 消失
        composeRule.onNodeWithTag("schedule_tag_filter_select_all").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("schedule_tag_filter_badge").assertDoesNotExist()
        composeRule.onNodeWithTag("schedule_event_${courseEventId.value}").assertExists()
        composeRule.onNodeWithTag("schedule_event_${untaggedEventId.value}").assertExists()
    }

    /** 辅助重载避免具名参数笔误 */
    private fun seedEvent(
        title: String,
        startHour: Int,
        startMinute: Int = 0,
        endHour: Int,
        endMinute: Int = 0,
        startMinute2Unused: Unit,
        source: ScheduleSource = ScheduleSource.MANUAL,
        tagId: Long? = null,
        colorIndex: Int? = null,
    ): ScheduleId = seedEvent(
        title = title,
        startHour = startHour,
        startMinute = startMinute,
        endHour = endHour,
        endMinute = endMinute,
        source = source,
        tagId = tagId,
        colorIndex = colorIndex,
        note = null,
    )

    @Test
    fun AC_R7_08_09_10_11_12_13_22_newAndDetailSheets_layoutNoOverlap_emptyDismiss_createAdjacentAndDeleteSnackbar() {
        seedSystemCourseTag()
        seedUserTag(workTagId, "工作", 1)
        val importedId = seedEvent(
            title = "线性代数课程",
            startHour = 8,
            endHour = 9,
            source = ScheduleSource.IMPORTED,
            tagId = courseTagId,
            colorIndex = 0,
            note = "教务导入课程",
        )

        launchHost()

        // 1. 打开新建日程：空标题不标红、不渲染来源行、标签栏常显且隐藏“课程表”
        composeRule.onNodeWithTag("add_schedule").performClick()
        composeRule.waitUntil(5_000) { scheduleViewModel.editor.value != null }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("new_schedule_sheet").assertIsDisplayed()
        composeRule.onAllNodesWithTag("schedule_title_error", useUnmergedTree = true).assertCountEquals(0)
        composeRule.onNodeWithTag("schedule_source_value").assertDoesNotExist()
        composeRule.onNodeWithTag("schedule_tag_row").assertIsDisplayed()
        composeRule.onNodeWithTag("schedule_tag_none").assertIsDisplayed().assertIsSelected()
        composeRule.onNodeWithTag("schedule_tag_$workTagId").assertIsDisplayed()
        composeRule.onNodeWithTag("schedule_tag_$courseTagId").assertDoesNotExist()

        // 坐标断言 #12：底栏 [取消][创建] 严格位于标签行下方且右对齐（杜绝 Crossfade 重叠）
        val rootWidth = composeRule.onRoot().getUnclippedBoundsInRoot().right.value
        val tagRowBounds = composeRule.onNodeWithTag("schedule_tag_row").getUnclippedBoundsInRoot()
        val cancelBounds = composeRule.onNodeWithTag("schedule_cancel").getUnclippedBoundsInRoot()
        val createBounds = composeRule.onNodeWithTag("schedule_create").getUnclippedBoundsInRoot()
        assertTrue(
            "创建按钮 top(${createBounds.top}) 必须 >= 标签行 bottom(${tagRowBounds.bottom})，证明无 Crossfade 重叠",
            createBounds.top.value >= tagRowBounds.bottom.value - 1f,
        )
        assertTrue(
            "取消按钮 top(${cancelBounds.top}) 必须 >= 标签行 bottom(${tagRowBounds.bottom})",
            cancelBounds.top.value >= tagRowBounds.bottom.value - 1f,
        )
        assertTrue(
            "底栏必须右对齐且创建在取消右侧（cancel.right=${cancelBounds.right}, create.left=${createBounds.left}, rootWidth=$rootWidth）",
            createBounds.left.value >= cancelBounds.right.value &&
                createBounds.right.value > rootWidth * 0.65f,
        )
        saveEvidenceScreenshot("r7g3_new_schedule_sheet.png")

        // 2. 单行日期时间按钮切入共享 unified_dt_* 面板，并返回表单
        composeRule.onNodeWithTag("schedule_start_datetime").assertIsDisplayed().performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithTag("unified_dt_calendar").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("unified_dt_calendar").assertIsDisplayed()
        composeRule.onNodeWithTag("unified_dt_time_row").performScrollTo().performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithTag("unified_dt_time_picker").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("unified_dt_time_input").performScrollTo().performTextReplacement("10:00")
        composeRule.onNodeWithTag("unified_dt_time_confirm").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("unified_dt_confirm").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("new_schedule_sheet").assertIsDisplayed()

        // 3. 空标题直接点顶部遮罩退出不保存
        composeRule.onRoot().performTouchInput {
            click(Offset(width * 0.5f, 240f))
        }
        composeRule.waitUntil(5_000) { scheduleViewModel.editor.value == null }
        composeRule.onNodeWithTag("new_schedule_sheet").assertDoesNotExist()
        assertEquals("空标题退出不得落库", 1, runBlocking { repository.listInRange(dayRange()).size })

        // 4. 重新打开新建：显式点“创建”才标红 schedule_title_error
        composeRule.onNodeWithTag("add_schedule").performClick()
        composeRule.waitUntil(5_000) { scheduleViewModel.editor.value != null }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("schedule_create").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("schedule_title_error", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextEquals("标题不能为空")
        composeRule.onNodeWithTag("new_schedule_sheet").assertIsDisplayed()

        // 5. 连续新建两条相邻日程（10:00–11:00 与 11:00–12:00），验证时间轴渲染且相邻异色
        composeRule.onNodeWithTag("schedule_title_field").performTextInput("需求评审")
        composeRule.onNodeWithTag("schedule_tag_$workTagId").performClick()
        setSingleRowTime("schedule_start_datetime", "10:00")
        setSingleRowTime("schedule_end_datetime", "11:00")
        composeRule.onNodeWithTag("schedule_create").performClick()
        composeRule.waitUntil(5_000) { scheduleViewModel.editor.value == null }

        composeRule.onNodeWithTag("add_schedule").performClick()
        composeRule.waitUntil(5_000) { scheduleViewModel.editor.value != null }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("schedule_title_field").performTextInput("代码联调")
        setSingleRowTime("schedule_start_datetime", "11:00")
        setSingleRowTime("schedule_end_datetime", "12:00")
        composeRule.onNodeWithTag("schedule_create").performClick()
        composeRule.waitUntil(5_000) { scheduleViewModel.editor.value == null }

        val storedEvents = runBlocking { repository.listInRange(dayRange()) }
        val firstCreated = storedEvents.first { it.title == "需求评审" }
        val secondCreated = storedEvents.first { it.title == "代码联调" }
        assertNotNull("新建日程 1 应写入 colorIndex", firstCreated.colorIndex)
        assertNotNull("新建日程 2 应写入 colorIndex", secondCreated.colorIndex)
        assertNotEquals(
            "相邻日程必须分配不同色槽（#22）",
            firstCreated.colorIndex,
            secondCreated.colorIndex,
        )

        composeRule.onNodeWithTag("schedule_time_grid")
            .performScrollToNode(hasTestTag("schedule_event_${firstCreated.id.value}"))
        composeRule.onNodeWithTag("schedule_event_${firstCreated.id.value}").assertIsDisplayed()
        composeRule.onNodeWithTag("schedule_event_${secondCreated.id.value}").assertIsDisplayed()

        // 6. 打开导入日程详情，验证只读来源显示“导入”并保留“课程表”标签
        composeRule.onNodeWithTag("schedule_time_grid")
            .performScrollToNode(hasTestTag("schedule_event_${importedId.value}"))
        composeRule.onNodeWithTag("schedule_event_${importedId.value}").performClick()
        composeRule.waitUntil(5_000) { scheduleViewModel.editor.value != null }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("schedule_source_value").assertTextEquals("导入")
        composeRule.onNodeWithTag("schedule_tag_$courseTagId").assertIsDisplayed().assertIsSelected()
        composeRule.onNodeWithTag("schedule_close").performClick()
        composeRule.waitUntil(5_000) { scheduleViewModel.editor.value == null }

        // 7. 打开手动日程详情，验证只读来源“手动创建”、[删除日程]位于内容下方且右对齐（#12），留证截图 4
        composeRule.onNodeWithTag("schedule_time_grid")
            .performScrollToNode(hasTestTag("schedule_event_${firstCreated.id.value}"))
        composeRule.onNodeWithTag("schedule_event_${firstCreated.id.value}").performClick()
        composeRule.waitUntil(5_000) { scheduleViewModel.editor.value != null }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("schedule_detail_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("schedule_source_value").assertTextEquals("手动创建")

        val detailTagRowBounds = composeRule.onNodeWithTag("schedule_tag_row").getUnclippedBoundsInRoot()
        val deleteBounds = composeRule.onNodeWithTag("schedule_delete").getUnclippedBoundsInRoot()
        assertTrue(
            "详情删除按钮 top(${deleteBounds.top}) 必须 >= 标签行 bottom(${detailTagRowBounds.bottom})（#12）",
            deleteBounds.top.value >= detailTagRowBounds.bottom.value - 1f,
        )
        assertTrue(
            "详情删除按钮必须右对齐（delete.right=${deleteBounds.right}, rootWidth=$rootWidth）",
            deleteBounds.right.value > rootWidth * 0.65f,
        )
        saveEvidenceScreenshot("r7g3_schedule_detail_sheet.png")

        // 8. 点击删除确认后移除记录并弹出全局 Snackbar“已删除日程”
        composeRule.onNodeWithTag("schedule_delete").performClick()
        composeRule.onNodeWithTag("schedule_delete_confirm").assertIsDisplayed().performClick()
        composeRule.waitUntil(5_000) { scheduleViewModel.editor.value == null }
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("已删除日程").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("已删除日程").assertIsDisplayed()
        assertNull(runBlocking { repository.get(firstCreated.id) })
    }

    @Test
    fun AC_R7_Q2_DS06_settingsToTagManagement_systemProtected_createRenameAndDeleteDetachesEvents() {
        seedSystemCourseTag()
        seedUserTag(workTagId, "工作", 1)
        val attachedEventId = seedEvent(
            title = "关联标签的评审日程",
            startHour = 14,
            endHour = 15,
            source = ScheduleSource.MANUAL,
            tagId = workTagId,
        )
        launchHost()

        // 1. 从日程页进入设置，验证“标签管理”为首行并进入 TagManagementScreen
        composeRule.onNodeWithTag("settings_entry").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_back")
            .assertIsDisplayed()
            .assertContentDescriptionEquals("返回")
        val tagEntryBounds = composeRule.onNodeWithTag("settings_tag_management")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val catEntryBounds = composeRule.onNodeWithTag("settings_category_management")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "标签管理应为设置页首行（位于分类管理上方）",
            tagEntryBounds.top.value < catEntryBounds.top.value,
        )

        composeRule.onNodeWithTag("settings_tag_management").performClick()
        composeRule.waitUntil(5_000) { !tagViewModel.uiState.value.isLoading }
        composeRule.waitForIdle()

        // 2. 系统“课程表”带“系统”徽标且无删除按钮，点击不可打开编辑面板
        composeRule.onNodeWithTag("tag_management_back")
            .assertIsDisplayed()
            .assertContentDescriptionEquals("返回")
        composeRule.onNodeWithTag("tag_row_$courseTagId").assertIsDisplayed()
        composeRule.onNodeWithTag("tag_system_badge_$courseTagId").assertIsDisplayed()
        composeRule.onNode(
            hasText("系统") and hasAnyAncestor(hasTestTag("tag_system_badge_$courseTagId")),
            useUnmergedTree = true,
        ).assertIsDisplayed()
        composeRule.onNodeWithTag("tag_delete_$courseTagId").assertDoesNotExist()
        composeRule.onNodeWithTag("tag_row_$courseTagId").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tag_edit_sheet").assertDoesNotExist()

        // 3. 新建用户标签“科研” → 留证截图 5（同时展示系统“课程表”+“系统”徽标与多个用户标签+删除图标）
        composeRule.onNodeWithTag("tag_add_button").assertIsDisplayed().performClick()
        composeRule.waitUntil(5_000) { tagViewModel.uiState.value.edit != null }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tag_edit_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("tag_name_field").performTextInput("科研")
        composeRule.onNodeWithTag("tag_edit_save").performClick()
        composeRule.waitUntil(5_000) { tagViewModel.uiState.value.edit == null }
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("科研").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("已保存标签").assertIsDisplayed()
        saveEvidenceScreenshot("r7g3_tag_management_screen.png")

        // 4. 改名用户标签“工作” → “工作研发”
        composeRule.onNodeWithTag("tag_row_$workTagId").performClick()
        composeRule.waitUntil(5_000) { tagViewModel.uiState.value.edit != null }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tag_name_field").performTextReplacement("工作研发")
        composeRule.onNodeWithTag("tag_edit_save").performClick()
        composeRule.waitUntil(5_000) { tagViewModel.uiState.value.edit == null }
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("工作研发").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("1 条日程").assertIsDisplayed()

        // 5. 删除带关联日程的用户标签“工作研发”：弹窗明示解绑、确认删除后日程解绑未丢失、弹“已删除标签”
        composeRule.onNodeWithTag("tag_delete_$workTagId").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("删除后，关联的 1 条日程将变为无标签，日程本身不会删除")
            .assertIsDisplayed()
        composeRule.onNodeWithTag("tag_delete_confirm").performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithTag("tag_row_$workTagId").fetchSemanticsNodes().isEmpty()
        }
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("已删除标签").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("已删除标签").assertIsDisplayed()

        val detachedEvent = runBlocking { repository.get(attachedEventId) }
        assertNotNull("删除用户标签绝不得删除关联日程", detachedEvent)
        assertNull("关联日程应平滑解绑为无标签（tagId == null）", detachedEvent?.tagId)
    }

    private fun setSingleRowTime(rowTag: String, timeText: String) {
        composeRule.onNodeWithTag(rowTag).performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithTag("unified_dt_calendar").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("unified_dt_time_row").performScrollTo().performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithTag("unified_dt_time_picker").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("unified_dt_time_input").performScrollTo().performTextReplacement(timeText)
        composeRule.onNodeWithTag("unified_dt_time_confirm").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("unified_dt_confirm").performScrollTo().performClick()
        composeRule.waitForIdle()
    }

    private fun dayRange() = io.github.mazilin.nautile.domain.model.TimeRange(
        startInclusive = today.atStartOfDay(zone).toInstant(),
        endExclusive = today.plusDays(1).atStartOfDay(zone).toInstant(),
    )
}

@Composable
private fun R7G3Harness(
    scheduleViewModel: ScheduleViewModel,
    tagViewModel: TagManagementViewModel,
    navigation: NavigationCoordinator,
    overlays: OverlayBackStack,
) {
    val scheduleState by scheduleViewModel.uiState.collectAsState()
    val scheduleEditor by scheduleViewModel.editor.collectAsState()
    val tagState by tagViewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(scheduleViewModel, snackbarHostState) {
        scheduleViewModel.feedbackEvents.collectLatest { message ->
            showNautileSnackbar(snackbarHostState, message)
        }
    }
    LaunchedEffect(tagViewModel, snackbarHostState) {
        tagViewModel.feedbackEvents.collectLatest { message ->
            showNautileSnackbar(snackbarHostState, message)
        }
    }

    NautileTheme {
        Box(modifier = Modifier.fillMaxSize()) {
            AppRoot(
                navigation = navigation,
                overlays = overlays,
                snackbarHostState = snackbarHostState,
                tabContent = { tab ->
                    if (tab == AppTab.SCHEDULE) {
                        ScheduleScreen(
                            state = scheduleState,
                            onOpenSettings = navigation::navigateToSettings,
                            onDateSelected = scheduleViewModel::onDateSelected,
                            onToday = scheduleViewModel::onToday,
                            onViewModeSelected = scheduleViewModel::onViewModeSelected,
                            onToggleTagFilter = scheduleViewModel::onToggleTagFilter,
                            onToggleUntaggedFilter = scheduleViewModel::onToggleUntaggedFilter,
                            onSelectAllTagFilters = scheduleViewModel::onSelectAllTagFilters,
                            onOpenNew = {
                                scheduleViewModel.onOpenNew()
                                val opened = overlays.open(
                                    Overlay.NewSchedule,
                                    canDismiss = { scheduleViewModel.dismissEditor() },
                                )
                                if (!opened) scheduleViewModel.closeEditor()
                            },
                            onOpenDetail = { id ->
                                scheduleViewModel.onOpenDetail(id)
                                val opened = overlays.open(
                                    Overlay.ScheduleDetail(id.value),
                                    canDismiss = { scheduleViewModel.dismissEditor() },
                                )
                                if (!opened) scheduleViewModel.closeEditor()
                            },
                        )
                    } else {
                        Text("其他页")
                    }
                },
                fullScreenContent = { page ->
                    when (page) {
                        FullScreenPage.Settings -> SettingsScreen(
                            settings = UserSettings(),
                            onBack = { navigation.back() },
                            onOpenDefaultPage = navigation::navigateToDefaultPage,
                            onPredictiveBackChanged = {},
                            onOpenCategoryManagement = navigation::navigateToCategoryManagement,
                            onOpenTagManagement = navigation::navigateToTagManagement,
                        )

                        FullScreenPage.TagManagement -> TagManagementScreen(
                            state = tagState,
                            onBack = { navigation.back() },
                            onCreate = tagViewModel::openCreate,
                            onEdit = tagViewModel::openEdit,
                            onRequestDelete = tagViewModel::requestDelete,
                            onNameChanged = tagViewModel::onNameChanged,
                            onSave = tagViewModel::save,
                            onCloseEdit = tagViewModel::closeEdit,
                            onConfirmDelete = tagViewModel::confirmDelete,
                            onDismissDeleteConfirm = tagViewModel::dismissDeleteConfirm,
                        )

                        else -> Text(page.title)
                    }
                },
                overlayContent = {},
            )
            // 与 MainActivity 同构：ScheduleOverlayHost 位于 AppRoot 外层 Box，全屏遮罩覆盖整窗。
            ScheduleOverlayHost(
                viewModel = scheduleViewModel,
                editor = scheduleEditor,
                onOverlayClosed = { overlays.close() },
            )
        }
    }
}
