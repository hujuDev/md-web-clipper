package dev.huju.mdclip.obsidian

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ObsidianNoteTargetTest {
    @Test
    fun newSaveKeepsOnlyFileAndVault() {
        val target = ObsidianNoteTarget.parseSaveUri(
            "obsidian://new?file=Clippings%2FHello%20World" +
                "&append=true" +
                "&vault=Main%20Vault" +
                "&clipboard" +
                "&content=very%20secret" +
                "&x-success=clipper%3A%2F%2Fsaved",
        )!!

        assertEquals("Main Vault", target.vault)
        assertEquals("Clippings/Hello World", target.file)
        assertEquals("obsidian://new?file=Clippings%2FHello%20World&vault=Main%20Vault", target.handoffKey)
        assertEquals("obsidian://open?vault=Main%20Vault&file=Clippings%2FHello%20World", target.openUri)
        assertEquals("Main Vault · Clippings/Hello World", target.noteLabel)
        for (leaked in listOf("secret", "clipboard", "append", "success")) {
            assertFalse(leaked, target.handoffKey.contains(leaked))
        }
    }

    @Test
    fun newSaveCanUseTheActiveVault() {
        val target = ObsidianNoteTarget.parseSaveUri("OBSIDIAN://NEW/?file=Inbox%2FArticle&overwrite=true")!!

        assertEquals("Inbox/Article", target.noteLabel)
        assertEquals("obsidian://open?file=Inbox%2FArticle", target.openUri)
    }

    @Test
    fun dailySaveIsRecordedButNotGuessedOpenable() {
        val target = ObsidianNoteTarget.parseSaveUri("obsidian://daily?vault=Journal&prepend=true&content=private")!!

        assertTrue(target.isDaily)
        assertEquals("obsidian://daily?vault=Journal", target.handoffKey)
        assertEquals("Journal · Daily note", target.noteLabel)
        assertNull(target.openUri)
    }

    @Test
    fun actualOpenTargetCapturesDuplicateSuffix() {
        val target = ObsidianNoteTarget.parseOpenUri(
            "obsidian://open?file=Clippings%2FArticle%201&vault=Notes&content=discard-me&clipboard",
        )!!

        assertTrue(target.isActualOpenTarget)
        assertEquals("Clippings/Article 1", target.file)
        assertEquals("obsidian://open?vault=Notes&file=Clippings%2FArticle%201", target.openUri)
        assertFalse(target.openUri!!.contains("content"))
    }

    @Test
    fun actualOpenTargetCanUseTheActiveVault() {
        val target = ObsidianNoteTarget.parseOpenUri("obsidian://open?file=Inbox%2FArticle")!!

        assertEquals("obsidian://open?file=Inbox%2FArticle", target.openUri)
        assertEquals("Inbox/Article", target.noteLabel)
        assertNull(target.vault)
    }

    @Test
    fun actualOpenTargetSupportsAbsolutePathAndPathTakesPrecedence() {
        val target = ObsidianNoteTarget.parseOpenUri(
            "obsidian://open?vault=Ignored&file=Ignored" +
                "&path=%2Fstorage%2Femulated%2F0%2FNotes%2FReal%20note.md" +
                "&behavior=append",
        )!!

        assertEquals("obsidian://open?path=%2Fstorage%2Femulated%2F0%2FNotes%2FReal%20note.md", target.openUri)
        assertEquals("/storage/emulated/0/Notes/Real note.md", target.noteLabel)
        assertNull(target.vault)
        assertNull(target.file)
    }

    @Test
    fun unsupportedOrAmbiguousTargetsAreRejected() {
        listOf(
            null,
            "https://example.com",
            "obsidian://open?vault=V&file=F",
            "obsidian://new?vault=V",
            "obsidian://new?file=First&file=Second",
            "obsidian://new?file=Bad%0AName",
        ).forEach { assertNull(it, ObsidianNoteTarget.parseSaveUri(it)) }
        listOf(
            "obsidian://open?vault=V",
            "obsidian://open?path=relative%2Fnote.md",
            "obsidian://daily?vault=V",
        ).forEach { assertNull(it, ObsidianNoteTarget.parseOpenUri(it)) }
    }

    @Test
    fun xSuccessCallbackPreservesExistingSaveParameters() {
        val augmented = ObsidianNoteTarget.appendXSuccessCallback(
            "obsidian://new?file=Inbox%2FArticle&vault=Notes&clipboard#done",
            "md-clip://saved?id=entry%207",
        )

        assertEquals(
            "obsidian://new?file=Inbox%2FArticle&vault=Notes&clipboard" +
                "&x-success=md-clip%3A%2F%2Fsaved%3Fid%3Dentry%25207#done",
            augmented,
        )
        assertThrows(IllegalArgumentException::class.java) {
            ObsidianNoteTarget.appendXSuccessCallback("https://example.com", "md-clip://saved")
        }
    }

    @Test
    fun xSuccessCallbackReplacesExistingParameterInPlace() {
        val augmented = ObsidianNoteTarget.appendXSuccessCallback(
            "obsidian://new?file=Inbox%2FArticle" +
                "&content=%23%20Title%0ABody%26More" +
                "&X-SuCcEsS=old%3A%2F%2Fcallback" +
                "&clipboard#done",
            "md-clip://saved?id=new",
        )

        assertEquals(
            "obsidian://new?file=Inbox%2FArticle" +
                "&content=%23%20Title%0ABody%26More" +
                "&x-success=md-clip%3A%2F%2Fsaved%3Fid%3Dnew" +
                "&clipboard#done",
            augmented,
        )
    }

    @Test
    fun xSuccessCallbackCollapsesDuplicateAndEncodedParameterNames() {
        val augmented = ObsidianNoteTarget.appendXSuccessCallback(
            "obsidian://daily?vault=Notes&x-success=first&flag&%58-success=second",
            "md-clip://saved",
        )

        assertEquals("obsidian://daily?vault=Notes&x-success=md-clip%3A%2F%2Fsaved&flag", augmented)
    }

    @Test
    fun xSuccessCallbackRejectsMalformedUris() {
        assertThrows(IllegalArgumentException::class.java) {
            ObsidianNoteTarget.appendXSuccessCallback("obsidian://new?file=Article&content=%ZZ", "md-clip://saved")
        }
        assertThrows(IllegalArgumentException::class.java) {
            ObsidianNoteTarget.appendXSuccessCallback("obsidian://new?file=Article", "not a callback URI")
        }
    }
}
