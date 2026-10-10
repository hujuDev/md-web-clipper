package dev.huju.geckoclipper;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Maps an Obsidian note target onto a vault file and checks that it exists. */
final class NotePresenceResolver {
    private NotePresenceResolver() {
    }

    static NotePresence resolve(ObsidianNoteTarget target, VaultFiles files) {
        List<String> path = relativePath(target);
        if (path == null) {
            return NotePresence.UNKNOWN;
        }
        Boolean exists = files.exists(target.vault(), path);
        if (exists == null) {
            return NotePresence.UNKNOWN;
        }
        return exists ? NotePresence.PRESENT : NotePresence.MISSING;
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

    private static String withExtension(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        // Obsidian treats a bare name as a Markdown note; "v1.2 notes" is one.
        if (lower.endsWith(".md") || lower.endsWith(".canvas") || lower.endsWith(".base")) {
            return name;
        }
        return name + ".md";
    }
}
