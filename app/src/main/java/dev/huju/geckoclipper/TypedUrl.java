package dev.huju.geckoclipper;

import java.net.URI;
import java.util.Locale;

/** Turns what the user typed or pasted into a web URL, or null if it isn't one. */
final class TypedUrl {
    private TypedUrl() {
    }

    /** Accepts http(s) URLs and bare addresses like "example.com/path". */
    static String normalize(CharSequence raw) {
        if (raw == null) {
            return null;
        }
        String text = raw.toString().trim();
        if (text.isEmpty() || containsWhitespace(text)) {
            return null;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        String url;
        if (lower.startsWith("http://") || lower.startsWith("https://")) {
            url = text;
        } else if (text.contains("://") || text.indexOf(':') >= 0 && !hasPortOnly(text)) {
            return null; // another scheme, e.g. ftp: or javascript:
        } else {
            url = "https://" + text;
        }
        return hasPlausibleHost(url) ? url : null;
    }

    /** The first link in clipboard text, else the whole text if it is an address. */
    static String fromClipboard(CharSequence clipboardText) {
        String link = ShareUrlExtractor.firstWebUrl(clipboardText);
        return link != null ? link : normalize(clipboardText);
    }

    private static boolean hasPlausibleHost(String url) {
        try {
            String host = URI.create(url).getHost();
            return host != null && host.contains(".") && !host.startsWith(".")
                    && !host.endsWith(".");
        } catch (IllegalArgumentException error) {
            return false;
        }
    }

    /** "example.com:8080/x" has a colon but is an address, not a scheme. */
    private static boolean hasPortOnly(String text) {
        int colon = text.indexOf(':');
        int end = colon + 1;
        while (end < text.length() && Character.isDigit(text.charAt(end))) {
            end++;
        }
        return end > colon + 1 && (end == text.length() || text.charAt(end) == '/')
                && text.substring(0, colon).contains(".");
    }

    private static boolean containsWhitespace(String text) {
        for (int index = 0; index < text.length(); index++) {
            if (Character.isWhitespace(text.charAt(index))) {
                return true;
            }
        }
        return false;
    }
}
