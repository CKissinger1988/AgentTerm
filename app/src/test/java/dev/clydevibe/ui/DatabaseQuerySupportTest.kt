package dev.clydevibe.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class DatabaseQuerySupportTest {
    @Test fun acceptsReadOnlySelectAndExplainQueries() {
        assertEquals("SELECT 1", DatabaseQuerySupport.validateReadOnlyQuery(" SELECT 1; "))
        assertEquals("EXPLAIN QUERY PLAN SELECT * FROM users", DatabaseQuerySupport.validateReadOnlyQuery("EXPLAIN QUERY PLAN SELECT * FROM users"))
    }

    @Test fun rejectsMutatingAndAdministrativeStatements() {
        listOf("INSERT INTO users VALUES (1)", "UPDATE users SET name='x'", "DELETE FROM users", "DROP TABLE users", "PRAGMA journal_mode=WAL", "CREATE TABLE x(id INTEGER)").forEach { sql ->
            assertThrows(IllegalArgumentException::class.java) { DatabaseQuerySupport.validateReadOnlyQuery(sql) }
        }
    }

    @Test fun rejectsMultipleStatementsAndEmptyInput() {
        assertThrows(IllegalArgumentException::class.java) { DatabaseQuerySupport.validateReadOnlyQuery("SELECT 1; DELETE FROM users") }
        assertThrows(IllegalArgumentException::class.java) { DatabaseQuerySupport.validateReadOnlyQuery("  ") }
        assertThrows(IllegalArgumentException::class.java) { DatabaseQuerySupport.validateReadOnlyQuery("SELECT " + "x".repeat(10001)) }
    }
}
