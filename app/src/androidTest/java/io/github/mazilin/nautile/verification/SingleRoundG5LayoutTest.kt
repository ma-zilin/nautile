package io.github.mazilin.nautile.verification

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.mazilin.nautile.domain.model.ScheduleViewMode
import io.github.mazilin.nautile.domain.model.TimeCategoryId
import io.github.mazilin.nautile.domain.model.TimeLogId
import io.github.mazilin.nautile.ui.designsystem.NautileTimelineBlock
import io.github.mazilin.nautile.ui.screen.log.RunningTimerBar
import io.github.mazilin.nautile.ui.screen.log.RunningTimerUi
import io.github.mazilin.nautile.ui.screen.schedule.ScheduleEditorFields
import io.github.mazilin.nautile.ui.screen.schedule.ScheduleEditorMode
import io.github.mazilin.nautile.ui.screen.schedule.ScheduleEditorUiState
import io.github.mazilin.nautile.ui.screen.schedule.ScheduleScreen
import io.github.mazilin.nautile.ui.screen.schedule.ScheduleUiState
import io.github.mazilin.nautile.ui.theme.NautileTheme
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SingleRoundG5LayoutTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val day = LocalDate.of(2026, 11, 25)
    private val zone = ZoneId.of("Asia/Shanghai")
    private val now = day.atTime(12, 0).atZone(zone).toInstant()

    @Test
    fun threeTimerTilesFitAndFourthCanBeScrolledAndTapped() {
        val timers = (1L..5L).map { id ->
            RunningTimerUi(
                TimeLogId(id), TimeCategoryId(id), "名称很长的计时分类 $id",
                "父分类", now, Duration.ofSeconds(3661),
            )
        }
        var tapped: TimeCategoryId? = null
        compose.setContent {
            NautileTheme {
                Box(Modifier.width(320.dp).testTag("timer_host")) {
                    RunningTimerBar(timers, onTimerTap = { tapped = it })
                }
            }
        }
        val host = compose.onNodeWithTag("timer_host")
        val hostBounds = host.fetchSemanticsNode().boundsInRoot
        val tiles = (1L..3L).map { id -> compose.onNodeWithTag("running_timer_$id").assertIsDisplayed() }
        val fullTimerWidth = tiles.first().fetchSemanticsNode().boundsInRoot.width
        val bounds = tiles.map { tile ->
            val visible = tile.fetchSemanticsNode().boundsInRoot
            val unclipped = tile.getUnclippedBoundsInRoot()
            val unclippedWidthPx = with(compose.density) { (unclipped.right - unclipped.left).toPx() }
            assertEquals("首屏计时格必须完整可见", unclippedWidthPx, visible.width, 2f)
            assertEquals("首屏计时格等宽", fullTimerWidth, visible.width, 2f)
            assertTrue(visible.left >= hostBounds.left && visible.right <= hostBounds.right)
            visible
        }
        assertTrue(bounds.zipWithNext().all { (left, right) -> left.right < right.left })
        for (id in 1L..3L) {
            val name = textInside("running_timer_$id", "父分类 / 名称很长的计时分类 $id").assertIsDisplayed()
            val elapsed = textInside("running_timer_$id", "01:01:01").assertIsDisplayed()
            assertTrue("时长应位于名称下方", name.fetchSemanticsNode().boundsInRoot.bottom <= elapsed.fetchSemanticsNode().boundsInRoot.top)
            assertTrue("计时时长应完整显示", !layout(elapsed).hasVisualOverflow)
        }
        val fourth = compose.onNodeWithTag("running_timer_4")
        assertTrue("第四块从横向滚动进入", !fourth.isDisplayed() ||
            fourth.fetchSemanticsNode().boundsInRoot.width < fullTimerWidth - 2f)
        host.performTouchInput {
            swipeLeft(startX = width * 0.90f, endX = width * 0.15f, durationMillis = 650)
        }
        fourth.assertIsDisplayed()
        assertEquals("第四块滑入后必须完整可见", fullTimerWidth, fourth.fetchSemanticsNode().boundsInRoot.width, 2f)
        fourth.performClick()
        compose.runOnIdle { assertEquals(TimeCategoryId(4), tapped) }
    }

    @Test
    fun timerTilesAreCenteredVerticallyInTheirOuterBar() {
        val timers = (1L..3L).map { id ->
            RunningTimerUi(TimeLogId(id), TimeCategoryId(id), "分类 $id", null, now, Duration.ofSeconds(65))
        }
        compose.setContent {
            NautileTheme {
                RunningTimerBar(timers, onTimerTap = {}, modifier = Modifier.width(320.dp).height(80.dp).testTag("timer_centering_bar"))
            }
        }
        val bar = compose.onNodeWithTag("timer_centering_bar").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        for (id in 1L..3L) {
            val tile = compose.onNodeWithTag("running_timer_$id").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            assertTrue("计时格上下应各有留白", tile.top > bar.top && tile.bottom < bar.bottom)
            assertEquals("计时格应垂直居中", tile.top - bar.top, bar.bottom - tile.bottom, 2f)
        }
    }

    @Test
    fun timelineBlocksKeepTextInsideAndExposeFullDetailsAtLargeFontScale() {
        val longTitle = "名称很长的具身智能课程日程记录"
        val time = "09:00–10:30"
        val subtitle = "课程表"
        var clicks = 0
        compose.setContent {
            NautileTheme(darkTheme = true) {
                val density = LocalDensity.current.density
                CompositionLocalProvider(LocalDensity provides Density(density, fontScale = 1.6f)) {
                    Column {
                        NautileTimelineBlock(
                            longTitle, time, 0, { clicks++ }, Modifier.width(52.dp).height(32.dp),
                            subtitle = subtitle, testTag = "narrow_block",
                        )
                        NautileTimelineBlock(
                            "模仿学习", time, 1, { clicks++ }, Modifier.width(200.dp).height(108.dp),
                            subtitle = subtitle, testTag = "wide_block",
                        )
                    }
                }
            }
        }
        val narrow = compose.onNodeWithTag("narrow_block").assertIsDisplayed()
        narrow.assertContentDescriptionEquals("$longTitle，$time，$subtitle")
        textInside("narrow_block", subtitle).assertDoesNotExist()
        val narrowTitle = textInside("narrow_block", longTitle).assertIsDisplayed()
        assertTrue(!layout(narrowTitle).didOverflowHeight)
        assertInside(narrowTitle, narrow)
        val wide = compose.onNodeWithTag("wide_block").assertIsDisplayed()
        val titleNode = textInside("wide_block", "模仿学习").assertIsDisplayed()
        val timeNode = textInside("wide_block", time).assertIsDisplayed()
        val subtitleNode = textInside("wide_block", subtitle).assertIsDisplayed()
        for (node in listOf(titleNode, timeNode, subtitleNode)) {
            assertTrue(!layout(node).hasVisualOverflow)
            assertInside(node, wide)
        }
        assertTrue(titleNode.getUnclippedBoundsInRoot().bottom <= timeNode.getUnclippedBoundsInRoot().top)
        assertTrue(timeNode.getUnclippedBoundsInRoot().bottom <= subtitleNode.getUnclippedBoundsInRoot().top)
        narrow.performClick()
        compose.runOnIdle { assertEquals(1, clicks) }
    }

    @Test
    fun createScheduleTagHintIsOnItsOwnLineAndUsesSecondaryTextColor() {
        var secondary = Color.Unspecified
        compose.setContent {
            NautileTheme {
                val color = MaterialTheme.colorScheme.onSurfaceVariant
                SideEffect { secondary = color }
                ScheduleEditorFields(
                    state = ScheduleEditorUiState(
                        mode = ScheduleEditorMode.CREATE,
                        startDate = day, startTime = LocalTime.of(9, 0),
                        endDate = day, endTime = LocalTime.of(10, 0),
                    ),
                    showSourceRow = false,
                    onTitleChanged = {}, onTitleDone = {}, onTitleFocusLost = {},
                    onNoteChanged = {}, onCommitNote = {}, onOpenDateTime = {}, onTagSelected = {},
                )
            }
        }
        val chips = compose.onNodeWithTag("schedule_tag_row").assertIsDisplayed()
        val hint = compose.onNodeWithText("可在设置 > 标签管理中添加").assertIsDisplayed()
        val text = layout(hint)
        assertEquals(1, text.lineCount)
        assertEquals(secondary, text.layoutInput.style.color)
        assertTrue(hint.getUnclippedBoundsInRoot().top >= chips.getUnclippedBoundsInRoot().bottom)
    }

    @Test
    fun scheduleDayAndThreeDayGridHeadersContainDatesWithoutWeekday() {
        val mode = mutableStateOf(ScheduleViewMode.DAY)
        compose.setContent {
            NautileTheme {
                ScheduleScreen(state = ScheduleUiState(today = day, viewMode = mode.value, now = now, zoneId = zone))
            }
        }
        textInside("schedule_time_grid", "11月25日").assertIsDisplayed()
        textInside("schedule_time_grid", "11月25日 周三").assertDoesNotExist()
        compose.runOnIdle { mode.value = ScheduleViewMode.THREE_DAY }
        for ((number, weekday) in listOf(25 to "三", 26 to "四", 27 to "五")) {
            textInside("schedule_time_grid", "11/$number").assertIsDisplayed()
            textInside("schedule_time_grid", "周$weekday 11/$number").assertDoesNotExist()
        }
    }

    private fun textInside(tag: String, text: String) = compose.onNode(
        hasText(text) and hasAnyAncestor(hasTestTag(tag)), useUnmergedTree = true,
    )

    private fun layout(node: SemanticsNodeInteraction): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        return results.single()
    }

    private fun assertInside(text: SemanticsNodeInteraction, block: SemanticsNodeInteraction) {
        val inside = text.getUnclippedBoundsInRoot()
        val outside = block.getUnclippedBoundsInRoot()
        assertTrue("文字区域 $inside 超出色块 $outside",
            inside.left >= outside.left && inside.right <= outside.right &&
                inside.top >= outside.top && inside.bottom <= outside.bottom)
    }

}
