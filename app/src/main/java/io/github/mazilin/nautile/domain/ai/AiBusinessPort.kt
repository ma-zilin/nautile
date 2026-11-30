package io.github.mazilin.nautile.domain.ai

import io.github.mazilin.nautile.domain.model.AiMessageId
import io.github.mazilin.nautile.domain.model.AiToolCall
import io.github.mazilin.nautile.domain.model.AiToolDefinition
import java.time.Instant
import java.time.ZoneId

/** 仅在本轮有效的业务引用。工具须验证引用和读取范围。 */
class AiToolContext(
    val requestId: AiMessageId,
    val prompt: String,
    val now: Instant,
    val zoneId: ZoneId,
    val priorCard: AiResultCard? = null,
    val dateEvidence: List<AiDateEvidence> = listOf(AiDateEvidence(prompt, now.atZone(zoneId).toLocalDate())),
) {
    val references: MutableMap<String, AiRecordReference> = mutableMapOf()
}

data class AiRecordReference(val domain: AiObjectDomain, val id: Long, val fingerprint: String)

sealed interface AiToolAnswer {
    data class Data(val json: String, val resultCard: AiResultCard? = null) : AiToolAnswer
    data class Proposed(val plan: AiWritePlan) : AiToolAnswer
    /** 本机生成的追问可进入下一轮历史，不包含查到的记录内容。 */
    data class Clarification(
        val question: String,
        val invalidatesDraft: Boolean = false,
        val field: String? = null,
    ) : AiToolAnswer
}

/** 持久化计划使用助手消息 ID 作为请求 ID。payload 仅供业务适配器读写。 */
data class AiWritePlan(val requestId: AiMessageId, val operations: List<AiWriteOperation>) {
    /** 整批所需权限按对象域和动作去重，每项都必须被现有授权覆盖才可直接执行。 */
    val permissions: Set<AiPermission> get() = operations.mapTo(linkedSetOf()) { it.permission }

    /** 任一操作存在本机确认要求或冲突时，整批必须先确认。 */
    val requiresExplicitConfirmation: Boolean
        get() = hasConflict || operations.any { it.requiresExplicitConfirmation }

    private val hasConflict: Boolean get() = operations.any { it.preview.conflict != null }

    fun needsConfirmation(approvals: Set<AiPermission>): Boolean =
        requiresExplicitConfirmation || !approvals.containsAll(permissions)

    fun confirmationPreview(required: Set<AiPermission>): AiPendingPlan = AiPendingPlan(
        operations = operations.map { it.preview },
        permissions = permissions.intersect(required),
        hasConflict = hasConflict,
    )
}

data class AiWriteOperation(
    val permission: AiPermission,
    val preview: AiWritePreview,
    val payload: String,
    /** 由本机规划器判定，例如代选时段。本轮必须确认，既有免确认授权无法跳过。 */
    val requiresExplicitConfirmation: Boolean = false,
)

data class AiWriteReceipt(val index: Int, val saved: Boolean, val message: String)

interface AiBusinessPort {
    val tools: List<AiToolDefinition>
    fun toolsFor(context: AiToolContext): List<AiToolDefinition> = tools
    suspend fun invoke(call: AiToolCall, context: AiToolContext): AiToolAnswer
    /** 适配器可在授权判定前补充批次内冲突。 */
    suspend fun prepareBatch(plan: AiWritePlan): AiWritePlan = plan
    suspend fun savePlan(plan: AiWritePlan) {}
    suspend fun execute(plan: AiWritePlan, index: Int): AiWriteReceipt
    suspend fun recover(requestId: AiMessageId): List<AiWriteReceipt> = emptyList()
    suspend fun exemptions(): Set<AiPermission> = emptySet()
    suspend fun setExemptions(permissions: Set<AiPermission>, exempt: Boolean) {}
}
