package dev.clydevibe.term

/** Read-only dependency explanations. Depth is the shortest number of links from the task. */
internal object TaskDependencyImpact {
    data class Link(val id: String, val depth: Int)
    data class Report(val prerequisites: List<Link>, val dependents: List<Link>,
                      val directBlockers: List<Link>, val rootBlockers: List<Link>)

    data class Edge(val prerequisite: String, val dependent: String, val blocksPreparation: Boolean)
    data class Graph(val nodes: List<String>, val edges: List<Edge>)

    /** Induced graph of the selected task and all reachable upstream/downstream tasks. */
    fun graph(entries: List<TaskInbox.Entry>, entry: TaskInbox.Entry): Graph? {
        val impact = inspect(entries, entry) ?: return null
        val nodes = (listOf(entry.id) + impact.prerequisites.map { it.id } + impact.dependents.map { it.id }).distinct()
        val byId = entries.associateBy { it.id }
        val edges = nodes.flatMap { dependent ->
            byId.getValue(dependent).prerequisites.filter { it in nodes }.sorted().map { prerequisite ->
                Edge(prerequisite, dependent, byId.getValue(prerequisite).state != TaskInbox.State.COMPLETE &&
                    byId.getValue(dependent).state == TaskInbox.State.QUEUED)
            }
        }
        return Graph(nodes, edges)
    }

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
