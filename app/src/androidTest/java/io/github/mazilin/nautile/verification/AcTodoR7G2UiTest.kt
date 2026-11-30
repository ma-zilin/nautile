package io.github.mazilin.nautile.verification

import android.content.ContentValues
import android.graphics.Bitmap
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import android.view.InputDevice
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.mazilin.nautile.data.db.NautileDatabase
import io.github.mazilin.nautile.data.repository.RoomProjectRepository
import io.github.mazilin.nautile.data.repository.RoomTaskRepository
import io.github.mazilin.nautile.domain.model.ClosedOutcome
import io.github.mazilin.nautile.domain.model.GtdPosition
import io.github.mazilin.nautile.domain.model.Priority
import io.github.mazilin.nautile.domain.model.Project
import io.github.mazilin.nautile.domain.model.ProjectId
import io.github.mazilin.nautile.domain.model.ProjectStatus
import io.github.mazilin.nautile.domain.model.Task
import io.github.mazilin.nautile.domain.model.TaskId
import io.github.mazilin.nautile.domain.port.Clock
import io.github.mazilin.nautile.domain.usecase.ProjectCommands
import io.github.mazilin.nautile.domain.usecase.TaskCommands
import io.github.mazilin.nautile.ui.designsystem.NautileSnackbarHost
import io.github.mazilin.nautile.ui.designsystem.showNautileSnackbar
import io.github.mazilin.nautile.ui.screen.todo.GtdSelector
import io.github.mazilin.nautile.ui.screen.todo.ProjectDetailSheet
import io.github.mazilin.nautile.ui.screen.todo.TaskDetailSheet
import io.github.mazilin.nautile.ui.screen.todo.TodoScreen
import io.github.mazilin.nautile.ui.screen.todo.TodoViewModel
import io.github.mazilin.nautile.ui.theme.NautileTheme
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * R7-G2 独立验收（模拟器 UI 测试，真实 Room + Compose）：
 *
 * 覆盖《需求基线》v2.17（4.28 / C-38）与 `06_R7统一视觉与交互规格.md`（§4.1–§4.4、§9）：
 * - #18/#3/#7：GTD 抽屉文案“进行中”（无“下一步行动”）、宽度 [180dp, 240dp]、选中胶囊水平缩进 > 0、点选自动收起；
 * - #1：活跃待办右滑/左滑超行宽 60% 时仅渲染单侧独占背景（`swipe_bg_complete` / `swipe_bg_abandon` 互斥），静止态无背景层；
 * - #24/#26：活跃清单项目组头显示跨清单 `{percent}% · {visibleCount}`，项目结项后立刻从活跃清单消失进入已结束清单；
 *   已结束清单展示已结项项目与含已结束子任务的活跃项目（带“活跃项目”徽标），不含活跃空项目；
 * - #2/#25：未结项待办与活跃项目详情底栏同行含 删除/放弃/完成（并验证待办删除弹窗与生效）；
 *   已结束待办与已结项项目详情右置“恢复”（无“重新打开”）；
 *   已结束清单左滑待办/已结项项目 ≥ 72dp 恢复并弹出 Snackbar“已恢复”；
 *   已结束待办右滑不触发任何操作、不出现 `swipe_bg_*`、不拉出 GTD 抽屉。
 *
 * 同步落盘 5 张视觉核对证据图至模拟器 `Download/nautile_evidence/`（不提交进 git）。
 */
