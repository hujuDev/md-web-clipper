package dev.huju.mdclip;

import java.util.List;

/** Checks the vault a clip is sent to against the vaults the app can see. */
final class VaultNames {
    private VaultNames() {
    }

    /**
     * Returns the vaults that do exist when {@code requested} is not one of
     * them, so the user can be told before Obsidian opens without saving.
     * Returns null when there is nothing to report: no vault was requested
     * (Obsidian uses the open vault), it exists, or the vaults are unknown.
     */
    static List<String> missingVaultAlternatives(String requested, List<String> known) {
        if (requested == null || known == null || known.isEmpty()) {
            return null;
        }
        String wanted = requested.trim();
        for (String name : known) {
            // Case-insensitive, like the shared-storage folders vaults live in.
            if (name != null && name.trim().equalsIgnoreCase(wanted)) {
                return null;
            }
        }
        return known;
    }
}
