package io.github.mazilin.nautile.ui.screen.log

import io.github.mazilin.nautile.domain.model.ChartSlice
import io.github.mazilin.nautile.domain.model.DayTimeStats
import io.github.mazilin.nautile.domain.model.LocalDateRange
import io.github.mazilin.nautile.domain.model.ParentAggregate
import io.github.mazilin.nautile.domain.model.RangeTimeStats
import io.github.mazilin.nautile.domain.model.ScheduleViewMode
import io.github.mazilin.nautile.domain.model.StatsPeriod
import io.github.mazilin.nautile.domain.model.TimeCategory
import io.github.mazilin.nautile.domain.model.TimeCategoryId
import io.github.mazilin.nautile.domain.model.TimeLog
import io.github.mazilin.nautile.domain.model.TimeLogId
import io.github.mazilin.nautile.domain.rule.ScheduleRangeRules
import io.github.mazilin.nautile.domain.rule.StatsPeriodRules
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** 日志页模式；记录为默认，统计经顶栏直接进入（AC-T-20/FR-T-21）。 */
enum class LogMode { RECORD, STATS }

/**
 * 统计页状态（架构 §5.2；05 §2.5/§3.5）。
 *
 * 日/周/月/年/自定义全部显示饼图；多日分母 = 24h × 范围天数 + 重复计时，
 * 未追踪 = 24h × 范围天数 − 去重覆盖；范围天数对当前周/月/年只算到含今天的日数
 * （用户 2026-11-28 定），[slices] 为父级分类 + 未追踪片。
 * 周期不持久化，切回记录或离开日志后重置今日（AC-T-25）。
 */
data class StatsUiState(
    val today: LocalDate = LocalDate.now(),
    val period: StatsPeriod = StatsPeriod.Day(today),
    val range: LocalDateRange = StatsPeriodRules.rangeFor(period, today),
    val day: DayTimeStats? = null,
    val rangeStats: RangeTimeStats? = null,
    val slices: List<ChartSlice> = emptyList(),
    val panelOpen: Boolean = false,
    val customStart: LocalDate? = null,
    val customEnd: LocalDate? = null,
    val validationError: String? = null,
    val expandedParentIds: Set<TimeCategoryId> = emptySet(),
    val anchorDate: LocalDate = range.endInclusive,
    val dateRefocusKey: Int = 0,
) {

    val canStepForward: Boolean get() = StatsPeriodRules.stepAnchor(period, anchorDate, today, 1) != null

    val isMultiDay: Boolean get() = period !is StatsPeriod.Day

    val parents: List<ParentAggregate>
        get() = rangeStats?.parents ?: day?.parents.orEmpty()

    /** 分母：单日 24h + 重复计时；多日 24h × 天数 + 重复计时。 */
    val denominator: Duration
        get() = rangeStats?.denominator ?: day?.denominator ?: Duration.ZERO

    val untracked: Duration
        get() = rangeStats?.untracked ?: day?.untracked ?: Duration.ZERO

    val totalAccumulated: Duration
        get() = rangeStats?.totalAccumulated ?: day?.totalAccumulated ?: Duration.ZERO

    val duplicateDuration: Duration
        get() = rangeStats?.duplicateDuration ?: day?.duplicateDuration ?: Duration.ZERO

    /** 范围内没有任何记录（未追踪片仍按口径显示）。 */
    val hasRecords: Boolean get() = parents.isNotEmpty()

    val rangeTitle: String get() = StatsPeriodRules.title(period, range)
}

/** 运行中计时（架构 §5.2）：[elapsed] 由 `max(0, now - startAt)` 计算。 */
data class RunningTimerUi(
    val logId: TimeLogId,
    val categoryId: TimeCategoryId,
    val categoryName: String,
    val parentName: String?,
    val startedAt: Instant,
    val elapsed: Duration,
)

/** 记录行（架构 §5.2）：分类路径、时长与运行中标记由状态层算好。 */
data class TimeLogRow(
    val log: TimeLog,
    val categoryPath: String,
    val duration: Duration,
    val running: Boolean,
)

/**
 * 日志页状态（架构 §5.2；05 §2.4/§2.5、§3.3/§3.5）。
 *
 * 记录模式数据与统计状态同源：都来自同一份日志与分类快照；
 * 模式由顶栏直接切换，统计周期不持久化。
 */
data class LogUiState(
    val mode: LogMode = LogMode.RECORD,
    val today: LocalDate = LocalDate.now(),
    val logs: List<TimeLogRow> = emptyList(),
    val categories: List<TimeCategory> = emptyList(),
    val running: List<RunningTimerUi> = emptyList(),
    /** 当前时刻：有运行中时每秒更新；无运行中每分钟更新（架构 §7.3）。 */
    val now: Instant = Instant.now(),
    val zoneId: ZoneId = ZoneId.systemDefault(),
    val isLoading: Boolean = false,
    /** 统计页状态；记录模式下也保留，切回统计时由 ViewModel 重置为今日。 */
    val stats: StatsUiState = StatsUiState(),
    val selectedDate: LocalDate = today,
    val viewMode: ScheduleViewMode = ScheduleViewMode.DAY,
    val scrollToNowKey: Int = 0,
) {

    val visibleRange: LocalDateRange get() = ScheduleRangeRules.visibleRange(selectedDate, viewMode)

    val isEmpty: Boolean get() = logs.isEmpty() && running.isEmpty()

    fun categoryPath(categoryId: TimeCategoryId?): String = categoryPath(categories, categoryId)

    fun categoryName(categoryId: TimeCategoryId?): String =
        categoryId?.let { id -> categories.firstOrNull { it.id == id }?.name } ?: ""
}

