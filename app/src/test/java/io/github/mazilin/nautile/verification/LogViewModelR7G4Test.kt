package io.github.mazilin.nautile.verification

import androidx.lifecycle.viewModelScope
import io.github.mazilin.nautile.domain.model.ScheduleViewMode
import io.github.mazilin.nautile.domain.model.TimeCategory
import io.github.mazilin.nautile.domain.model.TimeCategoryId
import io.github.mazilin.nautile.domain.model.TimeLog
import io.github.mazilin.nautile.domain.model.TimeLogId
import io.github.mazilin.nautile.domain.model.StatsPeriod
import io.github.mazilin.nautile.domain.usecase.TimeLogCommands
import io.github.mazilin.nautile.testing.FakeClock
import io.github.mazilin.nautile.testing.FakeSettingsRepository
import io.github.mazilin.nautile.testing.InMemoryTimeCategoryRepository
import io.github.mazilin.nautile.testing.InMemoryTimeLogRepository
import io.github.mazilin.nautile.ui.screen.log.LogMode
import io.github.mazilin.nautile.ui.screen.log.LogViewModel
import io.github.mazilin.nautile.ui.screen.log.timelineItems
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LogViewModelR7G4Test {
    private val dispatcher = UnconfinedTestDispatcher()
    private val zone = ZoneId.of("Asia/Shanghai")
    private val today = LocalDate.of(2026, 11, 25)
    private val now = at(today, 10)
    private val clock = FakeClock(now)
    private val logs = InMemoryTimeLogRepository()
    private val categories = InMemoryTimeCategoryRepository(logs)
    private lateinit var vm: LogViewModel

    private fun at(date: LocalDate, hour: Int, minute: Int = 0) =
        date.atTime(hour, minute).atZone(zone).toInstant()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        vm = LogViewModel(logs, categories, FakeSettingsRepository(), TimeLogCommands(logs, categories, clock), clock, zone)
    }

    @After
    fun tearDown() {
        vm.viewModelScope.cancel()
        Dispatchers.resetMain()
    }

    private suspend fun category(name: String): TimeCategoryId = categories.insert(
        TimeCategory(TimeCategoryId(0), name, null, 0, now, now),
    )

    @Test
    fun AC_T_20_threeViewsClipMidnightAndSeparateOverlappingLogs() = runTest(dispatcher) {
        val study = category("学习")
        val work = category("工作")
        val start = at(today.minusDays(1), 23, 30)
        val crossing = logs.insert(TimeLog(TimeLogId(0), study, start, at(today, 1), start, start, colorIndex = 1))
        val overlap = logs.insert(TimeLog(TimeLogId(0), work, at(today, 0, 30), at(today, 2), now, now, colorIndex = 2))
        vm.onDateSelected(today)
        val day = vm.uiState.first { !it.isLoading && it.logs.size == 2 }
        assertEquals(1, day.visibleRange.dayCount)
        val dayItems = day.timelineItems().associateBy { it.item }
        assertEquals(0 to 60, dayItems.getValue(crossing).let { it.startMinute to it.endMinute })
        assertEquals(30 to 120, dayItems.getValue(overlap).let { it.startMinute to it.endMinute })
        assertEquals(setOf(0, 1), dayItems.values.map { it.column }.toSet())
        assertTrue(dayItems.values.all { it.dayIndex == 0 && it.totalColumns == 2 })
        assertEquals(setOf(1, 2), dayItems.values.map { it.colorIndex }.toSet())

        vm.onDateSelected(today.minusDays(1))
        vm.onViewModeSelected(ScheduleViewMode.THREE_DAY)
        val threeDays = vm.uiState.first { it.viewMode == ScheduleViewMode.THREE_DAY }
        assertEquals(3, threeDays.visibleRange.dayCount)
        val fragments = threeDays.timelineItems().filter { it.item == crossing }.sortedBy { it.dayIndex }
        assertEquals(listOf(0, 1), fragments.map { it.dayIndex })
        assertEquals(listOf(1410 to 1440, 0 to 60), fragments.map { it.startMinute to it.endMinute })
        assertEquals(1, fragments.first().totalColumns)
        assertEquals(2, fragments.last().totalColumns)

        vm.onViewModeSelected(ScheduleViewMode.WEEK)
        val week = vm.uiState.first { it.viewMode == ScheduleViewMode.WEEK }
        assertEquals(7, week.visibleRange.dayCount)
        assertEquals(today.minusDays(2), week.visibleRange.startInclusive)
        assertEquals(listOf(1, 2), week.timelineItems().filter { it.item == crossing }.map { it.dayIndex }.sorted())
        assertEquals("跨天切段只影响渲染", 2, logs.snapshot.size)
    }

    @Test
    fun BR_62_directToggleDiscardsPreviousStatsPeriod() = runTest(dispatcher) {
        assertEquals(LogMode.RECORD, vm.uiState.first { !it.isLoading }.mode)
        vm.onToggleMode()
        assertEquals(StatsPeriod.Day(today), vm.uiState.first { it.mode == LogMode.STATS }.stats.period)
        vm.onSelectMonthPeriod()
        vm.uiState.first { it.stats.period is StatsPeriod.Month }
        vm.onToggleMode()
        assertEquals(StatsPeriod.Day(today), vm.uiState.first { it.mode == LogMode.RECORD }.stats.period)
        vm.onToggleMode()
        assertEquals(StatsPeriod.Day(today), vm.uiState.first { it.mode == LogMode.STATS }.stats.period)
    }

    @Test
    fun AC_L_02_defaultsArePastAndMissingCategoryDraftCanDismiss() = runTest(dispatcher) {
        vm.onOpenAction()
        val draft = requireNotNull(vm.editor.value)
        assertEquals(at(today, 9), draft.startInstant(zone))
        assertEquals(now, draft.endInstant(zone))
        assertNull(draft.categoryId)
        assertTrue(vm.dismissEditor())
        assertNull(vm.editor.value)
        assertTrue(logs.snapshot.isEmpty())

        vm.onDateSelected(today.minusDays(1))
        vm.onOpenAction()
        val historical = requireNotNull(vm.editor.value)
        assertEquals(at(today.minusDays(1), 9), historical.startInstant(zone))
        assertEquals(at(today.minusDays(1), 10), historical.endInstant(zone))
        vm.dismissEditor()
        vm.onDateSelected(today.plusDays(1))
        vm.onOpenAction()
        val futureSelection = requireNotNull(vm.editor.value)
        assertEquals(today, futureSelection.startDate)
        assertEquals(now, futureSelection.endInstant(zone))
    }

    @Test
    fun AC_L_02_futureStartOrEndRejectsSaveAndDoesNotTrapDraft() = runTest(dispatcher) {
        val study = category("学习")
        for (isStart in listOf(false, true)) {
            vm.onOpenAction()
            vm.onEditorCategorySelected(study)
            vm.onEditorTimeConfirmed(isStart, LocalTime.of(11, 0))
            assertEquals("不能补录未来时间", vm.editor.value?.timeError(now, zone))
            vm.createManual { fail("未来草稿不得触发成功回调") }
            runCurrent()
            assertEquals("不能补录未来时间", vm.editor.value?.saveError)
            assertTrue(logs.snapshot.isEmpty())
            assertTrue(vm.dismissEditor())
            assertNull(vm.editor.value)
        }
    }

    @Test
    fun BR_63_and_BR_64_startIsSilentDuplicateKeepsIdentityAndStopEmitsFeedback() = runTest(dispatcher) {
        val study = category("学习")
        val work = category("工作")
        val events = mutableListOf<String>()
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { vm.feedbackEvents.collect { events += it } }
        var starts = 0
        vm.onStartTimer(study) { starts++ }
        vm.onStartTimer(work) { starts++ }
        val running = vm.uiState.first { it.running.size == 2 }
        runCurrent()
        assertEquals(2, starts)
        assertTrue(events.isEmpty())
        val original = running.running.single { it.categoryId == study }
        val savedColors = logs.snapshot.map { it.colorIndex }
        assertTrue(savedColors.all { it != null })
        assertEquals(2, savedColors.toSet().size)
        clock.advanceSeconds(120)

        vm.onStartTimer(study) {}
        runCurrent()
        assertEquals(listOf("该分类已在计时"), events)
        assertEquals(2, logs.snapshot.size)
        assertEquals(original.startedAt, logs.snapshot.single { it.id == original.logId }.startAt)
        vm.onRunningTimerTap(study)
        vm.uiState.first { it.running.map { timer -> timer.categoryId } == listOf(work) }
        runCurrent()
        assertTrue(events.last().startsWith("已结束并保存：学习，"))
        assertEquals(2, events.size)
        assertEquals(clock.now(), logs.snapshot.single { it.id == original.logId }.endAt)
        assertNull(logs.snapshot.single { it.categoryId == work }.endAt)
    }
}
