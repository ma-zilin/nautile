package io.github.mazilin.nautile.verification

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import io.github.mazilin.nautile.domain.ai.AiPhase
import io.github.mazilin.nautile.domain.model.LocalDateRange
import io.github.mazilin.nautile.domain.model.ScheduleViewMode
import io.github.mazilin.nautile.ui.screen.ai.AiScreen
import io.github.mazilin.nautile.ui.screen.ai.AiUiState
import io.github.mazilin.nautile.ui.screen.log.LogMode
import io.github.mazilin.nautile.ui.screen.log.LogScreen
import io.github.mazilin.nautile.ui.screen.log.LogUiState
import io.github.mazilin.nautile.ui.screen.log.StatsUiState
import io.github.mazilin.nautile.ui.theme.NautileTheme
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class PageHeaderSubtitleTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun logSubtitleUsesRecordRangeAndActualStatisticsRange() {
        val day = LocalDate.of(2026, 11, 29)
        var mode by mutableStateOf(LogMode.RECORD)
        var view by mutableStateOf(ScheduleViewMode.DAY)
        val stats = StatsUiState(today = day, range = LocalDateRange(day.minusDays(4), day.minusDays(2)))
        compose.setContent {
            NautileTheme {
                LogScreen(
                    state = LogUiState(mode = mode, today = day, selectedDate = day, viewMode = view, stats = stats),
                    onToggleMode = { mode = LogMode.STATS },
                )
            }
        }
        assertBelowTitle("日志", "2026年11月29日 周日")
        compose.runOnIdle { view = ScheduleViewMode.WEEK }
        assertBelowTitle("日志", "11月23日 – 11月29日")
        compose.onNodeWithTag("log_mode_toggle").performClick()
        assertBelowTitle("日志", "11月25日 – 11月27日")
    }

    @Test
    fun aiHeaderKeepsSettingsAndReflectsConfigurationStreamingAndStop() {
        var state by mutableStateOf(AiUiState(keyMissing = true))
        var settingsClicks = 0
        compose.setContent {
            NautileTheme {
                AiScreen(state, {}, {}, {}, { settingsClicks++ })
            }
        }
        compose.onNodeWithTag("ai_title").assertIsDisplayed()
        assertBelowTitle("AI", "未配置")
        compose.onNodeWithTag("ai_settings_entry").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(1, settingsClicks) }
        compose.runOnIdle { state = AiUiState() }
        assertBelowTitle("AI", "空闲")
        compose.runOnIdle { state = AiUiState(phase = AiPhase.Streaming) }
        assertBelowTitle("AI", "正在运行")
        compose.runOnIdle { state = AiUiState(stopping = true) }
        assertBelowTitle("AI", "正在运行")
        compose.runOnIdle { state = AiUiState(phase = AiPhase.Stopped) }
        assertBelowTitle("AI", "空闲")
    }

    private fun assertBelowTitle(title: String, subtitle: String) {
        val titleBounds = compose.onNodeWithText(title).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val subtitleBounds = compose.onNodeWithText(subtitle).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val height = with(compose.density) { 64.dp.toPx() }
        assertTrue(subtitleBounds.top >= titleBounds.bottom - 1f)
        assertTrue(subtitleBounds.bottom - titleBounds.top <= height + 1f)
    }
}
