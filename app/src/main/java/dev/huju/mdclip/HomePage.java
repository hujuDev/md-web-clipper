package dev.huju.mdclip;

import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.util.List;


/**
 * Builds the app's home page and reads the actions its buttons send.
 *
 * <p>The page is a {@code data:} document shown in the page session. Its
 * buttons are {@code webclipper:} links, which the app intercepts instead of
 * loading.</p>
 */
final class HomePage {
    static final String SCHEME = "webclipper:";
    /** Material Icons "description" (Apache 2.0), matching the native Open note pill. */
    /** Material Icons "content_paste" (Apache 2.0), the same as the address bar's paste button. */
    private static final String PASTE_ICON = "<svg viewBox=\"0 0 24 24\" aria-hidden=\"true\">"
            + "<path d=\"M19 2h-4.18C14.4.84 13.3 0 12 0s-2.4.84-2.82 2H5c-1.1 0-2 .9-2 2v16c0 1.1.9 2 2 2h14"
            + "c1.1 0 2-.9 2-2V4c0-1.1-.9-2-2-2zm-7 0c.55 0 1 .45 1 1s-.45 1-1 1-1-.45-1-1 .45-1 1-1zm7 18H5V4"
            + "h2v3h10V4h2v16z\"/></svg>";

    private static final String NOTE_ICON = "<svg viewBox=\"0 0 24 24\" aria-hidden=\"true\">"
            + "<path d=\"M14 2H6c-1.1 0-1.99.9-1.99 2L4 20c0 1.1.89 2 1.99 2H18c1.1 0 2-.9 2-2V8l-6-6z"
            + "m2 16H8v-2h8v2zm0-4H8v-2h8v2zm-3-5V3.5L18.5 9H13z\"/></svg>";

    /** One recent history row, already formatted for display. */
    static final class Item {
        final String entryId;
        final String title;
        final String host;
        final String initial;
        final String status;
        final String statusColor;
        final String time;
        final boolean canOpenNote;
        /** The site icon as a data:image/png URI, or null for the initial. */
        String iconDataUri;

        Item(
                String entryId,
                String title,
                String host,
                String initial,
                String status,
                String statusColor,
                String time,
                boolean canOpenNote
        ) {
            this.entryId = entryId;
            this.title = title;
            this.host = host;
            this.initial = initial;
            this.status = status;
            this.statusColor = statusColor;
            this.time = time;
            this.canOpenNote = canOpenNote;
        }
    }

    /** What a {@code webclipper:} link asks for. */
    static final class Action {
        enum Kind { OPEN_PAGE, OPEN_NOTE, HISTORY, PASTE }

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

