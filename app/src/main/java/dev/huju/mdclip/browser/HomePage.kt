package dev.huju.mdclip.browser

import java.io.UnsupportedEncodingException
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Builds the app's home page and reads the actions its buttons send.
 *
 * The page is a `data:` document shown in the page session. Its buttons are
 * `webclipper:` links, which the app intercepts instead of loading.
 */
internal object HomePage {
    const val SCHEME = "webclipper:"

    /** Material Icons "content_paste" (Apache 2.0), the same as the address bar's paste button. */
    private const val PASTE_ICON = "<svg viewBox=\"0 0 24 24\" aria-hidden=\"true\">" +
        "<path d=\"M19 2h-4.18C14.4.84 13.3 0 12 0s-2.4.84-2.82 2H5c-1.1 0-2 .9-2 2v16c0 1.1.9 2 2 2h14" +
        "c1.1 0 2-.9 2-2V4c0-1.1-.9-2-2-2zm-7 0c.55 0 1 .45 1 1s-.45 1-1 1-1-.45-1-1 .45-1 1-1zm7 18H5V4" +
        "h2v3h10V4h2v16z\"/></svg>"

    /** Material Icons "description" (Apache 2.0), matching the native Open note pill. */
    private const val NOTE_ICON = "<svg viewBox=\"0 0 24 24\" aria-hidden=\"true\">" +
        "<path d=\"M14 2H6c-1.1 0-1.99.9-1.99 2L4 20c0 1.1.89 2 1.99 2H18c1.1 0 2-.9 2-2V8l-6-6z" +
        "m2 16H8v-2h8v2zm0-4H8v-2h8v2zm-3-5V3.5L18.5 9H13z\"/></svg>"

    private val PNG_DATA_URI = Regex("data:image/png;base64,[A-Za-z0-9+/=]+")

    /** Hides recent rows that would push the paste button off screen; re-fits on rotation. */
    private const val FIT_SCRIPT = "<script>(function(){" +
        "var rows=[].slice.call(document.querySelectorAll('.row'));" +
        "var root=document.documentElement;" +
        "function fit(){rows.forEach(function(r){r.style.display=''});" +
        "for(var i=rows.length-1;i>0&&root.scrollHeight>innerHeight;i--)" +
        "rows[i].style.display='none'}" +
        "fit();addEventListener('resize',fit)})()</script>"

    /** One recent history row, already formatted for display. */
    class Item(
        @JvmField val entryId: String,
        @JvmField val title: String?,
        @JvmField val host: String?,
        @JvmField val initial: String?,
        @JvmField val status: String?,
        @JvmField val statusColor: String?,
        @JvmField val time: String?,
        @JvmField val canOpenNote: Boolean,
    ) {
        /** The site icon as a data:image/png URI, or null for the initial. */
        @JvmField
        var iconDataUri: String? = null
    }

    /** What a `webclipper:` link asks for. */
    class Action(@JvmField val kind: Kind, @JvmField val entryId: String?) {
        enum class Kind { OPEN_PAGE, OPEN_NOTE, HISTORY, PASTE }
    }

    /** Colors for the current light or dark theme. */
    class Theme(
        @JvmField val page: String,
        @JvmField val card: String,
        @JvmField val text: String,
        @JvmField val muted: String,
        @JvmField val border: String,
        @JvmField val accent: String,
        @JvmField val onAccent: String,
    ) {
        companion object {
            @JvmStatic
            fun of(dark: Boolean): Theme = if (dark) {
                Theme("#121118", "#1e1c27", "#f1effa", "#a9a4bd", "#444052", "#c8beff", "#1e1640")
            } else {
                Theme("#fbfaff", "#ffffff", "#29243d", "#6c6684", "#d9d4eb", "#5846c5", "#ffffff")
            }
        }
    }

    @JvmStatic
    fun html(theme: Theme, recent: List<Item>?): String = buildString {
        append(
            "<!doctype html><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">",
        )
        append("<style>")
        append(styles(theme))
        append("</style><main><div class=\"intro\">")
        append("<h1>Web Clipper</h1>")
        append(
            "<p class=\"sub\">Share a link to <strong>Web Clipper</strong> from any app, or paste one to clip it into Obsidian.</p></div>",
        )
        if (!recent.isNullOrEmpty()) {
            append("<p class=\"label\">Recent</p>")
            for (item in recent) {
                appendRow(item)
            }
            append("<a class=\"all\" href=\"${SCHEME}history\">All history</a>")
        }
        // The paste button sits at the bottom, within thumb reach. Recent
        // rows that would push it or All history off screen are hidden, so
        // the page never scrolls (it re-fits on rotation).
        append("<div class=\"spacer\"></div><a class=\"primary\" href=\"${SCHEME}paste\">")
        append(PASTE_ICON)
        append("Paste link and clip</a></main>")
        append(FIT_SCRIPT)
    }

