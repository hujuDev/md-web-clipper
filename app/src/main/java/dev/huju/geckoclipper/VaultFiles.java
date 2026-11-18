package dev.huju.geckoclipper;

import java.util.List;

/** Read-only view of the files in the user's Obsidian vaults. */
interface VaultFiles {
    /**
     * @return the file's last-modified time in epoch millis (0 when the
     *         provider doesn't report one), -1 when the vault is reachable but
     *         has no such file, or null when it can't be checked (no folder
     *         granted, access revoked, vault not found)
     */
    Long lastModified(String vaultName, List<String> relativePath);
}
