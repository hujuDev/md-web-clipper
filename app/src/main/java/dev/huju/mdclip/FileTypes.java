package dev.huju.mdclip;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/** Maps web file inputs and downloads to what Android's document pickers expect. */
final class FileTypes {

    static final String DEFAULT_DOWNLOAD_NAME = "download";

    private FileTypes() {
    }

    /**
     * Turns an input's accepted types into picker MIME types. File extensions
     * such as {@code .json} have no reliable MIME type on Android (synced
     * files often show up as {@code application/octet-stream}), so anything
     * other than explicit MIME types opens the picker for all files.
     */
    static String[] pickerMimeTypes(String[] accepted) {
        Set<String> types = new LinkedHashSet<>();
        if (accepted != null) {
            for (String type : accepted) {
                if (type == null) {
                    continue;
                }
                String trimmed = type.trim().toLowerCase(Locale.ROOT);
                if (trimmed.isEmpty() || !trimmed.contains("/")) {
                    return new String[] {"*/*"};
                }
                types.add(trimmed);
            }
        }
        if (types.isEmpty()) {
            return new String[] {"*/*"};
        }
        return types.toArray(new String[0]);
    }

    /**
     * Reads the file name from a Content-Disposition header, preferring the
     * RFC 5987 {@code filename*} form. Falls back to {@value #DEFAULT_DOWNLOAD_NAME}.
     */
    static String downloadFileName(String contentDisposition) {
        if (contentDisposition == null) {
            return DEFAULT_DOWNLOAD_NAME;
        }
        String extended = parameter(contentDisposition, "filename*");
        if (extended != null) {
            int quote = extended.indexOf("''");
            String encoded = quote >= 0 ? extended.substring(quote + 2) : extended;
            try {
                String decoded = java.net.URLDecoder.decode(
                        encoded.replace("+", "%2B"),
                        "UTF-8"
                );
                String safe = safeName(decoded);
                if (safe != null) {
                    return safe;
                }
            } catch (java.io.UnsupportedEncodingException | IllegalArgumentException ignored) {
                // Fall through to the plain filename parameter.
            }
        }
        String plain = safeName(parameter(contentDisposition, "filename"));
        return plain != null ? plain : DEFAULT_DOWNLOAD_NAME;
    }

    private static String parameter(String header, String name) {
        for (String part : header.split(";")) {
            String trimmed = part.trim();
            int equals = trimmed.indexOf('=');
            if (equals <= 0) {
                continue;
            }
            if (!trimmed.substring(0, equals).trim().equalsIgnoreCase(name)) {
                continue;
            }
            String value = trimmed.substring(equals + 1).trim();
            if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
                value = value.substring(1, value.length() - 1);
            }
            return value;
        }
        return null;
    }

    /** Drops any path so a download can only name a file, not a location. */
    private static String safeName(String name) {
        if (name == null) {
            return null;
        }
        String base = name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\')) + 1)
                .trim();
        if (base.isEmpty() || base.equals(".") || base.equals("..")) {
            return null;
        }
        return base;
    }
}
