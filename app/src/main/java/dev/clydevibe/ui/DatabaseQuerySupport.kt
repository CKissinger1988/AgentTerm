package dev.clydevibe.ui

object DatabaseQuerySupport {
    fun validateWriteStatement(raw: String): String {
        val query = raw.trim().removeSuffix(";").trim()
        require(query.isNotEmpty()) { "Enter a SQL statement." }
        require(query.length <= 10000) { "Statement is limited to 10,000 characters." }
        require(!query.contains('\u0000')) { "NUL characters are not allowed." }
        require(isSingleStatement(query)) { "Only one SQL statement is allowed; SQL comments are not accepted in write mode." }
        require(Regex("(?is)^(INSERT|UPDATE|DELETE|REPLACE|CREATE|ALTER|DROP)\\b").containsMatchIn(query)) {
            "Write mode accepts only INSERT, UPDATE, DELETE, REPLACE, CREATE, ALTER, or DROP statements."
        }
        return query
    }

    private fun isSingleStatement(sql: String): Boolean {
        var quote: Char? = null
        var index = 0
        while (index < sql.length) {
            val current = sql[index]
            val next = sql.getOrNull(index + 1)
            if (quote != null) {
                if (current == quote) {
                    if (next == quote) index++ else quote = null
                }
            } else {
                when {
                    current == '\'' || current == '"' || current == '`' -> quote = current
                    current == '[' -> quote = ']'
                    current == ';' -> return false
                    current == '-' && next == '-' -> return false
                    current == '/' && next == '*' -> return false
                }
            }
            index++
        }
        return quote == null
    }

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
