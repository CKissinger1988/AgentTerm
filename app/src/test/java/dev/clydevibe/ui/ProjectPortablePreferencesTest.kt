package dev.clydevibe.ui

import dev.clydevibe.term.WorkspaceProfileV3
import org.junit.Assert.*
import org.junit.Test

class ProjectPortablePreferencesTest {
    @Test fun roundTripOnlyAllowlistedSettings() {
        val settings = ProjectPortablePreferences.Settings(true, true, setOf("git", "java"),
            RunEnvironmentObservation.Target.ANDROID_DEBUG)
        val payload = ProjectPortablePreferences.encode(settings)!!
        assertEquals(settings, ProjectPortablePreferences.decode(payload))
        assertNull(ProjectPortablePreferences.encode(settings.copy(required = setOf("private_token"))))
        assertNull(ProjectPortablePreferences.decode(payload.replace("git.java", "git.unknown")))
        assertNull(ProjectPortablePreferences.decode(payload.replace("git.java", "git.git")))
        val empty = settings.copy(split = false, captureTools = false, required = emptySet())
        assertEquals(empty, ProjectPortablePreferences.decode(ProjectPortablePreferences.encode(empty)!!))
    }

    @Test fun rejectsMixedAndUnknownProfiles() {
        val profile = WorkspaceProfileV3.Profile(WorkspaceProfileV3.LayoutPreference.IDE,
            toolSettings = mapOf("capture_tools" to "yes", "required_tools" to "none",
                "declared_target" to "WEB", "token" to "private"))
        assertNull(ProjectPortablePreferences.decode(WorkspaceProfileV3.encode(profile)!!))
        assertNull(ProjectPortablePreferences.decode(WorkspaceProfileV3.encode(profile.copy(
            failoverOrder = "CODEX", toolSettings = profile.toolSettings - "token"))!!))
    }
}