@RunWith(AndroidJUnit4::class)
class AcTodoR7G2UiTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val today: LocalDate = LocalDate.of(2026, 11, 28)
    private val now: Instant = today.atTime(10, 0).atZone(zone).toInstant()

    private lateinit var db: NautileDatabase
    private lateinit var taskRepository: RoomTaskRepository
    private lateinit var projectRepository: RoomProjectRepository
    private lateinit var settingsRepository: G4FakeSettingsRepository
    private lateinit var vm: TodoViewModel

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        db = Room.inMemoryDatabaseBuilder(context, NautileDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        taskRepository = RoomTaskRepository(db)
        projectRepository = RoomProjectRepository(db)
        settingsRepository = G4FakeSettingsRepository()
    }

    @After
    fun tearDown() {
        if (::vm.isInitialized) {
            vm.viewModelScope.cancel()
        }
        db.close()
    }

    private fun createViewModel() {
        val clock = Clock { now }
        vm = TodoViewModel(
            taskRepository = taskRepository,
            projectRepository = projectRepository,
            settingsRepository = settingsRepository,
            taskCommands = TaskCommands(taskRepository, projectRepository, clock),
            projectCommands = ProjectCommands(projectRepository, taskRepository, clock),
            clock = clock,
            zoneId = zone,
        )
    }

    private fun seedProject(
        name: String,
        status: ProjectStatus = ProjectStatus.ACTIVE,
    ): ProjectId = runBlocking {
        projectRepository.insert(
            Project(
                id = ProjectId(0L),
                name = name,
                status = status,
                createdAt = now,
                updatedAt = now,
            ),
        )
    }

    private fun seedTask(
        title: String,
        position: GtdPosition = GtdPosition.INBOX,
        projectId: ProjectId? = null,
        detail: String? = null,
        priority: Priority = Priority.NONE,
        closedOutcome: ClosedOutcome? = null,
        positionBeforeClose: GtdPosition? = null,
        createdOffsetSeconds: Long = 0L,
    ): TaskId = runBlocking {
        taskRepository.insert(
            Task(
                id = TaskId(0L),
                title = title,
                detail = detail,
                projectId = projectId,
                priority = priority,
                position = if (closedOutcome != null) GtdPosition.ENDED else position,
                positionBeforeClose = positionBeforeClose,
                closedOutcome = closedOutcome,
                closedAt = if (closedOutcome != null) now else null,
                closedOn = if (closedOutcome != null) today else null,
                createdAt = now.plusSeconds(createdOffsetSeconds),
                updatedAt = now.plusSeconds(createdOffsetSeconds),
            ),
        )
    }

    private var completeRequests = 0

    private fun setFullTodoHost(
        darkTheme: Boolean = false,
        initialDrawerOpen: Boolean = false,
    ) {
        composeRule.setContent {
            NautileTheme(darkTheme = darkTheme) {
                TodoR7G2Host(
                    vm = vm,
                    initialDrawerOpen = initialDrawerOpen,
                )
            }
        }
        composeRule.waitForIdle()
    }

    @Composable
    private fun TodoR7G2Host(
        vm: TodoViewModel,
        initialDrawerOpen: Boolean,
    ) {
        val uiState by vm.uiState.collectAsState()
        val taskDetail by vm.taskDetail.collectAsState()
        val projectDetail by vm.projectDetail.collectAsState()
        val activeProjects by vm.activeProjects.collectAsState()
        var drawerOpen by remember { mutableStateOf(initialDrawerOpen) }
        val snackbarHostState = remember { SnackbarHostState() }

        LaunchedEffect(vm, snackbarHostState) {
            vm.feedbackEvents.collectLatest { message ->
                showNautileSnackbar(snackbarHostState, message)
            }
        }

        Box(modifier = Modifier.fillMaxSize()) {
            TodoScreen(
                state = uiState,
                onOpenSelector = { drawerOpen = true },
                onCompleteTask = vm::completeTask,
                onAbandonTask = vm::abandonTask,
                onReopenTask = vm::reopenTask,
                onReopenProject = vm::requestProjectReopenFromList,
                onRequestProjectClose = vm::requestProjectClose,
                onConfirmProjectClose = vm::confirmProjectClose,
                onCancelProjectClose = vm::cancelProjectClose,
                onConfirmProjectDelete = vm::confirmProjectDelete,
                onCancelProjectDelete = vm::cancelProjectDelete,
                onSwitchPosition = vm::selectPosition,
                onOpenTaskDetail = vm::openTaskDetail,
                onOpenProjectDetail = vm::openProjectDetail,
                onConfirmProjectReopen = vm::confirmProjectReopen,
                onCancelProjectReopen = vm::cancelProjectReopen,
                onOpenNewTask = vm::openNewTask,
                onOpenSearch = vm::openSearch,
                onSearchQueryChanged = vm::onSearchQueryChanged,
                onClearSearch = vm::clearSearch,
                onCloseSearch = vm::closeSearch,
                onViewClassificationSelected = vm::selectViewClassification,
                onViewSortSelected = vm::selectViewSort,
            )

            if (drawerOpen) {
                GtdSelector(
                    currentPosition = uiState.position,
                    tasks = uiState.visibleTasks,
                    onSelect = vm::selectPosition,
                    onClose = { drawerOpen = false },
                )
            }

            taskDetail?.let { detail ->
                TaskDetailSheet(
                    state = detail,
                    onTitleChanged = vm::onTaskTitleChanged,
                    onCommitTitle = vm::commitTaskTitle,
                    onDetailChanged = vm::onTaskDetailChanged,
                    onCommitDetail = vm::commitTaskDetail,
                    onReopen = { vm.reopenTask(detail.task.id) },
                    onCloseRequested = { if (vm.requestDetailLeave()) vm.closeDetail() },
                    projects = activeProjects,
                    onPriorityChanged = vm::onTaskPriorityChanged,
                    onDueDateChanged = vm::onTaskDueDateChanged,
                    onDueTimeChanged = vm::onTaskDueTimeChanged,
                    onDueDateTimeApplied = vm::onTaskDueDateTimeApplied,
                    onProjectChanged = vm::onTaskProjectChanged,
                    onGtdChanged = vm::moveTaskToGtdFromDetail,
                    onProjectDraftChanged = vm::onTaskProjectDraftChanged,
                    onCreateProjectForTask = vm::createProjectForTaskDetail,
                    onComplete = {
                        completeRequests++
                        vm.completeTaskFromDetail(detail.task.id)
                    },
                    onAbandon = { vm.abandonTaskFromDetail(detail.task.id) },
                    onDelete = { vm.deleteTask(detail.task.id) },
                )
            }

            projectDetail?.let { detail ->
                ProjectDetailSheet(
                    state = detail,
                    onNameChanged = vm::onProjectNameChanged,
                    onCommitName = vm::commitProjectName,
                    onToggleCollapsed = { vm.toggleProjectCollapsed(detail.project.id) },
                    onOpenChild = { childId ->
                        vm.closeDetail()
                        vm.openTaskDetail(childId)
                    },
                    onCloseRequested = { if (vm.requestDetailLeave()) vm.closeDetail() },
                    onReopen = { vm.reopenProject(detail.project.id) },
                    onComplete = {
                        vm.requestProjectClose(detail.project.id, ClosedOutcome.COMPLETED)
                    },
                    onAbandon = {
                        vm.requestProjectClose(detail.project.id, ClosedOutcome.ABANDONED)
                    },
                    onDelete = { vm.requestProjectDelete(detail.project.id) },
                )
            }

            NautileSnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .testTag("r7g2_snackbar_wrapper"),
            )
        }
    }

    private fun saveEvidenceScreenshot(fileName: String) {
        composeRule.waitForIdle()
        val bitmap = composeRule.onRoot().captureToImage().asAndroidBitmap()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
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
        println("R7G2_SCREENSHOT file=$fileName uri=$uri")
    }

    /** 真实触摸注入并保持按住，供验证超 60% 宽度单侧背景色条互斥与右滑阻尼无色条。 */
    private fun withHeldHorizontalDrag(
        node: SemanticsNode,
        dxPx: Float,
        releasePx: Float = 0f,
        onHold: () -> Unit,
    ) {
        val root = composeRule.onRoot().fetchSemanticsNode()
        val location = IntArray(2)
        composeRule.activity.window.decorView.getLocationOnScreen(location)
        // 右滑时靠左起手、左滑时靠右起手，保证在屏幕内能滑超过行宽 60%。
        val startLocalX = if (dxPx > 0f) {
            node.boundsInRoot.left + node.boundsInRoot.width * 0.15f
        } else {
            node.boundsInRoot.right - node.boundsInRoot.width * 0.15f
        }
        val startX = location[0] + root.boundsInWindow.left + startLocalX
        val startY = location[1] + root.boundsInWindow.top + node.boundsInRoot.center.y
        val downTime = SystemClock.uptimeMillis()

        fun send(action: Int, x: Float) {
            val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, x, startY, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            InstrumentationRegistry.getInstrumentation().uiAutomation.injectInputEvent(event, true)
            event.recycle()
        }

        send(MotionEvent.ACTION_DOWN, startX)
        SystemClock.sleep(50)
        for (step in 1..10) {
            send(MotionEvent.ACTION_MOVE, startX + dxPx * step / 10f)
            SystemClock.sleep(20)
        }
        SystemClock.sleep(180)
        composeRule.waitForIdle()
        try {
            onHold()
        } finally {
            if (releasePx != dxPx) {
                for (step in 9 downTo 0) {
                    val x = startX + dxPx + (releasePx - dxPx) * (10 - step) / 10f
                    send(MotionEvent.ACTION_MOVE, x)
                    SystemClock.sleep(18)
                }
            }
            send(MotionEvent.ACTION_UP, startX + releasePx)
            SystemClock.sleep(150)
            composeRule.waitForIdle()
        }
    }

    // ==================== #18 / #3 / #7：GTD 抽屉文案、宽度、边距与点选自动收起 ====================

    @Test
    fun AC_R7_03_07_18_gtd_drawer_label_width_margins_and_auto_close() {
        seedTask("整理周计划", position = GtdPosition.INBOX, createdOffsetSeconds = 1)
        seedTask("联调视觉模块", position = GtdPosition.NEXT_ACTION, createdOffsetSeconds = 2)
        createViewModel()
        setFullTodoHost()

        // 点击顶栏 GTD 入口打开抽屉。
        composeRule.onNodeWithTag("gtd_entry").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        val drawerNode = composeRule.onNodeWithTag("gtd_drawer").assertIsDisplayed().fetchSemanticsNode()
        val density = composeRule.density.density
        val drawerWidthDp = drawerNode.boundsInRoot.width / density
        assertTrue(
            "R7 #3/#7：GTD 抽屉宽度必须落在 [180dp, 240dp]，实际 ${drawerWidthDp}dp",
            drawerWidthDp in 180f..240f,
        )

        // R7 #18：含“进行中”，且彻底消除旧文案“下一步行动”。
        composeRule.onNodeWithTag("gtd_item_NEXT_ACTION")
            .assertIsDisplayed()
            .assertTextEquals("进行中")
        composeRule.onAllNodesWithText("下一步行动").assertCountEquals(0)

        // R7 #3/#7：选中胶囊左右边界不得贴抽屉边缘（每侧缩进 12dp > 0）。
        val selectedBounds = composeRule.onNodeWithTag("gtd_item_INBOX")
            .assertIsDisplayed()
            .fetchSemanticsNode().boundsInRoot
        val leftInsetDp = (selectedBounds.left - drawerNode.boundsInRoot.left) / density
        val rightInsetDp = (drawerNode.boundsInRoot.right - selectedBounds.right) / density
        assertTrue("选中胶囊左侧必须相对抽屉缩进 > 0，实际 ${leftInsetDp}dp", leftInsetDp >= 8f)
        assertTrue("选中胶囊右侧必须相对抽屉缩进 > 0，实际 ${rightInsetDp}dp", rightInsetDp >= 8f)

        // 视觉留证截图 1：GTD 抽屉。
        saveEvidenceScreenshot("r7g2_gtd_drawer.png")

        // R7 #3/#7：点击“进行中”后抽屉自动收起，且主页面切换至“进行中”。
        composeRule.onNodeWithTag("gtd_item_NEXT_ACTION").performClick()
        composeRule.waitUntil(5_000) { vm.uiState.value.position == GtdPosition.NEXT_ACTION }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("gtd_drawer").assertDoesNotExist()
        composeRule.onNodeWithText("进行中").assertIsDisplayed()
        composeRule.onNodeWithText("联调视觉模块").assertIsDisplayed()
    }

    // ==================== #1：单侧全宽滑动色条（滑过 60% 行宽无双色穿帮） ====================

    @Test
    fun AC_R7_01_active_task_swipe_over_60_percent_renders_single_exclusive_band() {
        val taskId = seedTask("单侧全宽滑动验证任务", position = GtdPosition.INBOX)
        createViewModel()
        setFullTodoHost()
        composeRule.waitUntil(5_000) { vm.uiState.value.visibleTasks.size == 1 }

        // 静止态：不渲染任何滑动背景色条。
        composeRule.onNodeWithTag("swipe_bg_complete").assertDoesNotExist()
        composeRule.onNodeWithTag("swipe_bg_abandon").assertDoesNotExist()
        composeRule.onNodeWithTag("swipe_bg_restore").assertDoesNotExist()

        val rowTag = "task_row_${taskId.value}"
        val rowNode = composeRule.onNodeWithTag(rowTag).assertIsDisplayed().fetchSemanticsNode()
        val over60Px = rowNode.boundsInRoot.width * 0.65f

        // 右滑超过行宽 60%：仅存在 swipe_bg_complete，swipe_bg_abandon 绝不存在。
        withHeldHorizontalDrag(rowNode, dxPx = over60Px, releasePx = 0f) {
            composeRule.onNodeWithTag("swipe_bg_complete").assertExists()
            composeRule.onNodeWithTag("swipe_bg_abandon").assertDoesNotExist()
            composeRule.onNodeWithTag("swipe_bg_restore").assertDoesNotExist()
        }

        // 左滑超过行宽 60%：仅存在 swipe_bg_abandon，swipe_bg_complete 绝不存在。
        val rowNodeAfterRight = composeRule.onNodeWithTag(rowTag).fetchSemanticsNode()
        withHeldHorizontalDrag(rowNodeAfterRight, dxPx = -over60Px, releasePx = 0f) {
            composeRule.onNodeWithTag("swipe_bg_abandon").assertExists()
            composeRule.onNodeWithTag("swipe_bg_complete").assertDoesNotExist()
            composeRule.onNodeWithTag("swipe_bg_restore").assertDoesNotExist()
        }

        // 退回归零松手后：不触发完成/放弃且背景层卸载。
        composeRule.onNodeWithTag("swipe_bg_complete").assertDoesNotExist()
        composeRule.onNodeWithTag("swipe_bg_abandon").assertDoesNotExist()
        assertEquals(GtdPosition.INBOX, runBlocking { taskRepository.get(taskId)?.position })
    }

    // ==================== #24 / #26：项目跨清单完成进度、结项分流与“活跃项目”徽标 ====================

    @Test
    fun AC_R7_24_26_project_progress_close_routing_and_active_container_badge() {
        // 项目 1：跨清单 1 已完成 + 1 活跃 = 50%，收件箱可见 1 项 → 显示 “50% · 1”。
        val mixedProjectId = seedProject("毕业设计实验")
        seedTask("编写仿真脚本", position = GtdPosition.INBOX, projectId = mixedProjectId, createdOffsetSeconds = 1)
        seedTask(
            title = "完成文献调研",
            projectId = mixedProjectId,
            closedOutcome = ClosedOutcome.COMPLETED,
            positionBeforeClose = GtdPosition.INBOX,
            createdOffsetSeconds = 2,
        )
        // 项目 2：活跃容器项目（1 已完成 + 1 在“进行中”活跃），在已结束清单将展示“活跃项目”徽标。
        val activeContainerId = seedProject("具身算法迭代")
        seedTask("实现控制回路", position = GtdPosition.NEXT_ACTION, projectId = activeContainerId, createdOffsetSeconds = 3)
        seedTask(
            title = "搭建训练环境",
            projectId = activeContainerId,
            closedOutcome = ClosedOutcome.COMPLETED,
            positionBeforeClose = GtdPosition.NEXT_ACTION,
            createdOffsetSeconds = 4,
        )
        // 项目 3：活跃空项目（0 子任务），在活跃清单仅显示 “0” 且绝不进入已结束清单。
        val emptyActiveId = seedProject("寒假读书计划")

        createViewModel()
        setFullTodoHost()
        composeRule.waitUntil(5_000) { vm.uiState.value.groups.size == 3 }
        composeRule.waitForIdle()

        // 验证活跃清单中 mixedProjectId 显示 “50% · 1”，emptyActiveId 显示 “0”（无 %）。
        composeRule.onNodeWithTag("project_group_progress_${mixedProjectId.value}", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextEquals("50% · 1")
        composeRule.onNodeWithTag("project_group_progress_${emptyActiveId.value}", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextEquals("0")

        // 视觉留证截图 2：活跃待办页项目进度。
        saveEvidenceScreenshot("r7g2_todo_active_progress.png")

        // 结项 mixedProjectId（打开项目详情点“完成”→ 确认批量完成 1 个子待办）。
        composeRule.onNodeWithTag("project_header_${mixedProjectId.value}").performClick()
        composeRule.waitUntil(5_000) { vm.projectDetail.value?.project?.id == mixedProjectId }
        composeRule.onNodeWithTag("project_detail_complete").performClick()
        composeRule.onNodeWithText("将完成 1 个子待办").assertIsDisplayed()
        composeRule.onNodeWithText("确认").performClick()

        composeRule.waitUntil(5_000) {
            runBlocking { projectRepository.get(mixedProjectId)?.status == ProjectStatus.COMPLETED }
        }
        composeRule.waitForIdle()

        // R7 #26：已结项项目立刻从活跃清单消失。
        composeRule.onNodeWithTag("project_header_${mixedProjectId.value}").assertDoesNotExist()
        composeRule.onNodeWithText("毕业设计实验").assertDoesNotExist()

        // 切换至“已结束”清单。
        composeRule.runOnIdle { vm.selectPosition(GtdPosition.ENDED) }
        composeRule.waitUntil(5_000) { vm.uiState.value.position == GtdPosition.ENDED }
        composeRule.waitForIdle()

        // 已结束清单：mixedProjectId（已结项，100% · 2）出现；activeContainerId（活跃容器）出现并带“活跃项目”徽标；
        // emptyActiveId（活跃空项目）绝不出现！
        composeRule.onNodeWithTag("project_header_${mixedProjectId.value}").assertIsDisplayed()
        composeRule.onNodeWithTag("project_group_progress_${mixedProjectId.value}", useUnmergedTree = true)
            .assertTextEquals("100% · 2")
        composeRule.onNodeWithTag("project_active_badge_${mixedProjectId.value}", useUnmergedTree = true)
            .assertDoesNotExist()

        composeRule.onNodeWithTag("project_header_${activeContainerId.value}").assertIsDisplayed()
        composeRule.onNodeWithTag("project_active_badge_${activeContainerId.value}", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNode(
            hasText("活跃项目") and hasAnyAncestor(hasTestTag("project_active_badge_${activeContainerId.value}")),
            useUnmergedTree = true,
        ).assertIsDisplayed()

        composeRule.onNodeWithTag("project_header_${emptyActiveId.value}").assertDoesNotExist()
        composeRule.onNodeWithText("寒假读书计划").assertDoesNotExist()

        // 视觉留证截图 3：已结束清单（含已结项项目与活跃项目容器徽标）。
        saveEvidenceScreenshot("r7g2_todo_ended_list.png")
    }

    // ==================== #2 / #25：活跃详情底栏三动作与删除确认生效 ====================

    @Test
    fun AC_R7_02_25_active_task_and_project_detail_footer_actions_and_delete_flow() {
        val projectId = seedProject("活跃研发项目")
        val taskId = seedTask(
            title = "撰写接口评审文档",
            detail = "汇总待办域 8 项改造验收点",
            priority = Priority.HIGH,
            position = GtdPosition.INBOX,
            projectId = projectId,
        )
        createViewModel()
        setFullTodoHost()
        composeRule.waitUntil(5_000) { vm.uiState.value.visibleTasks.size == 1 }

        // 1. 打开未结项待办详情：验证底栏同行包含 删除 / 放弃 / 完成。
        composeRule.onNodeWithTag("task_row_${taskId.value}").performClick()
        composeRule.waitUntil(5_000) { vm.taskDetail.value?.task?.id == taskId }
        composeRule.waitForIdle()

        val taskDeleteBounds = composeRule.onNodeWithTag("task_detail_delete")
            .assertIsDisplayed().assertContentDescriptionEquals("删除待办").fetchSemanticsNode().boundsInRoot
        val taskAbandonBounds = composeRule.onNodeWithTag("task_detail_abandon")
            .assertIsDisplayed().assertContentDescriptionEquals("放弃待办").fetchSemanticsNode().boundsInRoot
        val taskCompleteBounds = composeRule.onNodeWithTag("task_detail_complete")
            .assertIsDisplayed().assertContentDescriptionEquals("标记为已完成").fetchSemanticsNode().boundsInRoot
        composeRule.onNodeWithTag("task_detail_restore").assertDoesNotExist()

        val density = composeRule.density.density
        assertTrue(
            "删除与完成应处于底栏同一行",
            abs(taskDeleteBounds.center.y - taskCompleteBounds.center.y) / density <= 12f,
        )
        assertTrue("底栏顺序应为 删除 < 放弃 < 完成", taskDeleteBounds.right < taskAbandonBounds.left)
        assertTrue("底栏顺序应为 删除 < 放弃 < 完成", taskAbandonBounds.right < taskCompleteBounds.left)

        val closeBounds = composeRule.onNodeWithTag("task_detail_done_editing")
            .assertIsDisplayed().assertTextEquals("关闭").fetchSemanticsNode().boundsInRoot
        assertTrue("关闭应位于完成图标右侧", taskCompleteBounds.right < closeBounds.left)
        assertTrue("关闭与完成应处于同一行", abs(closeBounds.center.y - taskCompleteBounds.center.y) / density <= 12f)

        // 视觉留证截图 4：未结项详情底栏三动作。
        saveEvidenceScreenshot("r7g2_detail_active_actions.png")

        // 验证待办删除确认弹窗与删除生效（先弹框 → 确认删除 → 库中移除 + Snackbar“已删除待办”）。
        composeRule.onNodeWithTag("task_detail_delete").performClick()
        composeRule.onNodeWithTag("task_delete_confirm_dialog").assertIsDisplayed()
        composeRule.onNodeWithText("删除这条待办？删除后不可恢复").assertIsDisplayed()
        composeRule.onNodeWithTag("task_delete_confirm_button").performClick()

        composeRule.waitUntil(5_000) {
            vm.taskDetail.value == null && runBlocking { taskRepository.get(taskId) == null }
        }
        assertNull("确认删除后待办应从 Room 删除", runBlocking { taskRepository.get(taskId) })
        composeRule.onNodeWithText("已删除待办").assertIsDisplayed()

        // 2. 打开活跃项目详情：验证底栏同行包含 删除 / 放弃 / 完成。
        composeRule.onNodeWithTag("project_header_${projectId.value}").performClick()
        composeRule.waitUntil(5_000) { vm.projectDetail.value?.project?.id == projectId }
        composeRule.waitForIdle()

        val projDeleteBounds = composeRule.onNodeWithTag("project_detail_delete")
            .assertIsDisplayed().assertTextEquals("删除").fetchSemanticsNode().boundsInRoot
        val projAbandonBounds = composeRule.onNodeWithTag("project_detail_abandon")
            .assertIsDisplayed().assertTextEquals("放弃").fetchSemanticsNode().boundsInRoot
        val projCompleteBounds = composeRule.onNodeWithTag("project_detail_complete")
            .assertIsDisplayed().assertTextEquals("完成").fetchSemanticsNode().boundsInRoot
        composeRule.onNodeWithTag("project_detail_restore").assertDoesNotExist()

        assertTrue(
            "项目详情删除与完成应处于底栏同一行",
            abs(projDeleteBounds.center.y - projCompleteBounds.center.y) / density <= 12f,
        )
        assertTrue("项目底栏顺序应为 删除 < 放弃 < 完成", projDeleteBounds.right < projAbandonBounds.left)
        assertTrue("项目底栏顺序应为 删除 < 放弃 < 完成", projAbandonBounds.right < projCompleteBounds.left)
    }

    @Test
    fun taskDetailCompletionRequiresConfirmationAndClosesOnce() {
        val taskId = seedTask("确认后才能完成的待办")
        createViewModel()
        setFullTodoHost()
        composeRule.onNodeWithTag("task_row_${taskId.value}").performClick()
        composeRule.waitUntil(5_000) { vm.taskDetail.value?.task?.id == taskId }

        composeRule.onNodeWithTag("task_detail_complete").performClick()
        composeRule.onNodeWithTag("task_complete_confirm_dialog").assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(0, completeRequests) }
        composeRule.onNodeWithTag("task_complete_cancel_button").performClick()
        composeRule.onNodeWithTag("task_complete_confirm_dialog").assertDoesNotExist()
        composeRule.onNodeWithTag("task_detail_complete").assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(0, completeRequests) }
        assertNull(runBlocking { taskRepository.get(taskId) }!!.closedOutcome)

        composeRule.onNodeWithTag("task_detail_complete").performClick()
        composeRule.onNodeWithTag("task_complete_confirm_button").performClick()
        composeRule.waitUntil(5_000) { vm.taskDetail.value == null }
        composeRule.onNodeWithTag("task_complete_confirm_dialog").assertDoesNotExist()
        composeRule.onNodeWithTag("task_detail_complete").assertDoesNotExist()
        composeRule.runOnIdle { assertEquals(1, completeRequests) }
        assertEquals(ClosedOutcome.COMPLETED, runBlocking { taskRepository.get(taskId) }!!.closedOutcome)
    }

    // ==================== #2 / #25：已结束详情右置“恢复”与已结束清单左右滑手势 ====================

    @Test
    fun AC_R7_02_25_ended_detail_restore_position_and_ended_list_swipe_gestures() {
        val closedProjectId = seedProject("已完结课程项目", ProjectStatus.COMPLETED)
        val projectChildId = seedTask(
            title = "项目已结项子任务",
            projectId = closedProjectId,
            closedOutcome = ClosedOutcome.COMPLETED,
            positionBeforeClose = GtdPosition.INBOX,
            createdOffsetSeconds = 1,
        )
        val standaloneEndedTaskId = seedTask(
            title = "独立已结项待办",
            detail = "测试左滑恢复与右滑阻尼回弹",
            closedOutcome = ClosedOutcome.COMPLETED,
            positionBeforeClose = GtdPosition.NEXT_ACTION,
            createdOffsetSeconds = 2,
        )

        createViewModel()
        setFullTodoHost()
        composeRule.runOnIdle { vm.selectPosition(GtdPosition.ENDED) }
        composeRule.waitUntil(5_000) {
            vm.uiState.value.position == GtdPosition.ENDED && vm.uiState.value.visibleTasks.size == 2
        }
        composeRule.waitForIdle()

        // 1. 打开已结束待办详情：验证按钮文案“恢复”、右置（restore.left > delete.right）、无“重新打开”。
        composeRule.onNodeWithTag("task_row_${standaloneEndedTaskId.value}").performClick()
        composeRule.waitUntil(5_000) { vm.taskDetail.value?.task?.id == standaloneEndedTaskId }
        composeRule.waitForIdle()

        val taskDeleteBounds = composeRule.onNodeWithTag("task_detail_delete")
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val taskRestoreBounds = composeRule.onNodeWithTag("task_detail_restore")
            .assertIsDisplayed().assertTextEquals("恢复").fetchSemanticsNode().boundsInRoot
        assertTrue(
            "已结束待办详情“恢复”必须位于删除右侧：restore.left=${taskRestoreBounds.left}, delete.right=${taskDeleteBounds.right}",
            taskRestoreBounds.left > taskDeleteBounds.right,
        )
        composeRule.onAllNodesWithText("重新打开").assertCountEquals(0)

        // 视觉留证截图 5：已结束详情右置“恢复”。
        saveEvidenceScreenshot("r7g2_detail_ended_restore.png")

        composeRule.onNodeWithTag("detail_close_button").performClick()
        composeRule.waitUntil(5_000) { vm.taskDetail.value == null }

        // 2. 打开已结项项目详情：验证按钮文案“恢复”、右置、无“重新打开”。
        composeRule.onNodeWithTag("project_header_${closedProjectId.value}").performClick()
        composeRule.waitUntil(5_000) { vm.projectDetail.value?.project?.id == closedProjectId }
        composeRule.waitForIdle()

        val projDeleteBounds = composeRule.onNodeWithTag("project_detail_delete")
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val projRestoreBounds = composeRule.onNodeWithTag("project_detail_restore")
            .assertIsDisplayed().assertTextEquals("恢复").fetchSemanticsNode().boundsInRoot
        assertTrue(
            "已结项项目详情“恢复”必须位于删除右侧",
            projRestoreBounds.left > projDeleteBounds.right,
        )
        composeRule.onAllNodesWithText("重新打开").assertCountEquals(0)

        composeRule.onNodeWithTag("project_detail_close_button").performClick()
        composeRule.waitUntil(5_000) { vm.projectDetail.value == null }

        // 3. 在已结束清单中右滑已结束待办：阻尼回弹、不触发任何操作、不出现 swipe_bg_*、绝不拉出 GTD 抽屉！
        val density = composeRule.density.density
        val endedTaskNode = composeRule.onNodeWithTag("task_row_${standaloneEndedTaskId.value}")
            .assertIsDisplayed().fetchSemanticsNode()
        withHeldHorizontalDrag(endedTaskNode, dxPx = 140f * density, releasePx = 140f * density) {
            composeRule.onNodeWithTag("swipe_bg_complete").assertDoesNotExist()
            composeRule.onNodeWithTag("swipe_bg_abandon").assertDoesNotExist()
            composeRule.onNodeWithTag("swipe_bg_restore").assertDoesNotExist()
            composeRule.onNodeWithTag("gtd_drawer").assertDoesNotExist()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("gtd_drawer").assertDoesNotExist()
        composeRule.onNodeWithTag("task_row_${standaloneEndedTaskId.value}").assertIsDisplayed()
        assertEquals(
            "右滑已结束待办绝不得改变清单位置",
            GtdPosition.ENDED,
            runBlocking { taskRepository.get(standaloneEndedTaskId)?.position },
        )

        // 4. 在已结束清单中左滑已结束待办 ≥ 72dp：中途仅露出 swipe_bg_restore，松手恢复并弹出 Snackbar“已恢复”。
        val endedTaskNodeBeforeRestore = composeRule.onNodeWithTag("task_row_${standaloneEndedTaskId.value}")
            .fetchSemanticsNode()
        withHeldHorizontalDrag(endedTaskNodeBeforeRestore, dxPx = -100f * density, releasePx = -100f * density) {
            composeRule.onNodeWithTag("swipe_bg_restore").assertExists()
            composeRule.onNodeWithTag("swipe_bg_complete").assertDoesNotExist()
            composeRule.onNodeWithTag("swipe_bg_abandon").assertDoesNotExist()
        }
        composeRule.waitUntil(5_000) {
            runBlocking {
                val restored = taskRepository.get(standaloneEndedTaskId)
                restored?.closedOutcome == null && restored?.position == GtdPosition.NEXT_ACTION
            }
        }
        composeRule.onNodeWithText("已恢复").assertIsDisplayed()

        // 5. 在已结束清单中左滑已结项项目 ≥ 72dp：恢复为活跃（子任务保持已结项）并弹出 Snackbar“已恢复”。
        composeRule.onNodeWithTag("project_header_${closedProjectId.value}")
            .performTouchInput { swipeLeft() }
        composeRule.waitUntil(5_000) {
            runBlocking { projectRepository.get(closedProjectId)?.status == ProjectStatus.ACTIVE }
        }
        assertEquals(
            "左滑恢复项目不得修改已结项子任务状态",
            ClosedOutcome.COMPLETED,
            runBlocking { taskRepository.get(projectChildId)?.closedOutcome },
        )
        assertNotNull("已恢复的活跃项目含已结项子任务，在已结束清单应转为活跃容器显示徽标", runBlocking {
            projectRepository.get(closedProjectId)
        })
        composeRule.onNodeWithTag("project_active_badge_${closedProjectId.value}", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithText("已恢复").assertIsDisplayed()
    }
}
