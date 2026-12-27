package io.github.mazilin.nautile.data.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import io.github.mazilin.nautile.domain.ai.AiBuiltInProviders
import io.github.mazilin.nautile.domain.ai.AiProviderConfig
import io.github.mazilin.nautile.domain.ai.AiProviderProtocol
import io.github.mazilin.nautile.domain.ai.AiProvidersState
import io.github.mazilin.nautile.domain.repository.AiProviderRepository
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * 基于 DataStore Preferences 的 AI 供应商配置仓库。
 *
 * 使用 kotlinx.serialization.json 的动态 JsonObject/JsonArray（无需额外 Gradle 序列化插件）。
 * 读取失败或损坏时回落默认预设，不崩溃。
 */
class DataStoreAiProviderRepository(
    private val dataStore: DataStore<Preferences>,
) : AiProviderRepository {

    override val state: Flow<AiProvidersState> = dataStore.data
        .catch { error ->
            if (error is IOException) emit(emptyPreferences()) else throw error
        }
        .map(::decodeState)

    override val activeProvider: Flow<AiProviderConfig> = state.map { it.activeProvider }

    override suspend fun currentState(): AiProvidersState = state.first()

    override suspend fun currentActiveProvider(): AiProviderConfig = activeProvider.first()

    override suspend fun selectProvider(providerId: String) {
        dataStore.updateData { current ->
            current.toMutablePreferences().apply {
                this[activeProviderKey] = providerId.trim().ifEmpty { AiBuiltInProviders.DEEPSEEK_ID }
            }
        }
    }

    override suspend fun saveBuiltInOverride(providerId: String, baseUrl: String, model: String) {
        val preset = AiBuiltInProviders.byId(providerId) ?: return
        val trimmedUrl = baseUrl.trim()
        val trimmedModel = model.trim()
        dataStore.updateData { current ->
            val overrides = decodeOverrides(current[builtInOverridesKey]).toMutableMap()
            if (trimmedUrl == preset.baseUrl && trimmedModel == preset.model) {
                overrides.remove(providerId)
            } else {
                overrides[providerId] = BuiltInOverride(
                    baseUrl = trimmedUrl.ifEmpty { preset.baseUrl },
                    model = trimmedModel.ifEmpty { preset.model },
                )
            }
            current.toMutablePreferences().apply {
                this[builtInOverridesKey] = encodeOverrides(overrides)
            }
        }
    }

    override suspend fun resetBuiltInOverride(providerId: String) {
        dataStore.updateData { current ->
            val overrides = decodeOverrides(current[builtInOverridesKey]).toMutableMap()
            overrides.remove(providerId)
            current.toMutablePreferences().apply {
                this[builtInOverridesKey] = encodeOverrides(overrides)
            }
        }
    }

    override suspend fun upsertCustomProvider(provider: AiProviderConfig) {
        val normalized = provider.copy(
            id = provider.id.trim(),
            name = provider.name.trim(),
            baseUrl = provider.baseUrl.trim(),
            model = provider.model.trim(),
            isBuiltIn = false,
        )
        if (normalized.id.isEmpty() || AiBuiltInProviders.byId(normalized.id) != null) return
        dataStore.updateData { current ->
            val custom = decodeCustomProviders(current[customProvidersKey]).toMutableList()
            val index = custom.indexOfFirst { it.id == normalized.id }
            if (index >= 0) custom[index] = normalized else custom.add(normalized)
            current.toMutablePreferences().apply {
                this[customProvidersKey] = encodeCustomProviders(custom)
            }
        }
    }

    override suspend fun deleteCustomProvider(providerId: String) {
        dataStore.updateData { current ->
            val custom = decodeCustomProviders(current[customProvidersKey])
                .filterNot { it.id == providerId }
            current.toMutablePreferences().apply {
                this[customProvidersKey] = encodeCustomProviders(custom)
                if (this[activeProviderKey] == providerId) {
                    this[activeProviderKey] = AiBuiltInProviders.DEEPSEEK_ID
                }
            }
        }
    }

    private fun decodeState(preferences: Preferences): AiProvidersState {
        val overrides = decodeOverrides(preferences[builtInOverridesKey])
        val builtIns = AiBuiltInProviders.ALL.map { preset ->
            val override = overrides[preset.id]
            if (override == null) preset else preset.copy(
                baseUrl = override.baseUrl.ifBlank { preset.baseUrl },
                model = override.model.ifBlank { preset.model },
            )
        }
        val custom = decodeCustomProviders(preferences[customProvidersKey])
        val all = builtIns + custom
        val rawActive = preferences[activeProviderKey]?.takeIf { it.isNotBlank() }
            ?: AiBuiltInProviders.DEEPSEEK_ID
        val resolvedActive = if (all.any { it.id == rawActive }) rawActive else AiBuiltInProviders.DEEPSEEK_ID
        return AiProvidersState(providers = all, activeProviderId = resolvedActive)
    }

    private data class BuiltInOverride(val baseUrl: String, val model: String)

    private fun decodeOverrides(raw: String?): Map<String, BuiltInOverride> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val obj = Json.parseToJsonElement(raw).jsonObject
            obj.entries.mapNotNull { (id, value) ->
                val item = value as? JsonObject ?: return@mapNotNull null
                val baseUrl = item["baseUrl"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val model = item["model"]?.jsonPrimitive?.contentOrNull.orEmpty()
                id to BuiltInOverride(baseUrl = baseUrl, model = model)
            }.toMap()
        }.getOrDefault(emptyMap())
    }

    private fun encodeOverrides(overrides: Map<String, BuiltInOverride>): String = buildJsonObject {
        overrides.forEach { (id, item) ->
            put(id, buildJsonObject {
                put("baseUrl", item.baseUrl)
                put("model", item.model)
            })
        }
    }.toString()

    private fun decodeCustomProviders(raw: String?): List<AiProviderConfig> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val array: JsonArray = Json.parseToJsonElement(raw).jsonArray
            array.mapNotNull { element ->
                val obj = element as? JsonObject ?: return@mapNotNull null
                val id = obj["id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val name = obj["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val baseUrl = obj["baseUrl"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val model = obj["model"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val protocolRaw = obj["protocol"]?.jsonPrimitive?.contentOrNull
                val protocol = AiProviderProtocol.entries.firstOrNull { it.name == protocolRaw }
                    ?: AiProviderProtocol.OPENAI_COMPATIBLE
                if (id.isEmpty() || name.isEmpty() || baseUrl.isEmpty() || model.isEmpty()) {
                    null
                } else if (AiBuiltInProviders.byId(id) != null) {
                    null
                } else {
                    AiProviderConfig(
                        id = id,
                        name = name,
                        protocol = protocol,
                        baseUrl = baseUrl,
                        model = model,
                        isBuiltIn = false,
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun encodeCustomProviders(providers: List<AiProviderConfig>): String = buildJsonArray {
        providers.forEach { provider ->
            add(buildJsonObject {
                put("id", provider.id)
                put("name", provider.name)
                put("protocol", provider.protocol.name)
                put("baseUrl", provider.baseUrl)
                put("model", provider.model)
            })
        }
    }.toString()

    companion object {
        val activeProviderKey = stringPreferencesKey("ai_active_provider_id")
        val builtInOverridesKey = stringPreferencesKey("ai_builtin_overrides_json")
        val customProvidersKey = stringPreferencesKey("ai_custom_providers_json")
    }
}
