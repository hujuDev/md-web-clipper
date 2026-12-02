package dev.huju.mdclip.extension

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ClipperEventTest {
    private fun parse(json: String) = ClipperEvent.parse(JSONObject(json))

    @Test
    fun readsTheReaderAndHighlighterState() {
        assertEquals(
            ClipperEvent.State(reader = true, highlighter = false),
            parse("""{"type":"state","reader":true,"highlighter":false}"""),
        )
        assertEquals(ClipperEvent.State(reader = false, highlighter = false), parse("""{"type":"state"}"""))
    }

    @Test
    fun readsFaviconRepliesWithAndWithoutAnIconLink() {
        assertEquals(
            ClipperEvent.Favicon("example.com", "https://example.com/icon.png"),
            parse("""{"type":"favicon","host":"example.com","iconUrl":"https://example.com/icon.png"}"""),
        )
        assertEquals(
            ClipperEvent.Favicon("example.com", null),
            parse("""{"type":"favicon","host":"example.com","iconUrl":null}"""),
        )
    }

    @Test
    fun readsSettingsImportResults() {
        assertEquals(ClipperEvent.SettingsImported(true, null), parse("""{"type":"settingsImported","ok":true}"""))
        assertEquals(
            ClipperEvent.SettingsImported(false, "Bad file"),
            parse("""{"type":"settingsImported","ok":false,"error":"Bad file"}"""),
        )
    }

    @Test
    fun aFailedSettingsExportHasNoJson() {
        assertEquals(ClipperEvent.SettingsExport("{}"), parse("""{"type":"settingsExport","json":"{}"}"""))
        assertEquals(ClipperEvent.SettingsExport(null), parse("""{"type":"settingsExport","json":null}"""))
    }

    @Test
    fun readsSettingsChangesOnlyWithJson() {
        assertEquals(ClipperEvent.SettingsChanged("{}"), parse("""{"type":"settingsChanged","json":"{}"}"""))
        assertNull(parse("""{"type":"settingsChanged"}"""))
    }

    @Test
    fun unknownMessagesAreIgnored() {
        assertNull(parse("""{"type":"somethingNew"}"""))
        assertNull(parse("""{}"""))
        assertNull(ClipperEvent.parse("not json"))
        assertNull(ClipperEvent.parse(null))
    }
}
