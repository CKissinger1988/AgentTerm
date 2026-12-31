package dev.clydevibe.ui

import java.io.File
import java.util.UUID

/** A private cache snapshot survives configuration changes without putting output in the state Bundle. */
internal object TerminalTranscriptSnapshot {
    private val namePattern = Regex("terminal-transcript-[0-9a-f-]{36}\\.txt")
    private const val MAX_CHARS = 1_000_000
    private const val MAX_BYTES = 4_000_000L
    private const val MAX_AGE_MS = 24L * 60 * 60 * 1000

    /** Keep the newest bounded transcript. Export is user-directed and is not redacted. */
    fun boundedExport(text: String): String =
        if (text.length <= MAX_CHARS) text else text.takeLast(MAX_CHARS)

    fun create(cache: File, text: String): File {
        require(text.length <= MAX_CHARS)
        val file = File(cache, "terminal-transcript-${UUID.randomUUID()}.txt")
        check(file.createNewFile())
        try {
            file.writeText(text, Charsets.UTF_8)
            return file
        } catch (failure: Exception) {
            file.delete()
            throw failure
        }
    }

    fun resolve(cache: File, name: String?): File? {
        if (name == null || !namePattern.matches(name)) return null
        return runCatching {
            val file = File(cache.canonicalFile, name)
            file.takeIf { it.canonicalFile == it && it.isFile && it.length() in 1L..MAX_BYTES }
        }.getOrNull()
    }

    fun prune(cache: File, keep: String?, now: Long = System.currentTimeMillis()) {
        runCatching {
            cache.listFiles()?.forEach { candidate ->
                if (candidate.name != keep && namePattern.matches(candidate.name) &&
                    candidate.lastModified() in 1L until (now - MAX_AGE_MS)) {
                    candidate.delete()
                }
            }
        }
    }
}