    private fun StringBuilder.appendRow(item: Item) {
        val id = encode(item.entryId)
        append(if (item.canOpenNote) "<div class=\"row with-note\">" else "<div class=\"row\">")
        append("<a class=\"open\" href=\"${SCHEME}open-page?id=$id\">")
        append("<span class=\"badge\">").append(badge(item)).append("</span>")
        append("<span class=\"main\"><span class=\"title\">").append(escape(item.title)).append("</span>")
        if (!item.host.isNullOrBlank() && item.host != item.title) {
            append("<span class=\"host\">").append(escape(item.host)).append("</span>")
        }
        append("<span class=\"meta\"><span style=\"color:").append(escape(item.statusColor))
        append("\">&#9679;</span> ").append(escape(item.status))
        append(" &middot; ").append(escape(item.time))
        append("</span></span></a>")
        if (item.canOpenNote) {
            append("<a class=\"note\" aria-label=\"Open the note in Obsidian\" href=\"${SCHEME}open-note?id=$id\">")
            append(NOTE_ICON).append("Open note</a>")
        }
        append("</div>")
    }

    private fun styles(theme: Theme): String = listOf(
        "*{-webkit-tap-highlight-color:transparent}",
        "html,body{height:100%}",
        "body{font:16px system-ui,sans-serif;margin:0;box-sizing:border-box;padding:28px 0 20px;",
        "color:${theme.text};background:${theme.page}}",
        "main{max-width:640px;margin:auto;min-height:100%;display:flex;flex-direction:column}",
        ".spacer{flex:1}",
        ".intro{padding:0 20px}",
        "h1{font-size:28px;font-weight:600;margin:0 0 6px}",
        ".sub{color:${theme.muted};font-size:15px;line-height:1.45;margin:0}",
        "strong{color:${theme.text};font-weight:600}",
        ".primary{flex:none;display:flex;align-items:center;justify-content:center;gap:8px;",
        "margin:16px 20px 0;height:50px;",
        "border-radius:25px;text-align:center;text-decoration:none;font-weight:600;",
        "background:${theme.accent};color:${theme.onAccent}}",
        ".primary:active{opacity:.85}",
        ".primary svg{width:20px;height:20px;fill:currentColor}",
        ".label{font-size:12px;letter-spacing:.06em;text-transform:uppercase;",
        "font-weight:500;color:${theme.muted};margin:30px 20px 4px}",
        ".row{position:relative;display:flex;align-items:center;min-height:72px}",
        ".row+.row .main{border-top:1px solid ${theme.border}}",
        ".open{display:flex;align-items:center;gap:16px;flex:1;min-width:0;",
        "padding:0 0 0 20px;text-decoration:none;color:inherit;align-self:stretch}",
        ".open:active,.note:active{background:${theme.card}}",
        ".badge{flex:none;width:36px;height:36px;border-radius:9px;display:grid;",
        "place-items:center;font-weight:700;font-size:15px;color:${theme.accent}",
        ";background:${theme.card}}",
        ".main{flex:1;min-width:0;align-self:stretch;display:flex;flex-direction:column;",
        "justify-content:center;padding:10px 0}",
        ".title{font-size:15px;font-weight:500;white-space:nowrap;overflow:hidden;",
        "text-overflow:ellipsis}",
        ".host,.meta{font-size:13px;line-height:18px;color:${theme.muted}",
        ";margin-top:2px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}",
        ".open{padding-right:16px}.with-note .meta{padding-right:96px}",
        ".note{position:absolute;right:16px;bottom:8px;height:22px;padding:0 9px 0 7px;",
        "border-radius:11px;display:flex;gap:4px;align-items:center;",
        "text-decoration:none;font-size:12px;font-weight:500;color:",
        "${theme.accent};border:1px solid ${theme.border}}",
        ".note svg{width:14px;height:14px;fill:currentColor}",
        ".badge img{width:22px;height:22px;display:block}",
        ".all{display:block;text-align:center;margin-top:14px;padding:12px;",
        "font-size:15px;font-weight:500;color:${theme.accent}",
        ";text-decoration:none}",
    ).joinToString("")

    /** The action a home-page link asks for, or null if it isn't one. */
    @JvmStatic
    fun parseAction(uri: String?): Action? {
        if (uri == null || !uri.startsWith(SCHEME)) {
            return null
        }
        val rest = uri.substring(SCHEME.length)
        if (rest == "history") {
            return Action(Action.Kind.HISTORY, null)
        }
        if (rest == "paste") {
            return Action(Action.Kind.PASTE, null)
        }
        val kind = when {
            rest.startsWith("open-page?id=") -> Action.Kind.OPEN_PAGE
            rest.startsWith("open-note?id=") -> Action.Kind.OPEN_NOTE
            else -> return null
        }
        val id = decode(rest.substring(rest.indexOf('=') + 1))
        return if (id.isNullOrBlank()) null else Action(kind, id)
    }

    /** The site icon when known (only a data:image/png URI is trusted), else the initial. */
    private fun badge(item: Item): String {
        val icon = item.iconDataUri
        if (icon != null && PNG_DATA_URI.matches(icon)) {
            return "<img alt=\"\" src=\"$icon\">"
        }
        return escape(item.initial)
    }

    @JvmStatic
    fun escape(text: String?): String {
        if (text == null) {
            return ""
        }
        val out = StringBuilder(text.length)
        for (c in text) {
            when (c) {
                '&' -> out.append("&amp;")
                '<' -> out.append("&lt;")
                '>' -> out.append("&gt;")
                '"' -> out.append("&quot;")
                '\'' -> out.append("&#39;")
                else -> out.append(c)
            }
        }
        return out.toString()
    }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun decode(value: String): String? = try {
        URLDecoder.decode(value, "UTF-8")
    } catch (error: IllegalArgumentException) {
        null
    } catch (error: UnsupportedEncodingException) {
        null
    }
}
