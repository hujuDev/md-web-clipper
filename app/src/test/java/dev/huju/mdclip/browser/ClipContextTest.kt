package dev.huju.mdclip.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipContextTest {
    private val context = ClipContext("entry", 3, "https://example.com/a", 7)

    @Test
    fun aContextIsCurrentOnlyForTheSameGenerationUrlAndRevision() {
        assertTrue(context.isSameDocument(true, "https://example.com/a", 7))
        assertFalse(context.isSameDocument(false, "https://example.com/a", 7))
        assertFalse(context.isSameDocument(true, "https://example.com/b", 7))
        assertFalse(context.isSameDocument(true, "https://example.com/a", 8))
    }

    @Test
    fun theCurrentAttemptAlsoNeedsTheSameHistoryEntry() {
        assertTrue(context.isCurrentAttempt(true, "https://example.com/a", 7, "entry"))
        assertFalse(context.isCurrentAttempt(true, "https://example.com/a", 7, "other"))
        assertFalse(context.isCurrentAttempt(true, "https://example.com/a", 7, null))

        val untracked = context.copy(historyEntryId = null)
        assertTrue(untracked.isCurrentAttempt(true, "https://example.com/a", 7, null))
        assertFalse(untracked.isCurrentAttempt(true, "https://example.com/a", 7, "entry"))
    }

    @Test
    fun contextsMatchFieldByField() {
        assertEquals(context, ClipContext("entry", 3, "https://example.com/a", 7))
        assertNotEquals(context, context.copy(documentRevision = 8))
        assertNotEquals(context, context.copy(sourceUrl = null))
    }

    @Test
    fun appLinksAreClassifiedByScheme() {
        assertTrue(AppLinks.isWebUrl("HTTPS://example.com"))
        assertTrue(AppLinks.isWebUrl("http://example.com"))
        assertFalse(AppLinks.isWebUrl("data:text/html,hi"))
        assertFalse(AppLinks.isWebUrl(null))
        assertTrue(AppLinks.isObsidianUri("Obsidian://open?file=a"))
        assertTrue(AppLinks.isAppLink("webclipper:history"))
        assertTrue(AppLinks.isAppLink("obsidian://new?file=a"))
        assertFalse(AppLinks.isAppLink("https://example.com"))
    }
}
