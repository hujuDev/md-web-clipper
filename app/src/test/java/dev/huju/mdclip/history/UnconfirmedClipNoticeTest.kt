package dev.huju.mdclip.history

import dev.huju.mdclip.obsidian.ObsidianNoteTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class UnconfirmedClipNoticeTest {
    private fun target() = ObsidianNoteTarget.parseSaveUri("obsidian://new?vault=V&file=Clippings%2FNote")

    private fun received(id: String) = ClipHistoryEntry.received(id, Origin.SHARE, "https://example.com/$id", 1_000)

    private fun sent(id: String) = received(id).withSent(SENT_AT, target())

    private fun saved(id: String): ClipHistoryEntry {
        val actual = ObsidianNoteTarget.parseOpenUri("obsidian://open?vault=V&file=Clippings%2FNote")
        return sent(id).withSaved(SENT_AT + 500, actual)
    }

    @Test
    fun sentEntryIsNotUnconfirmedUntilTheTimeoutHasElapsed() {
        val entry = sent("a")

        assertFalse(UnconfirmedClipNotice.isUnconfirmed(entry, SENT_AT))
        assertFalse(UnconfirmedClipNotice.isUnconfirmed(entry, SENT_AT + TIMEOUT))
        assertTrue(UnconfirmedClipNotice.isUnconfirmed(entry, SENT_AT + TIMEOUT + 1))
    }

    @Test
    fun receivedAndSavedEntriesAreNeverUnconfirmed() {
        val late = SENT_AT + TIMEOUT * 100

        assertFalse(UnconfirmedClipNotice.isUnconfirmed(received("a"), late))
        assertFalse(UnconfirmedClipNotice.isUnconfirmed(saved("a"), late))
    }

    @Test
    fun millisUntilTimeoutCountsDownThenStopsForSettledEntries() {
        assertEquals(TIMEOUT, UnconfirmedClipNotice.millisUntilTimeout(sent("a"), SENT_AT))
        assertEquals(1_000L, UnconfirmedClipNotice.millisUntilTimeout(sent("a"), SENT_AT + TIMEOUT - 1_000))
        assertEquals(0L, UnconfirmedClipNotice.millisUntilTimeout(sent("a"), SENT_AT + TIMEOUT * 2))
        assertEquals(-1L, UnconfirmedClipNotice.millisUntilTimeout(saved("a"), SENT_AT))
        assertEquals(-1L, UnconfirmedClipNotice.millisUntilTimeout(received("a"), SENT_AT))
    }

    @Test
    fun reportsTheNewestSentEntryOnlyOnce() {
        val notice = UnconfirmedClipNotice()
        val newest = sent("new")
        val entries = listOf(newest, saved("old"))
        val now = SENT_AT + TIMEOUT + 1

        assertSame(newest, notice.takeUnconfirmed(entries, now))
        assertNull(notice.takeUnconfirmed(entries, now))
    }

    @Test
    fun staysQuietWhileTheCallbackMayStillArrive() {
        val notice = UnconfirmedClipNotice()
        val entries = listOf(sent("a"))

        assertNull(notice.takeUnconfirmed(entries, SENT_AT + TIMEOUT))
        // Not consumed by the early check, so it still fires once overdue.
        assertEquals("a", notice.takeUnconfirmed(entries, SENT_AT + TIMEOUT + 1)!!.id)
    }

    @Test
    fun onlyTheLastClipAttemptMatters() {
        val notice = UnconfirmedClipNotice()
        // The newest sent entry was confirmed, so an older unconfirmed one is
        // history, not something to nag about.
        val entries = listOf(received("browsing"), saved("newer"), sent("older"))

        assertNull(notice.takeUnconfirmed(entries, SENT_AT + TIMEOUT * 2))
    }

    @Test
    fun ignoresAttemptsTooOldToBeWorthInterruptingFor() {
        val notice = UnconfirmedClipNotice()

        assertNull(notice.takeUnconfirmed(listOf(sent("a")), SENT_AT + UnconfirmedClipNotice.MAX_NOTICE_AGE_MILLIS + 1))
    }

    @Test
    fun emptyHistoryHasNothingToReport() {
        assertNull(UnconfirmedClipNotice().takeUnconfirmed(emptyList(), SENT_AT))
    }

    private companion object {
        const val SENT_AT = 100_000L
        val TIMEOUT = UnconfirmedClipNotice.CONFIRMATION_TIMEOUT_MILLIS
    }
}
