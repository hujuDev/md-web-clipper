package dev.huju.mdclip.browser

import java.io.UnsupportedEncodingException
import java.net.URLDecoder
import java.util.Locale

/** Maps web file inputs and downloads to what Android's document pickers expect. */
internal object FileTypes {
    const val DEFAULT_DOWNLOAD_NAME = "download"

    private val ALL_FILES = arrayOf("*/*")

    /**
     * Turns an input's accepted types into picker MIME types. File extensions
     * such as `.json` have no reliable MIME type on Android (synced files
     * often show up as `application/octet-stream`), so anything other than
     * explicit MIME types opens the picker for all files.
     */
    @JvmStatic
    fun pickerMimeTypes(accepted: Array<String?>?): Array<String> {
        val types = LinkedHashSet<String>()
        for (type in accepted.orEmpty()) {
            if (type == null) {
                continue
            }
            val trimmed = type.trim().lowercase(Locale.ROOT)
            if (trimmed.isEmpty() || !trimmed.contains("/")) {
                return ALL_FILES.copyOf()
            }
            types.add(trimmed)
        }
        return if (types.isEmpty()) ALL_FILES.copyOf() else types.toTypedArray()
    }

    /**
     * Reads the file name from a Content-Disposition header, preferring the
     * RFC 5987 `filename*` form. Falls back to [DEFAULT_DOWNLOAD_NAME].
     */
    @JvmStatic
    fun downloadFileName(contentDisposition: String?): String {
        if (contentDisposition == null) {
            return DEFAULT_DOWNLOAD_NAME
        }
        val extended = parameter(contentDisposition, "filename*")
        if (extended != null) {
            val quote = extended.indexOf("''")
            val encoded = if (quote >= 0) extended.substring(quote + 2) else extended
            try {
                val decoded = URLDecoder.decode(encoded.replace("+", "%2B"), "UTF-8")
                safeName(decoded)?.let { return it }
            } catch (ignored: UnsupportedEncodingException) {
                // Fall through to the plain filename parameter.
            } catch (ignored: IllegalArgumentException) {
                // Fall through to the plain filename parameter.
            }
        }
        return safeName(parameter(contentDisposition, "filename")) ?: DEFAULT_DOWNLOAD_NAME
    }

    private fun parameter(header: String, name: String): String? {
        for (part in header.split(";")) {
            val trimmed = part.trim()
            val equals = trimmed.indexOf('=')
            if (equals <= 0) {
                continue
            }
            if (!trimmed.substring(0, equals).trim().equals(name, ignoreCase = true)) {
                continue
            }
            var value = trimmed.substring(equals + 1).trim()
            if (value.length >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
                value = value.substring(1, value.length - 1)
            }
            return value
        }
        return null
    }

    /** Drops any path so a download can only name a file, not a location. */
    private fun safeName(name: String?): String? {
        if (name == null) {
            return null
        }
        val base = name.substring(maxOf(name.lastIndexOf('/'), name.lastIndexOf('\\')) + 1).trim()
        return if (base.isEmpty() || base == "." || base == "..") null else base
    }
}
