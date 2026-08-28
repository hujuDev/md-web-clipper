package dev.huju.geckoclipper;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class ClipCallbackContractTest {
    @Test
    public void appendsEncodedSuccessCallbackWithoutChangingClipContent() {
        String saveUri = "obsidian://new?file=Clippings%2FArticle"
                + "&content=%23%20Title%0ABody";

        String result = ClipCallbackContract.addSuccessCallback(saveUri, "entry-1");

        assertTrue(result.startsWith(saveUri + "&x-success="));
        assertTrue(result.contains(
                "dev.huju.geckoclipper%3A%2F%2Fclip-saved%2Fentry-1"
        ));
        assertFalse(result.contains("x-success=dev.huju.geckoclipper://"));
    }

    @Test
    public void handlesDailyUriWithAnEmptyQuery() {
        assertEquals(
                "obsidian://daily?x-success="
                        + "dev.huju.geckoclipper%3A%2F%2Fclip-saved%2Fentry",
                ClipCallbackContract.addSuccessCallback(
                        "obsidian://daily?",
                        "entry"
                )
        );
    }

    @Test
    public void replacesExistingCallbackWithoutChangingOtherRawParameters() {
        assertEquals(
                "obsidian://new?file=Article"
                        + "&x-success=dev.huju.geckoclipper%3A%2F%2Fclip-saved%2Fentry-2"
                        + "&content=A%26B&clipboard#saved",
                ClipCallbackContract.addSuccessCallback(
                        "obsidian://new?file=Article"
                                + "&X-SUCCESS=obsolete"
                                + "&content=A%26B&clipboard#saved",
                        "entry-2"
                )
        );
    }

    @Test
    public void rejectsNonObsidianUris() {
        assertThrows(
                IllegalArgumentException.class,
                () -> ClipCallbackContract.addSuccessCallback(
                        "https://example.com",
                        "entry"
                )
        );
    }
}
