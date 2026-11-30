package io.github.mazilin.nautile.domain.ai

data class AiResultRow(val id: Long, val fingerprint: String, val title: String, val detail: String)

data class AiResultCard(val domain: AiObjectDomain, val rows: List<AiResultRow>, val truncated: Boolean)

data class AiTurnArtifacts(
    val resultCard: AiResultCard? = null,
    val clearCard: Boolean = false,
    val scheduleDraft: AiScheduleDraft? = null,
    val clearDraft: Boolean = false,
    // 两种旧草稿仅用于读取历史数据。
    val clarification: AiPendingClarification? = null,
    val batch: AiPendingBatch? = null,
)
