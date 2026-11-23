package dev.huju.mdclip;

import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.net.URLEncoder;


/**
 * Builds the app's home page and reads the actions its buttons send.
 *
 * <p>The page is a {@code data:} document shown in the page session. Its
 * buttons are {@code webclipper:} links, which the app intercepts instead of
 * loading.</p>
 */
final class HomePage {
    static final String SCHEME = "webclipper:";

    /** The newest history entry, already formatted for display. */
    static final class LastClip {
        final String entryId;
        final String title;
        final String host;
        final String status;
        final String statusColor;
        final String time;
        final String note;
        final String noteHint;
        final boolean canOpenNote;

        LastClip(
                String entryId,
                String title,
                String host,
                String status,
                String statusColor,
                String time,
                String note,
                String noteHint,
                boolean canOpenNote
        ) {
            this.entryId = entryId;
            this.title = title;
            this.host = host;
            this.status = status;
            this.statusColor = statusColor;
            this.time = time;
            this.note = note;
            this.noteHint = noteHint;
            this.canOpenNote = canOpenNote;
        }
    }

    /** What a {@code webclipper:} link asks for. */
    static final class Action {
        enum Kind { OPEN_PAGE, OPEN_NOTE, HISTORY }

        final Kind kind;
        final String entryId;

        Action(Kind kind, String entryId) {
            this.kind = kind;
            this.entryId = entryId;
        }
    }

    /** Colors for the current light or dark theme. */
    static final class Theme {
        final String page;
        final String card;
        final String text;
        final String muted;
        final String border;
        final String accent;
        final String onAccent;

        Theme(String page, String card, String text, String muted,
              String border, String accent, String onAccent) {
            this.page = page;
            this.card = card;
            this.text = text;
            this.muted = muted;
            this.border = border;
            this.accent = accent;
            this.onAccent = onAccent;
        }

        static Theme of(boolean dark) {
            return dark
                    ? new Theme("#121118", "#1e1c27", "#f1effa", "#a9a4bd",
                            "#444052", "#c8beff", "#1e1640")
                    : new Theme("#fbfaff", "#ffffff", "#29243d", "#6c6684",
                            "#d9d4eb", "#5846c5", "#ffffff");
        }
    }

    private HomePage() {
    }

    static String html(Theme theme, LastClip last) {
        StringBuilder html = new StringBuilder()
                .append("<!doctype html><meta charset=\"utf-8\"><meta name=\"viewport\" ")
                .append("content=\"width=device-width,initial-scale=1\">")
                .append("<style>")
                .append("body{font:16px system-ui;padding:28px 20px;line-height:1.5;margin:0;")
                .append("color:").append(theme.text).append(";background:").append(theme.page).append('}')
                .append("main{max-width:620px;margin:auto}")
                .append("h1{font-size:28px;line-height:1.15;margin:0 0 12px}")
                .append("h2{font-size:14px;letter-spacing:.04em;text-transform:uppercase;")
                .append("color:").append(theme.muted).append(";margin:28px 4px 10px}")
                .append(".card{background:").append(theme.card).append(";border:1px solid ")
                .append(theme.border).append(";border-radius:18px;padding:20px;")
                .append("box-shadow:0 8px 30px #35286b12}")
                .append("p{margin:0}strong{color:").append(theme.accent).append('}')
                .append(".meta{display:flex;justify-content:space-between;gap:8px;")
                .append("font-size:12px;color:").append(theme.muted).append('}')
                .append(".status{font-weight:700}")
                .append(".title{font-size:17px;font-weight:700;margin:10px 0 2px;")
                .append("overflow-wrap:anywhere}")
                .append(".muted{color:").append(theme.muted).append(";font-size:13px;")
                .append("overflow-wrap:anywhere}")
                .append(".note{font-size:13px;margin-top:8px;overflow-wrap:anywhere}")
                .append(".actions{display:flex;gap:8px;margin-top:14px}")
                .append(".actions a{flex:1;text-align:center;text-decoration:none;")
                .append("border-radius:12px;padding:11px 8px;font-size:14px;")
                .append("border:1px solid ").append(theme.border).append(";color:")
                .append(theme.text).append('}')
                .append(".actions a.primary{background:").append(theme.accent)
                .append(";border-color:").append(theme.accent).append(";color:")
                .append(theme.onAccent).append(";font-weight:700}")
                .append(".all{display:block;text-align:center;margin-top:14px;font-size:14px;")
                .append("color:").append(theme.accent).append(";text-decoration:none}")
                .append("</style><main>")
                .append("<div class=\"card\"><h1>Clip a web page</h1>")
                .append("<p>Share a link from any app and choose ")
                .append("<strong>Clip with Web Clipper</strong>, or tap the address ")
                .append("bar below to type or paste one.</p></div>");
        if (last != null) {
            String id = encode(last.entryId);
            html.append("<h2>Latest in history</h2><div class=\"card\">")
                    .append("<div class=\"meta\"><span class=\"status\" style=\"color:")
                    .append(escape(last.statusColor)).append("\">")
                    .append(escape(last.status)).append("</span><span>")
                    .append(escape(last.time)).append("</span></div>")
                    .append("<p class=\"title\">").append(escape(last.title)).append("</p>")
                    .append("<p class=\"muted\">").append(escape(last.host)).append("</p>");
            if (last.note != null && !last.note.isBlank()) {
                html.append("<p class=\"note\">").append(escape(last.note)).append("</p>");
            }
            if (last.noteHint != null && !last.noteHint.isBlank()) {
                html.append("<p class=\"muted\">").append(escape(last.noteHint)).append("</p>");
            }
            html.append("<div class=\"actions\"><a href=\"").append(SCHEME)
                    .append("open-page?id=").append(id).append("\">Open page</a>");
            if (last.canOpenNote) {
                html.append("<a class=\"primary\" href=\"").append(SCHEME)
                        .append("open-note?id=").append(id).append("\">Open note</a>");
            }
            html.append("</div></div><a class=\"all\" href=\"").append(SCHEME)
                    .append("history\">All history</a>");
        }
        return html.append("</main>").toString();
    }

    /** The action a home-page link asks for, or null if it isn't one. */
    static Action parseAction(String uri) {
        if (uri == null || !uri.startsWith(SCHEME)) {
            return null;
        }
        String rest = uri.substring(SCHEME.length());
        if (rest.equals("history")) {
            return new Action(Action.Kind.HISTORY, null);
        }
        Action.Kind kind;
        if (rest.startsWith("open-page?id=")) {
            kind = Action.Kind.OPEN_PAGE;
        } else if (rest.startsWith("open-note?id=")) {
            kind = Action.Kind.OPEN_NOTE;
        } else {
            return null;
        }
        String id = decode(rest.substring(rest.indexOf('=') + 1));
        return id == null || id.isBlank() ? null : new Action(kind, id);
    }

    static String escape(String text) {
        if (text == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '&': out.append("&amp;"); break;
                case '<': out.append("&lt;"); break;
                case '>': out.append("&gt;"); break;
                case '"': out.append("&quot;"); break;
                case '\'': out.append("&#39;"); break;
                default: out.append(c);
            }
        }
        return out.toString();
    }

    private static String encode(String value) {
        try {
            return URLEncoder.encode(value, "UTF-8");
        } catch (UnsupportedEncodingException error) {
            throw new AssertionError(error);
        }
    }

    private static String decode(String value) {
        try {
            return URLDecoder.decode(value, "UTF-8");
        } catch (IllegalArgumentException | UnsupportedEncodingException error) {
            return null;
        }
    }
}
