package io.github.mazilin.nautile.domain.ai

import io.github.mazilin.nautile.domain.model.AiThinking

/** 模型输出不得自行授予的六类业务权限。 */
enum class AiObjectDomain(val label: String) { TASK("待办"), SCHEDULE("日程") }
enum class AiWriteAction(val label: String) { CREATE("新建"), UPDATE("修改"), DELETE("删除") }

data class AiPermission(val domain: AiObjectDomain, val action: AiWriteAction) {
    val label: String get() = "${domain.label} · ${action.label}"
    companion object {
        val all: List<AiPermission> = AiObjectDomain.entries.flatMap { domain ->
            AiWriteAction.entries.map { action -> AiPermission(domain, action) }
        }
    }
}

data class AiHarnessOptions(val thinking: AiThinking = AiThinking.OFF, val publicWeb: Boolean = false)
data class AiWritePreview(val title: String, val detail: String, val conflict: String? = null)
data class AiPendingPlan(
    val operations: List<AiWritePreview>,
    val permissions: Set<AiPermission>,
    val hasConflict: Boolean = false,
)
data class AiMemoryItem(val id: Long, val text: String)
