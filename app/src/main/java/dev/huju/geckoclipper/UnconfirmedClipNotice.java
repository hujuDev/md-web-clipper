package dev.huju.geckoclipper;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Decides when the most recent clip should be reported as never confirmed by
 * Obsidian's x-success callback, so the user can clip again.
 */
final class UnconfirmedClipNotice {
    // Same window the vault check allows Obsidian to write the note in.
    static final long CONFIRMATION_TIMEOUT_MILLIS =
            NotePresenceResolver.CONFIRMATION_GRACE_MILLIS;
    static final long MAX_NOTICE_AGE_MILLIS = 10 * 60_000;

    private final Set<String> reported = new HashSet<>();

    /** True for a sent entry whose callback is overdue. */
    static boolean isUnconfirmed(ClipHistoryEntry entry, long nowMillis) {
        return millisUntilTimeout(entry, nowMillis) >= 0
                && nowMillis > entry.sentAt() + CONFIRMATION_TIMEOUT_MILLIS;
    }

    /**
     * Time left before a sent entry counts as unconfirmed, 0 when already
     * overdue, or -1 when there is nothing to wait for.
     */
    static long millisUntilTimeout(ClipHistoryEntry entry, long nowMillis) {
        if (entry == null || !entry.isSent() || entry.isSaved()) {
            return -1;
        }
        long deadline = entry.sentAt() + CONFIRMATION_TIMEOUT_MILLIS;
        return Math.max(0, deadline - nowMillis);
    }

    /**
     * Returns the newest sent entry once, if it is overdue and recent enough
     * to be worth interrupting for. Older attempts are left to the history
     * list, where they show as not confirmed.
     */
    ClipHistoryEntry takeUnconfirmed(List<ClipHistoryEntry> newestFirst, long nowMillis) {
        for (ClipHistoryEntry entry : newestFirst) {
            if (!entry.isSent()) {
                continue;
            }
            if (!isUnconfirmed(entry, nowMillis)
                    || nowMillis - entry.sentAt() > MAX_NOTICE_AGE_MILLIS
                    || !reported.add(entry.id())) {
                return null;
            }
            return entry;
        }
        return null;
    }
}
