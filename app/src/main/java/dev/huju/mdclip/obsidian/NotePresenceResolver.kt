package dev.huju.mdclip.obsidian

import dev.huju.mdclip.history.ClipHistoryEntry
import java.util.Locale
import kotlin.math.max

/** Maps Obsidian note targets onto vault files and checks them. */
internal object NotePresenceResolver {
    /** How long Obsidian gets to write a note (cold starts are slow) before it counts as missing. */
    const val CONFIRMATION_GRACE_MILLIS: Long = 30_000

    /** A note written this far before the send timestamp still counts as that clip's. */
    private const val CLOCK_SLACK_MILLIS: Long = 5_000

    /** Obsidian numbers duplicates "Name 1", "Name 2", ... */
    private const val MAX_DUPLICATE_CANDIDATES = 10

    /** Outcome of checking one history entry. */
    class EntryCheck(
        @JvmField val presence: NotePresence,
        /** Set when a sent clip's note was found in the vault: what to record as saved. */
        @JvmField val actualTarget: ObsidianNoteTarget?,
        @JvmField val savedAtMillis: Long,
    )

    private val UNKNOWN = EntryCheck(NotePresence.UNKNOWN, null, 0)

    /** Whether the target's exact file exists right now. */
    @JvmStatic
    fun resolve(target: ObsidianNoteTarget?, files: VaultFiles): NotePresence {
        val path = relativePath(target) ?: return NotePresence.UNKNOWN
        val modified = files.lastModified(target!!.vault, path) ?: return NotePresence.UNKNOWN
        return if (modified >= 0) NotePresence.PRESENT else NotePresence.MISSING
    }

    /**
     * Checks one entry. A sent clip counts as saved when the vault holds a note
     * written after it was sent (Obsidian does not reliably call back), so an
     * older note of the same name is not mistaken for the clip.
     */
    @JvmStatic
    fun check(entry: ClipHistoryEntry, files: VaultFiles, nowMillis: Long): EntryCheck {
        val target = entry.target
        val sentAt = entry.sentAt
        if (sentAt == null || target == null) {
            return UNKNOWN
        }
        if (entry.isSaved) {
            return EntryCheck(resolve(target, files), null, 0)
        }
        val path = relativePath(target) ?: return UNKNOWN

        val threshold = sentAt - CLOCK_SLACK_MILLIS
        var best: List<String>? = null
        var bestModified = Long.MAX_VALUE
        var reachable = false
        for (candidate in candidatePaths(path, MAX_DUPLICATE_CANDIDATES)) {
            val modified = files.lastModified(target.vault, candidate) ?: return UNKNOWN
            reachable = true
            if (modified < 0) {
                break // duplicates are numbered consecutively
            }
            // 0 means the provider reports no time; accept rather than never confirm.
            if ((modified >= threshold || modified == 0L) && modified < bestModified) {
                best = candidate
                bestModified = modified
            }
        }
        if (best != null) {
            val actual = ObsidianNoteTarget.forOpenFile(
                target.vault,
                withoutMarkdownExtension(best.joinToString("/")),
            )
            if (actual != null) {
                return EntryCheck(NotePresence.PRESENT, actual, max(sentAt, bestModified))
            }
        }
        if (!reachable || nowMillis - sentAt <= CONFIRMATION_GRACE_MILLIS) {
            return UNKNOWN
        }
        return EntryCheck(NotePresence.MISSING, null, 0)
    }

    /**
     * Vault-relative path segments of the target's file, or null when the
     * target has no vault-relative file (daily notes, absolute paths) or the
     * path is not safe to look up.
     */
    @JvmStatic
    fun relativePath(target: ObsidianNoteTarget?): List<String>? {
        var file = target?.file ?: return null
        if (file.startsWith("/")) {
            file = file.substring(1)
        }
        val segments = ArrayList<String>()
        for (segment in file.split("/")) {
            if (segment.isEmpty() || segment == "." || segment == "..") {
                return null
            }
            segments.add(segment)
        }
        val last = segments.size - 1
        segments[last] = withExtension(segments[last])
        return segments
    }

    /** The path itself followed by its numbered duplicates, up to [count] entries. */
    @JvmStatic
    fun candidatePaths(path: List<String>, count: Int): List<List<String>> {
        val result = ArrayList<List<String>>()
        result.add(path)
        val name = path[path.size - 1]
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val extension = if (dot > 0) name.substring(dot) else ""
        for (number in 1 until count) {
            val variant = ArrayList(path)
            variant[variant.size - 1] = "$stem $number$extension"
            result.add(variant)
        }
        return result
    }

    private fun withExtension(name: String): String {
        val lower = name.lowercase(Locale.ROOT)
        // Obsidian treats a bare name as a Markdown note; "v1.2 notes" is one.
        if (lower.endsWith(".md") || lower.endsWith(".canvas") || lower.endsWith(".base")) {
            return name
        }
        return "$name.md"
    }

    private fun withoutMarkdownExtension(file: String): String =
        if (file.lowercase(Locale.ROOT).endsWith(".md")) file.substring(0, file.length - 3) else file
}
