package dev.huju.geckoclipper;

import java.net.URI;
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
            boolean unconfirmed = UnconfirmedClipNotice.isUnconfirmed(entry, nowMillis);
            return unconfirmed && presence != NotePresence.PRESENT
                    ? Chip.NOT_CONFIRMED
                    : Chip.SENT;
        }
        return entry.origin() == Origin.SHARE ? Chip.SHARED : Chip.OPENED;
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
