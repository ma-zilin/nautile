package io.github.mazilin.nautile.platform.network

import android.content.Context
import io.github.mazilin.nautile.domain.ai.AiDiagnostics
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** 只写应用私有且不参与备份的目录。每份文件最多 64 KiB，最多保留两份。 */
class PrivateFileAiDiagnostics internal constructor(
    private val directory: File,
    private val ioDispatcher: CoroutineDispatcher,
) : AiDiagnostics {
    constructor(context: Context, ioDispatcher: CoroutineDispatcher = Dispatchers.IO) :
        this(context.applicationContext.noBackupFilesDir, ioDispatcher)

    override suspend fun record(event: AiDiagnostics.Event) = withContext(ioDispatcher) {
        val row = listOf(
            System.currentTimeMillis(), event.kind.name, event.wireBytes,
            event.droppedHistoryRounds, event.status, event.elapsedMillis, event.error?.name,
            event.thinking?.name, event.publicWeb, event.exceptionType,
        ).joinToString(separator = "\t", postfix = "\n") { it?.toString().orEmpty() }
        val bytes = row.toByteArray(Charsets.UTF_8)
        synchronized(fileLock) {
            val current = File(directory, "ai-diagnostics.log")
            val previous = File(directory, "ai-diagnostics.log.1")
            if (current.length() + bytes.size > FILE_LIMIT_BYTES) {
                if (previous.exists() && !previous.delete()) return@synchronized
                if (!current.renameTo(previous)) return@synchronized
            }
            current.appendBytes(bytes)
        }
    }

    private companion object {
        const val FILE_LIMIT_BYTES = 64 * 1024L
        val fileLock = Any()
    }
}
