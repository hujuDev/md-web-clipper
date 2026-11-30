package dev.huju.mdclip.browser

/**
 * Which clipping attempt a delayed Gecko or extension callback belongs to.
 *
 * Callbacks can arrive after the user moved on, so each one carries the
 * context it was created for and is only acted on while that context is
 * still current: same navigation generation, same source URL, same document
 * revision (reloads bump it) and same history entry.
 */
internal data class ClipContext(
    @JvmField val historyEntryId: String?,
    @JvmField val navigationGeneration: Long,
    @JvmField val sourceUrl: String?,
    @JvmField val documentRevision: Long,
) {
    /** Whether this context still describes the document that is showing now. */
    fun isSameDocument(isCurrentGeneration: Boolean, currentUrl: String?, currentRevision: Long): Boolean =
        isCurrentGeneration && sourceUrl == currentUrl && documentRevision == currentRevision

    /** [isSameDocument], and the page is still bound to this context's history entry. */
    fun isCurrentAttempt(
        isCurrentGeneration: Boolean,
        currentUrl: String?,
        currentRevision: Long,
        currentHistoryEntryId: String?,
    ): Boolean = isSameDocument(isCurrentGeneration, currentUrl, currentRevision) &&
        historyEntryId == currentHistoryEntryId
}
