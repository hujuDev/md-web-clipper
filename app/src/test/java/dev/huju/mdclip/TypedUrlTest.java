package dev.huju.mdclip;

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
        assertNull(TypedUrl.normalize("v1.2"));
        assertNull(TypedUrl.normalize("3.14"));
        assertNull(TypedUrl.normalize("a.b"));
        assertNull(TypedUrl.normalize("foo.c0m"));
    }

    @Test
    public void ipAddressesAndLongDomainsAreAccepted() {
        assertEquals("https://192.168.0.10/x", TypedUrl.normalize("192.168.0.10/x"));
        assertEquals("https://example.photography", TypedUrl.normalize("example.photography"));
        assertEquals("https://example.com:8080/x", TypedUrl.normalize("example.com:8080/x"));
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
