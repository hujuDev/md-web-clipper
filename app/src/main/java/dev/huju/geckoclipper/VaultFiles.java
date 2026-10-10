package dev.huju.geckoclipper;

import java.util.List;

/** Read-only view of the files in the user's Obsidian vaults. */
interface VaultFiles {
    /**
     * @return true or false when the vault is reachable, or null when it can't
     *         be checked (no folder granted, access revoked, vault not found)
     */
    Boolean exists(String vaultName, List<String> relativePath);
}
