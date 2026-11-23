package dev.huju.mdclip;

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
    public void overdueClipIsOnlyFlaggedWhenTheVaultShowsNoNote() {
        // Obsidian does not call back on every version, so a missing
        // confirmation alone proves nothing; only an absent note does.
        assertEquals(
                HistoryCardModel.Chip.SENT,
                HistoryCardModel.chip(sent(), NotePresence.UNKNOWN, OVERDUE)
        );
        assertEquals(
                HistoryCardModel.Chip.SENT,
                HistoryCardModel.chip(sent(), NotePresence.PRESENT, OVERDUE)
        );
        assertEquals(
                HistoryCardModel.Chip.NOT_CONFIRMED,
                HistoryCardModel.chip(sent(), NotePresence.MISSING, OVERDUE)
        );
        assertEquals(
                HistoryCardModel.Chip.SENT,
                HistoryCardModel.chip(sent(), NotePresence.MISSING, SENT_AT + 1_000)
        );
    }

    @Test
    public void aMissingNoteDoesNotChangeTheDeliveryChip() {
        assertEquals(
                HistoryCardModel.Chip.SAVED,
                HistoryCardModel.chip(saved(), NotePresence.MISSING, OVERDUE)
        );
    }

    @Test
    public void historyIsOrderedByLatestActivityNewestFirst() {
        ClipHistoryEntry receivedOnly = ClipHistoryEntry.received(
                "recv", Origin.SHARE, "https://example.com/recv", 5_000);
        ClipHistoryEntry sentLater = ClipHistoryEntry.received(
                "late", Origin.SHARE, "https://example.com/late", 1_000)
                .withSent(9_000, ObsidianNoteTarget.parseSaveUri("obsidian://new?file=A"));
        ClipHistoryEntry sentEarly = ClipHistoryEntry.received(
                "early", Origin.SHARE, "https://example.com/early", 2_000)
                .withSent(3_000, ObsidianNoteTarget.parseSaveUri("obsidian://new?file=B"));

        assertEquals(
                java.util.List.of("late", "recv", "early"),
                HistoryCardModel.newestFirst(
                        java.util.List.of(receivedOnly, sentEarly, sentLater)
                ).stream().map(ClipHistoryEntry::id).toList()
        );
        assertEquals(9_000, HistoryCardModel.activityTime(sentLater));
        assertEquals(5_000, HistoryCardModel.activityTime(receivedOnly));
    }

    @Test
    public void missingNoteThatWasSavedWasRemoved() {
        assertEquals(
                HistoryCardModel.MissingNote.REMOVED,
                HistoryCardModel.missingNote(saved(), NotePresence.MISSING)
        );
    }

    @Test
    public void missingNoteThatWasNeverSavedNeverArrived() {
        assertEquals(
                HistoryCardModel.MissingNote.NEVER_ARRIVED,
                HistoryCardModel.missingNote(sent(), NotePresence.MISSING)
        );
    }

    @Test
    public void presentOrUnknownNoteIsNotMissing() {
        assertEquals(
                HistoryCardModel.MissingNote.NONE,
                HistoryCardModel.missingNote(sent(), NotePresence.PRESENT)
        );
        assertEquals(
                HistoryCardModel.MissingNote.NONE,
                HistoryCardModel.missingNote(sent(), NotePresence.UNKNOWN)
        );
    }

    private static ClipHistoryEntry opened(String id, String url, long at) {
        return ClipHistoryEntry.received(id, Origin.TYPED, url, at);
    }

    @Test
    public void repeatedOpensFoldIntoTheNewestRow() {
        java.util.List<HistoryCardModel.Row> rows = HistoryCardModel.rows(java.util.List.of(
                opened("old", "https://example.com/a", 1_000),
                opened("new", "https://example.com/a", 3_000),
                opened("other", "https://example.com/b", 2_000)
        ));
        assertEquals(2, rows.size());
        assertEquals("new", rows.get(0).entry.id());
        assertEquals(2, rows.get(0).entries.size());
        assertEquals("other", rows.get(1).entry.id());
    }

    @Test
    public void sentClipsKeepTheirOwnRows() {
        java.util.List<HistoryCardModel.Row> rows = HistoryCardModel.rows(java.util.List.of(
                opened("later", "https://example.com/a", SENT_AT + 10_000),
                sent()
        ));
        assertEquals(2, rows.size());
    }

    @Test
    public void daysAgoCountsCalendarDays() {
        java.time.ZoneId zone = java.time.ZoneOffset.UTC;
        long now = java.time.Instant.parse("2026-11-23T08:00:00Z").toEpochMilli();
        assertEquals(0, HistoryCardModel.daysAgo(
                java.time.Instant.parse("2026-11-23T00:10:00Z").toEpochMilli(), now, zone));
        assertEquals(1, HistoryCardModel.daysAgo(
                java.time.Instant.parse("2026-11-22T23:50:00Z").toEpochMilli(), now, zone));
    }

    @Test
    public void initialIsTheUppercaseFirstLetter() {
        assertEquals("R", HistoryCardModel.initial("reddit.com"));
        assertEquals("?", HistoryCardModel.initial(""));
    }
}
