package dev.huju.geckoclipper;

import java.io.UnsupportedEncodingException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * A content-free, canonical representation of an Obsidian note handoff.
 *
 * <p>Only the parameters needed to identify a note are retained. In
 * particular, note content, clipboard flags, save behavior, silent-open flags,
 * and callback parameters are deliberately discarded.</p>
 */
public final class ObsidianNoteTarget {
    private enum Kind {
        NEW,
        DAILY,
        OPEN_FILE,
        OPEN_PATH
    }

    private final Kind kind;
    private final String vault;
    private final String file;
    private final String path;
    private final String handoffKey;
    private final String openUri;
    private final String noteLabel;

    private ObsidianNoteTarget(
            Kind kind,
            String vault,
            String file,
            String path
    ) {
        this.kind = kind;
        this.vault = vault;
        this.file = file;
        this.path = path;

        switch (kind) {
            case NEW:
                handoffKey = buildUri("new", file, vault, null, true);
                openUri = buildUri("open", file, vault, null, false);
                noteLabel = fileLabel(vault, file);
                break;
            case DAILY:
                handoffKey = vault == null
                        ? "obsidian://daily"
                        : "obsidian://daily?vault=" + encode(vault);
                openUri = null;
                noteLabel = vault == null
                        ? "Daily note"
                        : vault + " · Daily note";
                break;
            case OPEN_FILE:
                handoffKey = buildUri("open", file, vault, null, false);
                openUri = handoffKey;
                noteLabel = fileLabel(vault, file);
                break;
            case OPEN_PATH:
                handoffKey = buildUri("open", null, null, path, false);
                openUri = handoffKey;
                noteLabel = path;
                break;
            default:
                throw new AssertionError("Unhandled target kind " + kind);
        }
    }

    /**
     * Parses a save handoff produced by Obsidian Web Clipper.
     *
     * @return a sanitized target for {@code obsidian://new} or
     *         {@code obsidian://daily}, or {@code null} when unsupported
     */
    public static ObsidianNoteTarget parseSaveUri(String rawUri) {
        ParsedUri parsed = parseObsidianUri(rawUri);
        if (parsed == null) {
            return null;
        }

        if ("new".equals(parsed.command)) {
            String file = parsed.parameters.get("file");
            String vault = emptyToNull(parsed.parameters.get("vault"));
            if (!isSafeNonBlank(file) || !isSafeOptional(vault)) {
                return null;
            }
            return new ObsidianNoteTarget(Kind.NEW, vault, file, null);
        }

        if ("daily".equals(parsed.command)) {
            String vault = emptyToNull(parsed.parameters.get("vault"));
            if (!isSafeOptional(vault)) {
                return null;
            }
            return new ObsidianNoteTarget(Kind.DAILY, vault, null, null);
        }

        return null;
    }

    /**
     * Parses the actual note returned by a successful Obsidian callback.
     *
     * <p>An open target must contain either a vault and file, or an absolute
     * path. If a path is present it takes precedence, matching Obsidian's URI
     * behavior.</p>
     */
    public static ObsidianNoteTarget parseOpenUri(String rawUri) {
        ParsedUri parsed = parseObsidianUri(rawUri);
        if (parsed == null || !"open".equals(parsed.command)) {
            return null;
        }

        String path = emptyToNull(parsed.parameters.get("path"));
        if (path != null) {
            if (!isSafeNonBlank(path) || !isAbsolutePath(path)) {
                return null;
            }
            return new ObsidianNoteTarget(Kind.OPEN_PATH, null, null, path);
        }

        String vault = emptyToNull(parsed.parameters.get("vault"));
        String file = parsed.parameters.get("file");
        if (!isSafeOptional(vault) || !isSafeNonBlank(file)) {
            return null;
        }
        return new ObsidianNoteTarget(Kind.OPEN_FILE, vault, file, null);
    }

    /** The open target for a note found in the vault; null if the name is unsafe. */
    static ObsidianNoteTarget forOpenFile(String vault, String file) {
        if (!isSafeOptional(vault) || !isSafeNonBlank(file)) {
            return null;
        }
        return new ObsidianNoteTarget(Kind.OPEN_FILE, vault, file, null);
    }

