package dev.huju.geckoclipper;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class ObsidianNoteTargetTest {
    @Test
    public void newSaveKeepsOnlyFileAndVault() {
        ObsidianNoteTarget target = ObsidianNoteTarget.parseSaveUri(
                "obsidian://new?file=Clippings%2FHello%20World"
                        + "&append=true"
                        + "&vault=Main%20Vault"
                        + "&clipboard"
                        + "&content=very%20secret"
                        + "&x-success=clipper%3A%2F%2Fsaved"
        );

        assertEquals("Main Vault", target.vault());
        assertEquals("Clippings/Hello World", target.file());
        assertEquals(
                "obsidian://new?file=Clippings%2FHello%20World&vault=Main%20Vault",
                target.handoffKey()
        );
        assertEquals(
                "obsidian://open?vault=Main%20Vault&file=Clippings%2FHello%20World",
                target.openUri()
        );
        assertEquals("Main Vault · Clippings/Hello World", target.noteLabel());
        assertFalse(target.handoffKey().contains("secret"));
        assertFalse(target.handoffKey().contains("clipboard"));
        assertFalse(target.handoffKey().contains("append"));
        assertFalse(target.handoffKey().contains("success"));
    }

    @Test
    public void newSaveCanUseTheActiveVault() {
        ObsidianNoteTarget target = ObsidianNoteTarget.parseSaveUri(
                "OBSIDIAN://NEW/?file=Inbox%2FArticle&overwrite=true"
        );

        assertEquals("Inbox/Article", target.noteLabel());
        assertEquals("obsidian://open?file=Inbox%2FArticle", target.openUri());
    }

    @Test
    public void dailySaveIsRecordedButNotGuessedOpenable() {
        ObsidianNoteTarget target = ObsidianNoteTarget.parseSaveUri(
                "obsidian://daily?vault=Journal&prepend=true&content=private"
        );

        assertTrue(target.isDaily());
        assertEquals("obsidian://daily?vault=Journal", target.handoffKey());
        assertEquals("Journal · Daily note", target.noteLabel());
        assertNull(target.openUri());
    }

    @Test
    public void actualOpenTargetCapturesDuplicateSuffix() {
        ObsidianNoteTarget target = ObsidianNoteTarget.parseOpenUri(
                "obsidian://open?file=Clippings%2FArticle%201&vault=Notes"
                        + "&content=discard-me&clipboard"
        );

        assertTrue(target.isActualOpenTarget());
        assertEquals("Clippings/Article 1", target.file());
        assertEquals(
                "obsidian://open?vault=Notes&file=Clippings%2FArticle%201",
                target.openUri()
        );
        assertFalse(target.openUri().contains("content"));
    }

    @Test
    public void actualOpenTargetCanUseTheActiveVault() {
        ObsidianNoteTarget target = ObsidianNoteTarget.parseOpenUri(
                "obsidian://open?file=Inbox%2FArticle"
        );

        assertEquals("obsidian://open?file=Inbox%2FArticle", target.openUri());
        assertEquals("Inbox/Article", target.noteLabel());
        assertNull(target.vault());
    }

    @Test
    public void actualOpenTargetSupportsAbsolutePathAndPathTakesPrecedence() {
        ObsidianNoteTarget target = ObsidianNoteTarget.parseOpenUri(
                "obsidian://open?vault=Ignored&file=Ignored"
                        + "&path=%2Fstorage%2Femulated%2F0%2FNotes%2FReal%20note.md"
                        + "&behavior=append"
        );

        assertEquals(
                "obsidian://open?path=%2Fstorage%2Femulated%2F0%2FNotes%2FReal%20note.md",
                target.openUri()
        );
        assertEquals("/storage/emulated/0/Notes/Real note.md", target.noteLabel());
        assertNull(target.vault());
        assertNull(target.file());
    }

    @Test
    public void unsupportedOrAmbiguousTargetsAreRejected() {
        assertNull(ObsidianNoteTarget.parseSaveUri(null));
        assertNull(ObsidianNoteTarget.parseSaveUri("https://example.com"));
        assertNull(ObsidianNoteTarget.parseSaveUri("obsidian://open?vault=V&file=F"));
        assertNull(ObsidianNoteTarget.parseSaveUri("obsidian://new?vault=V"));
        assertNull(ObsidianNoteTarget.parseSaveUri(
                "obsidian://new?file=First&file=Second"
        ));
        assertNull(ObsidianNoteTarget.parseSaveUri(
                "obsidian://new?file=Bad%0AName"
        ));
        assertNull(ObsidianNoteTarget.parseOpenUri(
                "obsidian://open?vault=V"
        ));
        assertNull(ObsidianNoteTarget.parseOpenUri(
                "obsidian://open?path=relative%2Fnote.md"
        ));
        assertNull(ObsidianNoteTarget.parseOpenUri(
                "obsidian://daily?vault=V"
        ));
    }

    @Test
    public void xSuccessCallbackPreservesExistingSaveParameters() {
        String augmented = ObsidianNoteTarget.appendXSuccessCallback(
                "obsidian://new?file=Inbox%2FArticle&vault=Notes&clipboard#done",
                "gecko-clipper://saved?id=entry%207"
        );

        assertEquals(
                "obsidian://new?file=Inbox%2FArticle&vault=Notes&clipboard"
                        + "&x-success=gecko-clipper%3A%2F%2Fsaved%3Fid%3Dentry%25207#done",
                augmented
        );
        assertThrows(
                IllegalArgumentException.class,
                () -> ObsidianNoteTarget.appendXSuccessCallback(
                        "https://example.com",
                        "gecko-clipper://saved"
                )
        );
    }

    @Test
    public void xSuccessCallbackReplacesExistingParameterInPlace() {
        String augmented = ObsidianNoteTarget.appendXSuccessCallback(
                "obsidian://new?file=Inbox%2FArticle"
                        + "&content=%23%20Title%0ABody%26More"
                        + "&X-SuCcEsS=old%3A%2F%2Fcallback"
                        + "&clipboard#done",
                "gecko-clipper://saved?id=new"
        );

        assertEquals(
                "obsidian://new?file=Inbox%2FArticle"
                        + "&content=%23%20Title%0ABody%26More"
                        + "&x-success=gecko-clipper%3A%2F%2Fsaved%3Fid%3Dnew"
                        + "&clipboard#done",
                augmented
        );
    }

    @Test
    public void xSuccessCallbackCollapsesDuplicateAndEncodedParameterNames() {
        String augmented = ObsidianNoteTarget.appendXSuccessCallback(
                "obsidian://daily?vault=Notes"
                        + "&x-success=first"
                        + "&flag"
                        + "&%58-success=second",
                "gecko-clipper://saved"
        );

        assertEquals(
                "obsidian://daily?vault=Notes"
                        + "&x-success=gecko-clipper%3A%2F%2Fsaved"
                        + "&flag",
                augmented
        );
    }

    @Test
    public void xSuccessCallbackRejectsMalformedUris() {
        assertThrows(
                IllegalArgumentException.class,
                () -> ObsidianNoteTarget.appendXSuccessCallback(
                        "obsidian://new?file=Article&content=%ZZ",
                        "gecko-clipper://saved"
                )
        );
        assertThrows(
                IllegalArgumentException.class,
                () -> ObsidianNoteTarget.appendXSuccessCallback(
                        "obsidian://new?file=Article",
                        "not a callback URI"
                )
        );
    }
}
