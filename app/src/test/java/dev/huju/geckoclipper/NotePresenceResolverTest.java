package dev.huju.geckoclipper;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class NotePresenceResolverTest {
    private static final long SENT_AT = 1_700_000_000_000L;
    private static final long GRACE = NotePresenceResolver.CONFIRMATION_GRACE_MILLIS;
    private static final long LATER = SENT_AT + GRACE + 1;

    private static ObsidianNoteTarget save(String file) {
        return ObsidianNoteTarget.parseSaveUri(
                "obsidian://new?vault=Agent&file=" + file
        );
    }

    private static ClipHistoryEntry sent(String file) {
        return ClipHistoryEntry.received("a", Origin.SHARE, "https://example.com/a", 1_000)
                .withSent(SENT_AT, save(file));
    }

    // --- path mapping -----------------------------------------------------

    @Test
    public void noteFileGetsMarkdownExtensionAndFolderSegments() {
        assertEquals(
                List.of("Clippings", "My Note.md"),
                NotePresenceResolver.relativePath(save("Clippings%2FMy%20Note"))
        );
        assertEquals(List.of("Note.md"), NotePresenceResolver.relativePath(save("Note.md")));
        assertEquals(
                List.of("v1.2 notes.md"),
                NotePresenceResolver.relativePath(save("v1.2%20notes"))
        );
        assertEquals(
                List.of("Board.canvas"),
                NotePresenceResolver.relativePath(save("Board.canvas"))
        );
        assertEquals(
                List.of("Clippings", "Note.md"),
                NotePresenceResolver.relativePath(save("%2FClippings%2FNote"))
        );
    }

    @Test
    public void unsafeOrUnmappablePathsAreNotResolved() {
        assertNull(NotePresenceResolver.relativePath(save("..%2Fescape")));
        assertNull(NotePresenceResolver.relativePath(save("a%2F%2Fb")));
        assertNull(NotePresenceResolver.relativePath(save("a%2F.%2Fb")));
        assertNull(NotePresenceResolver.relativePath(
                ObsidianNoteTarget.parseSaveUri("obsidian://daily?vault=Agent")
        ));
        assertNull(NotePresenceResolver.relativePath(
                ObsidianNoteTarget.parseOpenUri("obsidian://open?path=%2Fsdcard%2Fa.md")
        ));
        assertNull(NotePresenceResolver.relativePath(null));
    }

    @Test
    public void duplicateNameCandidatesFollowObsidiansNumbering() {
        assertEquals(
                List.of(
                        List.of("Clippings", "Note.md"),
                        List.of("Clippings", "Note 1.md"),
                        List.of("Clippings", "Note 2.md")
                ),
                NotePresenceResolver.candidatePaths(List.of("Clippings", "Note.md"), 3)
        );
        assertEquals(
                List.of("Board 1.canvas"),
                NotePresenceResolver.candidatePaths(List.of("Board.canvas"), 2).get(1)
        );
    }

    // --- current presence -------------------------------------------------

    @Test
    public void presenceReportsPresentMissingOrUnknown() {
        FakeVault vault = new FakeVault();
        vault.put("Clippings/Note.md", 5);
        assertEquals(
                NotePresence.PRESENT,
                NotePresenceResolver.resolve(save("Clippings%2FNote"), vault)
        );
        assertEquals(
                NotePresence.MISSING,
                NotePresenceResolver.resolve(save("Clippings%2FGone"), vault)
        );
        vault.reachable = false;
        assertEquals(
                NotePresence.UNKNOWN,
                NotePresenceResolver.resolve(save("Clippings%2FNote"), vault)
        );
        vault.calls = 0;
        assertEquals(
                NotePresence.UNKNOWN,
                NotePresenceResolver.resolve(
                        ObsidianNoteTarget.parseSaveUri("obsidian://daily?vault=Agent"),
                        vault
                )
        );
        assertEquals(0, vault.calls);
    }

    @Test
    public void onlyAMissingNoteDisablesOpenNote() {
        assertTrue(NotePresence.UNKNOWN.canOpenNote());
        assertTrue(NotePresence.PRESENT.canOpenNote());
        assertFalse(NotePresence.MISSING.canOpenNote());
    }

    // --- confirming a sent clip from the vault ---------------------------

    @Test
    public void aFreshNoteConfirmsTheClipAndTakesTheFilesTime() {
        FakeVault vault = new FakeVault();
        vault.put("Clippings/Note.md", SENT_AT + 2_000);

        NotePresenceResolver.EntryCheck check =
                NotePresenceResolver.check(sent("Clippings%2FNote"), vault, LATER);

        assertEquals(NotePresence.PRESENT, check.presence);
        assertEquals(SENT_AT + 2_000, check.savedAtMillis);
        assertEquals("Clippings/Note", check.actualTarget.file());
        assertEquals("Agent", check.actualTarget.vault());
        assertTrue(check.actualTarget.isActualOpenTarget());
    }

    @Test
    public void aStaleSameNameNoteDoesNotConfirmTheClip() {
        FakeVault vault = new FakeVault();
        vault.put("Clippings/Note.md", SENT_AT - 86_400_000);

        NotePresenceResolver.EntryCheck check =
                NotePresenceResolver.check(sent("Clippings%2FNote"), vault, LATER);

        assertNull(check.actualTarget);
        assertEquals(NotePresence.MISSING, check.presence);
    }

    @Test
    public void aNumberedDuplicateIsFoundWhenTheOriginalIsOld() {
        FakeVault vault = new FakeVault();
        vault.put("Clippings/Note.md", SENT_AT - 86_400_000);
        vault.put("Clippings/Note 1.md", SENT_AT + 1_500);

        NotePresenceResolver.EntryCheck check =
                NotePresenceResolver.check(sent("Clippings%2FNote"), vault, LATER);

        assertEquals(NotePresence.PRESENT, check.presence);
        assertEquals("Clippings/Note 1", check.actualTarget.file());
    }

    @Test
    public void ofSeveralFreshCandidatesTheOneNearestTheSendWins() {
        FakeVault vault = new FakeVault();
        vault.put("Clippings/Note.md", SENT_AT + 600_000); // edited later by the user
        vault.put("Clippings/Note 1.md", SENT_AT + 1_000);

        NotePresenceResolver.EntryCheck check =
                NotePresenceResolver.check(sent("Clippings%2FNote"), vault, LATER);

        assertEquals("Clippings/Note 1", check.actualTarget.file());
    }

    @Test
    public void aFileWrittenJustBeforeTheSendTimestampStillCounts() {
        FakeVault vault = new FakeVault();
        vault.put("Clippings/Note.md", SENT_AT - 1_000);

        assertEquals(
                NotePresence.PRESENT,
                NotePresenceResolver.check(sent("Clippings%2FNote"), vault, LATER).presence
        );
    }

    @Test
    public void aProviderWithoutTimestampsStillConfirms() {
        FakeVault vault = new FakeVault();
        vault.put("Clippings/Note.md", 0);

        assertEquals(
                NotePresence.PRESENT,
                NotePresenceResolver.check(sent("Clippings%2FNote"), vault, LATER).presence
        );
    }

    @Test
    public void aMissingNoteIsNotReportedUntilObsidianHadTimeToWriteIt() {
        FakeVault vault = new FakeVault();

        assertEquals(
                NotePresence.UNKNOWN,
                NotePresenceResolver.check(sent("Clippings%2FNote"), vault, SENT_AT + 1_000).presence
        );
        assertEquals(
                NotePresence.MISSING,
                NotePresenceResolver.check(sent("Clippings%2FNote"), vault, LATER).presence
        );
    }

    @Test
    public void anUnreachableVaultStaysUnknown() {
        FakeVault vault = new FakeVault();
        vault.reachable = false;

        NotePresenceResolver.EntryCheck check =
                NotePresenceResolver.check(sent("Clippings%2FNote"), vault, LATER);

        assertEquals(NotePresence.UNKNOWN, check.presence);
        assertNull(check.actualTarget);
    }

    @Test
    public void savedEntriesAreOnlyCheckedForExistence() {
        FakeVault vault = new FakeVault();
        ClipHistoryEntry saved = sent("Clippings%2FNote").withSaved(
                SENT_AT + 1_000,
                ObsidianNoteTarget.parseOpenUri(
                        "obsidian://open?vault=Agent&file=Clippings%2FNote"
                )
        );

        NotePresenceResolver.EntryCheck gone = NotePresenceResolver.check(saved, vault, LATER);
        assertEquals(NotePresence.MISSING, gone.presence);
        assertNull(gone.actualTarget);

        vault.put("Clippings/Note.md", 1); // old mtime is irrelevant once saved
        assertEquals(
                NotePresence.PRESENT,
                NotePresenceResolver.check(saved, vault, LATER).presence
        );
    }

    @Test
    public void receivedEntriesAreNeverChecked() {
        FakeVault vault = new FakeVault();
        ClipHistoryEntry received = ClipHistoryEntry.received(
                "r", Origin.SHARE, "https://example.com/r", 1_000);

        assertEquals(
                NotePresence.UNKNOWN,
                NotePresenceResolver.check(received, vault, LATER).presence
        );
        assertEquals(0, vault.calls);
    }

    private static final class FakeVault implements VaultFiles {
        final Map<String, Long> files = new HashMap<>();
        boolean reachable = true;
        int calls;

        void put(String path, long modifiedAt) {
            files.put(path, modifiedAt);
        }

        @Override
        public Long lastModified(String vaultName, List<String> relativePath) {
            calls++;
            if (!reachable) {
                return null;
            }
            Long modified = files.get(String.join("/", relativePath));
            return modified == null ? Long.valueOf(-1) : modified;
        }
    }
}
