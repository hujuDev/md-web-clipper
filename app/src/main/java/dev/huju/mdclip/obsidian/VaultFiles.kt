package dev.huju.mdclip.obsidian

/** Read-only view of the files in the user's Obsidian vaults. */
internal fun interface VaultFiles {
    /**
     * @return the file's last-modified time in epoch millis (0 when the
     *         provider doesn't report one), -1 when the vault is reachable but
     *         has no such file, or null when it can't be checked (no folder
     *         granted, access revoked, vault not found)
     */
    fun lastModified(vaultName: String?, relativePath: List<String>?): Long?
}
