package dev.huju.mdclip;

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

    /** Why a sent clip's note is missing from the vault, if it is. */
    enum MissingNote {
        NONE,
        /** The note was saved once, so it was deleted, renamed or moved since. */
        REMOVED,
        /** The note was never seen in the vault. */
        NEVER_ARRIVED
    }

    static MissingNote missingNote(ClipHistoryEntry entry, NotePresence presence) {
        if (presence != NotePresence.MISSING || !entry.isSent()) {
            return MissingNote.NONE;
        }
        return entry.isSaved() ? MissingNote.REMOVED : MissingNote.NEVER_ARRIVED;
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

    /** One history row: the newest entry plus older repeats it stands for. */
    static final class Row {
        final ClipHistoryEntry entry;
        /** The shown entry first, then the hidden repeats; deleted together. */
        final List<ClipHistoryEntry> entries;

        Row(ClipHistoryEntry entry, List<ClipHistoryEntry> entries) {
            this.entry = entry;
            this.entries = entries;
        }
    }

    /**
     * Newest-first rows where pages that were only opened again (never sent)
     * fold into the newest row for the same address, so reopening a page
     * doesn't fill the list. Every clip that was sent keeps its own row.
     */
    static List<Row> rows(List<ClipHistoryEntry> entries) {
        List<Row> rows = new ArrayList<>();
        java.util.Map<String, Row> byUrl = new java.util.HashMap<>();
        for (ClipHistoryEntry entry : newestFirst(entries)) {
            String url = displayUrl(entry);
            Row newer = url != null ? byUrl.get(url) : null;
            if (newer != null && !entry.isSent()) {
                newer.entries.add(entry);
                continue;
            }
            List<ClipHistoryEntry> members = new ArrayList<>();
            members.add(entry);
            Row row = new Row(entry, members);
            rows.add(row);
            if (url != null && !byUrl.containsKey(url)) {
                byUrl.put(url, row);
            }
        }
        return rows;
    }

    /** The resolved address, else the shared one. */
    static String displayUrl(ClipHistoryEntry entry) {
        String resolved = entry.resolvedUrl();
        return resolved != null && !resolved.isBlank() ? resolved : entry.originalUrl();
    }

    /** Whole calendar days between {@code time} and {@code now} in {@code zone}. */
    static long daysAgo(long time, long now, java.time.ZoneId zone) {
        java.time.LocalDate day = java.time.Instant.ofEpochMilli(time).atZone(zone).toLocalDate();
        java.time.LocalDate today = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate();
        return java.time.temporal.ChronoUnit.DAYS.between(day, today);
    }

    /** Uppercase first letter of the host, for the row's site badge. */
    static String initial(String host) {
        if (host == null || host.isBlank()) {
            return "?";
        }
        int codePoint = host.codePointAt(0);
        return new String(Character.toChars(Character.toUpperCase(codePoint)));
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
