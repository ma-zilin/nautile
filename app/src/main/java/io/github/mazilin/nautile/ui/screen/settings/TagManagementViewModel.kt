package io.github.mazilin.nautile.ui.screen.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.mazilin.nautile.domain.model.ScheduleTag
import io.github.mazilin.nautile.domain.model.ScheduleTagId
import io.github.mazilin.nautile.domain.repository.ScheduleRepository
import io.github.mazilin.nautile.domain.repository.TaskTagRepository
import io.github.mazilin.nautile.domain.repository.TaskTagSaveResult
import io.github.mazilin.nautile.domain.repository.TaskTagUsage
import io.github.mazilin.nautile.domain.usecase.ScheduleTagCommandResult
import io.github.mazilin.nautile.domain.usecase.ScheduleTagCommands
import io.github.mazilin.nautile.domain.usecase.ScheduleTagError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 标签管理全屏子页状态与命令入口（R7 Q2；架构 §3.2.2/§3.2.3，设计 06 §5.5）。
 *
 * - 系统内置标签（`systemKey != null`，如“课程表”）受保护，禁止改名与删除；
 * - 用户自定义标签支持新建、改名（非空/忽略大小写判重）与安全删除（事务内解绑关联日程为无标签）；
 * - 操作结果通过 [feedbackEvents] 汇入全局 `NautileSnackbarHost`（保存成功“已保存标签”，删除成功“已删除标签”）。
 */
