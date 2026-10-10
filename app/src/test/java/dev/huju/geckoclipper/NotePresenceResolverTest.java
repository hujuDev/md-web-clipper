package dev.huju.geckoclipper;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

public final class NotePresenceResolverTest {
    private static ObsidianNoteTarget save(String file) {
        return ObsidianNoteTarget.parseSaveUri(
                "obsidian://new?vault=Agent&file=" + file
        );
    }

    @Test
    public void noteFileGetsMarkdownExtensionAndFolderSegments() {
        assertEquals(
                List.of("Clippings", "My Note.md"),
                NotePresenceResolver.relativePath(save("Clippings%2FMy%20Note"))
        );
        assertEquals(
                List.of("Note.md"),
                NotePresenceResolver.relativePath(save("Note.md"))
        );
        assertEquals(
                List.of("v1.2 notes.md"),
                NotePresenceResolver.relativePath(save("v1.2%20notes"))
        );
        assertEquals(
                List.of("Board.canvas"),
                NotePresenceResolver.relativePath(save("Board.canvas"))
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
    }

    @Test
    public void leadingSlashIsTreatedAsVaultRelative() {
        assertEquals(
                List.of("Clippings", "Note.md"),
                NotePresenceResolver.relativePath(save("%2FClippings%2FNote"))
        );
    }

    @Test
    public void reportsPresentMissingOrUnknownFromTheVault() {
        FakeFiles files = new FakeFiles();
        files.answer = Boolean.TRUE;
        assertEquals(
                NotePresence.PRESENT,
                NotePresenceResolver.resolve(save("Clippings%2FNote"), files)
        );
        assertEquals("Agent", files.vault);
        assertEquals(List.of("Clippings", "Note.md"), files.segments);

        files.answer = Boolean.FALSE;
        assertEquals(
                NotePresence.MISSING,
                NotePresenceResolver.resolve(save("Clippings%2FNote"), files)
        );

        files.answer = null; // vault not reachable: no folder granted, etc.
        assertEquals(
                NotePresence.UNKNOWN,
                NotePresenceResolver.resolve(save("Clippings%2FNote"), files)
        );
    }

    @Test
    public void unmappableTargetsNeverTouchTheVault() {
        FakeFiles files = new FakeFiles();
        files.answer = Boolean.FALSE;

        assertEquals(
                NotePresence.UNKNOWN,
                NotePresenceResolver.resolve(
                        ObsidianNoteTarget.parseSaveUri("obsidian://daily?vault=Agent"),
                        files
                )
        );
        assertEquals(
                NotePresence.UNKNOWN,
                NotePresenceResolver.resolve(null, files)
        );
        assertEquals(0, files.calls);
    }

    @Test
    public void onlyAMissingNoteDisablesOpenNote() {
        assertTrue(NotePresence.UNKNOWN.canOpenNote());
        assertTrue(NotePresence.PRESENT.canOpenNote());
        assertFalse(NotePresence.MISSING.canOpenNote());
    }

    private static final class FakeFiles implements VaultFiles {
        Boolean answer;
        String vault;
        List<String> segments = new ArrayList<>();
        int calls;

        @Override
        public Boolean exists(String vaultName, List<String> relativePath) {
            calls++;
            vault = vaultName;
            segments = relativePath;
            return answer;
        }
    }
}
