package dev.huju.mdclip.history

import dev.huju.mdclip.obsidian.ObsidianNoteTarget
import java.util.Collections
import kotlin.math.max

/** Durable, bounded, newest-first clip history. */
internal class ClipHistoryRepository(
    private val storage: Storage,
    private val clock: Clock,
    private val idGenerator: IdGenerator,
    maxEntries: Int,
) {
    interface Storage {
        fun load(): String?

        fun save(payload: String)
    }

    fun interface Clock {
        fun nowMillis(): Long
    }

    fun interface IdGenerator {
        fun nextId(): String?
    }

    private val maxEntries: Int
    private var entries: List<ClipHistoryEntry>

    init {
        require(maxEntries > 0) { "maxEntries must be positive" }
        this.maxEntries = minOf(MAX_ENTRIES, maxEntries)
        val payload = try {
            storage.load()
        } catch (ignored: RuntimeException) {
            null
        }
        entries = ClipHistoryCodec.decode(payload, this.maxEntries)
    }

    /** Returns an immutable newest-first snapshot. */
    @Synchronized
    fun entries(): List<ClipHistoryEntry> = entries

    /** Records every receipt separately, including repeated shares of one URL. */
    @Synchronized
    fun recordReceived(origin: Origin, originalUrl: String?): String {
        require(!originalUrl.isNullOrBlank()) { "originalUrl must not be blank" }

        val id = nextUniqueId()
        val entry = ClipHistoryEntry.received(id, origin, originalUrl, max(0L, clock.nowMillis()))
        persist(listOf(entry) + entries.take(maxEntries - 1))
        return id
    }

    /** Updates resolved page metadata without changing history order or state. */
    @Synchronized
    fun updatePage(id: String?, resolvedUrl: String?, title: String?) {
        val index = indexOf(id)
        if (index < 0) {
            return
        }
        val current = entries[index]
        // Once the handoff has launched, this metadata describes the source
        // of that immutable clipping attempt. Later browser navigation must
        // not make a saved note appear to belong to a different page.
        if (current.isSent) {
            return
        }
        val nextUrl = if (resolvedUrl.isNullOrBlank()) current.resolvedUrl else resolvedUrl
        val nextTitle = if (title.isNullOrBlank()) null else title
        val candidate = current.withPage(nextUrl, nextTitle)
        if (candidate.resolvedUrl == current.resolvedUrl && candidate.title == current.title) {
            return
        }
        replace(index, candidate)
    }

    /**
     * Transitions a received entry to sent. Repeated calls are no-ops.
     *
     * @return true only when this call changed the lifecycle
     */
    @Synchronized
    fun markSent(id: String?, requestedTarget: ObsidianNoteTarget): Boolean {
        require(requestedTarget.isSaveTarget) { "markSent needs a new/daily save target" }
        val index = indexOf(id)
        if (index < 0 || entries[index].isSent) {
            return false
        }
        replace(index, entries[index].withSent(clock.nowMillis(), requestedTarget))
        return true
    }

    /**
     * Confirms the actual note returned by Obsidian and replaces the requested
     * target (which also captures duplicate-name suffixes). Repeated callbacks
     * are no-ops.
     */
    @Synchronized
    fun markSaved(id: String?, actualTarget: ObsidianNoteTarget): Boolean = markSavedAt(id, actualTarget, null)

    /** Like [markSaved] with a known save time. */
    @Synchronized
    fun markSaved(id: String?, actualTarget: ObsidianNoteTarget, savedAtMillis: Long): Boolean =
        markSavedAt(id, actualTarget, savedAtMillis)

    private fun markSavedAt(id: String?, actualTarget: ObsidianNoteTarget, savedAtMillis: Long?): Boolean {
        require(actualTarget.isActualOpenTarget) { "markSaved needs an open target" }
        val index = indexOf(id)
        if (index < 0) {
            return false
        }
        val current = entries[index]
        if (!current.isSent || current.isSaved) {
            return false
        }
        replace(index, current.withSaved(savedAtMillis ?: clock.nowMillis(), actualTarget))
        return true
    }

    /** Clears both the current snapshot and any malformed persisted remnants. */
    @Synchronized
    fun clear() {
        persist(emptyList())
    }

    /** Removes one history entry without affecting any Obsidian note. */
    @Synchronized
    fun delete(id: String?): Boolean {
        val index = indexOf(id)
        if (index < 0) {
            return false
        }
        persist(entries.toMutableList().apply { removeAt(index) })
        return true
    }

    private fun nextUniqueId(): String {
        repeat(32) {
            val candidate = idGenerator.nextId()
            if (ClipHistoryEntry.isValidId(candidate) && indexOf(candidate) < 0) {
                return candidate!!
            }
        }
        throw IllegalStateException("IdGenerator did not produce a unique id")
    }

    private fun indexOf(id: String?): Int {
        if (id == null) {
            return -1
        }
        return entries.indexOfFirst { it.id == id }
    }

    private fun replace(index: Int, entry: ClipHistoryEntry) {
        persist(entries.toMutableList().apply { set(index, entry) })
    }

    private fun persist(updated: List<ClipHistoryEntry>) {
        // Unmodifiable even for Java callers (Kotlin's toList() can hand out an ArrayList).
        val snapshot: List<ClipHistoryEntry> = Collections.unmodifiableList(ArrayList(updated))
        storage.save(ClipHistoryCodec.encode(snapshot))
        entries = snapshot
    }

    companion object {
        const val MAX_ENTRIES = 100
    }
}
