package dev.huju.mdclip.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomePageTest {
    private fun item(canOpenNote: Boolean) = HomePage.Item(
        "id 1/2",
        "<b>Title</b> & co",
        "example.com",
        "E",
        "Saved",
        "#0a0",
        "5 min ago",
        canOpenNote,
    )

    @Test
    fun withoutHistoryThereIsNoRecentList() {
        val html = HomePage.html(HomePage.Theme.of(false), emptyList())
        assertTrue(html.contains("Paste link and clip"))
        assertFalse(html.contains("Recent"))
    }

    @Test
    fun itemsAreEscapedAndLinksRoundTrip() {
        val html = HomePage.html(HomePage.Theme.of(true), listOf(item(true)))
        assertTrue(html.contains("&lt;b&gt;Title&lt;/b&gt; &amp; co"))
        assertFalse(html.contains("<b>Title"))
        val link = html.substring(html.indexOf("webclipper:open-note")).substringBefore('"')
        val action = HomePage.parseAction(link)!!
        assertEquals(HomePage.Action.Kind.OPEN_NOTE, action.kind)
        assertEquals("id 1/2", action.entryId)
    }

    @Test
    fun noteLinkOnlyWhenTheNoteCanBeOpened() {
        assertFalse(HomePage.html(HomePage.Theme.of(false), listOf(item(false))).contains("open-note"))
    }

    @Test
    fun siteIconReplacesTheInitialOnlyForPngDataUris() {
        val withIcon = item(false).apply { iconDataUri = "data:image/png;base64,iVBORw0KGgo=" }
        assertTrue(
            HomePage.html(HomePage.Theme.of(false), listOf(withIcon))
                .contains("<img alt=\"\" src=\"data:image/png;base64,iVBORw0KGgo=\">"),
        )

        val hostile = item(false).apply { iconDataUri = "javascript:alert(1)\"><script>" }
        val html = HomePage.html(HomePage.Theme.of(false), listOf(hostile))
        assertFalse(html.contains("<img"))
        assertFalse(html.contains("javascript:"))
    }

    @Test
    fun parsesActionsAndRejectsOthers() {
        assertEquals(HomePage.Action.Kind.HISTORY, HomePage.parseAction("webclipper:history")!!.kind)
        assertEquals(HomePage.Action.Kind.PASTE, HomePage.parseAction("webclipper:paste")!!.kind)
        assertEquals(HomePage.Action.Kind.OPEN_PAGE, HomePage.parseAction("webclipper:open-page?id=a")!!.kind)
        assertNull(HomePage.parseAction("webclipper:open-page?id="))
        assertNull(HomePage.parseAction("webclipper:delete?id=a"))
        assertNull(HomePage.parseAction("https://example.com/"))
        assertNull(HomePage.parseAction(null))
    }
}
