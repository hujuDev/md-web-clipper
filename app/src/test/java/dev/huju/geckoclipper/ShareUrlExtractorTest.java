package dev.huju.geckoclipper;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public final class ShareUrlExtractorTest {
    @Test
    public void extractsDirectUrl() {
        assertEquals(
                "https://example.com/article?id=42",
                ShareUrlExtractor.firstWebUrl("https://example.com/article?id=42")
        );
    }

    @Test
    public void extractsUrlFromShareText() {
        assertEquals(
                "https://example.com/story",
                ShareUrlExtractor.firstWebUrl(
                        "Worth reading: https://example.com/story (saved for later)"
                )
        );
    }

    @Test
    public void trimsCommonSentencePunctuation() {
        assertEquals(
                "https://example.com/story",
                ShareUrlExtractor.firstWebUrl(
                        "Read https://example.com/story]."
                )
        );
    }

    @Test
    public void acceptsUppercaseScheme() {
        assertEquals(
                "HTTPS://EXAMPLE.COM/story",
                ShareUrlExtractor.firstWebUrl("HTTPS://EXAMPLE.COM/story")
        );
    }

    @Test
    public void rejectsMissingOrNonWebText() {
        assertNull(ShareUrlExtractor.firstWebUrl(null));
        assertNull(ShareUrlExtractor.firstWebUrl("Just a note"));
        assertNull(ShareUrlExtractor.firstWebUrl("obsidian://open?vault=Notes"));
    }
}
