package dev.huju.geckoclipper;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

public final class UnconfirmedClipNoticeTest {
    private static final long SENT_AT = 100_000;
    private static final long TIMEOUT = UnconfirmedClipNotice.CONFIRMATION_TIMEOUT_MILLIS;

    private static ObsidianNoteTarget target() {
        return ObsidianNoteTarget.parseSaveUri(
                "obsidian://new?vault=V&file=Clippings%2FNote"
        );
    }

    private static ClipHistoryEntry received(String id) {
        return ClipHistoryEntry.received(id, Origin.SHARE, "https://example.com/" + id, 1_000);
    }

    private static ClipHistoryEntry sent(String id) {
        return received(id).withSent(SENT_AT, target());
    }

    private static ClipHistoryEntry saved(String id) {
        ObsidianNoteTarget actual = ObsidianNoteTarget.parseOpenUri(
                "obsidian://open?vault=V&file=Clippings%2FNote"
        );
        return sent(id).withSaved(SENT_AT + 500, actual);
    }

    @Test
    public void sentEntryIsNotUnconfirmedUntilTheTimeoutHasElapsed() {
        ClipHistoryEntry entry = sent("a");

        assertFalse(UnconfirmedClipNotice.isUnconfirmed(entry, SENT_AT));
        assertFalse(UnconfirmedClipNotice.isUnconfirmed(entry, SENT_AT + TIMEOUT));
        assertTrue(UnconfirmedClipNotice.isUnconfirmed(entry, SENT_AT + TIMEOUT + 1));
    }

    @Test
    public void receivedAndSavedEntriesAreNeverUnconfirmed() {
        long late = SENT_AT + TIMEOUT * 100;

        assertFalse(UnconfirmedClipNotice.isUnconfirmed(received("a"), late));
        assertFalse(UnconfirmedClipNotice.isUnconfirmed(saved("a"), late));
    }

    @Test
    public void millisUntilTimeoutCountsDownThenStopsForSettledEntries() {
        assertEquals(TIMEOUT, UnconfirmedClipNotice.millisUntilTimeout(sent("a"), SENT_AT));
        assertEquals(
                1_000,
                UnconfirmedClipNotice.millisUntilTimeout(sent("a"), SENT_AT + TIMEOUT - 1_000)
        );
        assertEquals(0, UnconfirmedClipNotice.millisUntilTimeout(sent("a"), SENT_AT + TIMEOUT * 2));
        assertEquals(-1, UnconfirmedClipNotice.millisUntilTimeout(saved("a"), SENT_AT));
        assertEquals(-1, UnconfirmedClipNotice.millisUntilTimeout(received("a"), SENT_AT));
    }

    @Test
    public void reportsTheNewestSentEntryOnlyOnce() {
        UnconfirmedClipNotice notice = new UnconfirmedClipNotice();
        ClipHistoryEntry newest = sent("new");
        List<ClipHistoryEntry> entries = List.of(newest, saved("old"));
        long now = SENT_AT + TIMEOUT + 1;

        assertSame(newest, notice.takeUnconfirmed(entries, now));
        assertNull(notice.takeUnconfirmed(entries, now));
    }

    @Test
    public void staysQuietWhileTheCallbackMayStillArrive() {
        UnconfirmedClipNotice notice = new UnconfirmedClipNotice();
        List<ClipHistoryEntry> entries = List.of(sent("a"));

        assertNull(notice.takeUnconfirmed(entries, SENT_AT + TIMEOUT));
        // Not consumed by the early check, so it still fires once overdue.
        assertEquals("a", notice.takeUnconfirmed(entries, SENT_AT + TIMEOUT + 1).id());
    }

    @Test
    public void onlyTheLastClipAttemptMatters() {
        UnconfirmedClipNotice notice = new UnconfirmedClipNotice();
        // The newest sent entry was confirmed, so an older unconfirmed one is
        // history, not something to nag about.
        List<ClipHistoryEntry> entries = List.of(
                received("browsing"),
                saved("newer"),
                sent("older")
        );

        assertNull(notice.takeUnconfirmed(entries, SENT_AT + TIMEOUT * 2));
    }

    @Test
    public void ignoresAttemptsTooOldToBeWorthInterruptingFor() {
        UnconfirmedClipNotice notice = new UnconfirmedClipNotice();
        List<ClipHistoryEntry> entries = List.of(sent("a"));

        assertNull(notice.takeUnconfirmed(
                entries,
                SENT_AT + UnconfirmedClipNotice.MAX_NOTICE_AGE_MILLIS + 1
        ));
    }

    @Test
    public void emptyHistoryHasNothingToReport() {
        assertNull(new UnconfirmedClipNotice().takeUnconfirmed(List.of(), SENT_AT));
    }
}
