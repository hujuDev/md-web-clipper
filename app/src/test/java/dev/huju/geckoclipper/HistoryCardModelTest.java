package dev.huju.geckoclipper;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public final class HistoryCardModelTest {
    private static final long SENT_AT = 100_000;
    private static final long OVERDUE = SENT_AT + UnconfirmedClipNotice.CONFIRMATION_TIMEOUT_MILLIS + 1;

    private static ClipHistoryEntry received(Origin origin) {
        return ClipHistoryEntry.received("a", origin, "https://example.com/a", 1_000);
    }

    private static ClipHistoryEntry sent() {
        return received(Origin.SHARE).withSent(
                SENT_AT,
                ObsidianNoteTarget.parseSaveUri("obsidian://new?file=Clippings%2FNote")
        );
    }

    private static ClipHistoryEntry saved() {
        return sent().withSaved(
                SENT_AT + 500,
                ObsidianNoteTarget.parseOpenUri("obsidian://open?file=Clippings%2FNote")
        );
    }

    @Test
    public void hostDropsSchemePathQueryAndWww() {
        assertEquals(
                "reddit.com",
                HistoryCardModel.host("https://www.reddit.com/r/a/comments/1?utm_source=share")
        );
        assertEquals("example.com", HistoryCardModel.host("http://example.com:8080/x"));
        assertEquals("sub.example.org", HistoryCardModel.host("https://Sub.Example.org/"));
    }

    @Test
    public void hostFallsBackToTheRawTextWhenThereIsNoHost() {
        assertEquals("not a url", HistoryCardModel.host("not a url"));
        assertEquals("", HistoryCardModel.host(null));
    }

    @Test
    public void deliveryChipFollowsTheLifecycle() {
        long now = SENT_AT + 1_000;
        assertEquals(
                HistoryCardModel.Chip.SHARED,
                HistoryCardModel.chip(received(Origin.SHARE), NotePresence.UNKNOWN, now)
        );
        assertEquals(
                HistoryCardModel.Chip.OPENED,
                HistoryCardModel.chip(received(Origin.VIEW), NotePresence.UNKNOWN, now)
        );
        assertEquals(
                HistoryCardModel.Chip.SENT,
                HistoryCardModel.chip(sent(), NotePresence.UNKNOWN, now)
        );
        assertEquals(
                HistoryCardModel.Chip.SAVED,
                HistoryCardModel.chip(saved(), NotePresence.UNKNOWN, now)
        );
    }

    @Test
    public void overdueClipIsNotConfirmedUnlessItsNoteIsInTheVault() {
        assertEquals(
                HistoryCardModel.Chip.NOT_CONFIRMED,
                HistoryCardModel.chip(sent(), NotePresence.UNKNOWN, OVERDUE)
        );
        assertEquals(
                HistoryCardModel.Chip.NOT_CONFIRMED,
                HistoryCardModel.chip(sent(), NotePresence.MISSING, OVERDUE)
        );
        // The note exists, so the lost callback isn't worth a red warning.
        assertEquals(
                HistoryCardModel.Chip.SENT,
                HistoryCardModel.chip(sent(), NotePresence.PRESENT, OVERDUE)
        );
    }

    @Test
    public void aMissingNoteDoesNotChangeTheDeliveryChip() {
        assertEquals(
                HistoryCardModel.Chip.SAVED,
                HistoryCardModel.chip(saved(), NotePresence.MISSING, OVERDUE)
        );
    }
}
