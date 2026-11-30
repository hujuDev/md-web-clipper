package dev.huju.mdclip.history

import dev.huju.mdclip.R
import dev.huju.mdclip.obsidian.NotePresence
import dev.huju.mdclip.obsidian.ObsidianNoteTarget
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Test

class HistoryCardModelTest {
    private fun received(origin: Origin) = ClipHistoryEntry.received("a", origin, "https://example.com/a", 1_000)

    private fun sent() = received(Origin.SHARE)
        .withSent(SENT_AT, ObsidianNoteTarget.parseSaveUri("obsidian://new?file=Clippings%2FNote"))

    private fun saved() = sent()
        .withSaved(SENT_AT + 500, ObsidianNoteTarget.parseOpenUri("obsidian://open?file=Clippings%2FNote"))

    private fun opened(id: String, url: String, at: Long) = ClipHistoryEntry.received(id, Origin.TYPED, url, at)

    @Test
    fun hostDropsSchemePathQueryAndWww() {
        assertEquals("reddit.com", HistoryCardModel.host("https://www.reddit.com/r/a/comments/1?utm_source=share"))
        assertEquals("example.com", HistoryCardModel.host("http://example.com:8080/x"))
        assertEquals("sub.example.org", HistoryCardModel.host("https://Sub.Example.org/"))
    }

    @Test
    fun hostFallsBackToTheRawTextWhenThereIsNoHost() {
        assertEquals("not a url", HistoryCardModel.host("not a url"))
        assertEquals("", HistoryCardModel.host(null))
    }

    @Test
    fun deliveryChipFollowsTheLifecycle() {
        val now = SENT_AT + 1_000
        assertEquals(
            HistoryCardModel.Chip.SHARED,
            HistoryCardModel.chip(received(Origin.SHARE), NotePresence.UNKNOWN, now),
        )
        assertEquals(
            HistoryCardModel.Chip.OPENED,
            HistoryCardModel.chip(received(Origin.VIEW), NotePresence.UNKNOWN, now),
        )
        assertEquals(HistoryCardModel.Chip.SENT, HistoryCardModel.chip(sent(), NotePresence.UNKNOWN, now))
        assertEquals(HistoryCardModel.Chip.SAVED, HistoryCardModel.chip(saved(), NotePresence.UNKNOWN, now))
    }

    @Test
    fun overdueClipIsOnlyFlaggedWhenTheVaultShowsNoNote() {
        // Obsidian does not call back on every version, so a missing
        // confirmation alone proves nothing; only an absent note does.
        assertEquals(HistoryCardModel.Chip.SENT, HistoryCardModel.chip(sent(), NotePresence.UNKNOWN, OVERDUE))
        assertEquals(HistoryCardModel.Chip.SENT, HistoryCardModel.chip(sent(), NotePresence.PRESENT, OVERDUE))
        assertEquals(HistoryCardModel.Chip.NOT_CONFIRMED, HistoryCardModel.chip(sent(), NotePresence.MISSING, OVERDUE))
        assertEquals(HistoryCardModel.Chip.SENT, HistoryCardModel.chip(sent(), NotePresence.MISSING, SENT_AT + 1_000))
    }

    @Test
    fun aMissingNoteDoesNotChangeTheDeliveryChip() {
        assertEquals(HistoryCardModel.Chip.SAVED, HistoryCardModel.chip(saved(), NotePresence.MISSING, OVERDUE))
    }

    @Test
    fun historyIsOrderedByLatestActivityNewestFirst() {
        val receivedOnly = ClipHistoryEntry.received("recv", Origin.SHARE, "https://example.com/recv", 5_000)
        val sentLater = ClipHistoryEntry.received("late", Origin.SHARE, "https://example.com/late", 1_000)
            .withSent(9_000, ObsidianNoteTarget.parseSaveUri("obsidian://new?file=A"))
        val sentEarly = ClipHistoryEntry.received("early", Origin.SHARE, "https://example.com/early", 2_000)
            .withSent(3_000, ObsidianNoteTarget.parseSaveUri("obsidian://new?file=B"))

        assertEquals(
            listOf("late", "recv", "early"),
            HistoryCardModel.newestFirst(listOf(receivedOnly, sentEarly, sentLater)).map { it.id },
        )
        assertEquals(9_000L, HistoryCardModel.activityTime(sentLater))
        assertEquals(5_000L, HistoryCardModel.activityTime(receivedOnly))
    }

    @Test
    fun missingNoteThatWasSavedWasRemoved() {
        assertEquals(HistoryCardModel.MissingNote.REMOVED, HistoryCardModel.missingNote(saved(), NotePresence.MISSING))
    }

    @Test
    fun missingNoteThatWasNeverSavedNeverArrived() {
        assertEquals(
            HistoryCardModel.MissingNote.NEVER_ARRIVED,
            HistoryCardModel.missingNote(sent(), NotePresence.MISSING),
        )
    }

    @Test
    fun presentOrUnknownNoteIsNotMissing() {
        assertEquals(HistoryCardModel.MissingNote.NONE, HistoryCardModel.missingNote(sent(), NotePresence.PRESENT))
        assertEquals(HistoryCardModel.MissingNote.NONE, HistoryCardModel.missingNote(sent(), NotePresence.UNKNOWN))
    }

    @Test
    fun repeatedOpensFoldIntoTheNewestRow() {
        val rows = HistoryCardModel.rows(
            listOf(
                opened("old", "https://example.com/a", 1_000),
                opened("new", "https://example.com/a", 3_000),
                opened("other", "https://example.com/b", 2_000),
            ),
        )
        assertEquals(2, rows.size)
        assertEquals("new", rows[0].entry.id)
        assertEquals(2, rows[0].entries.size)
        assertEquals("other", rows[1].entry.id)
    }

    @Test
    fun sentClipsKeepTheirOwnRows() {
        val rows = HistoryCardModel.rows(listOf(opened("later", "https://example.com/a", SENT_AT + 10_000), sent()))
        assertEquals(2, rows.size)
    }

    @Test
    fun daysAgoCountsCalendarDays() {
        val zone = ZoneOffset.UTC
        val now = Instant.parse("2026-11-23T08:00:00Z").toEpochMilli()
        assertEquals(0L, HistoryCardModel.daysAgo(Instant.parse("2026-11-23T00:10:00Z").toEpochMilli(), now, zone))
        assertEquals(1L, HistoryCardModel.daysAgo(Instant.parse("2026-11-22T23:50:00Z").toEpochMilli(), now, zone))
    }

    @Test
    fun initialIsTheUppercaseFirstLetter() {
        assertEquals("R", HistoryCardModel.initial("reddit.com"))
        assertEquals("?", HistoryCardModel.initial(""))
    }

    private companion object {
        const val SENT_AT = 100_000L
        val OVERDUE = SENT_AT + UnconfirmedClipNotice.CONFIRMATION_TIMEOUT_MILLIS + 1
    }
}
