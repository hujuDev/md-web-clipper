package dev.huju.mdclip.history

import dev.huju.mdclip.obsidian.NotePresence
import java.net.URI
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Locale

/** Pure display decisions for a history card. */
internal object HistoryCardModel {
    enum class Chip {
        SHARED,
        OPENED,
        SENT,
        NOT_CONFIRMED,
        SAVED,
    }

    /** Why a sent clip's note is missing from the vault, if it is. */
    enum class MissingNote {
        NONE,

        /** The note was saved once, so it was deleted, renamed or moved since. */
        REMOVED,

        /** The note was never seen in the vault. */
        NEVER_ARRIVED,
    }

    /** One history row: the newest entry plus older repeats it stands for. */
    class Row(
        @JvmField val entry: ClipHistoryEntry,
        /** The shown entry first, then the hidden repeats; deleted together. */
        @JvmField val entries: MutableList<ClipHistoryEntry>,
    )

    /** Delivery state only; whether the note still exists is shown separately. */
    @JvmStatic
    fun chip(entry: ClipHistoryEntry, presence: NotePresence?, nowMillis: Long): Chip {
        if (entry.isSaved) {
            return Chip.SAVED
        }
        if (entry.isSent) {
            // Obsidian's x-success callback is not reliable (some versions
            // never send it), so only a note that is absent from the vault
            // counts against a clip.
            val unconfirmed = UnconfirmedClipNotice.isUnconfirmed(entry, nowMillis)
            return if (unconfirmed && presence == NotePresence.MISSING) Chip.NOT_CONFIRMED else Chip.SENT
        }
        return if (entry.origin == Origin.SHARE) Chip.SHARED else Chip.OPENED
    }

    @JvmStatic
    fun missingNote(entry: ClipHistoryEntry, presence: NotePresence?): MissingNote {
        if (presence != NotePresence.MISSING || !entry.isSent) {
            return MissingNote.NONE
        }
        return if (entry.isSaved) MissingNote.REMOVED else MissingNote.NEVER_ARRIVED
    }

    /** When the entry last changed: saved, else sent, else received. */
    @JvmStatic
    fun activityTime(entry: ClipHistoryEntry): Long = entry.savedAt ?: entry.sentAt ?: entry.receivedAt

    /**
     * Newest-first rows where pages that were only opened again (never sent)
     * fold into the newest row for the same address, so reopening a page
     * doesn't fill the list. Every clip that was sent keeps its own row.
     */
    @JvmStatic
    fun rows(entries: List<ClipHistoryEntry>): List<Row> {
        val rows = ArrayList<Row>()
        val byUrl = HashMap<String, Row>()
        for (entry in newestFirst(entries)) {
            val url = displayUrl(entry)
            val newer = if (url != null) byUrl[url] else null
            if (newer != null && !entry.isSent) {
                newer.entries.add(entry)
                continue
            }
            val row = Row(entry, mutableListOf(entry))
            rows.add(row)
            if (url != null && !byUrl.containsKey(url)) {
                byUrl[url] = row
            }
        }
        return rows
    }

    /** The resolved address, else the shared one. */
    @JvmStatic
    fun displayUrl(entry: ClipHistoryEntry): String? {
        val resolved = entry.resolvedUrl
        return if (!resolved.isNullOrBlank()) resolved else entry.originalUrl
    }

    /** Whole calendar days between [time] and [now] in [zone]. */
    @JvmStatic
    fun daysAgo(time: Long, now: Long, zone: ZoneId): Long {
        val day = Instant.ofEpochMilli(time).atZone(zone).toLocalDate()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return ChronoUnit.DAYS.between(day, today)
    }

    /** Uppercase first letter of the host, for the row's site badge. */
    @JvmStatic
    fun initial(host: String?): String {
        if (host.isNullOrBlank()) {
            return "?"
        }
        return String(Character.toChars(Character.toUpperCase(host.codePointAt(0))))
    }

    /** Orders by the time shown on each card so the list never looks shuffled. */
    @JvmStatic
    fun newestFirst(entries: List<ClipHistoryEntry>): List<ClipHistoryEntry> =
        entries.sortedByDescending { activityTime(it) }

    /** The page's host without "www.", or the raw text when it has none. */
    @JvmStatic
    fun host(url: String?): String {
        if (url == null) {
            return ""
        }
        return try {
            val host: String? = URI.create(url.trim()).host
            if (host.isNullOrEmpty()) {
                url
            } else {
                host.lowercase(Locale.ROOT).removePrefix("www.")
            }
        } catch (error: IllegalArgumentException) {
            url
        }
    }
}
