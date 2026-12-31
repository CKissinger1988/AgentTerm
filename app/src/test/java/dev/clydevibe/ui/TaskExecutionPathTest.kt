package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Test

class TaskExecutionPathTest {
    @Test fun extractsFailedTasksTrailLocationsTestsAndExceptionsWithBounds() {
        val output = """
            > Task :app:preBuild UP-TO-DATE
            > Task :app:compileDebugKotlin FAILED
            e: src/main/java/demo/Main.kt:12:5: Unresolved reference: missing
            src/main/c/Main.c:8:2: error: undeclared identifier x
            src/app.ts(4,9): error TS2322: Type 'string' is not assignable to type 'number'.
              --> src/lib.rs:7:1
            Traceback (most recent call last):
              File "pkg/module.py", line 22, in run
            com.example.FooTest > bar() FAILED
            Caused by: java.lang.IllegalStateException: bad state
            java.lang.IllegalArgumentException: token=private-token
            Execution failed for task ':app:compileDebugKotlin'.
            BUILD FAILED
        """.trimIndent()
        val analysis = TaskExecutionPath.analyze(output)
        assertEquals(listOf(":app:compileDebugKotlin"), analysis.failedTasks)
        assertEquals(listOf(":app:preBuild UP-TO-DATE", ":app:compileDebugKotlin FAILED"), analysis.taskTrail)
        val locs = analysis.sourceLocations
        assertEquals(5, locs.size)
        assertEquals(TaskExecutionPath.SourceLocation("src/main/java/demo/Main.kt", 12, 5, "Unresolved reference: missing"), locs[0])
        assertEquals(TaskExecutionPath.SourceLocation("src/main/c/Main.c", 8, 2, "undeclared identifier x"), locs[1])
        assertEquals("src/app.ts", locs[2].path)
        assertEquals(4, locs[2].line)
        assertEquals(9, locs[2].column)
        assertTrue(locs[2].clue.startsWith("TS2322:"))
        assertEquals("src/lib.rs", locs[3].path)
        assertEquals(TaskExecutionPath.SourceLocation("pkg/module.py", 22, null, "Python frame: run"), locs[4])
        assertEquals("com.example.FooTest > bar()", analysis.testFailures.single().identity)
        assertEquals(2, analysis.exceptionChain.size)
        val rendered = TaskExecutionPath.render(analysis)
        assertTrue(rendered.contains("src/main/java/demo/Main.kt:12:5"))
        assertTrue(rendered.contains("Task trail"))
        assertFalse(rendered.contains("private-token"))
        assertTrue(rendered.contains("not a verified root cause"))
    }

    @Test fun refusesUnsafePathsAbsentEvidenceAndOversizedOutput() {
        val unsafe = """
            e: ../secret.kt:1:1: hidden
            e: /abs/Path.kt:2:2: absolute
            e: C:/drive/Path.kt:3:3: drive
            e: src/ok.kt:99999999:1: line too large
            e: .hidden/File.kt:4:4: hidden
            src/app.ts(0,1): error TS1: line zero
            test.c:12: error: fine location
        """.trimIndent()
        val analysis = TaskExecutionPath.analyze(unsafe)
        assertEquals(listOf("test.c"), analysis.sourceLocations.map { it.path })
        val empty = TaskExecutionPath.analyze("BUILD SUCCESSFUL\n0 errors")
        assertTrue(empty.failedTasks.isEmpty())
        assertTrue(empty.sourceLocations.isEmpty())
        assertTrue(TaskExecutionPath.render(empty).contains("none identified"))
        val huge = "> Task :x:compile FAILED\n" + "x".repeat(70_000)
        val bounded = TaskExecutionPath.analyze(huge)
        assertEquals(listOf(":x:compile"), bounded.failedTasks)
    }

    @Test fun limitsLocationsTestsAndTaskTrail() {
        val lines = buildString {
            repeat(40) { appendLine("> Task :m:t$it") }
            appendLine("> Task :m:last FAILED")
            repeat(60) { appendLine("src/File$it.kt:${it + 1}:1: error: bad$it") }
            repeat(30) { appendLine("com.example.Test > case$it() FAILED") }
        }
        val analysis = TaskExecutionPath.analyze(lines)
        assertEquals(12, analysis.taskTrail.size)
        assertEquals(":m:last FAILED", analysis.taskTrail.last())
        assertEquals(40, analysis.sourceLocations.size)
        assertEquals(20, analysis.testFailures.size)
        val rendered = TaskExecutionPath.render(analysis)
        assertTrue(rendered.contains("Only the first 20 of 40 locations"))
        assertTrue(rendered.contains("Only the first 10 failed tests"))
        assertTrue(rendered.length < 5_000)
    }
    @Test fun boundsFailedTasksFromGradleTaskStatusLines() {
        val output = (1..200).joinToString("\n") { "> Task :app:task$it FAILED" }
        val analysis = TaskExecutionPath.analyze(output)
        assertEquals(80, analysis.failedTasks.size)
        assertEquals(12, analysis.taskTrail.size)
    }

