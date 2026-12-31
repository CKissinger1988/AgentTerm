package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PortableWorkspaceProfilesTest {
    private val records = SessionKind.entries.flatMap {
        listOf(PortableWorkspaceProfiles.Entry(it, false), PortableWorkspaceProfiles.Entry(it, true))
    }

    @Test fun strictRoundTripAndBoundedInput() {
        val encoded = PortableWorkspaceProfiles.encode(records)!!
        assertEquals(records, PortableWorkspaceProfiles.decode(encoded))
        assertEquals(records, PortableWorkspaceProfiles.read(encoded.byteInputStream()))
        assertEquals(records, PortableWorkspaceProfiles.decode(encoded.replace("\n", "\r\n")))
        assertNull(PortableWorkspaceProfiles.encode(emptyList()))
        assertNull(PortableWorkspaceProfiles.encode(List(65) { records.first() }))
        assertNull(PortableWorkspaceProfiles.decode(encoded + "SHELL LOCAL command\n"))
        assertNull(PortableWorkspaceProfiles.decode(encoded.replace("CODEX", "UNKNOWN")))
        assertNull(PortableWorkspaceProfiles.decode(encoded.replace("REMOTE", "remote")))
        assertNull(PortableWorkspaceProfiles.decode(encoded + "\n"))
        assertNull(PortableWorkspaceProfiles.read(ByteArray(4097) { 65 }.inputStream()))
        assertNull(PortableWorkspaceProfiles.read((encoded + "é").byteInputStream()))
    }

    @Test fun importIsAppendOnlyAndNeverAutomaticallyLaunches() {
        val original = JSONObject().put("id", "old").put("taskNotes", "private").toString()
        val existing = setOf(original, "malformed")
        val result = PortableWorkspaceProfiles.append(existing, records, "Review", "/root/project")!!
        assertTrue(result.containsAll(existing))
        val added = (result - existing).map(::JSONObject)
        assertEquals(records.size, added.size)
        assertEquals(records.size, added.map { it.getString("id") }.distinct().size)
        assertTrue(added.none { it.getString("id") == "old" })
        assertTrue(added.none(PortableWorkspaceProfiles::allowsAutomaticLaunch))
        assertTrue(PortableWorkspaceProfiles.allowsAutomaticLaunch(JSONObject(original)))
        assertTrue(added.all { it.getString("workingDirectory") == "/root/project" && !it.has("taskNotes") })
        assertEquals(records.count { it.remote }, added.count { it.getBoolean("remoteLaunchRequiresReview") })
        assertTrue(added.filter { it.getBoolean("remoteLaunchRequiresReview") }
            .all { it.getString("remoteProjectPath") == "/root/project" })
        val second = PortableWorkspaceProfiles.append(result, records, "Review", "/root/project")!!
        assertEquals(result.size + records.size, second.size)
    }

    @Test fun optionalGeometryIsBoundedAndLocalOnly() {
        val local = PortableWorkspaceProfiles.Entry(SessionKind.SHELL, false, PortableWorkspaceProfiles.Size(132, 44))
        val remote = PortableWorkspaceProfiles.Entry(SessionKind.SHELL, true)
        val entries = listOf(local, remote)
        val encoded = PortableWorkspaceProfiles.encode(entries)!!
        assertTrue(encoded.startsWith("ClydeVibe workspace profiles v2"))
        assertEquals(entries, PortableWorkspaceProfiles.read(encoded.byteInputStream()))
        assertTrue(PortableWorkspaceProfiles.encode(records)!!.startsWith("ClydeVibe workspace profiles v1"))
        for (bad in listOf("301x44", "132x4", "0x0", "80x201", "80x24 run", "080x24")) {
            assertNull(PortableWorkspaceProfiles.decode(encoded.replace("132x44", bad)))
        }
        assertNull(PortableWorkspaceProfiles.decode(encoded.replace("REMOTE -", "REMOTE 80x24")))
        assertNull(PortableWorkspaceProfiles.encode(listOf(local.copy(remote = true))))
        val restored = PortableWorkspaceProfiles.append(emptySet(), entries, "Review", "/root")!!.map(::JSONObject)
        val item = restored.single { it.has("cols") }
        assertEquals(132, item.getInt("cols"))
        assertEquals(44, item.getInt("rows"))
        assertTrue(restored.none(PortableWorkspaceProfiles::allowsAutomaticLaunch))
        assertTrue(restored.none { it.has("remoteProfileBinding") })
    }
}
