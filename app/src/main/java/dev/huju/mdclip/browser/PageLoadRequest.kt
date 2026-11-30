package dev.huju.mdclip.browser

import dev.huju.mdclip.history.ClipHistoryEntry
import dev.huju.mdclip.history.Origin

/**
 * One top-level page load together with its explicit history behavior.
 *
 * Keeping the disposition in the request prevents ordinary reloads and
 * History's Open page action from accidentally creating new receipt rows.
 */
internal class PageLoadRequest private constructor(
    url: String?,
    @get:JvmName("autoClipRequested") val autoClipRequested: Boolean,
    @get:JvmName("historyDisposition") val historyDisposition: HistoryDisposition,
    @get:JvmName("receiptOrigin") val receiptOrigin: Origin?,
    @get:JvmName("existingHistoryEntryId") val existingHistoryEntryId: String?,
    @get:JvmName("existingHistoryTitle") val existingHistoryTitle: String?,
) {
    fun interface ReceiptRecorder {
        fun record(origin: Origin, url: String): String?
    }

    enum class HistoryDisposition {
        PRESERVE,
        RECORD_NEW,
        REUSE_EXISTING,
    }

    class HistoryBinding internal constructor(
        @get:JvmName("entryId") val entryId: String?,
        @get:JvmName("title") val title: String?,
    )

    @get:JvmName("url")
    val url: String

    init {
        require(!url.isNullOrBlank()) { "A page URL is required" }
        this.url = url

        if (historyDisposition == HistoryDisposition.RECORD_NEW) {
            if (receiptOrigin == null) throw NullPointerException("receiptOrigin")
            require(existingHistoryEntryId == null) { "A new receipt cannot reuse a history entry" }
        } else {
            require(receiptOrigin == null) { "Only a recorded page load may declare a receipt origin" }
        }

        if (historyDisposition == HistoryDisposition.REUSE_EXISTING) {
            require(ClipHistoryEntry.isValidId(existingHistoryEntryId)) {
                "A history reopen needs an existing entry ID"
            }
        } else {
            require(existingHistoryEntryId == null && existingHistoryTitle == null) {
                "Only a history reopen may bind existing metadata"
            }
        }
    }

    fun resolveHistory(
        currentHistoryEntryId: String?,
        currentHistoryTitle: String?,
        urlCanBeRecorded: Boolean,
        receiptRecorder: ReceiptRecorder?,
    ): HistoryBinding = when (historyDisposition) {
        HistoryDisposition.RECORD_NEW -> {
            if (receiptRecorder == null) throw NullPointerException("receiptRecorder")
            HistoryBinding(if (urlCanBeRecorded) receiptRecorder.record(receiptOrigin!!, url) else null, null)
        }
        HistoryDisposition.REUSE_EXISTING -> HistoryBinding(existingHistoryEntryId, existingHistoryTitle)
        HistoryDisposition.PRESERVE -> HistoryBinding(currentHistoryEntryId, currentHistoryTitle)
    }

    companion object {
        @JvmStatic
        fun preserve(url: String?, autoClipRequested: Boolean): PageLoadRequest =
            PageLoadRequest(url, autoClipRequested, HistoryDisposition.PRESERVE, null, null, null)

        @JvmStatic
        fun recorded(url: String?, autoClipRequested: Boolean, origin: Origin?): PageLoadRequest =
            PageLoadRequest(url, autoClipRequested, HistoryDisposition.RECORD_NEW, origin, null, null)

        @JvmStatic
        fun reopenHistory(entry: ClipHistoryEntry): PageLoadRequest {
            val url = entry.resolvedUrl.ifBlank { entry.originalUrl }
            return PageLoadRequest(url, false, HistoryDisposition.REUSE_EXISTING, null, entry.id, entry.title)
        }
    }
}
