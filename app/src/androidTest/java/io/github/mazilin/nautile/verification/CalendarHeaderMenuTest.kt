package io.github.mazilin.nautile.verification

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.mazilin.nautile.domain.model.StatsPeriod
import io.github.mazilin.nautile.domain.model.ScheduleViewMode
import io.github.mazilin.nautile.ui.screen.log.LogMode
import io.github.mazilin.nautile.ui.screen.log.LogScreen
import io.github.mazilin.nautile.ui.screen.log.LogUiState
import io.github.mazilin.nautile.ui.screen.log.StatsUiState
import io.github.mazilin.nautile.ui.screen.schedule.ScheduleScreen
import io.github.mazilin.nautile.ui.screen.schedule.ScheduleUiState
import io.github.mazilin.nautile.ui.theme.NautileTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class CalendarHeaderMenuTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun scheduleShowsViewIconInActionsAndSelectsAllViews() {
        var view by mutableStateOf(ScheduleViewMode.DAY)
        compose.setContent { NautileTheme { ScheduleScreen(state = ScheduleUiState(viewMode = view), onViewModeSelected = { view = it }) } }
        exercise("schedule", "日程")
    }

    @Test
    fun logModesShareIconOnlyViewControlFollowingModeToggle() {
        var view by mutableStateOf(ScheduleViewMode.DAY)
        var mode by mutableStateOf(LogMode.RECORD)
        val date = java.time.LocalDate.of(2026, 6, 1)
        var period by mutableStateOf<StatsPeriod>(StatsPeriod.Day(date))
        compose.setContent {
            NautileTheme {
                LogScreen(state = LogUiState(mode = mode, viewMode = view, stats = StatsUiState(period = period)),
                    onViewModeSelected = { view = it }, onToggleMode = { mode = LogMode.STATS },
                    onSelectWeekPeriod = { period = StatsPeriod.Week(date) })
            }
        }
        assertLogActionOrder("log_view_button")
        exercise("log", "日志")
        compose.onNodeWithTag("log_mode_toggle").performClick()
        assertLogActionOrder("stats_period_menu")
        compose.onNodeWithTag("log_view_button").assertDoesNotExist()
        val trigger = compose.onNodeWithTag("stats_period_menu")
        trigger.assertContentDescriptionEquals("切换统计周期，当前：日")
        compose.onAllNodes(hasText("日") and (hasTestTag("stats_period_menu") or
            hasAnyAncestor(hasTestTag("stats_period_menu"))), useUnmergedTree = true).assertCountEquals(0)
        trigger.performClick()
        for ((id, label) in mapOf("day" to "日", "week" to "周", "month" to "月", "year" to "年", "custom" to "自定义")) {
            compose.onNodeWithTag("stats_period_$id").assertIsDisplayed().assertTextContains(label)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, id == "day"))
        }
        compose.onNodeWithTag("stats_period_week").performClick()
        trigger.assertContentDescriptionEquals("切换统计周期，当前：周")
        trigger.performClick()
        compose.onNodeWithTag("stats_period_week")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
    }

    private fun assertLogActionOrder(viewTag: String) {
        val bounds = listOf("log_mode_toggle", viewTag, "settings_entry").map { tag ->
            compose.onNodeWithTag(tag).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        }
        assertTrue("日志操作顺序或边界重叠：$bounds", bounds.zipWithNext().all { (a, b) -> a.right <= b.left + 1f })
    }

    private fun exercise(page: String, titleLabel: String) {
        val trigger = compose.onNodeWithTag("${page}_view_button")
        val title = compose.onNodeWithText(titleLabel).fetchSemanticsNode().boundsInRoot
        val settings = compose.onNodeWithTag("settings_entry").fetchSemanticsNode().boundsInRoot
        val anchor = trigger.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(anchor.left > title.right && anchor.right <= settings.left)
        assertTrue(anchor.center.x > compose.onRoot().fetchSemanticsNode().boundsInRoot.center.x)
        val views = linkedMapOf("DAY" to "日", "THREE_DAY" to "三天", "WEEK" to "周")
        var selected = "DAY"
        for (next in listOf("THREE_DAY", "WEEK", "DAY")) {
            trigger.assertContentDescriptionEquals("切换${titleLabel}视图，当前：${views.getValue(selected)}")
            compose.onAllNodes(hasText(views.getValue(selected)) and hasAnyAncestor(hasTestTag("${page}_view_button")), useUnmergedTree = true).assertCountEquals(0)
            trigger.performClick()
            for ((id, label) in views) {
                compose.onNodeWithTag("${page}_view_mode_$id").assertIsDisplayed().assertTextContains(label)
                    .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, id == selected))
            }
            val option = compose.onNodeWithTag("${page}_view_mode_$next")
            option.performClick()
            option.assertDoesNotExist()
            selected = next
        }
        trigger.assertContentDescriptionEquals("切换${titleLabel}视图，当前：日")
    }
}
