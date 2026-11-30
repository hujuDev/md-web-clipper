package dev.huju.mdclip.history

import dev.huju.mdclip.obsidian.ObsidianNoteTarget
import kotlin.math.max

/**
 * An immutable snapshot of one clipping attempt.
 *
 * Getters keep their record-style JVM names (`id()`, `sentAt()`, ...) for the
 * remaining Java callers.
 */
internal class ClipHistoryEntry(
    id: String?,
    origin: Origin?,
    originalUrl: String?,
    resolvedUrl: String?,
    title: String?,
    @get:JvmName("receivedAt") val receivedAt: Long,
    @get:JvmName("sentAt") val sentAt: Long?,
    @get:JvmName("savedAt") val savedAt: Long?,
    @get:JvmName("target") val target: ObsidianNoteTarget?,
) {
    @get:JvmName("id")
    val id: String = requireBoundedNonBlank(id, "id", MAX_ID_UTF8_BYTES)

    @get:JvmName("origin")
    val origin: Origin = requireNotNull(origin) { "origin" }

    @get:JvmName("originalUrl")
    val originalUrl: String = requireBoundedNonBlank(originalUrl, "originalUrl", MAX_URL_UTF8_BYTES)

    @get:JvmName("resolvedUrl")
    val resolvedUrl: String = requireBoundedNonBlank(resolvedUrl, "resolvedUrl", MAX_URL_UTF8_BYTES)

    @get:JvmName("title")
    val title: String? = normalizeTitle(title)

    init {
        require(
            receivedAt >= 0 &&
                (sentAt == null || sentAt >= receivedAt) &&
                (savedAt == null || (sentAt != null && savedAt >= sentAt)),
        ) { "Invalid history timestamps" }
        if (target != null) {
            requireBoundedNonBlank(target.handoffKey, "target", MAX_TARGET_UTF8_BYTES)
        }
        require((sentAt == null) == (target == null)) { "A sent entry must have a target" }
        require(savedAt == null || (sentAt != null && target != null && target.isActualOpenTarget)) {
            "A saved entry needs an actual open target"
        }
        require(!(savedAt == null && target != null && target.isActualOpenTarget)) {
            "An actual open target must be saved"
        }
    }

    fun withPage(nextResolvedUrl: String?, nextTitle: String?): ClipHistoryEntry =
        ClipHistoryEntry(id, origin, originalUrl, nextResolvedUrl, nextTitle, receivedAt, sentAt, savedAt, target)

    fun withSent(time: Long, requestedTarget: ObsidianNoteTarget?): ClipHistoryEntry = ClipHistoryEntry(
        id,
        origin,
        originalUrl,
        resolvedUrl,
        title,
        receivedAt,
        max(receivedAt, time),
        null,
        requestedTarget,
    )

    fun withSaved(time: Long, actualTarget: ObsidianNoteTarget?): ClipHistoryEntry {
        val sent = checkNotNull(sentAt) { "A received entry cannot be marked saved" }
        return ClipHistoryEntry(
            id,
            origin,
            originalUrl,
            resolvedUrl,
            title,
            receivedAt,
            sent,
            max(sent, time),
            actualTarget,
        )
    }

    @get:JvmName("status")
    val status: ClipStatus
        get() = when {
            savedAt != null -> ClipStatus.SAVED_IN_OBSIDIAN
            sentAt != null -> ClipStatus.SENT_TO_OBSIDIAN
            else -> ClipStatus.RECEIVED
        }

    /** True for both sent and confirmed-saved entries. */
    val isSent: Boolean
        get() = sentAt != null

    val isSaved: Boolean
        get() = savedAt != null

    // A regular new-note handoff already provides a safe requested file
    // target, so it can be opened immediately. The later success callback
    // still replaces it with Obsidian's exact target when, for example, a
    // duplicate-name suffix was added. Daily-note requests naturally stay
    // unavailable because their target has no predictable open URI.
    @get:JvmName("openUri")
    val openUri: String?
        get() = if (isSent && target != null) target.openUri else null

    @get:JvmName("noteLabel")
    val noteLabel: String?
        get() = target?.noteLabel

    companion object {
        // These limits keep the worst-case 100-entry SharedPreferences payload
        // below roughly 2 MiB after Base64 encoding while leaving ample room for
        // real-world browser URLs and Obsidian paths.
        const val MAX_ID_UTF8_BYTES = 128
        const val MAX_URL_UTF8_BYTES = 4_096
        const val MAX_TITLE_UTF8_BYTES = 512
        const val MAX_TARGET_UTF8_BYTES = 4_096

        @JvmStatic
        fun received(id: String?, origin: Origin?, originalUrl: String?, receivedAt: Long): ClipHistoryEntry =
            ClipHistoryEntry(id, origin, originalUrl, originalUrl, null, receivedAt, null, null, null)

        @JvmStatic
        fun isValidId(value: String?): Boolean = !value.isNullOrBlank() && isWithinUtf8Limit(value, MAX_ID_UTF8_BYTES)

        private fun requireBoundedNonBlank(value: String?, name: String, maxUtf8Bytes: Int): String {
            require(!value.isNullOrBlank()) { "$name must not be blank" }
            require(isWithinUtf8Limit(value, maxUtf8Bytes)) { "$name is too long" }
            return value
        }

        private fun normalizeTitle(value: String?): String? {
            if (value.isNullOrBlank()) {
                return null
            }
            val truncated = truncateUtf8(value, MAX_TITLE_UTF8_BYTES)
            return truncated.ifBlank { null }
        }

        private fun isWithinUtf8Limit(value: String, maxBytes: Int): Boolean {
            var bytes = 0
            var offset = 0
            while (offset < value.length) {
                val codePoint = value.codePointAt(offset)
                bytes += utf8Width(codePoint)
                if (bytes > maxBytes) {
                    return false
                }
                offset += Character.charCount(codePoint)
            }
            return true
        }

        private fun truncateUtf8(value: String, maxBytes: Int): String {
            var bytes = 0
            var offset = 0
            while (offset < value.length) {
                val codePoint = value.codePointAt(offset)
                val width = utf8Width(codePoint)
                if (bytes + width > maxBytes) {
                    break
                }
                bytes += width
                offset += Character.charCount(codePoint)
            }
            return if (offset == value.length) value else value.substring(0, offset)
        }

        private fun utf8Width(codePoint: Int): Int = when {
            codePoint <= 0x7f -> 1
            codePoint <= 0x7ff -> 2
            codePoint <= 0xffff -> 3
            else -> 4
        }
    }
}
