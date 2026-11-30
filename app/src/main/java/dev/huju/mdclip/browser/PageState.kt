package dev.huju.mdclip.browser

import android.util.Log
import dev.huju.mdclip.history.ClipHistoryEntry
import dev.huju.mdclip.history.ClipHistoryRepository
import dev.huju.mdclip.history.Origin
import dev.huju.mdclip.util.LOG_TAG

/**
 * What the app knows about the page that is showing, shared by the page
 * session and the clip view: the history entry it is bound to, its title,
 * and the revision of the document Gecko is showing for it.
 *
 * It also decides which clipping attempt a delayed callback belongs to
 * ([ClipContext]), and which history entry a save is recorded on. Everything
 * here is plain Kotlin and covered by unit tests.
 */
internal class PageState(
    private val navigation: ClipNavigationCoordinator,
    private val history: ClipHistoryRepository,
) {
    /** The history entry the current page records clips on, if any. */
    var currentHistoryEntryId: String? = null

    var currentPageTitle: String? = null

    /** Bumped on every page start, so a reload's callbacks are told apart from the last one's. */
    var documentRevision = 0L
        private set

    /** Gecko started a new document in the page session. */
    fun startDocument() {
        documentRevision++
        currentPageTitle = null
    }

    /** The context of the document showing now. */
    fun currentClipContext(): ClipContext =
        ClipContext(currentHistoryEntryId, navigation.currentGeneration(), navigation.currentUrl(), documentRevision)

    /** A context for [url] at [generation], bound to the current history entry and document. */
    fun contextFor(generation: Long, url: String?): ClipContext =
        ClipContext(currentHistoryEntryId, generation, url, documentRevision)

    /** Still the same document, and still bound to the same history entry. */
    fun isCurrentClipContext(context: ClipContext?): Boolean = context != null &&
        context.isCurrentAttempt(
            navigation.isCurrent(context.navigationGeneration),
            navigation.currentUrl(),
            documentRevision,
            currentHistoryEntryId,
        )

    /** Still the same document, whatever history entry it is bound to now. */
    fun isCurrentDocumentContext(context: ClipContext?): Boolean = context != null &&
        context.isSameDocument(
            navigation.isCurrent(context.navigationGeneration),
            navigation.currentUrl(),
            documentRevision,
        )

    /**
     * The history entry and document a save belongs to, or null when [context]
     * is stale. A page already clipped gets a fresh history entry, so every
     * Add to Obsidian has its own callback ID and resulting note.
     */
    fun resolveHandoffContext(context: ClipContext?): ClipContext? {
        if (context == null) {
            return null
        }
        val generation = context.navigationGeneration
        // A delayed delegate from an older share must never launch over the
        // page that replaced it or mutate that older history entry.
        if (!navigation.isCurrent(generation)) {
            return null
        }
        val currentUrl = navigation.currentUrl()
        if (context.sourceUrl != currentUrl || context.documentRevision != documentRevision) {
            return null
        }

        val suppliedEntry = findHistoryEntry(context.historyEntryId)
        val currentEntry = findHistoryEntry(currentHistoryEntryId)

        if (suppliedEntry != null && !suppliedEntry.isSent) {
            if (currentEntry != null && currentEntry.id != suppliedEntry.id) {
                return null
            }
            currentHistoryEntryId = suppliedEntry.id
            return ClipContext(suppliedEntry.id, generation, currentUrl, documentRevision)
        }

        // Reuse the rebound entry created after Clear History or a failed
        // repeat handoff. Otherwise every retry would create another row.
        if (currentEntry != null && !currentEntry.isSent) {
            return ClipContext(currentEntry.id, generation, currentUrl, documentRevision)
        }

        // No usable receipt remains, or this page has already been clipped.
        // Fork a fresh attempt so every Add-to-Obsidian action gets its own
        // callback ID and exact resulting note target.
        if (currentUrl == null || !AppLinks.isWebUrl(currentUrl)) {
            return null
        }
        currentHistoryEntryId = recordReceipt(Origin.VIEW, currentUrl)
        val replacement =
            ClipContext(currentHistoryEntryId, navigation.currentGeneration(), currentUrl, documentRevision)
        updateHistoryPage(replacement, currentUrl, currentPageTitle)
        return replacement
    }

    /** Records a received URL; null when history can't take it (the clip still works). */
    fun recordReceipt(origin: Origin, url: String): String? = try {
        history.recordReceived(origin, url)
    } catch (error: RuntimeException) {
        // History must never prevent the browser/clipper workflow. Very
        // large URLs or an unavailable preference store remain usable,
        // but that individual attempt is left untracked.
        Log.w(LOG_TAG, "Continuing without a clip-history entry", error)
        null
    }

    /** Stores the page's final URL and title on the context's history entry. */
    fun updateHistoryPage(context: ClipContext?, resolvedUrl: String?, title: String?) {
        val entryId = context?.historyEntryId ?: return
        try {
            history.updatePage(entryId, resolvedUrl, title)
        } catch (error: IllegalArgumentException) {
            Log.w(LOG_TAG, "Skipping oversized page metadata in clip history")
        }
    }

    fun findHistoryEntry(entryId: String?): ClipHistoryEntry? =
        entryId?.let { id -> history.entries().firstOrNull { it.id == id } }

    /** History lost the current entry (cleared or deleted): stop recording on it. */
    fun forgetEntry(entryId: String?) {
        if (entryId == null || entryId == currentHistoryEntryId) {
            currentHistoryEntryId = null
        }
    }
}