/**
 * 日志补录/新建草稿（05 §3.3.1 A）。
 *
 * 分类和两端的日期时间用于显式保存。放弃未保存的草稿不要求表单有效。
 */
data class LogEditorUiState(
    val categoryId: TimeCategoryId? = null,
    val startDate: LocalDate,
    val endDate: LocalDate = startDate,
    val startTime: LocalTime?,
    val endTime: LocalTime?,
    val isSaving: Boolean = false,
    val saveError: String? = null,
    val timerError: String? = null,
    val timerSelection: Set<TimeCategoryId> = emptySet(),
) {

    val categoryError: String? get() = if (categoryId == null) "请选择分类" else null

    fun startInstant(zoneId: ZoneId): Instant? =
        startTime?.let { startDate.atTime(it).atZone(zoneId).toInstant() }

    fun endInstant(zoneId: ZoneId): Instant? =
        endTime?.let { endDate.atTime(it).atZone(zoneId).toInstant() }

    val rangeError: String?
        get() {
            val start = startTime ?: return "请设置开始时间"
            val end = endTime ?: return "请设置结束时间"
            val startDateTime = startDate.atTime(start)
            val endDateTime = endDate.atTime(end)
            return if (endDateTime.isAfter(startDateTime)) null else "结束时间必须晚于开始时间"
        }

    val validationMessage: String? get() = categoryError ?: rangeError

    val isValid: Boolean get() = validationMessage == null

    val canDismiss: Boolean get() = !isSaving

    fun timeError(now: Instant, zoneId: ZoneId): String? =
        logTimeError(startInstant(zoneId), endInstant(zoneId), now)
}

/**
 * 日志详情草稿（05 §3.3.1 C）：字段直接编辑、编辑即保存；无效阻止离开。
 *
 * [running] 为 true 时字段只提示“请先结束计时再编辑”，不静默结束。
 */
data class LogDetailUiState(
    val logId: TimeLogId,
    val categoryId: TimeCategoryId,
    val startDate: LocalDate,
    val startTime: LocalTime?,
    val endDate: LocalDate,
    val endTime: LocalTime?,
    val running: Boolean,
    val isSaving: Boolean = false,
    val saveError: String? = null,
) {

    fun startInstant(zoneId: ZoneId): Instant? =
        startTime?.let { startDate.atTime(it).atZone(zoneId).toInstant() }

    fun endInstant(zoneId: ZoneId): Instant? =
        endTime?.let { endDate.atTime(it).atZone(zoneId).toInstant() }

    val rangeError: String?
        get() {
            if (running) return null
            val start = startTime ?: return "请设置开始时间"
            val end = endTime ?: return "请设置结束时间"
            val startDateTime = startDate.atTime(start)
            val endDateTime = endDate.atTime(end)
            return if (endDateTime.isAfter(startDateTime)) null else "结束时间必须晚于开始时间"
        }

    val isValid: Boolean get() = running || rangeError == null

    /** 运行中可关闭查看；编辑中必须字段有效才可离开。 */
    val canDismiss: Boolean get() = !isSaving && isValid

    fun timeError(now: Instant, zoneId: ZoneId): String? =
        if (running) null else logTimeError(startInstant(zoneId), endInstant(zoneId), now)
}

/** 分类路径：“父 / 子”或“父级”；找不到返回空串，不伪造名称。 */
internal fun categoryPath(categories: List<TimeCategory>, categoryId: TimeCategoryId?): String {
    if (categoryId == null) return ""
    val category = categories.firstOrNull { it.id == categoryId } ?: return ""
    val parent = category.parentId?.let { parentId -> categories.firstOrNull { it.id == parentId } }
    return if (parent == null) category.name else "${parent.name} / ${category.name}"
}

/** 本地时刻 `HH:mm`。 */
internal fun formatLogClock(instant: Instant, zoneId: ZoneId): String =
    instant.atZone(zoneId).toLocalTime().format(LOG_CLOCK_FORMATTER)

/** 日期分组标题：今天/昨天/`M月d日`。 */
internal fun formatLogDayLabel(date: LocalDate, today: LocalDate): String = when (date) {
    today -> "今天"
    today.minusDays(1) -> "昨天"
    else -> "${date.monthValue}月${date.dayOfMonth}日"
}

/** 记录时长：`1h 00m` / `30m`；不足 1 分钟显示 `0m`。 */
internal fun formatDurationText(duration: Duration): String {
    val totalMinutes = duration.toMinutes().coerceAtLeast(0)
    val hours = totalMinutes / 60
    val minutes = totalMinutes % 60
    return if (hours > 0) "${hours}h %02dm".format(minutes) else "${minutes}m"
}

/** 运行中已用：`HH:mm:ss`（小时可超过 24）。 */
internal fun formatElapsedText(duration: Duration): String {
    val totalSeconds = duration.seconds.coerceAtLeast(0)
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return "%02d:%02d:%02d".format(hours, minutes, seconds)
}

/** 记录行副标题：`14:00–15:00`；运行中为 `14:00–计时中` 由列表另行标示。 */
internal fun formatLogRange(row: TimeLogRow, zoneId: ZoneId): String {
    val start = formatLogClock(row.log.startAt, zoneId)
    val end = row.log.endAt?.let { formatLogClock(it, zoneId) } ?: "计时中"
    return "$start–$end"
}

private val LOG_CLOCK_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

private fun logTimeError(start: Instant?, end: Instant?, now: Instant): String? = when {
    start?.isAfter(now) == true || end?.isAfter(now) == true -> "不能补录未来时间"
    start == null -> "请设置开始时间"
    end == null -> "请设置结束时间"
    !end.isAfter(start) -> "结束时间必须晚于开始时间"
    else -> null
}
