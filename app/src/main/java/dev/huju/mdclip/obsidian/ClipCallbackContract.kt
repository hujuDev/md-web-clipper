package dev.huju.mdclip.obsidian

import java.net.URLEncoder

/** Contract for Obsidian's x-success callback into the Android app. */
internal object ClipCallbackContract {
    // App-ID-derived custom scheme minimizes accidental callback collisions.
    const val SCHEME = "dev.huju.mdclip"
    const val SAVED_HOST = "clip-saved"

    @JvmStatic
    fun successCallbackUri(historyEntryId: String?): String {
        require(!historyEntryId.isNullOrBlank()) { "A history entry ID is required" }
        return "$SCHEME://$SAVED_HOST/${encode(historyEntryId)}"
    }

    @JvmStatic
    fun addSuccessCallback(obsidianSaveUri: String?, historyEntryId: String?): String =
        ObsidianNoteTarget.appendXSuccessCallback(
            obsidianSaveUri,
            successCallbackUri(historyEntryId),
        )

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}
