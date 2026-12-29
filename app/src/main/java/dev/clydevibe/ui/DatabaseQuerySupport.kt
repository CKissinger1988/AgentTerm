package dev.clydevibe.ui

object DatabaseQuerySupport {
    fun validateReadOnlyQuery(raw: String): String {
        val query = raw.trim().removeSuffix(";").trim()
        require(query.isNotEmpty()) { "Enter a SQL query." }
        require(query.length <= 10000) { "Query is limited to 10,000 characters." }
        require(!query.contains(';')) { "Only one SQL statement is allowed." }
        require(Regex("(?is)^(SELECT|EXPLAIN)\\b").containsMatchIn(query)) {
            "Only read-only SELECT and EXPLAIN queries are allowed."
        }
        return query
    }
}
