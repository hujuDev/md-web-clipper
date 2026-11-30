package dev.huju.mdclip.obsidian

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipCallbackContractTest {
    @Test
    fun appendsEncodedSuccessCallbackWithoutChangingClipContent() {
        val saveUri = "obsidian://new?file=Clippings%2FArticle&content=%23%20Title%0ABody"

        val result = ClipCallbackContract.addSuccessCallback(saveUri, "entry-1")

        assertTrue(result.startsWith("$saveUri&x-success="))
        assertTrue(result.contains("dev.huju.mdclip%3A%2F%2Fclip-saved%2Fentry-1"))
        assertFalse(result.contains("x-success=dev.huju.mdclip://"))
    }

    @Test
    fun handlesDailyUriWithAnEmptyQuery() {
        assertEquals(
            "obsidian://daily?x-success=dev.huju.mdclip%3A%2F%2Fclip-saved%2Fentry",
            ClipCallbackContract.addSuccessCallback("obsidian://daily?", "entry"),
        )
    }

    @Test
    fun replacesExistingCallbackWithoutChangingOtherRawParameters() {
        assertEquals(
            "obsidian://new?file=Article" +
                "&x-success=dev.huju.mdclip%3A%2F%2Fclip-saved%2Fentry-2" +
                "&content=A%26B&clipboard#saved",
            ClipCallbackContract.addSuccessCallback(
                "obsidian://new?file=Article&X-SUCCESS=obsolete&content=A%26B&clipboard#saved",
                "entry-2",
            ),
        )
    }

    @Test
    fun rejectsNonObsidianUris() {
        assertThrows(IllegalArgumentException::class.java) {
            ClipCallbackContract.addSuccessCallback("https://example.com", "entry")
        }
    }
}
