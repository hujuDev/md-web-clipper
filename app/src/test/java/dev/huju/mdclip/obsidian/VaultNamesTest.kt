package dev.huju.mdclip.obsidian

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VaultNamesTest {
    @Test
    fun existingVaultIsFine() {
        assertNull(VaultNames.missingVaultAlternatives("Notes", listOf("Work", "Notes")))
    }

    @Test
    fun caseAndSurroundingSpacesAreIgnored() {
        assertNull(VaultNames.missingVaultAlternatives("notes ", listOf("Notes")))
    }

    @Test
    fun missingVaultReportsTheVaultsThatExist() {
        assertEquals(
            listOf("Phone vault"),
            VaultNames.missingVaultAlternatives("Desktop vault", listOf("Phone vault")),
        )
    }

    @Test
    fun noRequestedVaultMeansTheOpenVault() {
        assertNull(VaultNames.missingVaultAlternatives(null, listOf("Notes")))
    }

    @Test
    fun unknownVaultsAreNotReported() {
        assertNull(VaultNames.missingVaultAlternatives("Notes", null))
        assertNull(VaultNames.missingVaultAlternatives("Notes", emptyList()))
    }
}
