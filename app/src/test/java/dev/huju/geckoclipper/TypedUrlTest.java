package dev.huju.geckoclipper;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public final class TypedUrlTest {
    @Test
    public void webUrlsPassThroughTrimmed() {
        assertEquals("https://a.com/x?y=1", TypedUrl.normalize("  https://a.com/x?y=1 \n"));
        assertEquals("HTTP://A.COM", TypedUrl.normalize("HTTP://A.COM"));
    }

    @Test
    public void bareAddressesGetHttps() {
        assertEquals("https://example.com", TypedUrl.normalize("example.com"));
        assertEquals("https://example.com/a/b", TypedUrl.normalize(" example.com/a/b "));
        assertEquals("https://www.example.co.uk/x", TypedUrl.normalize("www.example.co.uk/x"));
    }

    @Test
    public void textThatIsNotAnAddressIsRejected() {
        assertNull(TypedUrl.normalize(null));
        assertNull(TypedUrl.normalize("   "));
        assertNull(TypedUrl.normalize("not a url"));
        assertNull(TypedUrl.normalize("localhost"));
        assertNull(TypedUrl.normalize("ftp://example.com/file"));
        assertNull(TypedUrl.normalize("javascript:alert('a.b')"));
        assertNull(TypedUrl.normalize("https://"));
    }

    @Test
    public void clipboardTextYieldsTheFirstLinkInIt() {
        assertEquals(
                "https://example.com/a",
                TypedUrl.fromClipboard("Look at https://example.com/a. Thanks!")
        );
        assertEquals("https://example.com", TypedUrl.fromClipboard("example.com"));
        assertNull(TypedUrl.fromClipboard("just some words"));
        assertNull(TypedUrl.fromClipboard(null));
    }
}
