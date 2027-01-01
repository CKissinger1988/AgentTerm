package dev.clydevibe.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.spec.SecretKeySpec

class RemoteTaskRecipePolicyTest {
    private val key = SecretKeySpec(ByteArray(32) { (it * 13 + 5).toByte() }, "AES")
    private val profile = RemoteSshProfile("build.example.org", "builder", 2222, "/srv/projects/mobile")
    private val project = RemoteTaskRecipePolicy.projectBinding("/data/user/0/dev.clydevibe/rootfs/root/project")
    private val commands = listOf("./gradlew assembleDebug", "./gradlew testDebugUnitTest")

    private fun save(name: String = "Android checks") = RemoteTaskRecipePolicy.save(
        emptyList(), name, project, profile, commands, 1_800_000_000_000L, key)!!.single()

    @Test fun storesOnlyAuthenticatedCiphertextAndRoundTripsBoundRecipe() {
        val record = save()
        assertFalse(record.encryptedCommands.contains(commands.first()))
        assertEquals(commands, RemoteTaskRecipePolicy.decrypt(record, project, profile, key))
        val decoded = RemoteTaskRecipePolicy.decode(RemoteTaskRecipePolicy.encode(listOf(record))).single()
        assertEquals(commands, RemoteTaskRecipePolicy.decrypt(decoded, project, profile, key))
    }

    @Test fun rejectsTamperingAndChangedProjectOrProfileIdentity() {
        val record = save()
        val changedCiphertext = (if (record.encryptedCommands.first() == 'A') "B" else "A") + record.encryptedCommands.drop(1)
        assertNull(RemoteTaskRecipePolicy.decrypt(record.copy(encryptedCommands = changedCiphertext), project, profile, key))
        assertNull(RemoteTaskRecipePolicy.decrypt(record.copy(name = "Changed name"), project, profile, key))
        assertNull(RemoteTaskRecipePolicy.decrypt(record, RemoteTaskRecipePolicy.projectBinding("/other/project"), profile, key))
        assertNull(RemoteTaskRecipePolicy.decrypt(record, project, profile.copy(port = 22), key))
        assertNull(RemoteTaskRecipePolicy.decrypt(record, project, profile, SecretKeySpec(ByteArray(32) { 99 }, "AES")))
        assertNull(RemoteTaskRecipePolicy.save(listOf(record.copy(encryptedCommands = changedCiphertext)),
            "Other recipe", project, profile, commands, 2, key))
    }

    @Test fun validatesSequenceNameCountAndProfileIdentity() {
        assertEquals(commands, RemoteTaskRecipePolicy.parseCommands(profile, "  ${commands[0]}  \n${commands[1]}\n"))
        assertNull(RemoteTaskRecipePolicy.parseCommands(profile, "one command"))
        assertNull(RemoteTaskRecipePolicy.parseCommands(profile, "x\n".repeat(6)))
        assertNull(RemoteTaskRecipePolicy.parseCommands(profile, "one\ncmd\u202Etwo"))
        assertNull(RemoteTaskRecipePolicy.normalizeName("\u202Ename"))
        assertNull(RemoteTaskRecipePolicy.save(emptyList(), "bad\nname", project, profile, commands, 1, key))
        val record = save()
        assertNull(RemoteTaskRecipePolicy.save(listOf(record), "android CHECKS", project, profile, commands, 2, key))
        assertTrue(RemoteTaskRecipePolicy.delete(listOf(record), record.id).isEmpty())
        assertNull(RemoteTaskRecipePolicy.decodeStrict("broken\tstore"))
    }

    @Test fun decryptForRebindUsesStoredProfileBindingWhileAcceptingDestinationProfile() {
        val record = save()
        val destination = profile.copy(host = "ci.example.org", remotePath = "/srv/projects/mobile")
        assertNull(RemoteTaskRecipePolicy.decrypt(record, project, destination, key))
        assertEquals(commands, RemoteTaskRecipePolicy.decryptForRebind(record, project, destination, key))
        assertNull(RemoteTaskRecipePolicy.decryptForRebind(record, RemoteTaskRecipePolicy.projectBinding("/other/project"), destination, key))
        val tampered = record.copy(encryptedCommands = record.encryptedCommands.reversed())
        assertNull(RemoteTaskRecipePolicy.decryptForRebind(tampered, project, destination, key))
        assertNull(RemoteTaskRecipePolicy.decryptForRebind(record.copy(iv = record.iv.reversed()), project, destination, key))
        assertNull(RemoteTaskRecipePolicy.decryptForRebind(record, project, profile.copy(port = 0), key))
    }

    @Test fun rebindWritesFreshBindingsAndRetiresOldAuthentication() {
        val record = save()
        val destinationProfile = profile.copy(port = 22, remotePath = "/srv/projects/android")
        val commands = RemoteTaskRecipePolicy.decryptForRebind(record, project, destinationProfile, key)!!
        val rebound = RemoteTaskRecipePolicy.rebind(
            listOf(record), record.id, record.name, project, destinationProfile, commands, 2, key)!!.single()
        assertEquals(commands, RemoteTaskRecipePolicy.decrypt(rebound, project, destinationProfile, key))
        assertNull(RemoteTaskRecipePolicy.decrypt(rebound, project, profile, key))
        assertEquals(commands, RemoteTaskRecipePolicy.decrypt(record, project, profile, key))
    }

    @Test fun copiedRecordAuthenticatesOnlyWithNewProjectAndProfileBindings() {
        val record = save("Portable checks")
        val otherProject = RemoteTaskRecipePolicy.projectBinding("/data/user/0/dev.clydevibe/rootfs/root/other-project")
        val destinationProfile = profile.copy(host = "deploy.example.org")
        val commands = RemoteTaskRecipePolicy.decrypt(record, project, profile, key)!!
        val copied = RemoteTaskRecipePolicy.save(emptyList(), record.name, otherProject, destinationProfile, commands, 3, key)!!.single()
        assertEquals(commands, RemoteTaskRecipePolicy.decrypt(copied, otherProject, destinationProfile, key))
        assertNull(RemoteTaskRecipePolicy.decrypt(copied, project, destinationProfile, key))
        assertNull(RemoteTaskRecipePolicy.decrypt(copied, otherProject, profile, key))
        assertEquals(commands, RemoteTaskRecipePolicy.decrypt(record, project, profile, key))
    }

    @Test fun enforcesUniqueNamesAndProjectRecipeLimit() {
        var records = emptyList<RemoteTaskRecipePolicy.Record>()
        repeat(RemoteTaskRecipePolicy.MAX_RECIPES) { index ->
            records = RemoteTaskRecipePolicy.save(records, "Recipe $index", project, profile,
                commands, (index + 1).toLong(), key)!!
        }
        assertEquals(RemoteTaskRecipePolicy.MAX_RECIPES, records.size)
        assertNull(RemoteTaskRecipePolicy.save(records, "One too many", project, profile,
            commands, 100, key))
        assertNull(RemoteTaskRecipePolicy.normalizeName("x".repeat(RemoteTaskRecipePolicy.MAX_NAME_LENGTH + 1)))
    }
}
