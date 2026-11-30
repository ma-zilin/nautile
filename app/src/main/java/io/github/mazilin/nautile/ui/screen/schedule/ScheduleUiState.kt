package io.github.mazilin.nautile.ui.screen.schedule

import io.github.mazilin.nautile.domain.model.LocalDateRange
import io.github.mazilin.nautile.domain.model.ScheduleEvent
import io.github.mazilin.nautile.domain.model.ScheduleId
import io.github.mazilin.nautile.domain.model.ScheduleSource
import io.github.mazilin.nautile.domain.model.ScheduleTag
import io.github.mazilin.nautile.domain.model.ScheduleTagId
import io.github.mazilin.nautile.domain.model.ScheduleViewMode
import io.github.mazilin.nautile.domain.rule.ScheduleRangeRules
import io.github.mazilin.nautile.domain.rule.ScheduleTagFilter
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/**
 * 日程页状态（R7-G3；设计 06 §2、§5，架构 §3.3）。
 *
 * - 多选标签筛选仅驻留内存、默认全选，不修改底层日程数据；
 * - [events] 已由 `ScheduleLayout` 按天切段并计算比例与重叠列，UI 委托共享 `NautileTimelineGrid` 渲染；
 * - 无日程时不叠加居中空态覆盖层，始终保持干净可读的 24h 时间轴网格。
 */
data class ScheduleUiState(
    val today: LocalDate = LocalDate.now(),
    val selectedDate: LocalDate = today,
    val viewMode: ScheduleViewMode = ScheduleViewMode.DAY,
    val visibleRange: LocalDateRange = ScheduleRangeRules.visibleRange(selectedDate, viewMode),
    /** 可见范围标题（如“2026年11月28日 周六”或“11月24日 – 11月30日”）。 */
    val rangeTitle: String = "",
    /** 多选标签筛选状态（排除集驱动，默认全选，仅内存不持久化）。 */
    val tagFilter: ScheduleTagFilter = ScheduleTagFilter(),
    /** 全部日程标签（含系统“课程表”与用户自定义标签，按 sortOrder 排序）。 */
    val tags: List<ScheduleTag> = emptyList(),
    val events: List<ScheduleEventBlock> = emptyList(),
    /** 当前时刻，用于“仅今天”的当前时间线；每分钟更新，不写库。 */
    val now: Instant = Instant.now(),
    /** 注入的时区，保证网格与日期换算一致。 */
    val zoneId: ZoneId = ZoneId.systemDefault(),
    val isLoading: Boolean = false,
) {

    /** 可见范围内的日期列（日 1 / 三天 3 / 周 7）。 */
    val columnDates: List<LocalDate> get() = visibleRange.dates()

    val isEmpty: Boolean get() = events.isEmpty()

    /** 当前是否处于非全选的标签筛选激活态。 */
    val isFilterActive: Boolean get() = tagFilter.hasActiveFilter(tags)

    /** 当前勾选的筛选项总数（含“无标签”与全部已勾选标签），用于无障碍朗读。 */
    val selectedFilterCount: Int
        get() = (if (tagFilter.includeUntagged) 1 else 0) + tagFilter.selectedTagIds(tags).size

    /** 按 ID 取标签名；不存在返回 null（不伪造“无标签”文字）。 */
    fun tagName(tagId: ScheduleTagId?): String? =
        tagId?.let { id -> tags.firstOrNull { it.id == id }?.name }
}

/** 编辑面板模式：新建只在“创建”时落库；详情字段编辑即保存。 */
enum class ScheduleEditorMode { CREATE, EDIT }

/** 面板内日期/时间字段；用于区分开始与结束。 */
enum class ScheduleEditorField { START, END }

/**
 * 日程新建/详情编辑器状态（R7-G3；设计 06 §5.1、架构 §2.3 / §3.3）。
 *
 * - 新建模式：不展示来源行，落库固定 [ScheduleSource.MANUAL]；打开时标题为空绝不标红
 *   （[showTitleError] 默认 false，仅显式点“创建”或 IME Done 提交时触发空标题校验），
 *   且允许无障碍直接下拉/点遮罩/系统返回退出丢弃草稿；标签栏常显并隐藏系统“课程表”标签。
 * - 详情模式：只读展示真实来源（“手动创建”/“AI创建”/“导入”）；编辑即保存，清空标题或起止倒置时
 *   内联报错并阻止离开；仅当该事件原本已关联系统“课程表”标签时，保留展示“课程表”芯片。
 */