    @Test fun extractsMavenCompilerAndPytestShortSummaryCluesSafelyAndBoundedly() {
        val log = buildString {
            appendLine("[ERROR] src/main/java/demo/App.java:[17,9] cannot find symbol")
            appendLine("[ERROR] /tmp/project/src/main/java/demo/Absolute.java:[2,3] absolute")
            appendLine("[ERROR] ../outside/Hidden.java:[3,4] traversal")
            appendLine("[ERROR] src/main/java/demo/Malformed.java:[bad,2] malformed")
            appendLine("[ERROR] src/main/java/demo/MissingColumn.java:[5,] malformed")
            appendLine("FAILED tests/unit/test_api.py::TestClient::test_fetch[private-token] - assertion details")
            appendLine("FAILED /tmp/test_api.py::test_absolute - hidden")
            appendLine("FAILED ../test_api.py::test_traversal - hidden")
            appendLine("FAILED tests/unit/test_api.py:: - malformed")
            appendLine("FAILED tests/unit/test_api.py::test_unclosed[private-token - malformed")
            appendLine("FAILED tests/unit/test_api.py::test_nested[one[two]] - malformed")
            appendLine("FAILED tests/unit/test_api.py::TestClient::::test_bad - malformed")
            appendLine("FAILED tests/unit/test_api.py::test_bad[]tail - malformed")
            appendLine("FAILED tests/unit/test_api.py test_plain - no node separator")
            appendLine("FAILED tests/unit/not_python.txt::test_not_py - not a pytest path")
            appendLine("FAILED tests\\unit\\test_windows.py::TestClient::test_fetch[private-token] - windows path")
            repeat(25) { appendLine("FAILED tests/unit/test_case.py::test_$it - details") }
            repeat(5) { appendLine("FAILED tests/unit/test_case.py::test_0 - duplicate") }
        }
        val result = TaskExecutionPath.analyze(log)
        assertEquals(listOf("src/main/java/demo/App.java"), result.sourceLocations.map { it.path })
        assertEquals(TaskExecutionPath.SourceLocation("src/main/java/demo/App.java", 17, 9, "cannot find symbol"), result.sourceLocations.single())
        assertEquals(20, result.testFailures.size)
        assertEquals("tests/unit/test_api.py::TestClient::test_fetch[parameter]", result.testFailures.first().identity)
        assertEquals("tests/unit/test_windows.py::TestClient::test_fetch[parameter]", result.testFailures[1].identity)
        assertEquals(1, result.testFailures.count { it.identity == "tests/unit/test_case.py::test_0" })
        assertTrue(result.testFailures.none { it.identity.startsWith("/") || ".." in it.identity })
        assertFalse(TaskExecutionPath.render(result).contains("assertion details"))
        assertFalse(TaskExecutionPath.render(result).contains("private-token"))
    }

    @Test fun extractsOnlyExplicitGradleCycleEdgesAndKeepsSiblingParents() {
        val log = """
            > Task :app:unrelated
            Circular dependency between the following tasks:
            :app:compile
            +--- :lib:jar
            |    \--- :app:compile (*)
            \--- :other:task
                 \--- :app:compile (*)

            \--- :unrelated
        """.trimIndent()
        val result = TaskExecutionPath.analyze(log)
        assertEquals(listOf(":app:compile", ":lib:jar", ":app:compile", ":other:task"),
            result.cycleEdges.map { it.task })
        assertEquals(listOf(":lib:jar", ":app:compile", ":other:task", ":app:compile"),
            result.cycleEdges.map { it.dependency })
        assertTrue(TaskExecutionPath.render(result).contains(":lib:jar → :app:compile"))
        assertTrue(TaskExecutionPath.analyze("> Task :a\n> Task :b FAILED").cycleEdges.isEmpty())
    }

    @Test fun rejectsBrokenTreesAndDoesNotJoinPathsAcrossFormatCharacters() {
        val header = "Circular dependency between the following tasks:\n:a\n"
        assertTrue(TaskExecutionPath.analyze(header + "     +--- :missingParent").cycleEdges.isEmpty())
        assertTrue(TaskExecutionPath.analyze("e: src/ma\u202Ein.kt:2:1: example").sourceLocations.isEmpty())
        val many = (1..60).joinToString("\n") { "+--- :task$it" }
        assertEquals(20, TaskExecutionPath.analyze(header + many).cycleEdges.size)
    }
}
