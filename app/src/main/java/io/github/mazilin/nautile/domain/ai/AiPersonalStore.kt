package io.github.mazilin.nautile.domain.ai

interface AiPersonalStore {
    suspend fun options(): AiHarnessOptions = AiHarnessOptions()
    suspend fun saveOptions(options: AiHarnessOptions) {}
    suspend fun memories(): List<AiMemoryItem> = emptyList()
    /** 仅接受工具约定的具体字段。 */
    fun decodeMemoryProposal(arguments: String): String? = null
    suspend fun addMemory(text: String) {}
    suspend fun updateMemory(id: Long, text: String) {}
    suspend fun deleteMemory(id: Long) {}
}
