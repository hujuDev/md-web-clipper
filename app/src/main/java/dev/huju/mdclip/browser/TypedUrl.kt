package dev.huju.mdclip.browser

import java.net.URI
import java.util.Locale

/** Turns what the user typed or pasted into a web URL, or null if it isn't one. */
internal object TypedUrl {
    private val IPV4 = Regex("\\d{1,3}(\\.\\d{1,3}){3}")

    /** Accepts http(s) URLs and bare addresses like "example.com/path". */
    @JvmStatic
    fun normalize(raw: CharSequence?): String? {
        if (raw == null) {
            return null
        }
        val text = raw.toString().trim()
        if (text.isEmpty() || text.any { Character.isWhitespace(it) }) {
            return null
        }
        val lower = text.lowercase(Locale.ROOT)
        val url: String
        if (lower.startsWith("http://") || lower.startsWith("https://")) {
            url = text
        } else if (text.contains("://") || text.indexOf(':') >= 0 && !hasPortOnly(text)) {
            return null // another scheme, e.g. ftp: or javascript:
        } else {
            url = "https://$text"
            // Without a scheme, ask for a real-looking domain so text like
            // "v1.2" or "3.14" isn't loaded as a website.
            if (!hasPlausibleHost(url) || !hasNamedDomainOrIp(url)) {
                return null
            }
        }
        return if (hasPlausibleHost(url)) url else null
    }

    /** The first link in clipboard text, else the whole text if it is an address. */
    @JvmStatic
    fun fromClipboard(clipboardText: CharSequence?): String? =
        ShareUrlExtractor.firstWebUrl(clipboardText) ?: normalize(clipboardText)

    /** A top-level domain of 2+ letters ("example.com"), or an IPv4 address. */
    private fun hasNamedDomainOrIp(url: String): Boolean {
        val host = URI.create(url).host
        if (IPV4.matches(host)) {
            return true
        }
        val topLevel = host.substring(host.lastIndexOf('.') + 1)
        return topLevel.length >= 2 && topLevel.all { Character.isLetter(it) }
    }

    private fun hasPlausibleHost(url: String): Boolean = try {
        val host: String? = URI.create(url).host
        host != null && host.contains(".") && !host.startsWith(".") && !host.endsWith(".")
    } catch (error: IllegalArgumentException) {
        false
    }

    /** "example.com:8080/x" has a colon but is an address, not a scheme. */
    private fun hasPortOnly(text: String): Boolean {
        val colon = text.indexOf(':')
        var end = colon + 1
        while (end < text.length && Character.isDigit(text[end])) {
            end++
        }
        return end > colon + 1 &&
            (end == text.length || text[end] == '/') &&
            text.substring(0, colon).contains(".")
    }
}
