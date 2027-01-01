package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class NuGetLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { parentFile?.mkdirs(); writeText(text) }
    private fun statuses(report: LockfileConsistencyCheck.Report) =
        report.rows.associate { it.name to it.status }

    private fun lockJson(body: String) = """
        {
          "version": 1,
          "dependencies": {
            "net8.0": {
              $body
            }
          }
        }
    """.trimIndent()

    private fun csproj(vararg refs: String) = """
        <Project Sdk="Microsoft.NET.Sdk">
          <ItemGroup>
            ${refs.joinToString("\n    ")}
          </ItemGroup>
        </Project>
    """.trimIndent()

    @Test fun childElementVersionFormMatches() {
        put("App.csproj", csproj("""<PackageReference Include="RangeOpen"><Version>2.0.0</Version></PackageReference>"""))
        put("packages.lock.json", lockJson(""" "RangeOpen": { "type": "Direct", "requested": "[2.0.0, )", "resolved": "2.0.0" } """))
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses(report)["RangeOpen"])
    }

    @Test fun comparesDirectPackageReferences() {
        put("App.csproj", csproj(
            """<PackageReference Include="Exact" Version="1.0.0" />""",
            """<PackageReference Include="RangeOpen"><Version>2.0.0</Version></PackageReference>""",
            """<PackageReference Include="RangeExact" Version="3.0.0" />""",
            """<PackageReference Include="Different" Version="4.0.0" />""",
            """<PackageReference Include="Missing" Version="5.0.0" />""",
            """<PackageReference Include="UncheckedManifest" Version="[6.0.0,8.0)" />""",
            """<PackageReference Include="UncheckedLock" Version="7.0.0" />""",
            """<PackageReference Include="OnlyTransitive" Version="8.0.0" />""",
        ))
        put(
            "packages.lock.json",
            lockJson(
                """
                "Exact": { "type": "Direct", "requested": "1.0.0", "resolved": "1.0.0" },
                "RangeOpen": { "type": "Direct", "requested": "[2.0.0, )", "resolved": "2.0.0" },
                "RangeExact": { "type": "Direct", "requested": "[3.0.0]", "resolved": "3.0.0" },
                "Different": { "type": "Direct", "requested": "4.1.0", "resolved": "4.1.0" },
                "UncheckedLock": { "type": "Direct", "requested": "(7.0.0, )", "resolved": "7.0.0" },
                "OnlyTransitive": { "type": "Transitive", "resolved": "8.0.0" }
                """.trimIndent(),
            ),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val s = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, s["Exact"])
        assertEquals(LockfileConsistencyCheck.Status.MATCH, s["RangeOpen"])
        assertEquals(LockfileConsistencyCheck.Status.MATCH, s["RangeExact"])
        assertEquals(LockfileConsistencyCheck.Status.DIFFERENT, s["Different"])
        assertEquals(LockfileConsistencyCheck.Status.MISSING_FROM_LOCK, s["Missing"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, s["UncheckedManifest"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, s["UncheckedLock"])
        assertEquals(LockfileConsistencyCheck.Status.MISSING_FROM_LOCK, s["OnlyTransitive"])
        assertTrue(report.notes.any { it.contains("No dotnet or NuGet command was executed") })
        assertFalse(report.toString().contains("4.1.0"))
    }

    @Test fun matchesPackageNameCaseInsensitively() {
        put("App.csproj", csproj("""<PackageReference Include="Newtonsoft.Json" Version="13.0.3" />"""))
        put(
            "packages.lock.json",
            lockJson(
                """"newtonsoft.json": { "type": "Direct", "requested": "13.0.3", "resolved": "13.0.3" }""",
            ),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val row = report.rows.single { it.ecosystem == "NuGet" }
        assertEquals("Newtonsoft.Json", row.name)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, row.status)
    }

    @Test fun duplicateManifestNamesFailClosed() {
        put(
            "App.csproj",
            csproj(
                """<PackageReference Include="Dup" Version="1.0.0" />""",
                """<PackageReference Include="dup" Version="2.0.0" />""",
            ),
        )
        put("packages.lock.json", lockJson(""" "Dup": { "type": "Direct", "requested": "1.0.0", "resolved": "1.0.0" } """))
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("NuGet: comparison unavailable") })
        assertTrue(report.rows.none { it.ecosystem == "NuGet" })
    }

    @Test fun duplicateLockNamesFailClosed() {
        put("App.csproj", csproj("""<PackageReference Include="Pkg" Version="1.0.0" />"""))
        put(
            "packages.lock.json",
            """
            {
              "version": 1,
              "dependencies": {
                "net8.0": {
                  "Pkg": { "type": "Direct", "requested": "1.0.0", "resolved": "1.0.0" },
                  "pkg": { "type": "Direct", "requested": "1.0.0", "resolved": "1.0.0" }
                }
              }
            }
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("NuGet: comparison unavailable") })
        assertTrue(report.rows.none { it.ecosystem == "NuGet" })
    }

    @Test fun unsupportedLockVersionFailsClosed() {
        put("App.csproj", csproj("""<PackageReference Include="Foo" Version="1.0.0" />"""))
        put(
            "packages.lock.json",
            """
            {
              "version": 2,
              "dependencies": {
                "net8.0": {
                  "Foo": { "type": "Direct", "requested": "1.0.0", "resolved": "1.0.0" }
                }
              }
            }
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("NuGet: comparison unavailable") })
        assertTrue(report.rows.isEmpty())
    }

    @Test fun multipleRootCsprojFailClosed() {
        put("A.csproj", csproj("""<PackageReference Include="Foo" Version="1.0.0" />"""))
        put("B.csproj", csproj())
        put("packages.lock.json", lockJson(""" "Foo": { "type": "Direct", "requested": "1.0.0", "resolved": "1.0.0" } """))
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.contains("exactly one root *.csproj") })
        assertTrue(report.rows.none { it.ecosystem == "NuGet" })
    }

    @Test fun directoryPackagesPropsFailsClosed() {
        put("App.csproj", csproj("""<PackageReference Include="Foo" Version="1.0.0" />"""))
        put("Directory.Packages.props", """<Project><ItemGroup /></Project>""")
        put("packages.lock.json", lockJson(""" "Foo": { "type": "Direct", "requested": "1.0.0", "resolved": "1.0.0" } """))
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.contains("Directory.Packages.props") })
        assertTrue(report.rows.none { it.ecosystem == "NuGet" })
    }

    @Test fun symlinkedLockFailsClosed() {
        put("App.csproj", csproj("""<PackageReference Include="Foo" Version="1.0.0" />"""))
        val target = File(temp.root, "packages.lock.target.json")
        target.writeText(lockJson(""" "Foo": { "type": "Direct", "requested": "1.0.0", "resolved": "1.0.0" } """))
        Files.createSymbolicLink(File(temp.root, "packages.lock.json").toPath(), target.toPath())
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("NuGet: comparison unavailable") })
        assertTrue(report.rows.none { it.ecosystem == "NuGet" })
    }

    @Test fun absentPackagesLockDoesNotRunNuGetCheck() {
        put("App.csproj", csproj("""<PackageReference Include="Foo" Version="1.0.0" />"""))
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.single().startsWith("No supported root manifest"))
        assertTrue(report.rows.none { it.ecosystem == "NuGet" })
        assertFalse(report.notes.any { it.startsWith("NuGet:") })
    }

    @Test fun csprojWithLockIsSupportedManifest() {
        put("App.csproj", csproj("""<PackageReference Include="Foo" Version="1.0.0" />"""))
        put("packages.lock.json", lockJson(""" "Foo": { "type": "Direct", "requested": "1.0.0", "resolved": "1.0.0" } """))
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertFalse(report.notes.any { it.startsWith("No supported root manifest") })
        assertEquals(1, report.rows.count { it.ecosystem == "NuGet" })
    }

    @Test fun wildcardManifestVersionIsUnchecked() {
        put("App.csproj", csproj("""<PackageReference Include="Foo" Version="1.0.*" />"""))
        put("packages.lock.json", lockJson(""" "Foo": { "type": "Direct", "requested": "1.0.0", "resolved": "1.0.0" } """))
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses(report)["Foo"])
    }

    @Test fun conditionalPackageReferenceIsUnchecked() {
        put("App.csproj", csproj("""<PackageReference Include="Foo" Version="1.0.0" Condition="'$(TargetFramework)' == 'net8.0'" />"""))
        put("packages.lock.json", lockJson(""" "Foo": { "type": "Direct", "requested": "1.0.0", "resolved": "1.0.0" } """))
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses(report)["Foo"])
    }

    @Test fun privateAssetsAttributeStillComparesVersion() {
        put("App.csproj", csproj("""<PackageReference Include="Foo" Version="1.0.0" PrivateAssets="all" />"""))
        put("packages.lock.json", lockJson(""" "Foo": { "type": "Direct", "requested": "[1.0.0, )", "resolved": "1.0.0" } """))
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses(report)["Foo"])
    }

    @Test fun symlinkedCsprojFailsClosed() {
        val target = File(temp.root, "App.csproj.target")
        target.writeText(csproj("""<PackageReference Include="Foo" Version="1.0.0" />"""))
        Files.createSymbolicLink(File(temp.root, "App.csproj").toPath(), target.toPath())
        put("packages.lock.json", lockJson(""" "Foo": { "type": "Direct", "requested": "1.0.0", "resolved": "1.0.0" } """))
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("NuGet: comparison unavailable") })
        assertTrue(report.rows.none { it.ecosystem == "NuGet" })
    }

    @Test fun duplicateLockJsonKeysFailClosed() {
        put("App.csproj", csproj("""<PackageReference Include="Foo" Version="1.0.0" />"""))
        put(
            "packages.lock.json",
            """
            {
              "version": 1,
              "version": 1,
              "dependencies": {
                "net8.0": {
                  "Foo": { "type": "Direct", "requested": "1.0.0", "resolved": "1.0.0" }
                }
              }
            }
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("NuGet: comparison unavailable") })
        assertTrue(report.rows.none { it.ecosystem == "NuGet" })
    }
}