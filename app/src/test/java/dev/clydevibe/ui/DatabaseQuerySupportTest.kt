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

    @Test fun acceptsSingleExplicitWriteStatements() {
        assertEquals("INSERT INTO users(name) VALUES ('a;b')", DatabaseQuerySupport.validateWriteStatement("INSERT INTO users(name) VALUES ('a;b');"))
        assertEquals("UPDATE users SET name='updated' WHERE id=1", DatabaseQuerySupport.validateWriteStatement("UPDATE users SET name='updated' WHERE id=1"))
        assertEquals("CREATE TABLE notes(id INTEGER PRIMARY KEY)", DatabaseQuerySupport.validateWriteStatement("CREATE TABLE notes(id INTEGER PRIMARY KEY)"))
        assertEquals("DROP TABLE old_notes", DatabaseQuerySupport.validateWriteStatement("DROP TABLE old_notes"))
    }

    @Test fun rejectsAdministrativeAndTransactionControlStatementsInWriteMode() {
        listOf(
            "SELECT * FROM users", "PRAGMA journal_mode=WAL", "ATTACH DATABASE 'x' AS x",
            "DETACH DATABASE x", "VACUUM", "BEGIN", "COMMIT", "ROLLBACK", "WITH x AS (SELECT 1) UPDATE users SET id=2"
        ).forEach { sql -> assertThrows(IllegalArgumentException::class.java) { DatabaseQuerySupport.validateWriteStatement(sql) } }
    }

    @Test fun rejectsMultipleStatementsCommentsNulAndOversizedWrites() {
        listOf(
            "INSERT INTO users VALUES (1); DELETE FROM users",
            "UPDATE users SET name='x' -- hidden comment",
            "UPDATE users SET name='x' /* comment */",
            "INSERT INTO users VALUES ('x'\u0000)"
        ).forEach { sql -> assertThrows(IllegalArgumentException::class.java) { DatabaseQuerySupport.validateWriteStatement(sql) } }
        assertThrows(IllegalArgumentException::class.java) {
            DatabaseQuerySupport.validateWriteStatement("INSERT INTO x VALUES ('" + "x".repeat(10001) + "')")
        }
    }

    @Test fun rejectsMultipleStatementsAndEmptyInput() {
        assertThrows(IllegalArgumentException::class.java) { DatabaseQuerySupport.validateReadOnlyQuery("SELECT 1; DELETE FROM users") }
        assertThrows(IllegalArgumentException::class.java) { DatabaseQuerySupport.validateReadOnlyQuery("  ") }
        assertThrows(IllegalArgumentException::class.java) { DatabaseQuerySupport.validateReadOnlyQuery("SELECT " + "x".repeat(10001)) }
    }
}
