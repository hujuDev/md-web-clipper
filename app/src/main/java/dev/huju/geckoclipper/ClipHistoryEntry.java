package dev.huju.geckoclipper;

import java.util.Objects;

/** An immutable snapshot of one clipping attempt. */
public final class ClipHistoryEntry {
    // These limits keep the worst-case 100-entry SharedPreferences payload
    // below roughly 2 MiB after Base64 encoding while leaving ample room for
    // real-world browser URLs and Obsidian paths.
    static final int MAX_ID_UTF8_BYTES = 128;
    static final int MAX_URL_UTF8_BYTES = 4_096;
    static final int MAX_TITLE_UTF8_BYTES = 512;
    static final int MAX_TARGET_UTF8_BYTES = 4_096;

    private final String id;
    private final Origin origin;
    private final String originalUrl;
    private final String resolvedUrl;
    private final String title;
    private final long receivedAt;
    private final Long sentAt;
    private final Long savedAt;
    private final ObsidianNoteTarget target;

    ClipHistoryEntry(
            String id,
            Origin origin,
            String originalUrl,
            String resolvedUrl,
            String title,
            long receivedAt,
            Long sentAt,
            Long savedAt,
            ObsidianNoteTarget target
    ) {
        this.id = requireBoundedNonBlank(
                id,
                "id",
                MAX_ID_UTF8_BYTES
        );
        this.origin = Objects.requireNonNull(origin, "origin");
        this.originalUrl = requireBoundedNonBlank(
                originalUrl,
                "originalUrl",
                MAX_URL_UTF8_BYTES
        );
        this.resolvedUrl = requireBoundedNonBlank(
                resolvedUrl,
                "resolvedUrl",
                MAX_URL_UTF8_BYTES
        );
        this.title = normalizeTitle(title);
        this.receivedAt = receivedAt;
        this.sentAt = sentAt;
        this.savedAt = savedAt;
        this.target = target;

        if (receivedAt < 0
                || (sentAt != null && sentAt < receivedAt)
                || (savedAt != null && (sentAt == null || savedAt < sentAt))) {
            throw new IllegalArgumentException("Invalid history timestamps");
        }
        if (target != null) {
            requireBoundedNonBlank(
                    target.handoffKey(),
                    "target",
                    MAX_TARGET_UTF8_BYTES
            );
        }
        if ((sentAt == null) != (target == null)) {
            throw new IllegalArgumentException("A sent entry must have a target");
        }
        if (savedAt != null
                && (sentAt == null
                || target == null
                || !target.isActualOpenTarget())) {
            throw new IllegalArgumentException("A saved entry needs an actual open target");
        }
        if (savedAt == null && target != null && target.isActualOpenTarget()) {
            throw new IllegalArgumentException("An actual open target must be saved");
        }
    }

    static ClipHistoryEntry received(
            String id,
            Origin origin,
            String originalUrl,
            long receivedAt
    ) {
        return new ClipHistoryEntry(
                id,
                origin,
                originalUrl,
                originalUrl,
                null,
                receivedAt,
                null,
                null,
                null
        );
    }

    ClipHistoryEntry withPage(String nextResolvedUrl, String nextTitle) {
        return new ClipHistoryEntry(
                id,
                origin,
                originalUrl,
                nextResolvedUrl,
                nextTitle,
                receivedAt,
                sentAt,
                savedAt,
                target
        );
    }

    ClipHistoryEntry withSent(long time, ObsidianNoteTarget requestedTarget) {
        return new ClipHistoryEntry(
                id,
                origin,
                originalUrl,
                resolvedUrl,
                title,
                receivedAt,
                Math.max(receivedAt, time),
                null,
                requestedTarget
        );
    }

    ClipHistoryEntry withSaved(long time, ObsidianNoteTarget actualTarget) {
        if (sentAt == null) {
            throw new IllegalStateException("A received entry cannot be marked saved");
        }
        return new ClipHistoryEntry(
                id,
                origin,
                originalUrl,
                resolvedUrl,
                title,
                receivedAt,
                sentAt,
                Math.max(sentAt, time),
                actualTarget
        );
    }

    public String id() {
        return id;
    }

    public Origin origin() {
        return origin;
    }

    public String originalUrl() {
        return originalUrl;
    }

    public String resolvedUrl() {
        return resolvedUrl;
    }

    public String title() {
        return title;
    }

    public long receivedAt() {
        return receivedAt;
    }

    public Long sentAt() {
        return sentAt;
    }

    public Long savedAt() {
        return savedAt;
    }

    public ObsidianNoteTarget target() {
        return target;
    }

    public ClipStatus status() {
        if (savedAt != null) {
            return ClipStatus.SAVED_IN_OBSIDIAN;
        }
        if (sentAt != null) {
            return ClipStatus.SENT_TO_OBSIDIAN;
        }
        return ClipStatus.RECEIVED;
    }

    /** True for both sent and confirmed-saved entries. */
    public boolean isSent() {
        return sentAt != null;
    }

    public boolean isSaved() {
        return savedAt != null;
    }

    public String openUri() {
        // A regular new-note handoff already provides a safe requested file
        // target, so it can be opened immediately. The later success callback
        // still replaces it with Obsidian's exact target when, for example, a
        // duplicate-name suffix was added. Daily-note requests naturally stay
        // unavailable because their target has no predictable open URI.
        return isSent() && target != null ? target.openUri() : null;
    }

    public String noteLabel() {
        return target == null ? null : target.noteLabel();
    }

    static boolean isValidId(String value) {
        return value != null
                && !value.isBlank()
                && isWithinUtf8Limit(value, MAX_ID_UTF8_BYTES);
    }

    private static String requireBoundedNonBlank(
            String value,
            String name,
            int maxUtf8Bytes
    ) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        if (!isWithinUtf8Limit(value, maxUtf8Bytes)) {
            throw new IllegalArgumentException(name + " is too long");
        }
        return value;
    }

    private static String normalizeTitle(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String truncated = truncateUtf8(value, MAX_TITLE_UTF8_BYTES);
        return truncated.isBlank() ? null : truncated;
    }

    private static boolean isWithinUtf8Limit(String value, int maxBytes) {
        int bytes = 0;
        for (int offset = 0; offset < value.length();) {
            int codePoint = value.codePointAt(offset);
            bytes += utf8Width(codePoint);
            if (bytes > maxBytes) {
                return false;
            }
            offset += Character.charCount(codePoint);
        }
        return true;
    }

    private static String truncateUtf8(String value, int maxBytes) {
        int bytes = 0;
        int offset = 0;
        while (offset < value.length()) {
            int codePoint = value.codePointAt(offset);
            int width = utf8Width(codePoint);
            if (bytes + width > maxBytes) {
                break;
            }
            bytes += width;
            offset += Character.charCount(codePoint);
        }
        return offset == value.length() ? value : value.substring(0, offset);
    }

    private static int utf8Width(int codePoint) {
        if (codePoint <= 0x7f) {
            return 1;
        }
        if (codePoint <= 0x7ff) {
            return 2;
        }
        if (codePoint <= 0xffff) {
            return 3;
        }
        return 4;
    }
}
