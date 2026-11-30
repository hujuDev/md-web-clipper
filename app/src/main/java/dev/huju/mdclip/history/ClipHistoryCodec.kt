package dev.huju.mdclip.history

import dev.huju.mdclip.obsidian.ObsidianNoteTarget
import java.util.Base64
import java.util.Collections

/** Versioned, line-oriented persistence for clip history. */
internal object ClipHistoryCodec {
    private const val HEADER = "GECKO_CLIP_HISTORY\t2"
    private const val NULL = "~"
    private const val FIELD_COUNT = 10
    private const val MAX_LINE_LENGTH = 20_000
    private val MAX_PAYLOAD_LENGTH = HEADER.length + ClipHistoryRepository.MAX_ENTRIES * (MAX_LINE_LENGTH + 1)
    private val LINE_BREAK = Regex("\\r?\\n")

    @JvmStatic
    fun encode(entries: List<ClipHistoryEntry?>): String {
        require(entries.size <= ClipHistoryRepository.MAX_ENTRIES) { "Too many history entries" }

        val result = StringBuilder(HEADER)
        for (entry in entries) {
            requireNotNull(entry) { "entry" }
            val line = listOf(
                "E",
                text(entry.id, ClipHistoryEntry.MAX_ID_UTF8_BYTES),
                entry.origin.name,
                text(entry.originalUrl, ClipHistoryEntry.MAX_URL_UTF8_BYTES),
                text(entry.resolvedUrl, ClipHistoryEntry.MAX_URL_UTF8_BYTES),
                nullableText(entry.title, ClipHistoryEntry.MAX_TITLE_UTF8_BYTES),
                entry.receivedAt.toString(),
                nullableLong(entry.sentAt),
                nullableLong(entry.savedAt),
                nullableText(entry.target?.handoffKey, ClipHistoryEntry.MAX_TARGET_UTF8_BYTES),
            ).joinToString("\t")
            require(line.length <= MAX_LINE_LENGTH) { "History entry is too large" }
            result.append('\n').append(line)
        }
        require(result.length <= MAX_PAYLOAD_LENGTH) { "History payload is too large" }
        return result.toString()
    }

    @JvmStatic
    fun decode(payload: String?, maxEntries: Int): List<ClipHistoryEntry> {
        if (payload.isNullOrEmpty() || payload.length > MAX_PAYLOAD_LENGTH || maxEntries <= 0) {
            return emptyList()
        }

        val lines = payload.split(LINE_BREAK)
        if (lines.isEmpty() || HEADER != lines[0]) {
            return emptyList()
        }

        val result = ArrayList<ClipHistoryEntry>()
        val ids = HashSet<String>()
        val entryLimit = minOf(ClipHistoryRepository.MAX_ENTRIES, maxEntries)
        for (line in lines.drop(1)) {
            if (result.size >= entryLimit) {
                break
            }
            if (line.isEmpty() || line.length > MAX_LINE_LENGTH) {
                continue
            }
            try {
                val entry = decodeLine(line)
                if (ids.add(entry.id)) {
                    result.add(entry)
                }
            } catch (ignored: RuntimeException) {
                // A damaged record must not make the remaining history unreadable.
            }
        }
        return Collections.unmodifiableList(result)
    }

    private fun decodeLine(line: String): ClipHistoryEntry {
        val fields = line.split('\t')
        require(fields.size == FIELD_COUNT && fields[0] == "E") { "Bad history record" }

        val id = decodedText(fields[1], ClipHistoryEntry.MAX_ID_UTF8_BYTES)
        val origin = Origin.valueOf(fields[2])
        val originalUrl = decodedText(fields[3], ClipHistoryEntry.MAX_URL_UTF8_BYTES)
        val resolvedUrl = decodedText(fields[4], ClipHistoryEntry.MAX_URL_UTF8_BYTES)
        val title = decodedNullableText(fields[5], ClipHistoryEntry.MAX_TITLE_UTF8_BYTES)
        val receivedAt = fields[6].toLong()
        val sentAt = decodedNullableLong(fields[7])
        val savedAt = decodedNullableLong(fields[8])
        val targetUri = decodedNullableText(fields[9], ClipHistoryEntry.MAX_TARGET_UTF8_BYTES)
        val target = targetUri?.let { ObsidianNoteTarget.parsePersistedTarget(it) }

        require(
            receivedAt >= 0 &&
                (sentAt == null || sentAt >= receivedAt) &&
                (savedAt == null || (sentAt != null && savedAt >= sentAt)) &&
                (targetUri == null || target != null),
        ) { "Invalid history lifecycle" }

        return ClipHistoryEntry(id, origin, originalUrl, resolvedUrl, title, receivedAt, sentAt, savedAt, target)
    }

    private fun text(value: String, maxUtf8Bytes: Int): String {
        val bytes = value.toByteArray(Charsets.UTF_8)
        require(bytes.size <= maxUtf8Bytes) { "History field is too large" }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    private fun nullableText(value: String?, maxUtf8Bytes: Int): String =
        if (value == null) NULL else text(value, maxUtf8Bytes)

    private fun decodedText(value: String, maxUtf8Bytes: Int): String {
        val bytes = Base64.getUrlDecoder().decode(value)
        require(bytes.size <= maxUtf8Bytes) { "History field is too large" }
        val decoded = String(bytes, Charsets.UTF_8)
        require(bytes.contentEquals(decoded.toByteArray(Charsets.UTF_8))) { "History field is not valid UTF-8" }
        return decoded
    }

    private fun decodedNullableText(value: String, maxUtf8Bytes: Int): String? =
        if (value == NULL) null else decodedText(value, maxUtf8Bytes)

    private fun nullableLong(value: Long?): String = value?.toString() ?: NULL

    private fun decodedNullableLong(value: String): Long? = if (value == NULL) null else value.toLong()
}
