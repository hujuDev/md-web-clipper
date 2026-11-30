package dev.huju.mdclip.history

import dev.huju.mdclip.obsidian.NotePresenceResolver
import kotlin.math.max

/**
 * Decides when the most recent clip should be reported as never confirmed by
 * Obsidian's x-success callback, so the user can clip again.
 */
internal class UnconfirmedClipNotice {
    private val reported = HashSet<String>()

    /**
     * Returns the newest sent entry once, if it is overdue and recent enough
     * to be worth interrupting for. Older attempts are left to the history
     * list, where they show as not confirmed.
     */
    fun takeUnconfirmed(newestFirst: List<ClipHistoryEntry>, nowMillis: Long): ClipHistoryEntry? {
        val entry = newestFirst.firstOrNull { it.isSent } ?: return null
        if (!isUnconfirmed(entry, nowMillis) ||
            nowMillis - entry.sentAt!! > MAX_NOTICE_AGE_MILLIS ||
            !reported.add(entry.id)
        ) {
            return null
        }
        return entry
    }

    companion object {
        // Same window the vault check allows Obsidian to write the note in.
        @JvmField
        val CONFIRMATION_TIMEOUT_MILLIS: Long = NotePresenceResolver.CONFIRMATION_GRACE_MILLIS

        const val MAX_NOTICE_AGE_MILLIS: Long = 10 * 60_000

        /** True for a sent entry whose callback is overdue. */
        @JvmStatic
        fun isUnconfirmed(entry: ClipHistoryEntry?, nowMillis: Long): Boolean =
            millisUntilTimeout(entry, nowMillis) >= 0 &&
                nowMillis > entry!!.sentAt!! + CONFIRMATION_TIMEOUT_MILLIS

        /**
         * Time left before a sent entry counts as unconfirmed, 0 when already
         * overdue, or -1 when there is nothing to wait for.
         */
        @JvmStatic
        fun millisUntilTimeout(entry: ClipHistoryEntry?, nowMillis: Long): Long {
            val sentAt = entry?.sentAt
            if (sentAt == null || entry.isSaved) {
                return -1
            }
            val deadline = sentAt + CONFIRMATION_TIMEOUT_MILLIS
            return max(0, deadline - nowMillis)
        }
    }
}
