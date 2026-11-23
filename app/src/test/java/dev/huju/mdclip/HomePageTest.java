package dev.huju.mdclip;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

public final class HomePageTest {
    private static HomePage.Item item(boolean canOpenNote) {
        return new HomePage.Item(
                "id 1/2", "<b>Title</b> & co", "example.com", "E", "Saved",
                "#0a0", "5 min ago", canOpenNote
        );
    }

    @Test
    public void withoutHistoryThereIsNoRecentList() {
        String html = HomePage.html(HomePage.Theme.of(false), List.of());
        assertTrue(html.contains("Paste link and clip"));
        assertFalse(html.contains("Recent"));
    }

    @Test
    public void itemsAreEscapedAndLinksRoundTrip() {
        String html = HomePage.html(HomePage.Theme.of(true), List.of(item(true)));
        assertTrue(html.contains("&lt;b&gt;Title&lt;/b&gt; &amp; co"));
        assertFalse(html.contains("<b>Title"));
        String link = html.substring(html.indexOf("webclipper:open-note"));
        link = link.substring(0, link.indexOf('"'));
        HomePage.Action action = HomePage.parseAction(link);
        assertEquals(HomePage.Action.Kind.OPEN_NOTE, action.kind);
        assertEquals("id 1/2", action.entryId);
    }

    @Test
    public void noteLinkOnlyWhenTheNoteCanBeOpened() {
        assertFalse(HomePage.html(HomePage.Theme.of(false), List.of(item(false)))
                .contains("open-note"));
    }

    @Test
    public void siteIconReplacesTheInitialOnlyForPngDataUris() {
        HomePage.Item withIcon = item(false);
        withIcon.iconDataUri = "data:image/png;base64,iVBORw0KGgo=";
        assertTrue(HomePage.html(HomePage.Theme.of(false), List.of(withIcon))
                .contains("<img alt=\"\" src=\"data:image/png;base64,iVBORw0KGgo=\">"));

        HomePage.Item hostile = item(false);
        hostile.iconDataUri = "javascript:alert(1)\"><script>";
        String html = HomePage.html(HomePage.Theme.of(false), List.of(hostile));
        assertFalse(html.contains("<img"));
        assertFalse(html.contains("javascript:"));
    }

    @Test
    public void parsesActionsAndRejectsOthers() {
        assertEquals(HomePage.Action.Kind.HISTORY,
                HomePage.parseAction("webclipper:history").kind);
        assertEquals(HomePage.Action.Kind.PASTE,
                HomePage.parseAction("webclipper:paste").kind);
        assertEquals(HomePage.Action.Kind.OPEN_PAGE,
                HomePage.parseAction("webclipper:open-page?id=a").kind);
        assertNull(HomePage.parseAction("webclipper:open-page?id="));
        assertNull(HomePage.parseAction("webclipper:delete?id=a"));
        assertNull(HomePage.parseAction("https://example.com/"));
        assertNull(HomePage.parseAction(null));
    }
}