    /**
     * Adds an encoded x-success callback while preserving the save URI's
     * existing query parameters.
     *
     * @throws IllegalArgumentException if either argument is not a usable URI,
     *                                  or the first argument is not a save URI
     */
    public static String appendXSuccessCallback(
            String saveUri,
            String callbackUri
    ) {
        if (parseSaveUri(saveUri) == null || !isSyntacticallyValidUri(callbackUri)) {
            throw new IllegalArgumentException("Expected a valid save URI and callback URI");
        }

        int fragmentStart = saveUri.indexOf('#');
        String withoutFragment = fragmentStart >= 0
                ? saveUri.substring(0, fragmentStart)
                : saveUri;
        String fragment = fragmentStart >= 0
                ? saveUri.substring(fragmentStart)
                : "";

        int queryStart = withoutFragment.indexOf('?');
        if (queryStart >= 0) {
            String rawQuery = withoutFragment.substring(queryStart + 1);
            String[] pieces = rawQuery.split("&", -1);
            StringBuilder replacedQuery = new StringBuilder(rawQuery.length());
            boolean replaced = false;
            int includedPieces = 0;

            for (String piece : pieces) {
                int equals = piece.indexOf('=');
                String rawKey = equals >= 0 ? piece.substring(0, equals) : piece;
                boolean isXSuccess;
                try {
                    isXSuccess = "x-success".equalsIgnoreCase(decode(rawKey));
                } catch (IllegalArgumentException exception) {
                    throw new IllegalArgumentException("Malformed save URI", exception);
                }

                if (isXSuccess && replaced) {
                    continue;
                }
                if (includedPieces > 0) {
                    replacedQuery.append('&');
                }
                if (isXSuccess) {
                    replacedQuery.append("x-success=").append(encode(callbackUri));
                    replaced = true;
                } else {
                    replacedQuery.append(piece);
                }
                includedPieces++;
            }

            if (replaced) {
                return withoutFragment.substring(0, queryStart + 1)
                        + replacedQuery
                        + fragment;
            }
        }

        String separator;
        if (queryStart < 0) {
            separator = "?";
        } else if (withoutFragment.endsWith("?") || withoutFragment.endsWith("&")) {
            separator = "";
        } else {
            separator = "&";
        }
        return withoutFragment
                + separator
                + "x-success="
                + encode(callbackUri)
                + fragment;
    }

    /** A canonical, content-free URI suitable for durable identity/storage. */
    public String handoffKey() {
        return handoffKey;
    }

    /** A sanitized URI that opens this note, or {@code null} for daily saves. */
    public String openUri() {
        return openUri;
    }

    /** A compact vault/note label for history UI. */
    public String noteLabel() {
        return noteLabel;
    }

    public String vault() {
        return vault;
    }

    public String file() {
        return file;
    }

    public String path() {
        return path;
    }

    public boolean isDaily() {
        return kind == Kind.DAILY;
    }

    /** True only for an actual {@code obsidian://open} callback target. */
    public boolean isActualOpenTarget() {
        return kind == Kind.OPEN_FILE || kind == Kind.OPEN_PATH;
    }

    boolean isSaveTarget() {
        return kind == Kind.NEW || kind == Kind.DAILY;
    }

