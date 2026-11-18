package dev.huju.mdclip;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class FileTypesTest {

    @Test
    public void extensionOnlyAcceptOpensAllFiles() {
        assertArrayEquals(
                new String[] {"*/*"},
                FileTypes.pickerMimeTypes(new String[] {".json"})
        );
    }

    @Test
    public void missingAcceptOpensAllFiles() {
        assertArrayEquals(new String[] {"*/*"}, FileTypes.pickerMimeTypes(null));
        assertArrayEquals(new String[] {"*/*"}, FileTypes.pickerMimeTypes(new String[0]));
    }

    @Test
    public void mimeTypesArePassedThroughOnce() {
        assertArrayEquals(
                new String[] {"application/json", "text/plain"},
                FileTypes.pickerMimeTypes(
                        new String[] {"application/json", " Text/Plain ", "application/json"}
                )
        );
    }

    @Test
    public void mixedExtensionAndMimeOpensAllFiles() {
        assertArrayEquals(
                new String[] {"*/*"},
                FileTypes.pickerMimeTypes(new String[] {"application/json", ".json"})
        );
    }

    @Test
    public void readsQuotedFileName() {
        assertEquals(
                "obsidian-web-clipper-settings.json",
                FileTypes.downloadFileName(
                        "attachment; filename=\"obsidian-web-clipper-settings.json\""
                )
        );
    }

    @Test
    public void prefersEncodedFileName() {
        assertEquals(
                "Notizen ä+b.json",
                FileTypes.downloadFileName(
                        "attachment; filename=\"fallback.json\"; "
                                + "filename*=UTF-8''Notizen%20%C3%A4+b.json"
                )
        );
    }

    @Test
    public void stripsPathsFromFileName() {
        assertEquals(
                "settings.json",
                FileTypes.downloadFileName("attachment; filename=\"../../etc/settings.json\"")
        );
    }

    @Test
    public void fallsBackWithoutFileName() {
        assertEquals("download", FileTypes.downloadFileName(null));
        assertEquals("download", FileTypes.downloadFileName("attachment"));
        assertEquals("download", FileTypes.downloadFileName("attachment; filename=\"..\""));
    }
}
