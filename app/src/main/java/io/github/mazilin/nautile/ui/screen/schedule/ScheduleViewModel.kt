package io.github.mazilin.nautile.ui.screen.schedule

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.mazilin.nautile.domain.model.LocalDateRange
import io.github.mazilin.nautile.domain.model.ScheduleEvent
import io.github.mazilin.nautile.domain.model.ScheduleId
import io.github.mazilin.nautile.domain.model.ScheduleSource
import io.github.mazilin.nautile.domain.model.ScheduleTag
import io.github.mazilin.nautile.domain.model.ScheduleTagId
import io.github.mazilin.nautile.domain.model.ScheduleViewMode
import io.github.mazilin.nautile.domain.model.TimeRange
import io.github.mazilin.nautile.domain.port.Clock
import io.github.mazilin.nautile.domain.repository.ScheduleRepository
import io.github.mazilin.nautile.domain.rule.ScheduleLayout
import io.github.mazilin.nautile.domain.rule.ScheduleRangeRules
import io.github.mazilin.nautile.domain.rule.ScheduleRules
import io.github.mazilin.nautile.domain.rule.ScheduleTagFilter
import io.github.mazilin.nautile.domain.usecase.ScheduleCommandResult
import io.github.mazilin.nautile.domain.usecase.ScheduleCommands
import io.github.mazilin.nautile.domain.usecase.ScheduleError
import io.github.mazilin.nautile.domain.usecase.ScheduleFieldUpdate
import io.github.mazilin.nautile.ui.designsystem.calendarHeaderSubtitle
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 日程页状态与事件入口（R7-G3；设计 06 §5，架构 §2.3 / §3.3）。
 *
 * - 可见范围、多选标签筛选与日期选择仅驻留内存，默认全选且不持久化；
 * - 区间查询统一读取全部日程，经纯函数 `ScheduleRules.filterByTags` 在内存按多选标签过滤；
 * - 页面级瞬时通知通过 [feedbackEvents] 汇入全局 `NautileSnackbarHost`（DS-07）；
 * - 新建模式允许空标题无障碍退出，详情模式保持编辑即保存与非法字段拦截。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ScheduleViewModel(
    private val repository: ScheduleRepository,
    private val clock: Clock = Clock { Instant.now() },
    private val zoneId: ZoneId = ZoneId.systemDefault(),
    private val commands: ScheduleCommands = ScheduleCommands(repository, clock, zoneId),
) : ViewModel() {

    private val selectedDate = MutableStateFlow(clock.now().atZone(zoneId).toLocalDate())
    private val viewMode = MutableStateFlow(ScheduleViewMode.DAY)
    private val tagFilter = MutableStateFlow(ScheduleTagFilter())

    private val _feedbackEvents = MutableSharedFlow<String>(extraBufferCapacity = 4)

    /** 一次性全局轻量提示事件流（删除成功弹“已删除日程”等，DS-07）。 */
    val feedbackEvents: SharedFlow<String> = _feedbackEvents.asSharedFlow()

    // ---- 新建/详情编辑器：状态与写库解耦，UI 只读状态并发事件 ----
    private val editorState = MutableStateFlow<ScheduleEditorUiState?>(null)
    val editor: StateFlow<ScheduleEditorUiState?> = editorState.asStateFlow()

    /** 最新标签列表与系统“课程表”标签缓存，随仓库实时更新。 */
    private var latestTags: List<ScheduleTag> = emptyList()
    private var courseTagId: ScheduleTagId? = null

    /** 写库串行化：避免快速改期时多次写入乱序，产生非法中间状态。 */
    private val saveMutex = Mutex()

    /** 打开请求代号：关闭/取消后，未完成的异步加载不得再写回编辑器。 */
    private var editorRequest = 0L

    private val tags = repository.observeTags()

    init {
        viewModelScope.launch {
            tags.collect { allTags ->
                latestTags = allTags
                courseTagId = allTags.firstOrNull { it.systemKey == SYSTEM_COURSE_TAG }?.id
                editorState.update { current ->
                    current?.copy(
                        availableTags = allTags,
                        courseTagId = courseTagId,
                    )
                }
            }
        }
    }

    private val visibleRange = combine(selectedDate, viewMode) { date, mode ->
        ScheduleRangeRules.visibleRange(date, mode)
    }

    private val events = visibleRange.flatMapLatest { range ->
        repository.observeInRange(range.toTimeRange())
    }

    /** 每分钟发射当前时刻，仅驱动“今天”的当前时间线；不写库。 */
    private val ticker = flow {
        while (true) {
            emit(clock.now())
            delay(TICK_INTERVAL_MILLIS)
        }
    }

    private data class Base(
        val range: LocalDateRange,
        val events: List<ScheduleEvent>,
        val tags: List<ScheduleTag>,
        val now: Instant,
    )

    private val base = combine(visibleRange, events, tags, ticker) { range, list, allTags, now ->
        Base(range = range, events = list, tags = allTags, now = now)
    }

    val uiState: StateFlow<ScheduleUiState> = combine(
        base,
        selectedDate,
        viewMode,
        tagFilter,
    ) { base, date, mode, filter ->
        val resolvedCourseTagId = base.tags.firstOrNull { it.systemKey == SYSTEM_COURSE_TAG }?.id
        val filteredEvents = ScheduleRules.filterByTags(
            events = base.events,
            filter = filter,
            courseTagId = resolvedCourseTagId,
        )
        val blocks = ScheduleLayout.layoutRange(filteredEvents, base.range, zoneId).map { layout ->
            ScheduleEventBlock(
                event = layout.event,
                dayIndex = layout.dayIndex,
                topFraction = layout.topFraction,
                heightFraction = layout.heightFraction,
                column = layout.column,
                columnCount = layout.columnCount,
            )
        }
        ScheduleUiState(
            today = base.now.atZone(zoneId).toLocalDate(),
            selectedDate = date,
            viewMode = mode,
            visibleRange = base.range,
            rangeTitle = base.range.calendarHeaderSubtitle(),
            tagFilter = filter,
            tags = base.tags,
            events = blocks,
            now = base.now,
            zoneId = zoneId,
            isLoading = false,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
        initialValue = initialState(),
    )

    /** 点击日期条或日期弹窗选日期；只改变选中日，不改变标签筛选与底层数据。 */
    fun onDateSelected(date: LocalDate) {
        selectedDate.value = date
    }

    /** 回到今天并选中今天。 */
    fun onToday() {
        selectedDate.value = clock.now().atZone(zoneId).toLocalDate()
    }

    /** 视图菜单三选一（日 / 三天 / 周）：立即生效，不改变数据。 */
    fun onViewModeSelected(mode: ScheduleViewMode) {
        viewMode.value = mode
    }

    /** 多选标签筛选：切换单个标签勾选态，立即刷新时间轴。 */
    fun onToggleTagFilter(tagId: ScheduleTagId) {
        tagFilter.update { it.toggleTag(tagId) }
    }

    /** 多选标签筛选：切换“无标签”勾选态，立即刷新时间轴。 */
    fun onToggleUntaggedFilter() {
        tagFilter.update { it.toggleUntagged() }
    }

    /** 多选标签筛选：一键全选（恢复默认全显示态）。 */
    fun onSelectAllTagFilters() {
        tagFilter.value = ScheduleTagFilter()
    }

    // ---- 新建 / 详情编辑器 ----

    /** 打开新建面板；默认不标红，只有“创建”落库，取消或退出不生成半成品（R7 #13）。 */
    fun onOpenNew() {
        editorRequest++
        val now = clock.now().atZone(zoneId)
        val date = selectedDate.value
        val startTime = if (date == now.toLocalDate()) {
            now.toLocalTime().withSecond(0).withNano(0)
        } else {
            DEFAULT_START_TIME
        }
        val end = date.atTime(startTime).plusHours(1)
        editorState.value = ScheduleEditorUiState(
            mode = ScheduleEditorMode.CREATE,
            title = "",
            note = "",
            startDate = date,
            startTime = startTime,
            endDate = end.toLocalDate(),
            endTime = end.toLocalTime(),
            source = ScheduleSource.MANUAL,
            tagId = null,
            initialTagId = null,
            availableTags = latestTags,
            courseTagId = courseTagId,
            showTitleError = false,
        )
    }

    /** 打开详情：读取真实日程；读取完成前关闭/取消会作废本次请求。 */
    fun onOpenDetail(id: ScheduleId) {
        editorRequest++
        val request = editorRequest
        viewModelScope.launch {
            val event = repository.get(id) ?: return@launch
            if (request != editorRequest) return@launch
            val resolvedTags = latestTags.ifEmpty { repository.listTags() }
            val resolvedCourseTagId =
                resolvedTags.firstOrNull { it.systemKey == SYSTEM_COURSE_TAG }?.id ?: courseTagId
            editorState.value = event.toEditorState(
                mode = ScheduleEditorMode.EDIT,
                availableTags = resolvedTags,
                courseTagId = resolvedCourseTagId,
            )
        }
    }

    /** 关闭编辑器（取消/创建成功/删除成功）；作废未完成的加载。 */
    fun closeEditor() {
        editorRequest++
        editorState.value = null
    }

    /**
     * 预检是否允许关闭面板（供遮罩点按前置判断，不清空编辑器状态）。
     *
     * - 新建模式：非保存中即允许直接退出；
     * - 详情模式：非法字段时就地标红提示并拦截离开。
     */
    fun canDismissEditor(): Boolean {
        val state = editorState.value ?: return true
        if (state.isSaving) return false
        if (state.mode == ScheduleEditorMode.CREATE) return true
        if (!state.isValid) {
            editorState.value = state.copy(
                showTitleError = true,
                saveError = state.validationMessage,
            )
            return false
        }
        return true
    }

    /**
     * 尝试关闭面板（下拉 / 点遮罩 / 系统返回 / 关闭图标）。
     *
     * - 新建模式：只要未处于保存提交中，一律允许直接丢弃草稿关闭并返回 true（R7 #13）；
     * - 详情模式：字段非法时留在面板内联报错并返回 false；合法则补提交草稿后关闭并返回 true。
     */
    fun dismissEditor(): Boolean {
        val state = editorState.value ?: return true
        if (state.isSaving) return false
        if (state.mode == ScheduleEditorMode.CREATE) {
            editorRequest++
            editorState.value = null
            return true
        }
        if (!state.isValid) {
            editorState.value = state.copy(
                showTitleError = true,
                saveError = state.validationMessage,
            )
            return false
        }
        commitEditorTitle()
        commitEditorNote()
        editorRequest++
        editorState.value = null
        return true
    }

    fun onEditorTitleChanged(value: String) {
        editorState.update { current ->
            current?.copy(
                title = value,
                saveError = null,
                showTitleError = if (current.mode == ScheduleEditorMode.CREATE && value.isNotBlank()) {
                    false
                } else {
                    current.showTitleError
                },
            )
        }
    }

    /**
     * 标题字段结束（失焦 / IME Done）：
     * - 详情模式：编辑即保存；空标题标红不写库；
     * - 新建模式：失焦不标红，仅显式创建提交时校验。
     */
    fun commitEditorTitle() {
        val state = editorState.value ?: return
        if (state.mode != ScheduleEditorMode.EDIT) return
        if (!ScheduleRules.isValidTitle(state.title)) {
            editorState.update { it?.copy(showTitleError = true, saveError = state.titleError) }
            return
        }
        val id = state.scheduleId ?: return
        persist(id, ScheduleFieldUpdate.Title(state.title))
    }

    fun onEditorNoteChanged(value: String) {
        editorState.update { it?.copy(note = value, saveError = null) }
    }

    fun commitEditorNote() {
        val state = editorState.value ?: return
        val id = state.scheduleId ?: return
        if (state.mode == ScheduleEditorMode.EDIT) {
            persist(id, ScheduleFieldUpdate.Note(state.note.ifBlank { null }))
        }
    }

    fun onEditorStartDateSelected(date: LocalDate) = updateDate(ScheduleEditorField.START, date)

    fun onEditorEndDateSelected(date: LocalDate) = updateDate(ScheduleEditorField.END, date)

    fun onEditorTimeConfirmed(field: ScheduleEditorField, time: LocalTime) =
        updateTime(field, time)

    fun onEditorDateTimeApplied(field: ScheduleEditorField, date: LocalDate, time: LocalTime) {
        val state = editorState.value ?: return
        val sameDateTime = when (field) {
            ScheduleEditorField.START -> state.startDate == date && state.startTime == time
            ScheduleEditorField.END -> state.endDate == date && state.endTime == time
        }
        if (sameDateTime) return
        editorState.update {
            when (field) {
                ScheduleEditorField.START -> it?.copy(startDate = date, startTime = time, saveError = null)
                ScheduleEditorField.END -> it?.copy(endDate = date, endTime = time, saveError = null)
            }
        }
        persistRangeIfEditing()
    }

    /**
     * 选择标签（支持“无标签”与全部用户自定义标签；R7 #8）。
     *
     * 严禁在新建模式或未带系统标签的普通日程中选中系统内置标签（如“课程表”）。
     */
    fun onTagSelected(tagId: ScheduleTagId?) {
        val state = editorState.value ?: return
        if (tagId != null) {
            val targetTag = state.availableTags.firstOrNull { it.id == tagId } ?: return
            if (targetTag.systemKey != null) {
                val keepExistingSystemTag =
                    state.mode == ScheduleEditorMode.EDIT && state.initialTagId == tagId
                if (!keepExistingSystemTag) return
            }
        }
        editorState.update { it?.copy(tagId = tagId, saveError = null) }
        val id = state.scheduleId ?: return
        if (state.mode == ScheduleEditorMode.EDIT) {
            persist(id, ScheduleFieldUpdate.Tag(tagId))
        }
    }

    /** 创建：显式点击“创建”或 IME Done 提交时校验空标题与起止时间；成功原位插入并关闭面板。 */
    fun createNew(onCreated: () -> Unit) {
        val state = editorState.value ?: return
        if (state.isSaving) return
        if (state.titleError != null) {
            editorState.update { it?.copy(showTitleError = true, saveError = null) }
            return
        }
        if (state.rangeError != null) {
            editorState.update { it?.copy(saveError = null) }
            return
        }
        val startAt = state.startInstant() ?: return
        val endAt = state.endInstant() ?: return
        viewModelScope.launch {
            editorState.update { it?.copy(isSaving = true, saveError = null) }
            try {
                when (
                    val result = commands.create(
                        title = state.title,
                        note = state.note.ifBlank { null },
                        startAt = startAt,
                        endAt = endAt,
                        tagId = state.tagId,
                        source = ScheduleSource.MANUAL,
                    )
                ) {
                    is ScheduleCommandResult.Success -> {
                        editorRequest++
                        editorState.value = null
                        onCreated()
                    }

                    is ScheduleCommandResult.Invalid -> editorState.update {
                        it?.copy(
                            isSaving = false,
                            showTitleError = it.showTitleError ||
                                result.error == ScheduleError.BLANK_TITLE,
                            saveError = result.error.message(),
                        )
                    }

                    else -> editorState.update {
                        it?.copy(isSaving = false, saveError = "创建失败，请重试")
                    }
                }
            } catch (error: Exception) {
                editorState.update { it?.copy(isSaving = false, saveError = "创建失败，请重试") }
            }
        }
    }

    /** 删除：二次确认后调用；成功关闭面板并发送全局 Snackbar“已删除日程”，失败保留面板报错。 */
    fun deleteSchedule(onDeleted: () -> Unit) {
        val state = editorState.value ?: return
        val id = state.scheduleId ?: return
        viewModelScope.launch {
            editorState.update { it?.copy(isSaving = true, saveError = null) }
            try {
                when (val result = commands.delete(id)) {
                    is ScheduleCommandResult.Deleted -> {
                        editorRequest++
                        editorState.value = null
                        _feedbackEvents.tryEmit("已删除日程")
                        onDeleted()
                    }

                    is ScheduleCommandResult.NotFound -> editorState.update {
                        it?.copy(isSaving = false, saveError = "日程不存在")
                    }

                    else -> editorState.update {
                        it?.copy(isSaving = false, saveError = "删除失败，请重试")
                    }
                }
            } catch (error: Exception) {
                editorState.update { it?.copy(isSaving = false, saveError = "删除失败，请重试") }
            }
        }
    }

    private fun updateDate(field: ScheduleEditorField, date: LocalDate) {
        editorState.update {
            when (field) {
                ScheduleEditorField.START -> it?.copy(startDate = date, saveError = null)
                ScheduleEditorField.END -> it?.copy(endDate = date, saveError = null)
            }
        }
        persistRangeIfEditing()
    }

    private fun updateTime(field: ScheduleEditorField, time: LocalTime?) {
        editorState.update {
            when (field) {
                ScheduleEditorField.START -> it?.copy(startTime = time, saveError = null)
                ScheduleEditorField.END -> it?.copy(endTime = time, saveError = null)
            }
        }
        persistRangeIfEditing()
    }

    /** 详情中改日期/时间：起止同时提交，先校验后写库；无效不写。 */
    private fun persistRangeIfEditing() {
        val state = editorState.value ?: return
        val id = state.scheduleId ?: return
        if (state.mode != ScheduleEditorMode.EDIT) return
        if (!state.isValid) return
        val startAt = state.startInstant() ?: return
        val endAt = state.endInstant() ?: return
        persist(id, ScheduleFieldUpdate.Range(startAt, endAt))
    }

    private fun persist(id: ScheduleId, update: ScheduleFieldUpdate) {
        viewModelScope.launch {
            saveMutex.withLock {
                // 串行写入时用最新草稿覆盖同字段，避免快速连续输入被旧值回写。
                val effective = latestFieldValue(update)
                try {
                    when (val result = commands.updateField(id, effective)) {
                        is ScheduleCommandResult.Success -> editorState.update {
                            it?.copy(isSaving = false, saveError = null)
                        }

                        is ScheduleCommandResult.Invalid -> editorState.update {
                            it?.copy(isSaving = false, saveError = result.error.message())
                        }

                        is ScheduleCommandResult.NotFound -> editorState.update {
                            it?.copy(isSaving = false, saveError = "日程不存在")
                        }

                        else -> editorState.update {
                            it?.copy(isSaving = false, saveError = "保存失败，请重试")
                        }
                    }
                } catch (error: Exception) {
                    editorState.update {
                        it?.copy(isSaving = false, saveError = "保存失败，请重试")
                    }
                }
            }
        }
    }

    /** 同字段取当前草稿的最新合法值；编辑器已关闭时沿用提交时的快照。 */
    private fun latestFieldValue(update: ScheduleFieldUpdate): ScheduleFieldUpdate {
        val latest = editorState.value ?: return update
        return when (update) {
            is ScheduleFieldUpdate.Title -> if (ScheduleRules.isValidTitle(latest.title)) {
                ScheduleFieldUpdate.Title(latest.title)
            } else {
                update
            }

            is ScheduleFieldUpdate.Note -> ScheduleFieldUpdate.Note(latest.note.ifBlank { null })

            is ScheduleFieldUpdate.Range -> {
                val start = latest.startInstant()
                val end = latest.endInstant()
                if (latest.isValid && start != null && end != null) {
                    ScheduleFieldUpdate.Range(start, end)
                } else {
                    update
                }
            }

            is ScheduleFieldUpdate.Tag -> ScheduleFieldUpdate.Tag(latest.tagId)

            is ScheduleFieldUpdate.Start,
            is ScheduleFieldUpdate.End,
            -> update
        }
    }

    private fun ScheduleEditorUiState.startInstant(): Instant? =
        startDateTime?.atZone(zoneId)?.toInstant()

    private fun ScheduleEditorUiState.endInstant(): Instant? =
        endDateTime?.atZone(zoneId)?.toInstant()

    private fun ScheduleEvent.toEditorState(
        mode: ScheduleEditorMode,
        availableTags: List<ScheduleTag>,
        courseTagId: ScheduleTagId?,
    ): ScheduleEditorUiState {
        val start = startAt.atZone(zoneId).toLocalDateTime()
        val end = endAt.atZone(zoneId).toLocalDateTime()
        return ScheduleEditorUiState(
            mode = mode,
            scheduleId = id,
            title = title,
            note = note.orEmpty(),
            startDate = start.toLocalDate(),
            startTime = start.toLocalTime(),
            endDate = end.toLocalDate(),
            endTime = end.toLocalTime(),
            // R7 #11：详情只读展示日程真实来源，编辑其他字段绝不篡改来源。
            source = this.source,
            tagId = tagId,
            initialTagId = tagId,
            availableTags = availableTags,
            courseTagId = courseTagId,
            showTitleError = mode == ScheduleEditorMode.EDIT,
        )
    }

    private fun ScheduleError.message(): String = when (this) {
        ScheduleError.BLANK_TITLE -> "标题不能为空"
        ScheduleError.END_NOT_AFTER_START -> "结束时间必须晚于开始时间"
        ScheduleError.UNSUPPORTED_SOURCE -> "暂不支持该日程来源"
        ScheduleError.TAG_NOT_FOUND -> "标签不可用"
    }

    private fun initialState(): ScheduleUiState {
        val now = clock.now()
        val today = now.atZone(zoneId).toLocalDate()
        val range = ScheduleRangeRules.visibleRange(today, ScheduleViewMode.DAY)
        return ScheduleUiState(
            today = today,
            selectedDate = today,
            viewMode = ScheduleViewMode.DAY,
            visibleRange = range,
            rangeTitle = range.calendarHeaderSubtitle(),
            tagFilter = ScheduleTagFilter(),
            now = now,
            zoneId = zoneId,
            isLoading = true,
        )
    }

    private fun LocalDateRange.toTimeRange(): TimeRange = TimeRange(
        startInclusive = startInclusive.atStartOfDay(zoneId).toInstant(),
        endExclusive = endInclusive.plusDays(1).atStartOfDay(zoneId).toInstant(),
    )

    private companion object {
        const val TICK_INTERVAL_MILLIS = 60_000L
        const val STOP_TIMEOUT_MILLIS = 5_000L
        const val SYSTEM_COURSE_TAG = "COURSE"
        val DEFAULT_START_TIME: LocalTime = LocalTime.of(9, 0)
    }
}

/** 供 UI 显示的视图名称。 */
fun ScheduleViewMode.displayLabel(): String = when (this) {
    ScheduleViewMode.DAY -> "日"
    ScheduleViewMode.THREE_DAY -> "三天"
    ScheduleViewMode.WEEK -> "周"
}
