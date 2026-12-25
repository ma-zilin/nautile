package io.github.mazilin.nautile.ui.screen.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.mazilin.nautile.domain.ai.AiBuiltInProviders
import io.github.mazilin.nautile.domain.ai.AiProviderConfig
import io.github.mazilin.nautile.domain.ai.AiProviderEndpoints
import io.github.mazilin.nautile.domain.ai.AiProviderProtocol
import io.github.mazilin.nautile.domain.repository.AiProviderRepository
import io.github.mazilin.nautile.domain.usecase.AiChatCoordinator
import io.github.mazilin.nautile.domain.usecase.AiKeyCommands
import io.github.mazilin.nautile.domain.usecase.KeyClearResult
import io.github.mazilin.nautile.domain.usecase.KeySaveResult
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 设置页一次性操作反馈；不进入持久状态，也不包含任何 Key 值（06 §6.2/§6.3）。 */
enum class AiSettingsFeedback {
    KeySaved,
    KeyCleared,
    KeySaveFailed,
    KeyClearFailed,
    ProviderSaved,
    ProviderDeleted,
    ProviderReset,
    InvalidProviderInput,
    ConversationCleared,
    ConversationClearFailed,
}

/**
 * 设置页 AI 状态（架构 §7.4）。
 *
 * 持久状态包含供应商列表、当前选中供应商及各供应商的 Key 存在状态；不读取、不缓存 Key 明文。
 */
data class AiSettingsUiState(
    val providers: List<AiProviderConfig> = AiBuiltInProviders.ALL,
    val activeProviderId: String = AiBuiltInProviders.DEEPSEEK_ID,
    val configuredProviderIds: Set<String> = emptySet(),
    val keyConfigured: Boolean = false,
    val savingKey: Boolean = false,
    val clearingKey: Boolean = false,
    val savingProvider: Boolean = false,
    val keyFeedback: AiSettingsFeedback? = null,
    val clearingConversation: Boolean = false,
    val conversationFeedback: AiSettingsFeedback? = null,
) {
    val activeProvider: AiProviderConfig
        get() = providers.firstOrNull { it.id == activeProviderId }
            ?: providers.firstOrNull { it.id == AiBuiltInProviders.DEEPSEEK_ID }
            ?: AiBuiltInProviders.DEEPSEEK
}

/**
 * 设置页 AI 视图模型（独立于 SettingsViewModel，避免改动其构造器与既有测试依赖）。
 *
 * - 支持多供应商切换、内置供应商 URL/模型覆写与恢复默认、自定义供应商增删改；
 * - Key 是否已保存每次从 [AiKeyCommands.hasKey] 读取真实存储，不做明文缓存；
 * - 清除会话经 [AiChatCoordinator]：若正在流式，先停止并等待终态写入，再事务删除。
 */
