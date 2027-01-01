package dev.clydevibe.term

/** Read-only dependency explanations. Depth is the shortest number of links from the task. */
internal object TaskDependencyImpact {
    data class Link(val id: String, val depth: Int)
    data class Report(val prerequisites: List<Link>, val dependents: List<Link>,
                      val directBlockers: List<Link>, val rootBlockers: List<Link>)

    fun inspect(entries: List<TaskInbox.Entry>, entry: TaskInbox.Entry): Report? {
        if (!TaskInbox.validGraph(entries) || entries.none { it == entry }) return null
        val byId = entries.associateBy { it.id }
        val reverse = mutableMapOf<String, MutableList<String>>()
        entries.forEach { task ->
            task.prerequisites.forEach { parent -> reverse.getOrPut(parent) { mutableListOf() }.add(task.id) }
        }
        fun walk(neighbors: (String) -> Collection<String>): List<Link> {
            val seen = mutableSetOf(entry.id)
            val queue = ArrayDeque<Link>()
            val result = mutableListOf<Link>()
            fun enqueue(id: String, depth: Int) {
                neighbors(id).sorted().forEach { next ->
                    if (seen.add(next)) queue.addLast(Link(next, depth + 1))
                }
            }
            enqueue(entry.id, 0)
            while (queue.isNotEmpty()) {
                val link = queue.removeFirst()
                result.add(link)
                enqueue(link.id, link.depth)
            }
            return result
        }
        fun incompleteParents(id: String): List<String> = byId.getValue(id).prerequisites
            .filter { byId.getValue(it).state != TaskInbox.State.COMPLETE }
        val unresolved = walk(::incompleteParents)
        return Report(walk { byId.getValue(it).prerequisites }, walk { reverse[it].orEmpty() },
            unresolved.filter { it.depth == 1 }, unresolved.filter { incompleteParents(it.id).isEmpty() })
    }
}
