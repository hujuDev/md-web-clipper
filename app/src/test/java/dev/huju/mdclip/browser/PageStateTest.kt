package dev.huju.mdclip.browser

import dev.huju.mdclip.history.ClipHistoryRepository
import dev.huju.mdclip.history.Origin
import dev.huju.mdclip.obsidian.ObsidianNoteTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PageStateTest {
    private val navigation = ClipNavigationCoordinator(NoScheduler, 700)
    private var nextId = 0
    private val history = ClipHistoryRepository(
        object : ClipHistoryRepository.Storage {
            override fun load(): String? = null

            override fun save(payload: String) = Unit
        },
        { 1_000L },
        { "entry-${nextId++}" },
        100,
    )
    private val page = PageState(navigation, history)

    /** Loads [url] like MainActivity does: bind a fresh receipt, start the navigation and its document. */
    private fun load(url: String): Long {
        page.currentHistoryEntryId = page.recordReceipt(Origin.SHARE, url)
        val generation = navigation.beginNavigation(url, false)
        page.startDocument()
        return generation
    }

    private fun send(entryId: String?) {
        history.markSent(entryId, ObsidianNoteTarget.parseSaveUri("obsidian://new?file=Note")!!)
    }

    @Test
    fun aContextIsCurrentUntilTheNextDocumentStarts() {
        load("https://example.com/a")
        val context = page.currentClipContext()

        assertTrue(page.isCurrentClipContext(context))
        assertTrue(page.isCurrentDocumentContext(context))

        page.startDocument() // a reload of the same URL
        assertFalse(page.isCurrentClipContext(context))
        assertFalse(page.isCurrentDocumentContext(context))
    }

    @Test
    fun rebindingTheHistoryEntryKeepsTheDocumentButNotTheAttempt() {
        load("https://example.com/a")
        val context = page.currentClipContext()

        page.currentHistoryEntryId = "other"

        assertTrue(page.isCurrentDocumentContext(context))
        assertFalse(page.isCurrentClipContext(context))
    }

    @Test
    fun aSaveFromAnOlderPageIsIgnored() {
        load("https://example.com/a")
        val stale = page.currentClipContext()
        load("https://example.com/b")

        assertNull(page.resolveHandoffContext(stale))
        assertNull(page.resolveHandoffContext(null))
    }

    @Test
    fun aSaveForAnUnsentEntryUsesThatEntry() {
        load("https://example.com/a")
        val context = page.currentClipContext()

        val resolved = page.resolveHandoffContext(context)

        assertEquals(context, resolved)
        assertEquals(1, history.entries().size)
    }

    @Test
    fun clippingTheSamePageAgainStartsANewHistoryEntry() {
        load("https://example.com/a")
        val first = page.resolveHandoffContext(page.currentClipContext())!!
        send(first.historyEntryId)
        page.currentPageTitle = "Article"

        val second = page.resolveHandoffContext(page.currentClipContext())

        assertNotNull(second)
        assertNotEquals(first.historyEntryId, second!!.historyEntryId)
        assertEquals(second.historyEntryId, page.currentHistoryEntryId)
        assertEquals(2, history.entries().size)
        val newest = history.entries()[0]
        assertEquals(Origin.VIEW, newest.origin)
        assertEquals("Article", newest.title)
    }

    @Test
    fun aSaveForAnotherUnsentEntryThanThePageIsBoundToIsIgnored() {
        load("https://example.com/a")
        val first = page.currentClipContext()
        // The page was rebound to a second unsent receipt meanwhile.
        page.currentHistoryEntryId = page.recordReceipt(Origin.VIEW, "https://example.com/a")

        assertNull(page.resolveHandoffContext(first))
    }

    @Test
    fun afterHistoryIsClearedASaveRecordsANewEntry() {
        load("https://example.com/a")
        val context = page.currentClipContext()
        history.clear()
        page.forgetEntry(null)

        val resolved = page.resolveHandoffContext(context.copy(historyEntryId = null))

        assertNotNull(resolved!!.historyEntryId)
        assertEquals(1, history.entries().size)
    }

    @Test
    fun theHomePageCannotBeClipped() {
        page.currentHistoryEntryId = null
        navigation.beginNavigation("data:text/html,home", false)
        page.startDocument()

        assertNull(page.resolveHandoffContext(page.currentClipContext()))
    }

    @Test
    fun forgettingAnotherEntryKeepsTheCurrentOne() {
        load("https://example.com/a")
        val current = page.currentHistoryEntryId

        page.forgetEntry("someone-else")
        assertEquals(current, page.currentHistoryEntryId)

        page.forgetEntry(current)
        assertNull(page.currentHistoryEntryId)
    }

    private object NoScheduler : ClipNavigationCoordinator.Scheduler {
        override fun postDelayed(runnable: Runnable, delayMillis: Long) = Unit

        override fun removeCallbacks(runnable: Runnable) = Unit
    }
}
