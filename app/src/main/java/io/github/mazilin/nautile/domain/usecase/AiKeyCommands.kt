package io.github.mazilin.nautile.domain.usecase

import io.github.mazilin.nautile.domain.ai.AiBuiltInProviders
import io.github.mazilin.nautile.domain.ai.AiSecretKeys
import io.github.mazilin.nautile.domain.port.SecretStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Key 保存结果；“未配置/已保存”是持久状态，失败只作瞬时反馈。 */
sealed interface KeySaveResult {
    data object Saved : KeySaveResult
    data object Failed : KeySaveResult
}

/** Key 清除结果。 */
sealed interface KeyClearResult {
    data object Cleared : KeyClearResult
    data object Failed : KeyClearResult
}

/**
 * AI 供应商 API Key 命令（架构 §6）。
 *
 * - 不缓存 Key：hasKey 每次读取真实存储，设置页清除后 AI 页不会误认为仍有 Key；
 * - 保存只做 trim 非空，不校验服务商格式；
 * - 不打印 Key；所有 Keystore/文件 IO 都在注入的 IO 调度器执行。
 * - 无参方法操作当前活跃供应商（默认 DeepSeek，兼容既有调用与单测）。
 */
class AiKeyCommands(
    private val secretStore: SecretStore,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val activeProviderId: suspend () -> String = { AiBuiltInProviders.DEEPSEEK_ID },
) {

    suspend fun hasKey(): Boolean = hasKey(activeProviderId())

    suspend fun hasKey(providerId: String): Boolean = withContext(ioDispatcher) {
        try {
            !secretStore.get(AiSecretKeys.providerApiKey(providerId)).isNullOrBlank()
        } catch (_: Exception) {
            // 读取失败按“未配置”处理，不把内部异常文本暴露给界面。
            false
        }
    }

    suspend fun save(raw: String): KeySaveResult = save(activeProviderId(), raw)

    suspend fun save(providerId: String, raw: String): KeySaveResult = withContext(ioDispatcher) {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return@withContext KeySaveResult.Failed
        try {
            secretStore.put(AiSecretKeys.providerApiKey(providerId), trimmed)
            KeySaveResult.Saved
        } catch (_: Exception) {
            KeySaveResult.Failed
        }
    }

    suspend fun clear(): KeyClearResult = clear(activeProviderId())

    suspend fun clear(providerId: String): KeyClearResult = withContext(ioDispatcher) {
        try {
            secretStore.delete(AiSecretKeys.providerApiKey(providerId))
            KeyClearResult.Cleared
        } catch (_: Exception) {
            KeyClearResult.Failed
        }
    }
}
