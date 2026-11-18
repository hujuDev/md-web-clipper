package dev.huju.geckoclipper;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Maps Obsidian note targets onto vault files and checks them. */
final class NotePresenceResolver {
    /** How long Obsidian gets to write a note (cold starts are slow) before it counts as missing. */
    static final long CONFIRMATION_GRACE_MILLIS = 30_000;
    /** A note written this far before the send timestamp still counts as that clip's. */
    private static final long CLOCK_SLACK_MILLIS = 5_000;
    /** Obsidian numbers duplicates "Name 1", "Name 2", ... */
    private static final int MAX_DUPLICATE_CANDIDATES = 10;

    /** Outcome of checking one history entry. */
    static final class EntryCheck {
        final NotePresence presence;
        /** Set when a sent clip's note was found in the vault: what to record as saved. */
        final ObsidianNoteTarget actualTarget;
        final long savedAtMillis;

        EntryCheck(NotePresence presence, ObsidianNoteTarget actualTarget, long savedAtMillis) {
            this.presence = presence;
            this.actualTarget = actualTarget;
            this.savedAtMillis = savedAtMillis;
        }
    }

    private static final EntryCheck UNKNOWN = new EntryCheck(NotePresence.UNKNOWN, null, 0);

    private NotePresenceResolver() {
    }

    /** Whether the target's exact file exists right now. */
    static NotePresence resolve(ObsidianNoteTarget target, VaultFiles files) {
        List<String> path = relativePath(target);
        if (path == null) {
            return NotePresence.UNKNOWN;
        }
        Long modified = files.lastModified(target.vault(), path);
        if (modified == null) {
            return NotePresence.UNKNOWN;
        }
        return modified >= 0 ? NotePresence.PRESENT : NotePresence.MISSING;
    }

    /**
     * Checks one entry. A sent clip counts as saved when the vault holds a note
     * written after it was sent (Obsidian does not reliably call back), so an
     * older note of the same name is not mistaken for the clip.
     */
    static EntryCheck check(ClipHistoryEntry entry, VaultFiles files, long nowMillis) {
        if (!entry.isSent() || entry.target() == null) {
            return UNKNOWN;
        }
        ObsidianNoteTarget target = entry.target();
        if (entry.isSaved()) {
            return new EntryCheck(resolve(target, files), null, 0);
        }
        List<String> path = relativePath(target);
        if (path == null) {
            return UNKNOWN;
        }

        long threshold = entry.sentAt() - CLOCK_SLACK_MILLIS;
        List<List<String>> candidates = candidatePaths(path, MAX_DUPLICATE_CANDIDATES);
        List<String> best = null;
        long bestModified = Long.MAX_VALUE;
        boolean reachable = false;
        for (List<String> candidate : candidates) {
            Long modified = files.lastModified(target.vault(), candidate);
            if (modified == null) {
                return UNKNOWN;
            }
            reachable = true;
            if (modified < 0) {
                break; // duplicates are numbered consecutively
            }
            // 0 means the provider reports no time; accept rather than never confirm.
            if ((modified >= threshold || modified == 0) && modified < bestModified) {
                best = candidate;
                bestModified = modified;
            }
        }
        if (best != null) {
            ObsidianNoteTarget actual = ObsidianNoteTarget.forOpenFile(
                    target.vault(),
                    withoutMarkdownExtension(String.join("/", best))
            );
            if (actual != null) {
                return new EntryCheck(
                        NotePresence.PRESENT,
                        actual,
                        Math.max(entry.sentAt(), bestModified)
                );
            }
        }
        if (!reachable || nowMillis - entry.sentAt() <= CONFIRMATION_GRACE_MILLIS) {
            return UNKNOWN;
        }
        return new EntryCheck(NotePresence.MISSING, null, 0);
    }

    /**
     * Vault-relative path segments of the target's file, or null when the
     * target has no vault-relative file (daily notes, absolute paths) or the
     * path is not safe to look up.
     */
    static List<String> relativePath(ObsidianNoteTarget target) {
        if (target == null || target.file() == null) {
            return null;
        }
        String file = target.file();
        if (file.startsWith("/")) {
            file = file.substring(1);
        }
        List<String> segments = new ArrayList<>();
        for (String segment : file.split("/", -1)) {
            if (segment.isEmpty() || segment.equals(".") || segment.equals("..")) {
                return null;
            }
            segments.add(segment);
        }
        int last = segments.size() - 1;
        segments.set(last, withExtension(segments.get(last)));
        return segments;
    }

    /** The path itself followed by its numbered duplicates, up to {@code count} entries. */
    static List<List<String>> candidatePaths(List<String> path, int count) {
        List<List<String>> result = new ArrayList<>();
        result.add(path);
        String name = path.get(path.size() - 1);
        int dot = name.lastIndexOf('.');
        String stem = dot > 0 ? name.substring(0, dot) : name;
        String extension = dot > 0 ? name.substring(dot) : "";
        for (int number = 1; number < count; number++) {
            List<String> variant = new ArrayList<>(path);
            variant.set(variant.size() - 1, stem + " " + number + extension);
            result.add(variant);
        }
        return result;
    }

    private static String withExtension(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        // Obsidian treats a bare name as a Markdown note; "v1.2 notes" is one.
        if (lower.endsWith(".md") || lower.endsWith(".canvas") || lower.endsWith(".base")) {
            return name;
        }
        return name + ".md";
    }

    private static String withoutMarkdownExtension(String file) {
        return file.toLowerCase(Locale.ROOT).endsWith(".md")
                ? file.substring(0, file.length() - 3)
                : file;
    }
}
