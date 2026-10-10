package dev.huju.geckoclipper;

import java.net.URI;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** Pure display decisions for a history card. */
final class HistoryCardModel {
    enum Chip {
        SHARED,
        OPENED,
        SENT,
        NOT_CONFIRMED,
        SAVED
    }

    private HistoryCardModel() {
    }

    /** Delivery state only; whether the note still exists is shown separately. */
    static Chip chip(ClipHistoryEntry entry, NotePresence presence, long nowMillis) {
        if (entry.isSaved()) {
            return Chip.SAVED;
        }
        if (entry.isSent()) {
            // Obsidian's x-success callback is not reliable (some versions
            // never send it), so only a note that is absent from the vault
            // counts against a clip.
            boolean unconfirmed = UnconfirmedClipNotice.isUnconfirmed(entry, nowMillis);
            return unconfirmed && presence == NotePresence.MISSING
                    ? Chip.NOT_CONFIRMED
                    : Chip.SENT;
        }
        return entry.origin() == Origin.SHARE ? Chip.SHARED : Chip.OPENED;
    }

    /** When the entry last changed: saved, else sent, else received. */
    static long activityTime(ClipHistoryEntry entry) {
        if (entry.savedAt() != null) {
            return entry.savedAt();
        }
        if (entry.sentAt() != null) {
            return entry.sentAt();
        }
        return entry.receivedAt();
    }

    /** Orders by the time shown on each card so the list never looks shuffled. */
    static List<ClipHistoryEntry> newestFirst(List<ClipHistoryEntry> entries) {
        List<ClipHistoryEntry> sorted = new ArrayList<>(entries);
        sorted.sort(Comparator.comparingLong(HistoryCardModel::activityTime).reversed());
        return sorted;
    }

    /** The page's host without "www.", or the raw text when it has none. */
    static String host(String url) {
        if (url == null) {
            return "";
        }
        try {
            String host = URI.create(url.trim()).getHost();
            if (host == null || host.isEmpty()) {
                return url;
            }
            host = host.toLowerCase(Locale.ROOT);
            return host.startsWith("www.") ? host.substring(4) : host;
        } catch (IllegalArgumentException error) {
            return url;
        }
    }
}