    static String html(Theme theme, List<Item> recent) {
        StringBuilder html = new StringBuilder()
                .append("<!doctype html><meta charset=\"utf-8\"><meta name=\"viewport\" ")
                .append("content=\"width=device-width,initial-scale=1\">")
                .append("<style>")
                .append("*{-webkit-tap-highlight-color:transparent}")
                .append("html,body{height:100%}")
                .append("body{font:16px system-ui,sans-serif;margin:0;box-sizing:border-box;")
                .append("padding:28px 0 20px;")
                .append("color:").append(theme.text).append(";background:").append(theme.page).append('}')
                .append("main{max-width:640px;margin:auto;min-height:100%;display:flex;")
                .append("flex-direction:column}")
                .append(".spacer{flex:1}")
                .append(".intro{padding:0 20px}")
                .append("h1{font-size:28px;font-weight:600;margin:0 0 6px}")
                .append(".sub{color:").append(theme.muted).append(";font-size:15px;line-height:1.45;margin:0}")
                .append("strong{color:").append(theme.text).append(";font-weight:600}")
                .append(".primary{flex:none;display:flex;align-items:center;justify-content:center;gap:8px;")
                .append("margin:16px 20px 0;height:50px;")
                .append("border-radius:25px;text-align:center;text-decoration:none;font-weight:600;")
                .append("background:").append(theme.accent).append(";color:").append(theme.onAccent).append('}')
                .append(".primary:active{opacity:.85}")
                .append(".primary svg{width:20px;height:20px;fill:currentColor}")
                .append(".label{font-size:12px;letter-spacing:.06em;text-transform:uppercase;")
                .append("font-weight:500;color:").append(theme.muted).append(";margin:30px 20px 4px}")
                .append(".row{position:relative;display:flex;align-items:center;min-height:72px}")
                .append(".row+.row .main{border-top:1px solid ").append(theme.border).append('}')
                .append(".open{display:flex;align-items:center;gap:16px;flex:1;min-width:0;")
                .append("padding:0 0 0 20px;text-decoration:none;color:inherit;align-self:stretch}")
                .append(".open:active,.note:active{background:").append(theme.card).append('}')
                .append(".badge{flex:none;width:36px;height:36px;border-radius:9px;display:grid;")
                .append("place-items:center;font-weight:700;font-size:15px;color:").append(theme.accent)
                .append(";background:").append(theme.card).append('}')
                .append(".main{flex:1;min-width:0;align-self:stretch;display:flex;flex-direction:column;")
                .append("justify-content:center;padding:10px 0}")
                .append(".title{font-size:15px;font-weight:500;white-space:nowrap;overflow:hidden;")
                .append("text-overflow:ellipsis}")
                .append(".host,.meta{font-size:13px;line-height:18px;color:").append(theme.muted)
                .append(";margin-top:2px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}")
                .append(".open{padding-right:16px}.with-note .meta{padding-right:96px}")
                .append(".note{position:absolute;right:16px;bottom:8px;height:22px;padding:0 9px 0 7px;")
                .append("border-radius:11px;display:flex;gap:4px;align-items:center;")
                .append("text-decoration:none;font-size:12px;font-weight:500;color:")
                .append(theme.accent).append(";border:1px solid ").append(theme.border).append('}')
                .append(".note svg{width:14px;height:14px;fill:currentColor}")
                .append(".badge img{width:22px;height:22px;display:block}")
                .append(".all{display:block;text-align:center;margin-top:14px;padding:12px;")
                .append("font-size:15px;font-weight:500;color:").append(theme.accent)
                .append(";text-decoration:none}")
                .append("</style><main><div class=\"intro\">")
                .append("<h1>Web Clipper</h1>")
                .append("<p class=\"sub\">Share a link to <strong>Web Clipper</strong> from any ")
                .append("app, or paste one to clip it into Obsidian.</p></div>");
        if (recent != null && !recent.isEmpty()) {
            html.append("<p class=\"label\">Recent</p>");
            for (Item item : recent) {
                String id = encode(item.entryId);
                html.append(item.canOpenNote ? "<div class=\"row with-note\">" : "<div class=\"row\">")
                        .append("<a class=\"open\" href=\"").append(SCHEME)
                        .append("open-page?id=").append(id).append("\">")
                        .append("<span class=\"badge\">").append(badge(item))
                        .append("</span><span class=\"main\"><span class=\"title\">")
                        .append(escape(item.title)).append("</span>");
                if (item.host != null && !item.host.isBlank() && !item.host.equals(item.title)) {
                    html.append("<span class=\"host\">").append(escape(item.host)).append("</span>");
                }
                html.append("<span class=\"meta\">")
                        .append("<span style=\"color:").append(escape(item.statusColor))
                        .append("\">&#9679;</span> ").append(escape(item.status))
                        .append(" &middot; ").append(escape(item.time))
                        .append("</span></span></a>");
                if (item.canOpenNote) {
                    html.append("<a class=\"note\" aria-label=\"Open the note in Obsidian\" href=\"")
                            .append(SCHEME).append("open-note?id=").append(id).append("\">")
                            .append(NOTE_ICON).append("Open note</a>");
                }
                html.append("</div>");
            }
            html.append("<a class=\"all\" href=\"").append(SCHEME)
                    .append("history\">All history</a>");
        }
        // The paste button sits at the bottom, within thumb reach. Recent
        // rows that would push it or All history off screen are hidden, so
        // the page never scrolls (it re-fits on rotation).
        return html.append("<div class=\"spacer\"></div><a class=\"primary\" href=\"")
                .append(SCHEME).append("paste\">").append(PASTE_ICON)
                .append("Paste link and clip</a></main>")
                .append("<script>(function(){")
                .append("var rows=[].slice.call(document.querySelectorAll('.row'));")
                .append("var root=document.documentElement;")
                .append("function fit(){rows.forEach(function(r){r.style.display=''});")
                .append("for(var i=rows.length-1;i>0&&root.scrollHeight>innerHeight;i--)")
                .append("rows[i].style.display='none'}")
                .append("fit();addEventListener('resize',fit)})()</script>")
                .toString();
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
        if (rest.equals("paste")) {
            return new Action(Action.Kind.PASTE, null);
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

    /** The site icon when known (only a data:image/png URI is trusted), else the initial. */
    private static String badge(Item item) {
        String icon = item.iconDataUri;
        if (icon != null && icon.matches("data:image/png;base64,[A-Za-z0-9+/=]+")) {
            return "<img alt=\"\" src=\"" + icon + "\">";
        }
        return escape(item.initial);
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
