package dev.huju.mdclip;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class HomePageTest {
    private static HomePage.LastClip last(boolean canOpenNote) {
        return new HomePage.LastClip(
                "id 1/2", "<b>Title</b> & co", "example.com", "Saved in Obsidian",
                "#0a0", "Nov 23, 2026, 17:00", "Vault · Clippings/Title", null,
                canOpenNote
        );
    }

    @Test
    public void withoutHistoryThereIsNoLastClip() {
        String html = HomePage.html(HomePage.Theme.of(false), null);
        assertTrue(html.contains("Clip a web page"));
        assertFalse(html.contains("Latest in history"));
    }

    @Test
    public void lastClipIsEscapedAndLinksRoundTrip() {
        String html = HomePage.html(HomePage.Theme.of(true), last(true));
        assertTrue(html.contains("&lt;b&gt;Title&lt;/b&gt; &amp; co"));
        assertFalse(html.contains("<b>Title"));
        String link = html.substring(html.indexOf("webclipper:open-note"));
        link = link.substring(0, link.indexOf('"'));
        HomePage.Action action = HomePage.parseAction(link);
        assertEquals(HomePage.Action.Kind.OPEN_NOTE, action.kind);
        assertEquals("id 1/2", action.entryId);
    }

    @Test
    public void openNoteOnlyWhenTheNoteCanBeOpened() {
        assertFalse(HomePage.html(HomePage.Theme.of(false), last(false))
                .contains("open-note"));
    }

    @Test
    public void parsesActionsAndRejectsOthers() {
        assertEquals(HomePage.Action.Kind.HISTORY,
                HomePage.parseAction("webclipper:history").kind);
        assertEquals(HomePage.Action.Kind.OPEN_PAGE,
                HomePage.parseAction("webclipper:open-page?id=a").kind);
        assertNull(HomePage.parseAction("webclipper:open-page?id="));
        assertNull(HomePage.parseAction("webclipper:delete?id=a"));
        assertNull(HomePage.parseAction("https://example.com/"));
        assertNull(HomePage.parseAction(null));
    }
}
