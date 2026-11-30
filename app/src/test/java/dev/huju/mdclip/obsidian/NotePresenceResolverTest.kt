package dev.huju.mdclip.obsidian

import dev.huju.mdclip.history.ClipHistoryEntry
import dev.huju.mdclip.history.Origin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotePresenceResolverTest {
    private fun save(file: String) = ObsidianNoteTarget.parseSaveUri("obsidian://new?vault=Agent&file=$file")

    private fun sent(file: String) =
        ClipHistoryEntry.received("a", Origin.SHARE, "https://example.com/a", 1_000).withSent(SENT_AT, save(file))

    // --- path mapping -----------------------------------------------------

    @Test
    fun noteFileGetsMarkdownExtensionAndFolderSegments() {
        assertEquals(
            listOf("Clippings", "My Note.md"),
            NotePresenceResolver.relativePath(save("Clippings%2FMy%20Note")),
        )
        assertEquals(listOf("Note.md"), NotePresenceResolver.relativePath(save("Note.md")))
        assertEquals(listOf("v1.2 notes.md"), NotePresenceResolver.relativePath(save("v1.2%20notes")))
        assertEquals(listOf("Board.canvas"), NotePresenceResolver.relativePath(save("Board.canvas")))
        assertEquals(listOf("Clippings", "Note.md"), NotePresenceResolver.relativePath(save("%2FClippings%2FNote")))
    }

    @Test
    fun unsafeOrUnmappablePathsAreNotResolved() {
        assertNull(NotePresenceResolver.relativePath(save("..%2Fescape")))
        assertNull(NotePresenceResolver.relativePath(save("a%2F%2Fb")))
        assertNull(NotePresenceResolver.relativePath(save("a%2F.%2Fb")))
        assertNull(NotePresenceResolver.relativePath(ObsidianNoteTarget.parseSaveUri("obsidian://daily?vault=Agent")))
        assertNull(
            NotePresenceResolver.relativePath(ObsidianNoteTarget.parseOpenUri("obsidian://open?path=%2Fsdcard%2Fa.md")),
        )
        assertNull(NotePresenceResolver.relativePath(null))
    }

    @Test
    fun duplicateNameCandidatesFollowObsidiansNumbering() {
        assertEquals(
            listOf(
                listOf("Clippings", "Note.md"),
                listOf("Clippings", "Note 1.md"),
                listOf("Clippings", "Note 2.md"),
            ),
            NotePresenceResolver.candidatePaths(listOf("Clippings", "Note.md"), 3),
        )
        assertEquals(listOf("Board 1.canvas"), NotePresenceResolver.candidatePaths(listOf("Board.canvas"), 2)[1])
    }

    // --- current presence -------------------------------------------------

    @Test
    fun presenceReportsPresentMissingOrUnknown() {
        val vault = FakeVault()
        vault.put("Clippings/Note.md", 5)
        assertEquals(NotePresence.PRESENT, NotePresenceResolver.resolve(save("Clippings%2FNote"), vault))
        assertEquals(NotePresence.MISSING, NotePresenceResolver.resolve(save("Clippings%2FGone"), vault))
        vault.reachable = false
        assertEquals(NotePresence.UNKNOWN, NotePresenceResolver.resolve(save("Clippings%2FNote"), vault))
        vault.calls = 0
        assertEquals(
            NotePresence.UNKNOWN,
            NotePresenceResolver.resolve(ObsidianNoteTarget.parseSaveUri("obsidian://daily?vault=Agent"), vault),
        )
        assertEquals(0, vault.calls)
    }

    @Test
    fun onlyAMissingNoteDisablesOpenNote() {
        assertTrue(NotePresence.UNKNOWN.canOpenNote())
        assertTrue(NotePresence.PRESENT.canOpenNote())
        assertFalse(NotePresence.MISSING.canOpenNote())
    }

    // --- confirming a sent clip from the vault ---------------------------

    @Test
    fun aFreshNoteConfirmsTheClipAndTakesTheFilesTime() {
        val vault = FakeVault()
        vault.put("Clippings/Note.md", SENT_AT + 2_000)

        val check = NotePresenceResolver.check(sent("Clippings%2FNote"), vault, LATER)

        assertEquals(NotePresence.PRESENT, check.presence)
        assertEquals(SENT_AT + 2_000, check.savedAtMillis)
        val actual = check.actualTarget!!
        assertEquals("Clippings/Note", actual.file)
        assertEquals("Agent", actual.vault)
        assertTrue(actual.isActualOpenTarget)
    }

    @Test
    fun aStaleSameNameNoteDoesNotConfirmTheClip() {
        val vault = FakeVault()
        vault.put("Clippings/Note.md", SENT_AT - 86_400_000)

        val check = NotePresenceResolver.check(sent("Clippings%2FNote"), vault, LATER)

        assertNull(check.actualTarget)
        assertEquals(NotePresence.MISSING, check.presence)
    }

    @Test
    fun aNumberedDuplicateIsFoundWhenTheOriginalIsOld() {
        val vault = FakeVault()
        vault.put("Clippings/Note.md", SENT_AT - 86_400_000)
        vault.put("Clippings/Note 1.md", SENT_AT + 1_500)

        val check = NotePresenceResolver.check(sent("Clippings%2FNote"), vault, LATER)

        assertEquals(NotePresence.PRESENT, check.presence)
        assertEquals("Clippings/Note 1", check.actualTarget!!.file)
    }

    @Test
    fun ofSeveralFreshCandidatesTheOneNearestTheSendWins() {
        val vault = FakeVault()
        vault.put("Clippings/Note.md", SENT_AT + 600_000) // edited later by the user
        vault.put("Clippings/Note 1.md", SENT_AT + 1_000)

        val check = NotePresenceResolver.check(sent("Clippings%2FNote"), vault, LATER)

        assertEquals("Clippings/Note 1", check.actualTarget!!.file)
    }

    @Test
    fun aFileWrittenJustBeforeTheSendTimestampStillCounts() {
        val vault = FakeVault()
        vault.put("Clippings/Note.md", SENT_AT - 1_000)

        assertEquals(NotePresence.PRESENT, NotePresenceResolver.check(sent("Clippings%2FNote"), vault, LATER).presence)
    }

    @Test
    fun aProviderWithoutTimestampsStillConfirms() {
        val vault = FakeVault()
        vault.put("Clippings/Note.md", 0)

        assertEquals(NotePresence.PRESENT, NotePresenceResolver.check(sent("Clippings%2FNote"), vault, LATER).presence)
    }

    @Test
    fun aMissingNoteIsNotReportedUntilObsidianHadTimeToWriteIt() {
        val vault = FakeVault()

        assertEquals(
            NotePresence.UNKNOWN,
            NotePresenceResolver.check(sent("Clippings%2FNote"), vault, SENT_AT + 1_000).presence,
        )
        assertEquals(NotePresence.MISSING, NotePresenceResolver.check(sent("Clippings%2FNote"), vault, LATER).presence)
    }

    @Test
    fun anUnreachableVaultStaysUnknown() {
        val vault = FakeVault()
        vault.reachable = false

        val check = NotePresenceResolver.check(sent("Clippings%2FNote"), vault, LATER)

        assertEquals(NotePresence.UNKNOWN, check.presence)
        assertNull(check.actualTarget)
    }

    @Test
    fun savedEntriesAreOnlyCheckedForExistence() {
        val vault = FakeVault()
        val saved = sent("Clippings%2FNote").withSaved(
            SENT_AT + 1_000,
            ObsidianNoteTarget.parseOpenUri("obsidian://open?vault=Agent&file=Clippings%2FNote"),
        )

        val gone = NotePresenceResolver.check(saved, vault, LATER)
        assertEquals(NotePresence.MISSING, gone.presence)
        assertNull(gone.actualTarget)

        vault.put("Clippings/Note.md", 1) // old mtime is irrelevant once saved
        assertEquals(NotePresence.PRESENT, NotePresenceResolver.check(saved, vault, LATER).presence)
    }

    @Test
    fun receivedEntriesAreNeverChecked() {
        val vault = FakeVault()
        val received = ClipHistoryEntry.received("r", Origin.SHARE, "https://example.com/r", 1_000)

        assertEquals(NotePresence.UNKNOWN, NotePresenceResolver.check(received, vault, LATER).presence)
        assertEquals(0, vault.calls)
    }

    private class FakeVault : VaultFiles {
        val files = HashMap<String, Long>()
        var reachable = true
        var calls = 0

        fun put(path: String, modifiedAt: Long) {
            files[path] = modifiedAt
        }

        override fun lastModified(vaultName: String?, relativePath: List<String>?): Long? {
            calls++
            if (!reachable) {
                return null
            }
            return files[relativePath!!.joinToString("/")] ?: -1L
        }
    }

    private companion object {
        const val SENT_AT = 1_700_000_000_000L
        const val LATER = SENT_AT + NotePresenceResolver.CONFIRMATION_GRACE_MILLIS + 1
    }
}
