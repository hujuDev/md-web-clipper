package dev.huju.mdclip.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ShareUrlExtractorTest {
    @Test
    fun extractsDirectUrl() {
        assertEquals(
            "https://example.com/article?id=42",
            ShareUrlExtractor.firstWebUrl("https://example.com/article?id=42"),
        )
    }

    @Test
    fun extractsUrlFromShareText() {
        assertEquals(
            "https://example.com/story",
            ShareUrlExtractor.firstWebUrl("Worth reading: https://example.com/story (saved for later)"),
        )
    }

    @Test
    fun trimsCommonSentencePunctuation() {
        assertEquals("https://example.com/story", ShareUrlExtractor.firstWebUrl("Read https://example.com/story]."))
    }

    @Test
    fun acceptsUppercaseScheme() {
        assertEquals("HTTPS://EXAMPLE.COM/story", ShareUrlExtractor.firstWebUrl("HTTPS://EXAMPLE.COM/story"))
    }

    @Test
    fun rejectsMissingOrNonWebText() {
        assertNull(ShareUrlExtractor.firstWebUrl(null))
        assertNull(ShareUrlExtractor.firstWebUrl("Just a note"))
        assertNull(ShareUrlExtractor.firstWebUrl("obsidian://open?vault=Notes"))
    }
}
