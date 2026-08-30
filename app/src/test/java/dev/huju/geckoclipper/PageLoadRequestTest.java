package dev.huju.geckoclipper;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public final class PageLoadRequestTest {
    @Test
    public void historyReopenReusesExistingEntryWithoutRecordingReceipt() {
        ClipHistoryEntry entry = ClipHistoryEntry.received(
                "history-entry",
                Origin.SHARE,
                "https://example.com/original",
                1_000
        ).withPage(
                "https://example.com/resolved",
                "Resolved title"
        );

        PageLoadRequest request = PageLoadRequest.reopenHistory(entry);
        int[] receipts = {0};
        PageLoadRequest.HistoryBinding binding = request.resolveHistory(
                "unrelated-entry",
                "Unrelated title",
                true,
                (origin, url) -> {
                    receipts[0]++;
                    return "new-entry";
                }
        );

        assertEquals(
                PageLoadRequest.HistoryDisposition.REUSE_EXISTING,
                request.historyDisposition()
        );
        assertEquals("https://example.com/resolved", request.url());
        assertEquals("history-entry", request.existingHistoryEntryId());
        assertEquals("Resolved title", request.existingHistoryTitle());
        assertNull(request.receiptOrigin());
        assertEquals(0, receipts[0]);
        assertEquals("history-entry", binding.entryId());
        assertEquals("Resolved title", binding.title());
    }

    @Test
    public void externalViewStillRequestsANewHistoryReceipt() {
        PageLoadRequest request = PageLoadRequest.recorded(
                "https://example.com/external",
                true,
                Origin.VIEW
        );
        int[] receipts = {0};
        PageLoadRequest.HistoryBinding binding = request.resolveHistory(
                "old-entry",
                "Old title",
                true,
                (origin, url) -> {
                    receipts[0]++;
                    assertEquals(Origin.VIEW, origin);
                    assertEquals("https://example.com/external", url);
                    return "new-entry";
                }
        );

        assertEquals(
                PageLoadRequest.HistoryDisposition.RECORD_NEW,
                request.historyDisposition()
        );
        assertEquals(Origin.VIEW, request.receiptOrigin());
        assertNull(request.existingHistoryEntryId());
        assertEquals(1, receipts[0]);
        assertEquals("new-entry", binding.entryId());
        assertNull(binding.title());
    }

    @Test
    public void refreshPreservesCurrentHistoryBinding() {
        PageLoadRequest request = PageLoadRequest.preserve(
                "https://example.com/current",
                false
        );
        int[] receipts = {0};
        PageLoadRequest.HistoryBinding binding = request.resolveHistory(
                "current-entry",
                "Current title",
                true,
                (origin, url) -> {
                    receipts[0]++;
                    return "wrong-entry";
                }
        );

        assertEquals(
                PageLoadRequest.HistoryDisposition.PRESERVE,
                request.historyDisposition()
        );
        assertNull(request.receiptOrigin());
        assertNull(request.existingHistoryEntryId());
        assertEquals(0, receipts[0]);
        assertEquals("current-entry", binding.entryId());
        assertEquals("Current title", binding.title());
    }
}
