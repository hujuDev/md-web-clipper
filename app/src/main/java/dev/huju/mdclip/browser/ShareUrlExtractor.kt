package dev.huju.mdclip.browser

internal object ShareUrlExtractor {
    private val WEB_URL = Regex("https?://[^\\s<>\"']+", RegexOption.IGNORE_CASE)
    private val TRAILING_PUNCTUATION = charArrayOf('.', ',', ';', ')', ']')

    @JvmStatic
    fun firstWebUrl(sharedText: CharSequence?): String? {
        if (sharedText == null) {
            return null
        }
        val match = WEB_URL.find(sharedText) ?: return null
        return match.value.trimEnd(*TRAILING_PUNCTUATION)
    }
}
