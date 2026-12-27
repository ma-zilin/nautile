package io.github.mazilin.nautile.domain.repository

import io.github.mazilin.nautile.domain.ai.AiProviderConfig
import io.github.mazilin.nautile.domain.ai.AiProvidersState
import kotlinx.coroutines.flow.Flow

/**
 * AI 供应商配置仓库。
 *
 * 只存非敏感配置（名称、协议、Base URL、模型名、当前选中 ID）；API Key 由 SecretStore 单独加密保存。
 */
interface AiProviderRepository {

    val state: Flow<AiProvidersState>

    val activeProvider: Flow<AiProviderConfig>

    suspend fun currentState(): AiProvidersState

    suspend fun currentActiveProvider(): AiProviderConfig

    suspend fun selectProvider(providerId: String)

    /** 保存内置供应商的 Base URL / 模型名覆写；留空或恢复默认会清除对应覆写。 */
    suspend fun saveBuiltInOverride(providerId: String, baseUrl: String, model: String)

    /** 清除内置供应商的自定义覆写，恢复预设值。 */
    suspend fun resetBuiltInOverride(providerId: String)

    /** 新增或更新自定义供应商。 */
    suspend fun upsertCustomProvider(provider: AiProviderConfig)

    /** 删除自定义供应商；若删除的是当前选中项，自动回落到 DeepSeek。 */
    suspend fun deleteCustomProvider(providerId: String)
}
