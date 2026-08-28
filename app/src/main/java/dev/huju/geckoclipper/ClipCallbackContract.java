package dev.huju.geckoclipper;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/** Contract for Obsidian's x-success callback into the Android app. */
final class ClipCallbackContract {
    // App-ID-derived custom scheme minimizes accidental callback collisions.
    static final String SCHEME = "dev.huju.geckoclipper";
    static final String SAVED_HOST = "clip-saved";

    private ClipCallbackContract() {
    }

    static String successCallbackUri(String historyEntryId) {
        if (historyEntryId == null || historyEntryId.isBlank()) {
            throw new IllegalArgumentException("A history entry ID is required");
        }
        return SCHEME + "://" + SAVED_HOST + "/" + encode(historyEntryId);
    }

    static String addSuccessCallback(String obsidianSaveUri, String historyEntryId) {
        return ObsidianNoteTarget.appendXSuccessCallback(
                obsidianSaveUri,
                successCallbackUri(historyEntryId)
        );
    }

    private static String encode(String value) {
        try {
            return URLEncoder.encode(value, StandardCharsets.UTF_8.name())
                    .replace("+", "%20");
        } catch (UnsupportedEncodingException impossible) {
            throw new AssertionError(impossible);
        }
    }
}
