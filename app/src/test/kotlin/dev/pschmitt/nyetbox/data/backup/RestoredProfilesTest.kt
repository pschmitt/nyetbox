package dev.pschmitt.nyetbox.data.backup

import dev.pschmitt.nyetbox.data.repository.ServerProfile
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** NBC-516: a restored profile only gets a cache that belongs to its address. */
class RestoredProfilesTest {
    private fun profile(id: String, address: String, token: String = "backup") =
        ServerProfile(id, id, "https://$address.example", token, "nyetbox-$id.db", id)

    private suspend fun restore(
        backup: List<ServerProfile>,
        local: List<ServerProfile>,
        active: String? = backup.first().id,
        holdsOtherServer: Boolean = false,
        unsent: Set<String> = emptySet(),
    ) =
        SettingsBackupSettings(serverProfiles = backup, activeServerId = active)
            .withProfilesForThisPhone(local, { holdsOtherServer }) { it.id in unsent }

    @Test
    fun `the same id for another address becomes a separate profile`() = runTest {
        val backup = profile("legacy", "b")

        val restored = restore(listOf(backup), listOf(profile("legacy", "a", "local")))

        val only = restored.serverProfiles.single()
        assertNotEquals("legacy", only.id)
        assertEquals("nyetbox-${only.id}.db", only.cacheDatabaseName)
        assertEquals(only.id, only.cacheNamespace)
        assertEquals(backup.credentials, only.credentials)
        assertEquals(only.id, restored.activeServerId)
    }

    @Test
    fun `the same address keeps its cache and takes the token of the backup`() = runTest {
        val backup = profile("legacy", "a")
        assertEquals(
            listOf(backup),
            restore(listOf(backup), listOf(profile("legacy", "a", "local"))).serverProfiles,
        )
    }

    @Test
    fun `a server known under another id keeps the cache it has here`() = runTest {
        val restored =
            restore(
                backup = listOf(profile("legacy", "a"), profile("two", "b")),
                local = listOf(profile("legacy", "b"), profile("here", "a")),
                active = "legacy",
            )

        assertEquals("here", restored.activeServerId)
        assertEquals("nyetbox-here.db", restored.serverProfiles.first().cacheDatabaseName)
        assertEquals(2, restored.serverProfiles.map { it.cacheDatabaseName }.toSet().size)
    }

    @Test
    fun `two logins to one server stay two profiles`() = runTest {
        val backup = listOf(profile("one", "a"), profile("two", "a"))
        assertEquals(backup, restore(backup, backup.reversed()).serverProfiles)
        assertEquals(
            2,
            restore(backup, listOf(profile("here", "a"))).serverProfiles.map { it.id }.toSet().size,
        )
    }

    @Test
    fun `a cache left behind by another server is not reused`() = runTest {
        val backup = listOf(profile("legacy", "a"))
        assertEquals(backup, restore(backup, emptyList()).serverProfiles)
        assertNotEquals(
            "legacy",
            restore(backup, emptyList(), holdsOtherServer = true).serverProfiles.single().id,
        )
    }

    @Test
    fun `a server that is not in the backup only stays with unsent changes`() = runTest {
        val backup = listOf(profile("new", "c"))
        val a = profile("a", "a", "local")
        val b = profile("b", "b", "local")

        val restored = restore(backup, listOf(a, b), unsent = setOf("a"))

        assertEquals(backup + a, restored.serverProfiles)
        assertEquals("new", restored.activeServerId)
        assertEquals(backup, restore(backup, listOf(a, b)).serverProfiles)
    }

    @Test
    fun `a kept server never shares its id or cache with a restored one`() = runTest {
        val local = profile("legacy", "a", "local")

        val restored =
            restore(listOf(profile("legacy", "b")), listOf(local), unsent = setOf("legacy"))

        assertEquals(2, restored.serverProfiles.size)
        assertEquals(local, restored.serverProfiles.last())
        assertEquals(2, restored.serverProfiles.map { it.id }.toSet().size)
        assertEquals(2, restored.serverProfiles.map { it.cacheDatabaseName }.toSet().size)
    }

    @Test
    fun `a server in the backup is not listed twice`() = runTest {
        val backup = listOf(profile("legacy", "a"))
        val local = listOf(profile("here", "a", "local"))

        assertEquals(
            listOf("here"),
            restore(backup, local, unsent = setOf("here")).serverProfiles.map { it.id },
        )
    }
}
