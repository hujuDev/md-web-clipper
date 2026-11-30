package dev.huju.mdclip.browser

import java.util.Locale

/** Classifies the URLs the browser sees. */
internal object AppLinks {
    /** Links the app handles itself and denies to Gecko. */
    @JvmStatic
    fun isAppLink(url: String?): Boolean = url != null && (url.startsWith(HomePage.SCHEME) || isObsidianUri(url))

    @JvmStatic
    fun isObsidianUri(url: String?): Boolean = url != null && url.lowercase(Locale.ROOT).startsWith("obsidian:")

    /** http(s) pages: the only ones that can be clipped or recorded in history. */
    @JvmStatic
    fun isWebUrl(url: String?): Boolean {
        val lower = url?.lowercase(Locale.ROOT) ?: return false
        return lower.startsWith("http://") || lower.startsWith("https://")
    }
}
