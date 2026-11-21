package dev.huju.mdclip;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import java.util.List;

public final class VaultNamesTest {
    @Test
    public void existingVaultIsFine() {
        assertNull(VaultNames.missingVaultAlternatives("Notes", List.of("Work", "Notes")));
    }

    @Test
    public void caseAndSurroundingSpacesAreIgnored() {
        assertNull(VaultNames.missingVaultAlternatives("notes ", List.of("Notes")));
    }

    @Test
    public void missingVaultReportsTheVaultsThatExist() {
        assertEquals(
                List.of("Phone vault"),
                VaultNames.missingVaultAlternatives("Desktop vault", List.of("Phone vault"))
        );
    }

    @Test
    public void noRequestedVaultMeansTheOpenVault() {
        assertNull(VaultNames.missingVaultAlternatives(null, List.of("Notes")));
    }

    @Test
    public void unknownVaultsAreNotReported() {
        assertNull(VaultNames.missingVaultAlternatives("Notes", null));
        assertNull(VaultNames.missingVaultAlternatives("Notes", List.of()));
    }
}