data class ScheduleEditorUiState(
    val mode: ScheduleEditorMode,
    val scheduleId: ScheduleId? = null,
    val title: String = "",
    val note: String = "",
    val startDate: LocalDate,
    val startTime: LocalTime?,
    val endDate: LocalDate,
    val endTime: LocalTime?,
    val source: ScheduleSource = ScheduleSource.MANUAL,
    val tagId: ScheduleTagId? = null,
    /** 打开详情时事件原始关联的标签 ID；用于判断是否允许在详情页只读保留展示系统标签。 */
    val initialTagId: ScheduleTagId? = null,
    /** 全量日程标签快照（随仓库实时刷新）。 */
    val availableTags: List<ScheduleTag> = emptyList(),
    /** 系统“课程表”标签 ID；用于识别系统标签。 */
    val courseTagId: ScheduleTagId? = null,
    /** 是否展示空标题错误：新建模式初始为 false，详情模式为 true（R7 #13）。 */
    val showTitleError: Boolean = mode == ScheduleEditorMode.EDIT,
    val isSaving: Boolean = false,
    val saveError: String? = null,
) {

    val titleError: String? get() = if (title.isBlank()) "标题不能为空" else null

    /** 当前实际向用户呈现的标题内联错误（新建初开不标红）。 */
    val visibleTitleError: String?
        get() = if (showTitleError || mode == ScheduleEditorMode.EDIT) titleError else null

    val startDateTime: LocalDateTime? get() = startTime?.let { startDate.atTime(it) }

    val endDateTime: LocalDateTime? get() = endTime?.let { endDate.atTime(it) }

    /** 起止校验：必填且结束严格晚于开始（允许跨天）。 */
    val rangeError: String?
        get() {
            val start = startDateTime ?: return "请设置开始时间"
            val end = endDateTime ?: return "请设置结束时间"
            return if (end.isAfter(start)) null else "结束时间必须晚于开始时间"
        }

    /** 时间/起止错误（含未设置与结束不晚于开始）。 */
    val timeError: String? get() = rangeError

    /** 完整校验错误（提交与详情离开拦截共用）。 */
    val validationMessage: String? get() = titleError ?: rangeError

    val isValid: Boolean get() = validationMessage == null

    /**
     * 关闭条件：
     * - 新建模式只要非保存中即允许直接丢弃草稿关闭（R7 #13）；
     * - 详情模式需字段合法且非保存中。
     */
    val canDismiss: Boolean
        get() = when (mode) {
            ScheduleEditorMode.CREATE -> !isSaving
            ScheduleEditorMode.EDIT -> isValid && !isSaving
        }

    /** 用户自定义标签列表（过滤掉全部系统内置标签，如“课程表”）。 */
    val userTags: List<ScheduleTag>
        get() = availableTags.filter { it.systemKey == null }

    /**
     * 详情模式下需要只读保留展示的系统标签：
     * 仅当事件原本已关联系统标签（如导入的“课程表”）且当前仍挂接该系统标签时非空；
     * 新建模式或普通日程恒为 null，不允许普通日程新选系统“课程表”标签。
     */
    val preservedSystemTag: ScheduleTag?
        get() {
            if (mode != ScheduleEditorMode.EDIT) return null
            val currentTagId = tagId ?: return null
            if (currentTagId != initialTagId) return null
            return availableTags.firstOrNull { it.id == currentTagId && it.systemKey != null }
        }

    /** 来源只读展示文案（精确匹配 R7 #10/#11 规范）。 */
    val sourceLabel: String
        get() = when (source) {
            ScheduleSource.MANUAL -> "手动创建"
            ScheduleSource.AI -> "AI创建"
            ScheduleSource.IMPORTED -> "导入"
        }
}

/** 日内事件块：布局比例与重叠列由 `ScheduleLayout` 计算。 */
data class ScheduleEventBlock(
    val event: ScheduleEvent,
    val dayIndex: Int,
    val topFraction: Float,
    val heightFraction: Float,
    val column: Int,
    val columnCount: Int,
)