class TagManagementViewModel(
    scheduleRepository: ScheduleRepository,
    private val commands: ScheduleTagCommands,
    private val taskTags: TaskTagRepository? = null,
) : ViewModel() {

    private val edit = MutableStateFlow<TagEditUiState?>(null)
    private val pendingDelete = MutableStateFlow<TagManagementRow?>(null)
    private val pendingTaskTagDelete = MutableStateFlow<TaskTagUsage?>(null)

    private val _feedbackEvents = MutableSharedFlow<String>(extraBufferCapacity = 4)

    /** 一次性全局轻量提示事件流（DS-07）。 */
    val feedbackEvents: SharedFlow<String> = _feedbackEvents.asSharedFlow()

    private data class Base(
        val tags: List<ScheduleTag>,
        val eventCounts: Map<ScheduleTagId, Int>,
    )

    private val base = combine(
        scheduleRepository.observeTags(),
        scheduleRepository.observeTagEventCounts(),
    ) { tags, counts ->
        Base(tags = tags, eventCounts = counts)
    }

    val uiState: StateFlow<TagManagementUiState> = combine(
        base,
        edit,
        pendingDelete,
        taskTags?.observeUsage() ?: flowOf(emptyList()),
        pendingTaskTagDelete,
    ) { base, editState, deleteRow, taskRows, taskDeleteRow ->
        TagManagementUiState(
            rows = base.tags.map { tag ->
                TagManagementRow(
                    tag = tag,
                    eventCount = base.eventCounts[tag.id] ?: 0,
                )
            },
            isLoading = false,
            edit = editState,
            pendingDelete = deleteRow,
            taskRows = taskRows,
            taskTagsEnabled = taskTags != null,
            pendingTaskTagDelete = taskDeleteRow,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
        initialValue = TagManagementUiState(),
    )

    fun openCreate() {
        edit.value = TagEditUiState(mode = TagEditMode.CREATE)
    }

    /** 系统标签不可改名，入口直接忽略；命令层亦做兜底保护。 */
    fun openEdit(row: TagManagementRow) {
        if (row.isSystem) return
        edit.value = TagEditUiState(
            mode = TagEditMode.EDIT,
            tagId = row.tag.id,
            name = row.tag.name,
        )
    }

    fun openCreateTaskTag() {
        if (taskTags != null) edit.value = TagEditUiState(mode = TagEditMode.CREATE, isTaskTag = true)
    }

    fun openEditTaskTag(row: TaskTagUsage) {
        if (taskTags == null) return
        edit.value = TagEditUiState(
            mode = TagEditMode.EDIT,
            name = row.tag.name,
            isTaskTag = true,
            taskTagId = row.tag.id,
        )
    }

    fun onNameChanged(value: String) {
        edit.update { it?.copy(name = value, error = null) }
    }

    fun closeEdit() {
        if (edit.value?.isSaving == true) return
        edit.value = null
    }

    /** 保存新建或改名；非空/重名内联报错并保留面板，成功关闭面板并发送“已保存标签”。 */
    fun save() {
        val state = edit.value ?: return
        if (state.isSaving) return
        if (state.name.isBlank()) {
            edit.value = state.copy(error = "名称不能为空")
            return
        }
        edit.value = state.copy(isSaving = true, error = null)
        viewModelScope.launch {
            try {
                if (state.isTaskTag) {
                    saveTaskTag(state)
                    return@launch
                }
                val result = when (state.mode) {
                    TagEditMode.CREATE -> commands.create(state.name)
                    TagEditMode.EDIT -> state.tagId
                        ?.let { commands.rename(it, state.name) }
                        ?: ScheduleTagCommandResult.NotFound(ScheduleTagId(0))
                }
                when (result) {
                    is ScheduleTagCommandResult.Success -> {
                        edit.value = null
                        _feedbackEvents.tryEmit("已保存标签")
                    }

                    is ScheduleTagCommandResult.Invalid -> edit.update {
                        it?.copy(isSaving = false, error = result.error.message())
                    }

                    is ScheduleTagCommandResult.NotFound -> edit.update {
                        it?.copy(isSaving = false, error = "标签不存在")
                    }

                    is ScheduleTagCommandResult.Deleted -> edit.value = null
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                edit.update { it?.copy(isSaving = false, error = "保存失败，请重试") }
            }
        }
    }

    private suspend fun saveTaskTag(state: TagEditUiState) {
        val result = taskTags?.saveTag(state.taskTagId, state.name)
        if (result == TaskTagSaveResult.SAVED) {
            edit.value = null
            _feedbackEvents.tryEmit("已保存标签")
            return
        }
        val message = when (result) {
            TaskTagSaveResult.BLANK_NAME -> "名称不能为空"
            TaskTagSaveResult.DUPLICATE_NAME -> "标签名称已存在"
            TaskTagSaveResult.NOT_FOUND -> "标签不存在"
            else -> "保存失败，请重试"
        }
        edit.update { it?.copy(isSaving = false, error = message) }
    }

    fun requestDeleteTaskTag(row: TaskTagUsage) {
        if (taskTags != null) pendingTaskTagDelete.value = row
    }

    /** 请求删除自定义标签；系统标签禁止触发删除确认。 */
    fun requestDelete(row: TagManagementRow) {
        if (row.isSystem) return
        pendingDelete.value = row
    }

    fun dismissDeleteConfirm() {
        pendingTaskTagDelete.value = null
        pendingDelete.value = null
    }

    /** 确认删除自定义标签（同事务解绑关联日程为无标签）；成功发 Snackbar“已删除标签”。 */
    fun confirmDelete() {
        val taskRow = pendingTaskTagDelete.value
        if (taskRow != null) {
            pendingTaskTagDelete.value = null
            viewModelScope.launch {
                try {
                    val deleted = taskTags?.deleteTag(taskRow.tag.id) == true
                    _feedbackEvents.tryEmit(if (deleted) "已删除标签" else "标签不存在")
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    _feedbackEvents.tryEmit("删除失败，请重试")
                }
            }
            return
        }
        val row = pendingDelete.value ?: return
        pendingDelete.value = null
        viewModelScope.launch {
            try {
                when (val result = commands.delete(row.tag.id)) {
                    is ScheduleTagCommandResult.Deleted -> _feedbackEvents.tryEmit("已删除标签")
                    is ScheduleTagCommandResult.Invalid ->
                        _feedbackEvents.tryEmit(result.error.message())

                    is ScheduleTagCommandResult.NotFound -> _feedbackEvents.tryEmit("标签不存在")
                    is ScheduleTagCommandResult.Success -> Unit
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _feedbackEvents.tryEmit("删除失败，请重试")
            }
        }
    }

    private fun ScheduleTagError.message(): String = when (this) {
        ScheduleTagError.BLANK_NAME -> "名称不能为空"
        ScheduleTagError.DUPLICATE_NAME -> "标签名称已存在"
        ScheduleTagError.SYSTEM_TAG_PROTECTED -> "系统标签不可修改或删除"
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