    static ObsidianNoteTarget parsePersistedTarget(String rawUri) {
        ObsidianNoteTarget saveTarget = parseSaveUri(rawUri);
        return saveTarget != null ? saveTarget : parseOpenUri(rawUri);
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof ObsidianNoteTarget)) {
            return false;
        }
        ObsidianNoteTarget that = (ObsidianNoteTarget) other;
        return handoffKey.equals(that.handoffKey);
    }

    @Override
    public int hashCode() {
        return handoffKey.hashCode();
    }

    @Override
    public String toString() {
        return handoffKey;
    }

    private static ParsedUri parseObsidianUri(String rawUri) {
        if (rawUri == null || rawUri.isBlank()) {
            return null;
        }

        final URI uri;
        try {
            uri = new URI(rawUri);
        } catch (URISyntaxException exception) {
            return null;
        }

        if (!"obsidian".equalsIgnoreCase(uri.getScheme())
                || uri.isOpaque()
                || uri.getRawAuthority() == null
                || uri.getRawAuthority().isBlank()
                || uri.getRawAuthority().indexOf('@') >= 0
                || uri.getRawAuthority().indexOf(':') >= 0) {
            return null;
        }
        String rawPath = uri.getRawPath();
        if (rawPath != null && !rawPath.isEmpty() && !"/".equals(rawPath)) {
            return null;
        }

        String command = uri.getRawAuthority().toLowerCase(Locale.ROOT);
        Map<String, String> parameters = parseParameters(uri.getRawQuery());
        if (parameters == null) {
            return null;
        }
        return new ParsedUri(command, parameters);
    }

    private static Map<String, String> parseParameters(String rawQuery) {
        Map<String, String> parameters = new HashMap<>();
        if (rawQuery == null || rawQuery.isEmpty()) {
            return parameters;
        }

        String[] pieces = rawQuery.split("&", -1);
        for (String piece : pieces) {
            if (piece.isEmpty()) {
                continue;
            }
            int equals = piece.indexOf('=');
            String rawKey = equals >= 0 ? piece.substring(0, equals) : piece;
            final String key;
            try {
                key = decode(rawKey).toLowerCase(Locale.ROOT);
            } catch (IllegalArgumentException exception) {
                return null;
            }

            if (!"file".equals(key)
                    && !"vault".equals(key)
                    && !"path".equals(key)) {
                continue;
            }
            if (parameters.containsKey(key)) {
                return null;
            }

            String rawValue = equals >= 0 ? piece.substring(equals + 1) : "";
            try {
                parameters.put(key, decode(rawValue));
            } catch (IllegalArgumentException exception) {
                return null;
            }
        }
        return parameters;
    }

    private static String buildUri(
            String command,
            String file,
            String vault,
            String path,
            boolean fileFirst
    ) {
        StringBuilder result = new StringBuilder("obsidian://").append(command);
        if (path != null) {
            return result.append("?path=").append(encode(path)).toString();
        }

        result.append('?');
        if (fileFirst) {
            result.append("file=").append(encode(file));
            if (vault != null) {
                result.append("&vault=").append(encode(vault));
            }
        } else {
            if (vault != null) {
                result.append("vault=").append(encode(vault)).append('&');
            }
            result.append("file=").append(encode(file));
        }
        return result.toString();
    }

    private static String fileLabel(String vault, String file) {
        return vault == null ? file : vault + " · " + file;
    }

    private static boolean isSyntacticallyValidUri(String rawUri) {
        if (rawUri == null || rawUri.isBlank() || containsControl(rawUri)) {
            return false;
        }
        try {
            URI uri = new URI(rawUri);
            return uri.getScheme() != null && !uri.getScheme().isBlank();
        } catch (URISyntaxException exception) {
            return false;
        }
    }

    private static boolean isSafeNonBlank(String value) {
        return value != null && !value.isBlank() && !containsControl(value);
    }

    private static boolean isSafeOptional(String value) {
        return value == null || (!value.isBlank() && !containsControl(value));
    }

    private static boolean containsControl(String value) {
        for (int index = 0; index < value.length(); index++) {
            if (Character.isISOControl(value.charAt(index))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isAbsolutePath(String value) {
        if (value.startsWith("/") || value.startsWith("\\\\")) {
            return true;
        }
        return value.length() >= 3
                && Character.isLetter(value.charAt(0))
                && value.charAt(1) == ':'
                && (value.charAt(2) == '/' || value.charAt(2) == '\\');
    }

    private static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }

    private static String encode(String value) {
        Objects.requireNonNull(value, "value");
        try {
            return URLEncoder.encode(value, "UTF-8")
                    .replace("+", "%20")
                    .replace("%7E", "~");
        } catch (UnsupportedEncodingException impossible) {
            throw new AssertionError(impossible);
        }
    }

    private static String decode(String value) {
        try {
            return URLDecoder.decode(value, "UTF-8");
        } catch (UnsupportedEncodingException impossible) {
            throw new AssertionError(impossible);
        }
    }

    private static final class ParsedUri {
        private final String command;
        private final Map<String, String> parameters;

        private ParsedUri(String command, Map<String, String> parameters) {
            this.command = command;
            this.parameters = parameters;
        }
    }
}
