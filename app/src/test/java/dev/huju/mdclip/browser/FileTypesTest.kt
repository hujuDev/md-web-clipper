package dev.huju.mdclip.browser

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class FileTypesTest {
    @Test
    fun extensionOnlyAcceptOpensAllFiles() {
        assertArrayEquals(arrayOf("*/*"), FileTypes.pickerMimeTypes(arrayOf(".json")))
    }

    @Test
    fun missingAcceptOpensAllFiles() {
        assertArrayEquals(arrayOf("*/*"), FileTypes.pickerMimeTypes(null))
        assertArrayEquals(arrayOf("*/*"), FileTypes.pickerMimeTypes(arrayOf()))
    }

    @Test
    fun mimeTypesArePassedThroughOnce() {
        assertArrayEquals(
            arrayOf("application/json", "text/plain"),
            FileTypes.pickerMimeTypes(arrayOf("application/json", " Text/Plain ", "application/json")),
        )
    }

    @Test
    fun mixedExtensionAndMimeOpensAllFiles() {
        assertArrayEquals(arrayOf("*/*"), FileTypes.pickerMimeTypes(arrayOf("application/json", ".json")))
    }

    @Test
    fun readsQuotedFileName() {
        assertEquals(
            "obsidian-web-clipper-settings.json",
            FileTypes.downloadFileName("attachment; filename=\"obsidian-web-clipper-settings.json\""),
        )
    }

    @Test
    fun prefersEncodedFileName() {
        assertEquals(
            "Notizen ä+b.json",
            FileTypes.downloadFileName(
                "attachment; filename=\"fallback.json\"; filename*=UTF-8''Notizen%20%C3%A4+b.json",
            ),
        )
    }

    @Test
    fun stripsPathsFromFileName() {
        assertEquals("settings.json", FileTypes.downloadFileName("attachment; filename=\"../../etc/settings.json\""))
    }

    @Test
    fun fallsBackWithoutFileName() {
        assertEquals("download", FileTypes.downloadFileName(null))
        assertEquals("download", FileTypes.downloadFileName("attachment"))
        assertEquals("download", FileTypes.downloadFileName("attachment; filename=\"..\""))
    }
}
