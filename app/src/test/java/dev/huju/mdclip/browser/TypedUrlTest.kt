package dev.huju.mdclip.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TypedUrlTest {
    @Test
    fun webUrlsPassThroughTrimmed() {
        assertEquals("https://a.com/x?y=1", TypedUrl.normalize("  https://a.com/x?y=1 \n"))
        assertEquals("HTTP://A.COM", TypedUrl.normalize("HTTP://A.COM"))
    }

    @Test
    fun bareAddressesGetHttps() {
        assertEquals("https://example.com", TypedUrl.normalize("example.com"))
        assertEquals("https://example.com/a/b", TypedUrl.normalize(" example.com/a/b "))
        assertEquals("https://www.example.co.uk/x", TypedUrl.normalize("www.example.co.uk/x"))
    }

    @Test
    fun textThatIsNotAnAddressIsRejected() {
        listOf(
            null,
            "   ",
            "not a url",
            "localhost",
            "ftp://example.com/file",
            "javascript:alert('a.b')",
            "https://",
            "v1.2",
            "3.14",
            "a.b",
            "foo.c0m",
        ).forEach { assertNull(it, TypedUrl.normalize(it)) }
    }

    @Test
    fun ipAddressesAndLongDomainsAreAccepted() {
        assertEquals("https://192.168.0.10/x", TypedUrl.normalize("192.168.0.10/x"))
        assertEquals("https://example.photography", TypedUrl.normalize("example.photography"))
        assertEquals("https://example.com:8080/x", TypedUrl.normalize("example.com:8080/x"))
    }

    @Test
    fun clipboardTextYieldsTheFirstLinkInIt() {
        assertEquals("https://example.com/a", TypedUrl.fromClipboard("Look at https://example.com/a. Thanks!"))
        assertEquals("https://example.com", TypedUrl.fromClipboard("example.com"))
        assertNull(TypedUrl.fromClipboard("just some words"))
        assertNull(TypedUrl.fromClipboard(null))
    }
}
