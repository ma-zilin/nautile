package io.github.mazilin.nautile.domain.ai

/**
 * 密钥存储的逻辑键名。
 *
 * 这是业务键名，不是 Keystore 别名；别名由 platform/keystore 按固定前缀生成。
 */
object AiSecretKeys {

    /** DeepSeek API Key 的逻辑键名；保持原值以向后兼容旧版已保存的 Key。 */
    const val DEEPSEEK_API_KEY = "deepseek_api_key"

    /**
     * 按供应商 ID 生成符合 Keystore 安全字符集 (`A-Za-z0-9_.-`) 的逻辑键名。
     * DeepSeek 继续沿用 [DEEPSEEK_API_KEY]。
     */
    fun providerApiKey(providerId: String): String {
        if (providerId == AiBuiltInProviders.DEEPSEEK_ID) return DEEPSEEK_API_KEY
        val safe = providerId.lowercase().replace(Regex("[^a-z0-9_.-]"), "_").ifEmpty { "default" }
        return "ai_provider_${safe}_api_key"
    }
}