class AiSettingsViewModel(
    private val keyCommands: AiKeyCommands,
    private val coordinator: AiChatCoordinator,
    private val providerRepository: AiProviderRepository? = null,
) : ViewModel() {

    private val _uiState = MutableStateFlow(AiSettingsUiState())
    val uiState: StateFlow<AiSettingsUiState> = _uiState.asStateFlow()

    init {
        if (providerRepository != null) {
            viewModelScope.launch {
                providerRepository.state.collect { providersState ->
                    val configured = readConfiguredIds(providersState.providers)
                    val activeId = providersState.activeProvider.id
                    _uiState.update {
                        it.copy(
                            providers = providersState.providers,
                            activeProviderId = activeId,
                            configuredProviderIds = configured,
                            keyConfigured = activeId in configured,
                        )
                    }
                    coordinator.refreshKeyPresence()
                }
            }
        } else {
            refreshKeyState()
        }
    }

    /** 重新读取持久 Key 状态；进入供应商页或返回设置根时可再调用。 */
    fun refreshKeyState() {
        viewModelScope.launch {
            val providers = _uiState.value.providers
            val configured = readConfiguredIds(providers)
            val activeId = _uiState.value.activeProviderId
            _uiState.update {
                it.copy(
                    configuredProviderIds = configured,
                    keyConfigured = activeId in configured,
                )
            }
        }
    }

    /** 切换当前活跃供应商。 */
    fun selectProvider(providerId: String) {
        val repo = providerRepository ?: return
        if (providerId == _uiState.value.activeProviderId) return
        _uiState.update { it.copy(keyFeedback = null) }
        viewModelScope.launch {
            repo.selectProvider(providerId)
            val present = keyCommands.hasKey(providerId)
            _uiState.update { current ->
                val configured = if (present) {
                    current.configuredProviderIds + providerId
                } else {
                    current.configuredProviderIds - providerId
                }
                current.copy(
                    activeProviderId = providerId,
                    configuredProviderIds = configured,
                    keyConfigured = present,
                )
            }
            coordinator.refreshKeyPresence()
        }
    }

    /** 保存当前供应商的 Base URL 与模型名；若同时传入非空 apiKey，一并加密保存。 */
    fun saveProviderConfig(baseUrl: String, model: String, rawKey: String) {
        val repo = providerRepository
        val active = _uiState.value.activeProvider
        val trimmedUrl = baseUrl.trim()
        val trimmedModel = model.trim()
        val trimmedKey = rawKey.trim()

        if (!AiProviderEndpoints.isValidBaseUrl(trimmedUrl) || trimmedModel.isEmpty()) {
            _uiState.update { it.copy(keyFeedback = AiSettingsFeedback.InvalidProviderInput) }
            return
        }
        if (_uiState.value.savingProvider || _uiState.value.savingKey) return

        _uiState.update { it.copy(savingProvider = true, savingKey = trimmedKey.isNotEmpty(), keyFeedback = null) }
        viewModelScope.launch {
            var keyFailed = false
            var keySaved = false
            if (trimmedKey.isNotEmpty()) {
                when (keyCommands.save(active.id, trimmedKey)) {
                    KeySaveResult.Saved -> keySaved = true
                    KeySaveResult.Failed -> keyFailed = true
                }
            }
            if (repo != null) {
                if (active.isBuiltIn) {
                    repo.saveBuiltInOverride(active.id, trimmedUrl, trimmedModel)
                } else {
                    repo.upsertCustomProvider(
                        active.copy(baseUrl = trimmedUrl, model = trimmedModel),
                    )
                }
            }
            val present = keyCommands.hasKey(active.id)
            _uiState.update { current ->
                val configured = if (present) {
                    current.configuredProviderIds + active.id
                } else {
                    current.configuredProviderIds - active.id
                }
                current.copy(
                    savingProvider = false,
                    savingKey = false,
                    configuredProviderIds = configured,
                    keyConfigured = present,
                    keyFeedback = when {
                        keyFailed -> AiSettingsFeedback.KeySaveFailed
                        keySaved -> AiSettingsFeedback.KeySaved
                        else -> AiSettingsFeedback.ProviderSaved
                    },
                )
            }
            coordinator.refreshKeyPresence()
        }
    }

    /** 恢复内置供应商的默认 Base URL 与模型名。 */
    fun resetBuiltInProvider(providerId: String) {
        val repo = providerRepository ?: return
        viewModelScope.launch {
            repo.resetBuiltInOverride(providerId)
            _uiState.update { it.copy(keyFeedback = AiSettingsFeedback.ProviderReset) }
        }
    }

    /** 添加自定义供应商并自动设为当前活跃供应商；可选同时保存 API Key。 */
    fun addCustomProvider(
        name: String,
        protocol: AiProviderProtocol,
        baseUrl: String,
        model: String,
        rawKey: String,
    ) {
        val repo = providerRepository ?: return
        val trimmedName = name.trim()
        val trimmedUrl = baseUrl.trim()
        val trimmedModel = model.trim()
        val trimmedKey = rawKey.trim()
        if (trimmedName.isEmpty() || !AiProviderEndpoints.isValidBaseUrl(trimmedUrl) || trimmedModel.isEmpty()) {
            _uiState.update { it.copy(keyFeedback = AiSettingsFeedback.InvalidProviderInput) }
            return
        }
        val newId = "custom_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        val provider = AiProviderConfig(
            id = newId,
            name = trimmedName,
            protocol = protocol,
            baseUrl = trimmedUrl,
            model = trimmedModel,
            isBuiltIn = false,
        )
        viewModelScope.launch {
            repo.upsertCustomProvider(provider)
            if (trimmedKey.isNotEmpty()) {
                keyCommands.save(newId, trimmedKey)
            }
            repo.selectProvider(newId)
            _uiState.update { it.copy(keyFeedback = AiSettingsFeedback.ProviderSaved) }
            coordinator.refreshKeyPresence()
        }
    }

    /** 删除自定义供应商并同步清理其保存的 API Key。 */
    fun deleteCustomProvider(providerId: String) {
        val repo = providerRepository ?: return
        if (AiBuiltInProviders.byId(providerId) != null) return
        viewModelScope.launch {
            keyCommands.clear(providerId)
            repo.deleteCustomProvider(providerId)
            _uiState.update { it.copy(keyFeedback = AiSettingsFeedback.ProviderDeleted) }
            coordinator.refreshKeyPresence()
        }
    }

    /** 保存 Key：只做 trim 非空校验，不联网验证，不校验服务商格式（06 §6.2）。 */
    fun saveKey(raw: String) {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || _uiState.value.savingKey) return
        val activeId = _uiState.value.activeProviderId
        _uiState.update { it.copy(savingKey = true, keyFeedback = null) }
        viewModelScope.launch {
            when (keyCommands.save(activeId, trimmed)) {
                KeySaveResult.Saved -> {
                    _uiState.update { current ->
                        current.copy(
                            savingKey = false,
                            configuredProviderIds = current.configuredProviderIds + activeId,
                            keyConfigured = true,
                            keyFeedback = AiSettingsFeedback.KeySaved,
                        )
                    }
                    coordinator.refreshKeyPresence()
                }

                KeySaveResult.Failed -> _uiState.update {
                    it.copy(
                        savingKey = false,
                        keyFeedback = AiSettingsFeedback.KeySaveFailed,
                    )
                }
            }
        }
    }

    /** 清除当前活跃供应商的 Key：不弹确认（可重新输入恢复，架构裁定 2026-11-28）。 */
    fun clearKey() {
        if (_uiState.value.clearingKey) return
        val activeId = _uiState.value.activeProviderId
        _uiState.update { it.copy(clearingKey = true, keyFeedback = null) }
        viewModelScope.launch {
            when (keyCommands.clear(activeId)) {
                KeyClearResult.Cleared -> {
                    _uiState.update { current ->
                        current.copy(
                            clearingKey = false,
                            configuredProviderIds = current.configuredProviderIds - activeId,
                            keyConfigured = false,
                            keyFeedback = AiSettingsFeedback.KeyCleared,
                        )
                    }
                    coordinator.refreshKeyPresence()
                }

                KeyClearResult.Failed -> _uiState.update {
                    it.copy(
                        clearingKey = false,
                        keyFeedback = AiSettingsFeedback.KeyClearFailed,
                    )
                }
            }
        }
    }

    /**
     * 清除 AI 会话：经协调器先停止并等待流式终态写入，再删除 ai_messages 与 ai_sessions。
     */
    fun clearConversation() {
        if (_uiState.value.clearingConversation) return
        _uiState.update { it.copy(clearingConversation = true, conversationFeedback = null) }
        viewModelScope.launch {
            val feedback = try {
                coordinator.clearConversation()
                AiSettingsFeedback.ConversationCleared
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                AiSettingsFeedback.ConversationClearFailed
            }
            _uiState.update {
                it.copy(clearingConversation = false, conversationFeedback = feedback)
            }
        }
    }

    private suspend fun readConfiguredIds(providers: List<AiProviderConfig>): Set<String> =
        buildSet {
            providers.forEach { provider ->
                if (keyCommands.hasKey(provider.id)) add(provider.id)
            }
        }
}
