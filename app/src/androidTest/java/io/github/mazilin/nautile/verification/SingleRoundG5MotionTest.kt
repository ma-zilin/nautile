package io.github.mazilin.nautile.verification

import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollDispatcher
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Velocity
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.mazilin.nautile.domain.model.GtdPosition
import io.github.mazilin.nautile.domain.model.Task
import io.github.mazilin.nautile.domain.model.TaskId
import io.github.mazilin.nautile.domain.model.UserSettings
import io.github.mazilin.nautile.domain.rule.TaskGroup
import io.github.mazilin.nautile.interaction.AppTab
import io.github.mazilin.nautile.interaction.FullScreenPage
import io.github.mazilin.nautile.interaction.NavigationCoordinator
import io.github.mazilin.nautile.interaction.Overlay
import io.github.mazilin.nautile.interaction.OverlayBackStack
import io.github.mazilin.nautile.ui.AppRoot
import io.github.mazilin.nautile.ui.screen.settings.SettingsScreen
import io.github.mazilin.nautile.ui.screen.todo.GtdSelector
import io.github.mazilin.nautile.ui.screen.todo.TodoScreen
import io.github.mazilin.nautile.ui.screen.todo.TodoUiState
import java.time.Instant
import io.github.mazilin.nautile.ui.theme.NautileTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SingleRoundG5MotionTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun bottomBarTracksEqualDragDeltasReversesSettlesAndKeepsStateAcrossGtd() {
        val navigation = NavigationCoordinator()
        val overlays = OverlayBackStack()
        val dispatcher = NestedScrollDispatcher()
        val childConnection = object : NestedScrollConnection {}
        lateinit var scope: CoroutineScope
        val tasks = (1L..32L).map { id ->
            Task(TaskId(id), "待办 $id", position = GtdPosition.INBOX,
                createdAt = Instant.EPOCH, updatedAt = Instant.EPOCH)
        }
        val todoState = TodoUiState(
            position = GtdPosition.INBOX,
            visibleTasks = tasks,
            groups = listOf(TaskGroup(null, tasks)),
        )
        compose.setContent {
            NautileTheme {
                scope = rememberCoroutineScope()
                AppRoot(
                    navigation = navigation,
                    overlays = overlays,
                    bottomBarDragEnabled = true,
                    tabContent = { tab ->
                        if (tab == AppTab.TODO) {
                            TodoScreen(state = todoState, onOpenSelector = { overlays.open(Overlay.GtdSelector) })
                        } else {
                            Box(Modifier.fillMaxSize().nestedScroll(childConnection, dispatcher))
                        }
                    },
                    fullScreenContent = {},
                    overlayContent = {
                        GtdSelector(GtdPosition.INBOX, onSelect = {}, onClose = overlays::close)
                    },
                )
            }
        }
        val content = compose.onNodeWithTag("app_root_content")
        fun bottom() = content.fetchSemanticsNode().boundsInRoot.bottom
        fun drag(px: Float) = compose.runOnIdle {
            dispatcher.dispatchPostScroll(Offset(0f, px), Offset.Zero, NestedScrollSource.UserInput)
            Unit
        }
        fun settle() {
            compose.runOnIdle { scope.launch { dispatcher.dispatchPreFling(Velocity.Zero) } }
            compose.waitForIdle()
        }
        fun assertGtdKeepsPosition(expected: Float) {
            compose.runOnIdle { assertTrue(overlays.open(Overlay.GtdSelector)) }
            compose.onNodeWithTag("gtd_drawer").assertIsDisplayed()
            assertEquals(expected, bottom(), 1.5f)
            drag(-25f)
            assertEquals(expected, bottom(), 1.5f)
            compose.runOnIdle { overlays.close() }
            assertEquals(expected, bottom(), 1.5f)
        }

        val shown = bottom()
        assertGtdKeepsPosition(shown)
        compose.runOnIdle { navigation.selectTab(AppTab.LOG) }
        val logShown = bottom()
        assertEquals(shown, logShown, 1.5f)
        drag(-12f)
        assertEquals("首段拖动", shown + 12f, bottom(), 1.5f)
        drag(-12f)
        assertEquals("同向等距拖动", shown + 24f, bottom(), 1.5f)
        drag(12f)
        assertEquals("反向拖动", shown + 12f, bottom(), 1.5f)
        settle()
        assertEquals("短拖动松手后回到显示位", shown, bottom(), 1.5f)
        drag(-2000f)
        settle()
        val hidden = bottom()
        assertTrue("隐藏后页面可用空间应增大", hidden - shown > 24f)
        assertGtdKeepsPosition(hidden)
        drag(2000f)
        settle()
        assertEquals(shown, bottom(), 1.5f)

        compose.runOnIdle { navigation.selectTab(AppTab.TODO) }
        assertEquals(shown, bottom(), 1.5f)
        content.performTouchInput { swipeUp(startY = height * 0.75f, endY = height * 0.25f) }
        assertTrue("真实待办列表上滑后应隐藏底栏", bottom() - shown > 24f)
        val todoHidden = bottom()
        compose.runOnIdle { assertTrue(overlays.open(Overlay.GtdSelector)) }
        compose.onNodeWithTag("gtd_drawer").assertIsDisplayed()
        compose.runOnIdle { overlays.close() }
        assertEquals(todoHidden, bottom(), 1.5f)
    }

    @Test
    fun settingsPushPaintsRightEdgeWhileRealContentSlidesAndBackStillWorks() {
        val navigation = NavigationCoordinator()
        val overlays = OverlayBackStack()
        var settingsBackground = Color.Unspecified
        compose.setContent {
            NautileTheme {
                val background = MaterialTheme.colorScheme.background
                SideEffect { settingsBackground = background }
                AppRoot(
                    navigation = navigation,
                    overlays = overlays,
                    predictiveBackEnabled = true,
                    tabContent = {
                        Box(Modifier.fillMaxSize().background(Color.Magenta)) {
                            Box(Modifier.fillMaxWidth(0.75f)) {
                                TodoScreen(onOpenSettings = navigation::navigateToSettings)
                            }
                        }
                    },
                    fullScreenContent = {
                        SettingsScreen(
                            settings = UserSettings(),
                            onBack = { navigation.back() },
                            onOpenDefaultPage = navigation::navigateToDefaultPage,
                            onPredictiveBackChanged = {},
                            modifier = Modifier.testTag("settings_real_content"),
                        )
                    },
                )
            }
        }
        compose.waitForIdle()
        val root = compose.onRoot()
        val settings = compose.onNodeWithTag("settings_real_content", useUnmergedTree = true)
        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithTag("settings_entry").performClick()
            val contentLeft = mutableListOf<Float>()
            for (frame in 1..24) {
                compose.mainClock.advanceTimeByFrame()
                compose.waitForIdle()
                val node = runCatching { settings.fetchSemanticsNode() }.getOrNull() ?: continue
                val left = node.positionInRoot.x
                assertTrue("设置页第 $frame 帧不得越过窗口左缘，实测 $left", left >= -1f)
                contentLeft += left
                val pixels = root.captureToImage().toPixelMap()
                // 右缘允许出现设置文字和分隔线。底页的洋红色用来识别透出的像素。
                if (left < pixels.width - 2f) {
                    val x = pixels.width - 2
                    val sampleRows = pixels.height / 4 until pixels.height * 3 / 4
                    val underlayRows = sampleRows.count { y ->
                        val pixel = pixels[x, y]
                        pixel.red - pixel.green > 0.25f && pixel.blue - pixel.green > 0.25f
                    }
                    assertEquals("设置进场第 $frame 帧的右缘不应露出底页", 0, underlayRows)
                    assertTrue("设置进场第 $frame 帧的右缘应含设置背景", sampleRows.any { y ->
                        val pixel = pixels[x, y]
                        kotlin.math.abs(pixel.red - settingsBackground.red) < 0.04f &&
                            kotlin.math.abs(pixel.green - settingsBackground.green) < 0.04f &&
                            kotlin.math.abs(pixel.blue - settingsBackground.blue) < 0.04f
                    })
                }
            }
            compose.mainClock.advanceTimeBy(500)
            compose.waitForIdle()
            settings.assertIsDisplayed()
            val settledLeft = settings.fetchSemanticsNode().positionInRoot.x
            assertTrue("进场过程中设置内容应实际发生位移", contentLeft.any { it > settledLeft + 10f })
        } finally {
            compose.mainClock.autoAdvance = true
        }
        val back = compose.activity.onBackPressedDispatcher
        val settledLeft = settings.fetchSemanticsNode().positionInRoot.x
        compose.runOnIdle { back.dispatchOnBackStarted(BackEventCompat(0f, 400f, 0f, BackEventCompat.EDGE_LEFT)) }
        compose.runOnIdle { back.dispatchOnBackProgressed(BackEventCompat(50f, 400f, 0.5f, BackEventCompat.EDGE_LEFT)) }
        assertTrue("预测性返回时设置页应右移", settings.fetchSemanticsNode().positionInRoot.x > settledLeft + 10f)
        compose.runOnIdle { back.dispatchOnBackCancelled() }
        assertEquals(settledLeft, settings.fetchSemanticsNode().positionInRoot.x, 1f)
        compose.runOnIdle { assertEquals(FullScreenPage.Settings, navigation.currentFullScreenPage) }
        compose.onNodeWithTag("settings_back").performClick()
        compose.onNodeWithTag("settings_real_content", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("settings_entry").assertIsDisplayed()
    }
}
