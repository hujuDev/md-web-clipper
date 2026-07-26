package dev.huju.geckoclipper;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class ShareUrlExtractor {
    private static final Pattern WEB_URL = Pattern.compile(
            "https?://[^\\s<>\"']+",
            Pattern.CASE_INSENSITIVE
    );

    private ShareUrlExtractor() {
    }

    static String firstWebUrl(CharSequence sharedText) {
        if (sharedText == null) {
            return null;
        }

        Matcher matcher = WEB_URL.matcher(sharedText);
        if (!matcher.find()) {
            return null;
        }

        String candidate = matcher.group();
        while (!candidate.isEmpty()) {
            char end = candidate.charAt(candidate.length() - 1);
            if (end == '.' || end == ',' || end == ';' || end == ')' || end == ']') {
                candidate = candidate.substring(0, candidate.length() - 1);
            } else {
                break;
            }
        }
        return candidate;
    }
}

