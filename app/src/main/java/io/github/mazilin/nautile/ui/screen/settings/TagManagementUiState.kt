package io.github.mazilin.nautile.ui.screen.settings

import io.github.mazilin.nautile.domain.model.ScheduleTag
import io.github.mazilin.nautile.domain.model.ScheduleTagId
import io.github.mazilin.nautile.domain.repository.TaskTagId
import io.github.mazilin.nautile.domain.repository.TaskTagUsage

/** 标签管理单行展示模型（R7 Q2；06_R7统一视觉与交互规格 §5.5）。 */
data class TagManagementRow(
    val tag: ScheduleTag,
    val eventCount: Int,
) {
    /** 是否为受保护的系统内置标签（如系统“课程表”）。 */
    val isSystem: Boolean get() = tag.systemKey != null
}

/** 标签编辑面板模式：新建 / 重命名。 */
enum class TagEditMode { CREATE, EDIT }

/** 标签新建/编辑半屏状态（仅名称字段，无颜色选择器）。 */
data class TagEditUiState(
    val mode: TagEditMode,
    val tagId: ScheduleTagId? = null,
    val name: String = "",
    val isSaving: Boolean = false,
    val error: String? = null,
    val isTaskTag: Boolean = false,
    val taskTagId: TaskTagId? = null,
) {
    val title: String get() = if (mode == TagEditMode.CREATE) "添加标签" else "编辑标签"

    val canSave: Boolean get() = name.isNotBlank() && error == null && !isSaving
}

/** 标签管理全屏子页状态（各自独立的日程与待办标签分区）。 */
data class TagManagementUiState(
    val rows: List<TagManagementRow> = emptyList(),
    val isLoading: Boolean = true,
    val edit: TagEditUiState? = null,
    val pendingDelete: TagManagementRow? = null,
    val taskTagsEnabled: Boolean = false,
    val taskRows: List<TaskTagUsage> = emptyList(),
    val pendingTaskTagDelete: TaskTagUsage? = null,
)
