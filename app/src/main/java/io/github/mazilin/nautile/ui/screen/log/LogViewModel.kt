package io.github.mazilin.nautile.ui.screen.log

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.mazilin.nautile.domain.model.ScheduleViewMode
import io.github.mazilin.nautile.domain.model.StatsPeriod
import io.github.mazilin.nautile.domain.model.TimeCategory
import io.github.mazilin.nautile.domain.model.TimeCategoryId
import io.github.mazilin.nautile.domain.model.TimeLog
import io.github.mazilin.nautile.domain.model.TimeLogId
import io.github.mazilin.nautile.domain.model.TimerMode
import io.github.mazilin.nautile.domain.port.Clock
import io.github.mazilin.nautile.domain.repository.SettingsRepository
import io.github.mazilin.nautile.domain.repository.TimeCategoryRepository
import io.github.mazilin.nautile.domain.repository.TimeLogRepository
import io.github.mazilin.nautile.domain.rule.StatsPeriodRules
import io.github.mazilin.nautile.domain.rule.TimeLogRules
import io.github.mazilin.nautile.domain.rule.TimeStats
import io.github.mazilin.nautile.domain.usecase.TimeLogCommandResult
import io.github.mazilin.nautile.domain.usecase.TimeLogCommands
import io.github.mazilin.nautile.domain.usecase.TimeLogError
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** 日志时间轴、统计周期和操作面板共用同一份持久化记录。 */
@OptIn(ExperimentalCoroutinesApi::class)
class LogViewModel(
    private val logRepository: TimeLogRepository,
    private val categoryRepository: TimeCategoryRepository,
    private val settingsRepository: SettingsRepository,
    private val commands: TimeLogCommands,
    private val clock: Clock = Clock { Instant.now() },
    private val zoneId: ZoneId = ZoneId.systemDefault(),
) : ViewModel() {

    private val feedback = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val feedbackEvents = feedback.asSharedFlow()

    private fun notify(text: String) {
        feedback.tryEmit(text)
    }

    /** 日期、视图及统计范围只保留在页内。 */
    private data class StatsControls(
        val mode: LogMode = LogMode.RECORD,
        val selectedDate: LocalDate? = null,
        val viewMode: ScheduleViewMode = ScheduleViewMode.DAY,
        val scrollToNowKey: Int = 0,
        val period: StatsPeriod,
        val statsAnchorDate: LocalDate,
        val statsDateRefocusKey: Int = 0,
        val panelOpen: Boolean = false,
        val customStart: LocalDate? = null,
        val customEnd: LocalDate? = null,
        val validationError: String? = null,
        val expanded: Set<TimeCategoryId> = emptySet(),
    )

    private val controls = MutableStateFlow(
        currentDate().let { StatsControls(period = StatsPeriod.Day(it), statsAnchorDate = it) },
    )

    private val editorState = MutableStateFlow<LogEditorUiState?>(null)
    val editor: StateFlow<LogEditorUiState?> = editorState.asStateFlow()

    private val detailState = MutableStateFlow<LogDetailUiState?>(null)
    val detail: StateFlow<LogDetailUiState?> = detailState.asStateFlow()

    /** 详情异步加载代号：关闭/切换后旧请求不得回写。 */
    private var detailRequest = 0L

    /** 详情写库串行化：快速连续改字段时按最新草稿写入，避免旧值回写。 */
    private val detailSaveMutex = Mutex()

    private val logs = logRepository.observeAllDescending()
    private val categories = categoryRepository.observeAll()
    private val runningLogs = logRepository.observeRunning()

    /** 计时每秒刷新；空闲时对齐分钟边界，当前时间线无需更高频率。 */
    private val tickerNow: Flow<Instant> = runningLogs.flatMapLatest { running ->
        flow {
            while (true) {
                val now = clock.now()
                emit(now)
                delay(if (running.isNotEmpty()) 1_000L else 60_000L - Math.floorMod(now.toEpochMilli(), 60_000L))
            }
        }
    }

    private data class Base(
        val logs: List<TimeLog>,
        val categories: List<TimeCategory>,
        val running: List<TimeLog>,
        val now: Instant,
    )

    private val base = combine(
        logs,
        categories,
        runningLogs,
        tickerNow,
    ) { logList, categoryList, running, now ->
        Base(logs = logList, categories = categoryList, running = running, now = now)
    }

    val uiState: StateFlow<LogUiState> = combine(base, controls) { base, control ->
        val runningIds = base.running.map { it.id }.toSet()
        val rows = base.logs.map { log ->
            val duration = if (log.isRunning) {
                TimeLogRules.elapsed(log.startAt, base.now)
            } else {
                log.endAt?.let { TimeLogRules.duration(log.startAt, it) } ?: Duration.ZERO
            }
            TimeLogRow(
                log = log,
                categoryPath = categoryPath(base.categories, log.categoryId),
                duration = duration,
                running = log.id in runningIds,
            )
        }
        val running = base.running.map { log ->
            val category = base.categories.firstOrNull { it.id == log.categoryId }
            val parent = category?.parentId?.let { parentId ->
                base.categories.firstOrNull { it.id == parentId }
            }
            RunningTimerUi(
                logId = log.id,
                categoryId = log.categoryId,
                categoryName = category?.name.orEmpty(),
                parentName = parent?.name,
                startedAt = log.startAt,
                elapsed = TimeLogRules.elapsed(log.startAt, base.now),
            )
        }
        val statsToday = base.now.atZone(zoneId).toLocalDate()
        val stats = if (control.mode == LogMode.STATS) {
            buildStats(base, control, statsToday)
        } else {
            // 记录模式不计算统计，避免无谓重算；周期状态保留供下次进入重置。
            StatsUiState(
                today = statsToday,
                period = control.period,
                range = StatsPeriodRules.rangeFor(control.period, statsToday),
                panelOpen = control.panelOpen,
                customStart = control.customStart,
                customEnd = control.customEnd,
                validationError = control.validationError,
                expandedParentIds = control.expanded,
                anchorDate = control.statsAnchorDate,
                dateRefocusKey = control.statsDateRefocusKey,
            )
        }
        LogUiState(
            mode = control.mode,
            today = base.now.atZone(zoneId).toLocalDate(),
            logs = rows,
            categories = base.categories,
            running = running,
            now = base.now,
            zoneId = zoneId,
            isLoading = false,
            stats = stats,
            selectedDate = control.selectedDate ?: statsToday,
            viewMode = control.viewMode,
            scrollToNowKey = control.scrollToNowKey,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
        initialValue = LogUiState(
            today = clock.now().atZone(zoneId).toLocalDate(),
            now = clock.now(),
            zoneId = zoneId,
            isLoading = true,
        ),
    )

    /**
     * 统计计算（架构 §3.4）：日范围走 [TimeStats.computeDay]，
     * 周/月/年/自定义走 [TimeStats.computeRange]；饼图分片含未追踪片。
     */
    private fun buildStats(base: Base, control: StatsControls, today: LocalDate): StatsUiState {
        val range = StatsPeriodRules.rangeFor(control.period, today)
        val day = if (control.period is StatsPeriod.Day) {
            TimeStats.computeDay(base.logs, base.categories, control.period.date, zoneId, base.now)
        } else {
            null
        }
        val rangeStats = if (control.period is StatsPeriod.Day) {
            null
        } else {
            TimeStats.computeRange(base.logs, base.categories, range, zoneId, base.now)
        }
        val parents = rangeStats?.parents ?: day?.parents.orEmpty()
        val denominator = rangeStats?.denominator ?: day?.denominator ?: Duration.ZERO
        val untracked = rangeStats?.untracked ?: day?.untracked ?: Duration.ZERO
        val names = base.categories.associate { it.id to it.name }
        return StatsUiState(
            today = today,
            period = control.period,
            range = range,
            day = day,
            rangeStats = rangeStats,
            slices = TimeStats.chartSlices(parents, names, denominator, untracked),
            panelOpen = control.panelOpen,
            customStart = control.customStart,
            customEnd = control.customEnd,
            validationError = control.validationError,
            expandedParentIds = control.expanded,
            anchorDate = control.statsAnchorDate,
            dateRefocusKey = control.statsDateRefocusKey,
        )
    }

    fun onDateSelected(date: LocalDate) {
        controls.update { it.copy(selectedDate = date) }
    }

    fun onViewModeSelected(mode: ScheduleViewMode) {
        controls.update { it.copy(viewMode = mode) }
    }

    fun onGoToToday() {
        controls.update { it.copy(selectedDate = currentDate(), scrollToNowKey = it.scrollToNowKey + 1) }
    }

    fun onToggleMode() {
        controls.update {
            it.resetStats(if (it.mode == LogMode.RECORD) LogMode.STATS else LogMode.RECORD)
        }
    }

    fun onLeaveScreen() {
        controls.update { it.resetStats(LogMode.RECORD) }
    }

    private fun StatsControls.resetStats(mode: LogMode): StatsControls {
        val today = currentDate()
        return withStatsPeriod(StatsPeriod.Day(today), today).copy(
            mode = mode,
            statsDateRefocusKey = statsDateRefocusKey + 1,
        )
    }

    fun onSelectDayPeriod() = selectPeriod { StatsPeriod.Day(it) }

    fun onSelectWeekPeriod() = selectPeriod { StatsPeriod.Week(it) }

    fun onSelectMonthPeriod() = selectPeriod { StatsPeriod.Month(YearMonth.from(it)) }

    fun onSelectYearPeriod() = selectPeriod { StatsPeriod.Year(it.year) }

    private fun selectPeriod(periodForAnchor: (LocalDate) -> StatsPeriod) {
        controls.update { it.withStatsPeriod(periodForAnchor(it.statsAnchorDate)) }
    }

    private fun StatsControls.withStatsPeriod(period: StatsPeriod, anchor: LocalDate = statsAnchorDate) = copy(
        period = period,
        statsAnchorDate = anchor,
        panelOpen = false,
        customStart = null,
        customEnd = null,
        validationError = null,
        expanded = emptySet(),
    )

    /** 选日后保留当前周期，自定义范围则回到单日。 */
    private fun StatsControls.moveStatsAnchor(anchor: LocalDate): StatsControls {
        val anchoredPeriod = when (period) {
            is StatsPeriod.Day, is StatsPeriod.Custom -> StatsPeriod.Day(anchor)
            is StatsPeriod.Week -> StatsPeriod.Week(anchor)
            is StatsPeriod.Month -> StatsPeriod.Month(YearMonth.from(anchor))
            is StatsPeriod.Year -> StatsPeriod.Year(anchor.year)
        }
        return withStatsPeriod(anchoredPeriod, anchor)
    }

    fun onStatsDateSelected(date: LocalDate) {
        val selected = minOf(date, currentDate())
        controls.update { it.moveStatsAnchor(selected) }
    }

    fun onStatsGoToToday() {
        val today = currentDate()
        controls.update {
            it.moveStatsAnchor(today).copy(statsDateRefocusKey = it.statsDateRefocusKey + 1)
        }
    }

    fun onStepStatsPeriod(direction: Int) {
        val today = currentDate()
        controls.update {
            val anchor = StatsPeriodRules.stepAnchor(it.period, it.statsAnchorDate, today, direction) ?: return@update it
            it.moveStatsAnchor(anchor)
        }
    }

    /** 自定义范围从现有范围或当前锚点开始编辑。 */
    fun onOpenPeriodPanel() {
        controls.update {
            val custom = it.period as? StatsPeriod.Custom
            it.copy(
                panelOpen = true,
                customStart = custom?.start ?: it.statsAnchorDate,
                customEnd = custom?.end ?: it.statsAnchorDate,
                validationError = null,
            )
        }
    }

    fun onDismissPeriodPanel() {
        controls.update { it.copy(panelOpen = false, validationError = null) }
    }

    fun onCustomStartChanged(date: LocalDate) {
        controls.update {
            it.copy(
                customStart = date,
                validationError = StatsPeriodRules.validateCustom(date, it.customEnd, currentDate()),
            )
        }
    }

    fun onCustomEndChanged(date: LocalDate) {
        controls.update {
            it.copy(
                customEnd = date,
                validationError = StatsPeriodRules.validateCustom(it.customStart, date, currentDate()),
            )
        }
    }

    /** 确定自定义范围：非法保持面板并内联提示，合法立即刷新统计（AC-L-11）。 */
    fun onConfirmCustomRange() {
        val today = currentDate()
        controls.update {
            val start = it.customStart
            val end = it.customEnd
            val error = StatsPeriodRules.validateCustom(start, end, today)
            if (error != null || start == null || end == null) {
                it.copy(validationError = error)
            } else {
                it.withStatsPeriod(StatsPeriod.Custom(start, end), end)
            }
        }
    }

    fun onStatsParentToggled(parentId: TimeCategoryId) {
        controls.update {
            val expanded = if (parentId in it.expanded) {
                it.expanded - parentId
            } else {
                it.expanded + parentId
            }
            it.copy(expanded = expanded)
        }
    }

    private fun currentDate(): LocalDate = clock.now().atZone(zoneId).toLocalDate()

    // ---- 计时（AC-T-21/22） ----

    fun onToggleTimerSelection(categoryId: TimeCategoryId) {
        editorState.update { draft ->
            if (draft == null || draft.isSaving) return@update draft
            val next = if (categoryId in draft.timerSelection) {
                draft.timerSelection - categoryId
            } else {
                draft.timerSelection + categoryId
            }
            draft.copy(timerSelection = next, timerError = null)
        }
    }

    fun confirmTimerSelection(onStarted: () -> Unit) {
        val draft = editorState.value ?: return
        if (draft.isSaving || draft.timerSelection.isEmpty()) return
        editorState.value = draft.copy(isSaving = true, timerError = null)
        viewModelScope.launch {
            val problem = try {
                val results = commands.startTimers(draft.timerSelection, readTimerMode())
                results.filterIsInstance<TimeLogCommandResult.Invalid>().firstOrNull()?.error?.message()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                "开始失败，请重试"
            }
            editorState.update { it?.copy(isSaving = false, timerError = problem) }
            if (problem == null) onStarted()
        }
    }

    fun onStartTimer(categoryId: TimeCategoryId, onStarted: () -> Unit = {}) {
        val draft = editorState.value
        if (draft?.isSaving == true) return
        if (draft != null) editorState.value = draft.copy(isSaving = true, timerError = null)
        viewModelScope.launch {
            val result = try {
                commands.startTimer(categoryId, readTimerMode())
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                null
            }
            val problem = when (result) {
                is TimeLogCommandResult.Success, is TimeLogCommandResult.AlreadyRunning -> null
                is TimeLogCommandResult.Invalid -> result.error.message()
                else -> "开始失败，请重试"
            }
            if (draft != null) {
                editorState.update { it?.copy(isSaving = false, timerError = problem) }
            } else if (problem != null) {
                notify(problem)
            }
            if (problem == null) {
                onStarted()
                if (result is TimeLogCommandResult.AlreadyRunning) notify("该分类已在计时")
            }
        }
    }

    fun onRunningTimerTap(categoryId: TimeCategoryId) {
        viewModelScope.launch { stopTimer(categoryId) }
    }

    private suspend fun stopTimer(categoryId: TimeCategoryId) {
        try {
            when (val result = commands.stopTimer(categoryId)) {
                is TimeLogCommandResult.Success -> {
                    val duration = result.log.endAt?.let {
                        TimeLogRules.duration(result.log.startAt, it)
                    } ?: Duration.ZERO
                    notify("已结束并保存：${categoryName(categoryId)}，${formatDurationText(duration)}")
                }

                TimeLogCommandResult.NotRunning -> notify("该分类未在计时")
                else -> notify("结束失败，请重试")
            }
        } catch (error: Exception) {
            notify("结束失败，请重试")
        }
    }

    private suspend fun readTimerMode(): TimerMode = try {
        settingsRepository.settings.first().timerMode
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        // 设置读取失败回落默认并行；计时模式不是业务事实（架构 §4.2）。
        TimerMode.PARALLEL
    }

    private fun categoryName(categoryId: TimeCategoryId): String {
        val state = uiState.value
        return state.categories.firstOrNull { it.id == categoryId }?.name ?: ""
    }

    // ---- 补录/新建（AC-L-02） ----

    fun onOpenAction() {
        val now = clock.now().atZone(zoneId)
        val today = now.toLocalDate()
        val selectedDate = (controls.value.selectedDate ?: today).coerceAtMost(today)
        val endOfCurrentMinute = now.toLocalTime().withSecond(0).withNano(0)
        editorState.value = when {
            selectedDate < today -> LogEditorUiState(
                startDate = selectedDate,
                startTime = LocalTime.of(9, 0),
                endTime = LocalTime.of(10, 0),
            )
            endOfCurrentMinute == LocalTime.MIDNIGHT -> LogEditorUiState(
                startDate = today.minusDays(1),
                startTime = LocalTime.of(23, 0),
                endTime = LocalTime.of(23, 59),
            )
            else -> LogEditorUiState(
                startDate = today,
                startTime = now.withSecond(0).withNano(0).minusHours(1)
                    .takeIf { it.toLocalDate() == today }?.toLocalTime() ?: LocalTime.MIDNIGHT,
                endTime = endOfCurrentMinute,
            )
        }
    }

    fun closeEditor() {
        editorState.value = null
    }

    fun canDismissEditor(): Boolean = editorState.value?.isSaving != true

    fun dismissEditor(): Boolean {
        if (!canDismissEditor()) return false
        closeEditor()
        return true
    }

    fun onEditorCategorySelected(categoryId: TimeCategoryId) {
        editorState.update { it?.copy(categoryId = categoryId, saveError = null) }
    }

    fun onEditorDateSelected(isStart: Boolean, date: LocalDate) {
        editorState.update {
            if (isStart) it?.copy(startDate = date, saveError = null)
            else it?.copy(endDate = date, saveError = null)
        }
    }

    fun onEditorTimeConfirmed(isStart: Boolean, time: LocalTime) {
        editorState.update {
            if (isStart) it?.copy(startTime = time, saveError = null)
            else it?.copy(endTime = time, saveError = null)
        }
    }

    fun onEditorDateTimeApplied(isStart: Boolean, date: LocalDate, time: LocalTime) {
        editorState.update {
            if (isStart) it?.copy(startDate = date, startTime = time, saveError = null)
            else it?.copy(endDate = date, endTime = time, saveError = null)
        }
    }

    fun createManual(onCreated: () -> Unit) {
        val state = editorState.value ?: return
        if (state.isSaving) return
        val error = state.timeError(clock.now(), zoneId) ?: state.categoryError
        if (error != null) {
            editorState.update { it?.copy(saveError = error) }
            return
        }
        val categoryId = state.categoryId ?: return
        val startAt = state.startInstant(zoneId) ?: return
        val endAt = state.endInstant(zoneId) ?: return
        editorState.value = state.copy(isSaving = true, saveError = null)
        viewModelScope.launch {
            try {
                when (val result = commands.createManual(categoryId, startAt, endAt)) {
                    is TimeLogCommandResult.Success -> {
                        editorState.value = null
                        onCreated()
                        notify("已补录记录")
                    }

                    is TimeLogCommandResult.Invalid -> editorState.update {
                        it?.copy(isSaving = false, saveError = result.error.message())
                    }

                    else -> editorState.update {
                        it?.copy(isSaving = false, saveError = "保存失败，请重试")
                    }
                }
            } catch (error: Exception) {
                editorState.update { it?.copy(isSaving = false, saveError = "保存失败，请重试") }
            }
        }
    }

    // ---- 详情（编辑即保存） ----

    fun onOpenLog(id: TimeLogId, onUnavailable: () -> Unit = {}) {
        detailRequest++
        val request = detailRequest
        viewModelScope.launch {
            try {
                val log = logRepository.get(id)
                if (request != detailRequest) return@launch
                if (log == null) {
                    onUnavailable()
                    notify("记录不存在")
                    return@launch
                }
                detailState.value = log.toDetailState()
            } catch (error: Exception) {
                if (request == detailRequest) {
                    onUnavailable()
                    notify("读取记录失败，请重试")
                }
            }
        }
    }

    fun closeDetail() {
        detailRequest++
        detailState.value = null
    }

    fun canDismissDetail(): Boolean {
        val state = detailState.value ?: return true
        return !state.isSaving && state.timeError(clock.now(), zoneId) == null
    }

    fun dismissDetail(): Boolean {
        if (!canDismissDetail()) return false
        closeDetail()
        return true
    }

    fun onDetailCategorySelected(categoryId: TimeCategoryId) {
        editDetail { it.copy(categoryId = categoryId) }
    }

    fun onDetailDateSelected(isStart: Boolean, date: LocalDate) {
        editDetail { if (isStart) it.copy(startDate = date) else it.copy(endDate = date) }
    }

    fun onDetailTimeConfirmed(isStart: Boolean, time: LocalTime) {
        editDetail { if (isStart) it.copy(startTime = time) else it.copy(endTime = time) }
    }

    fun onDetailDateTimeApplied(isStart: Boolean, date: LocalDate, time: LocalTime) {
        val state = detailState.value ?: return
        val sameDateTime = if (isStart) {
            state.startDate == date && state.startTime == time
        } else {
            state.endDate == date && state.endTime == time
        }
        if (sameDateTime) return
        editDetail {
            if (isStart) it.copy(startDate = date, startTime = time)
            else it.copy(endDate = date, endTime = time)
        }
    }

    private fun editDetail(change: (LogDetailUiState) -> LogDetailUiState) {
        val state = detailState.value ?: return
        if (state.isSaving) return
        if (state.running) {
            onDetailEditBlocked()
            return
        }
        detailState.value = change(state).copy(saveError = null)
        persistDetail()
    }

    fun onDetailEditBlocked() {
        val state = detailState.value ?: return
        if (state.running) detailState.value = state.copy(saveError = RUNNING_HINT)
    }

    fun deleteLog(onDeleted: () -> Unit) {
        val state = detailState.value ?: return
        if (state.running) {
            detailState.value = state.copy(saveError = RUNNING_HINT)
            return
        }
        if (state.isSaving || state.timeError(clock.now(), zoneId) != null) return
        detailState.value = state.copy(isSaving = true, saveError = null)
        viewModelScope.launch {
            try {
                when (val result = commands.delete(state.logId)) {
                    is TimeLogCommandResult.Deleted -> {
                        detailRequest++
                        detailState.value = null
                        onDeleted()
                        notify("已删除记录")
                    }

                    is TimeLogCommandResult.NotFound -> detailState.update {
                        it?.copy(isSaving = false, saveError = "记录不存在")
                    }

                    else -> detailState.update {
                        it?.copy(isSaving = false, saveError = "删除失败，请重试")
                    }
                }
            } catch (error: Exception) {
                detailState.update { it?.copy(isSaving = false, saveError = "删除失败，请重试") }
            }
        }
    }

    /** 字段编辑结束即校验并保存；无效只提示，不写库（AC-D-06 记录分支）。 */
    private fun persistDetail() {
        val snapshot = detailState.value ?: return
        if (snapshot.running) return
        if (snapshot.timeError(clock.now(), zoneId) != null) return
        viewModelScope.launch {
            detailSaveMutex.withLock {
                // 串行化后重新读取最新草稿，快速连续编辑以最后一次为准。
                val state = detailState.value ?: return@withLock
                if (state.running || state.timeError(clock.now(), zoneId) != null) return@withLock
                if (state.isSaving) return@withLock
                val startAt = state.startInstant(zoneId) ?: return@withLock
                val endAt = state.endInstant(zoneId) ?: return@withLock
                detailState.update { it?.copy(isSaving = true, saveError = null) }
                try {
                    when (
                        val result = commands.update(
                            id = state.logId,
                            categoryId = state.categoryId,
                            startAt = startAt,
                            endAt = endAt,
                        )
                    ) {
                        is TimeLogCommandResult.Success -> detailState.update {
                            it?.copy(isSaving = false, saveError = null)
                        }

                        is TimeLogCommandResult.Invalid -> detailState.update {
                            it?.copy(isSaving = false, saveError = result.error.message())
                        }

                        is TimeLogCommandResult.NotFound -> detailState.update {
                            it?.copy(isSaving = false, saveError = "记录不存在")
                        }

                        else -> detailState.update {
                            it?.copy(isSaving = false, saveError = "保存失败，请重试")
                        }
                    }
                } catch (error: Exception) {
                    detailState.update { it?.copy(isSaving = false, saveError = "保存失败，请重试") }
                }
            }
        }
    }

    private fun TimeLog.toDetailState(): LogDetailUiState {
        val start = startAt.atZone(zoneId).toLocalDateTime()
        val end = endAt?.atZone(zoneId)?.toLocalDateTime()
        return LogDetailUiState(
            logId = id,
            categoryId = categoryId,
            startDate = start.toLocalDate(),
            startTime = start.toLocalTime(),
            endDate = end?.toLocalDate() ?: start.toLocalDate(),
            endTime = end?.toLocalTime(),
            running = isRunning,
        )
    }

    private fun TimeLogError.message(): String = when (this) {
        TimeLogError.CATEGORY_NOT_FOUND -> "分类不存在"
        TimeLogError.END_NOT_AFTER_START -> "结束时间必须晚于开始时间"
        TimeLogError.FUTURE_TIME_FORBIDDEN -> "不能补录未来时间"
        TimeLogError.UNSUPPORTED_MODE -> "单活动模式尚未开放"
        TimeLogError.RUNNING_LOG -> RUNNING_HINT
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
        const val RUNNING_HINT = "请先结束计时再编辑"
    }
}
