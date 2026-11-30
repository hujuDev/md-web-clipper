package dev.huju.mdclip.browser

import dev.huju.mdclip.history.ClipHistoryEntry
import dev.huju.mdclip.history.Origin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PageLoadRequestTest {
    @Test
    fun historyReopenReusesExistingEntryWithoutRecordingReceipt() {
        val entry = ClipHistoryEntry.received("history-entry", Origin.SHARE, "https://example.com/original", 1_000)
            .withPage("https://example.com/resolved", "Resolved title")

        val request = PageLoadRequest.reopenHistory(entry)
        var receipts = 0
        val binding = request.resolveHistory("unrelated-entry", "Unrelated title", true) { _, _ ->
            receipts++
            "new-entry"
        }

        assertEquals(PageLoadRequest.HistoryDisposition.REUSE_EXISTING, request.historyDisposition)
        assertEquals("https://example.com/resolved", request.url)
        assertEquals("history-entry", request.existingHistoryEntryId)
        assertEquals("Resolved title", request.existingHistoryTitle)
        assertNull(request.receiptOrigin)
        assertEquals(0, receipts)
        assertEquals("history-entry", binding.entryId)
        assertEquals("Resolved title", binding.title)
    }

    @Test
    fun externalViewStillRequestsANewHistoryReceipt() {
        val request = PageLoadRequest.recorded("https://example.com/external", true, Origin.VIEW)
        var receipts = 0
        val binding = request.resolveHistory("old-entry", "Old title", true) { origin, url ->
            receipts++
            assertEquals(Origin.VIEW, origin)
            assertEquals("https://example.com/external", url)
            "new-entry"
        }

        assertEquals(PageLoadRequest.HistoryDisposition.RECORD_NEW, request.historyDisposition)
        assertEquals(Origin.VIEW, request.receiptOrigin)
        assertNull(request.existingHistoryEntryId)
        assertEquals(1, receipts)
        assertEquals("new-entry", binding.entryId)
        assertNull(binding.title)
    }

    @Test
    fun refreshPreservesCurrentHistoryBinding() {
        val request = PageLoadRequest.preserve("https://example.com/current", false)
        var receipts = 0
        val binding = request.resolveHistory("current-entry", "Current title", true) { _, _ ->
            receipts++
            "wrong-entry"
        }

        assertEquals(PageLoadRequest.HistoryDisposition.PRESERVE, request.historyDisposition)
        assertNull(request.receiptOrigin)
        assertNull(request.existingHistoryEntryId)
        assertEquals(0, receipts)
        assertEquals("current-entry", binding.entryId)
        assertEquals("Current title", binding.title)
    }
}
