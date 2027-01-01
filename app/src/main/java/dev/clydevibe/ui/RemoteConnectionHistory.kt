package dev.clydevibe.ui

/** Local history of successful fixed probes. Profile binding is a SHA-256 identity, never a host name. */
internal object RemoteConnectionHistory {
    const val MAX_RECORDS = 32
    const val MAX_PER_DESTINATION = 8
    data class Record(val binding: String, val atMs: Long, val evidence: RemoteConnectionProbe.Evidence)

    private val bindingPattern = Regex("[a-f0-9]{64}")
    fun encode(records: List<Record>): String = bounded(records).joinToString("\n") {
            val e = it.evidence
            "${it.binding}|${it.atMs}|${if (e.directory) 1 else 0}${if (e.git) 1 else 0}${if (e.bash) 1 else 0}${if (e.rsync) 1 else 0}"
        }

    fun decode(text: String): List<Record>? {
        if (text.isEmpty()) return emptyList()
        if (text.length > 4096) return null
        val lines = text.lines()
        if (lines.size > MAX_RECORDS) return null
        val records = lines.map { line ->
            val fields = line.split('|')
            if (fields.size != 3 || !bindingPattern.matches(fields[0]) || !fields[2].matches(Regex("[01]{4}"))) return null
            val time = fields[1].toLongOrNull()?.takeIf { it > 0 } ?: return null
            val b = fields[2]
            Record(fields[0], time, RemoteConnectionProbe.Evidence(b[0] == '1', b[1] == '1', b[2] == '1', b[3] == '1'))
        }
        return records.takeIf { bounded(it) == it }
    }

    fun update(records: List<Record>, record: Record): List<Record> =
        if (!valid(record)) records else bounded(listOf(record) + records)

    fun forDestination(records: List<Record>, binding: String): List<Record> =
        bounded(records).filter { it.binding == binding }

    private fun bounded(records: List<Record>): List<Record> {
        val counts = mutableMapOf<String, Int>()
        return records.filter(::valid).distinctBy { it.binding to it.atMs }
            .sortedByDescending { it.atMs }.filter {
                val count = counts[it.binding] ?: 0
                counts[it.binding] = count + 1
                count < MAX_PER_DESTINATION
            }.take(MAX_RECORDS)
    }

    private fun valid(record: Record): Boolean = bindingPattern.matches(record.binding) && record.atMs > 0
}
