package dev.huju.mdclip.obsidian

/** Checks the vault a clip is sent to against the vaults the app can see. */
internal object VaultNames {
    /**
     * Returns the vaults that do exist when [requested] is not one of
     * them, so the user can be told before Obsidian opens without saving.
     * Returns null when there is nothing to report: no vault was requested
     * (Obsidian uses the open vault), it exists, or the vaults are unknown.
     */
    @JvmStatic
    fun missingVaultAlternatives(requested: String?, known: List<String?>?): List<String?>? {
        if (requested == null || known.isNullOrEmpty()) {
            return null
        }
        val wanted = requested.trim()
        // Case-insensitive, like the shared-storage folders vaults live in.
        if (known.any { it != null && it.trim().equals(wanted, ignoreCase = true) }) {
            return null
        }
        return known
    }
}
