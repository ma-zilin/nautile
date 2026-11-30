package io.github.mazilin.nautile.data.repository

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import io.github.mazilin.nautile.data.db.dao.AiMemoryDao
import io.github.mazilin.nautile.data.db.entity.AiMemoryEntity
import io.github.mazilin.nautile.domain.ai.AiHarnessOptions
import io.github.mazilin.nautile.domain.ai.AiMemoryItem
import io.github.mazilin.nautile.domain.ai.AiPersonalStore
import io.github.mazilin.nautile.domain.model.AiThinking
import kotlinx.coroutines.flow.first
import org.json.JSONObject

class LocalAiPersonalStore(
    private val preferences: DataStore<Preferences>,
    private val memoryDao: AiMemoryDao,
) : AiPersonalStore {
    override suspend fun options(): AiHarnessOptions {
        val values = preferences.data.first()
        return AiHarnessOptions(
            thinking = AiThinking.entries.firstOrNull { it.name == values[THINKING] } ?: AiThinking.OFF,
            publicWeb = values[PUBLIC_WEB] ?: false,
        )
    }

    override suspend fun saveOptions(options: AiHarnessOptions) {
        preferences.edit { values ->
            values[THINKING] = options.thinking.name
            values[PUBLIC_WEB] = options.publicWeb
        }
    }

    override suspend fun memories(): List<AiMemoryItem> =
        memoryDao.list().map { AiMemoryItem(it.id, it.text) }

    override fun decodeMemoryProposal(arguments: String): String? = runCatching {
        val json = JSONObject(arguments)
        if (json.length() == 1) (json.opt("text") as? String)?.trim()?.takeIf { it.length in 1..300 }
        else null
    }.getOrNull()

    override suspend fun addMemory(text: String) {
        memoryDao.insert(AiMemoryEntity(text = text))
    }

    override suspend fun updateMemory(id: Long, text: String) = memoryDao.update(id, text)
    override suspend fun deleteMemory(id: Long) = memoryDao.delete(id)

    companion object {
        private val THINKING = stringPreferencesKey("ai_thinking")
        private val PUBLIC_WEB = booleanPreferencesKey("ai_public_web")
    }
}
