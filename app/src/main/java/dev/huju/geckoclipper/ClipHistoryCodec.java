package dev.huju.geckoclipper;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Versioned, line-oriented persistence for clip history. */
final class ClipHistoryCodec {
    private static final String HEADER = "GECKO_CLIP_HISTORY\t2";
    private static final String NULL = "~";
    private static final int FIELD_COUNT = 10;
    private static final int MAX_LINE_LENGTH = 20_000;
    private static final int MAX_PAYLOAD_LENGTH = HEADER.length()
            + ClipHistoryRepository.MAX_ENTRIES * (MAX_LINE_LENGTH + 1);

    private ClipHistoryCodec() {
    }

    static String encode(List<ClipHistoryEntry> entries) {
        Objects.requireNonNull(entries, "entries");
        if (entries.size() > ClipHistoryRepository.MAX_ENTRIES) {
            throw new IllegalArgumentException("Too many history entries");
        }

        StringBuilder result = new StringBuilder(HEADER);
        for (ClipHistoryEntry entry : entries) {
            Objects.requireNonNull(entry, "entry");
            StringBuilder line = new StringBuilder()
                    .append('E').append('\t')
                    .append(text(
                            entry.id(),
                            ClipHistoryEntry.MAX_ID_UTF8_BYTES
                    )).append('\t')
                    .append(entry.origin().name()).append('\t')
                    .append(text(
                            entry.originalUrl(),
                            ClipHistoryEntry.MAX_URL_UTF8_BYTES
                    )).append('\t')
                    .append(text(
                            entry.resolvedUrl(),
                            ClipHistoryEntry.MAX_URL_UTF8_BYTES
                    )).append('\t')
                    .append(nullableText(
                            entry.title(),
                            ClipHistoryEntry.MAX_TITLE_UTF8_BYTES
                    )).append('\t')
                    .append(entry.receivedAt()).append('\t')
                    .append(nullableLong(entry.sentAt())).append('\t')
                    .append(nullableLong(entry.savedAt())).append('\t')
                    .append(nullableText(
                            entry.target() == null
                                    ? null
                                    : entry.target().handoffKey(),
                            ClipHistoryEntry.MAX_TARGET_UTF8_BYTES
                    ));
            if (line.length() > MAX_LINE_LENGTH) {
                throw new IllegalArgumentException("History entry is too large");
            }
            result.append('\n').append(line);
        }
        if (result.length() > MAX_PAYLOAD_LENGTH) {
            throw new IllegalArgumentException("History payload is too large");
        }
        return result.toString();
    }

    static List<ClipHistoryEntry> decode(String payload, int maxEntries) {
        if (payload == null
                || payload.isEmpty()
                || payload.length() > MAX_PAYLOAD_LENGTH
                || maxEntries <= 0) {
            return List.of();
        }

        String[] lines = payload.split("\\r?\\n", -1);
        if (lines.length == 0 || !HEADER.equals(lines[0])) {
            return List.of();
        }

        List<ClipHistoryEntry> result = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        int entryLimit = Math.min(ClipHistoryRepository.MAX_ENTRIES, maxEntries);
        for (int index = 1;
                index < lines.length && result.size() < entryLimit;
                index++) {
            String line = lines[index];
            if (line.isEmpty() || line.length() > MAX_LINE_LENGTH) {
                continue;
            }
            try {
                ClipHistoryEntry entry = decodeLine(line);
                if (ids.add(entry.id())) {
                    result.add(entry);
                }
            } catch (RuntimeException ignored) {
                // A damaged record must not make the remaining history unreadable.
            }
        }
        return List.copyOf(result);
    }

    private static ClipHistoryEntry decodeLine(String line) {
        String[] fields = line.split("\\t", -1);
        if (fields.length != FIELD_COUNT || !"E".equals(fields[0])) {
            throw new IllegalArgumentException("Bad history record");
        }

        String id = decodedText(
                fields[1],
                ClipHistoryEntry.MAX_ID_UTF8_BYTES
        );
        Origin origin = Origin.valueOf(fields[2]);
        String originalUrl = decodedText(
                fields[3],
                ClipHistoryEntry.MAX_URL_UTF8_BYTES
        );
        String resolvedUrl = decodedText(
                fields[4],
                ClipHistoryEntry.MAX_URL_UTF8_BYTES
        );
        String title = decodedNullableText(
                fields[5],
                ClipHistoryEntry.MAX_TITLE_UTF8_BYTES
        );
        long receivedAt = Long.parseLong(fields[6]);
        Long sentAt = decodedNullableLong(fields[7]);
        Long savedAt = decodedNullableLong(fields[8]);
        String targetUri = decodedNullableText(
                fields[9],
                ClipHistoryEntry.MAX_TARGET_UTF8_BYTES
        );
        ObsidianNoteTarget target = targetUri == null
                ? null
                : ObsidianNoteTarget.parsePersistedTarget(targetUri);

        if (receivedAt < 0
                || (sentAt != null && sentAt < receivedAt)
                || (savedAt != null && (sentAt == null || savedAt < sentAt))
                || (targetUri != null && target == null)) {
            throw new IllegalArgumentException("Invalid history lifecycle");
        }

        return new ClipHistoryEntry(
                id,
                origin,
                originalUrl,
                resolvedUrl,
                title,
                receivedAt,
                sentAt,
                savedAt,
                target
        );
    }

    private static String text(String value, int maxUtf8Bytes) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > maxUtf8Bytes) {
            throw new IllegalArgumentException("History field is too large");
        }
        return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(bytes);
    }

    private static String nullableText(String value, int maxUtf8Bytes) {
        return value == null ? NULL : text(value, maxUtf8Bytes);
    }

    private static String decodedText(String value, int maxUtf8Bytes) {
        byte[] bytes = Base64.getUrlDecoder().decode(value);
        if (bytes.length > maxUtf8Bytes) {
            throw new IllegalArgumentException("History field is too large");
        }
        String decoded = new String(bytes, StandardCharsets.UTF_8);
        if (!Arrays.equals(bytes, decoded.getBytes(StandardCharsets.UTF_8))) {
            throw new IllegalArgumentException("History field is not valid UTF-8");
        }
        return decoded;
    }

    private static String decodedNullableText(String value, int maxUtf8Bytes) {
        return NULL.equals(value) ? null : decodedText(value, maxUtf8Bytes);
    }

    private static String nullableLong(Long value) {
        return value == null ? NULL : Long.toString(value);
    }

    private static Long decodedNullableLong(String value) {
        return NULL.equals(value) ? null : Long.valueOf(value);
    }
}
