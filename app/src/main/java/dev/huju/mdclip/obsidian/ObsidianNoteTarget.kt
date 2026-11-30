package dev.huju.mdclip.obsidian

import java.net.URI
import java.net.URISyntaxException
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale

/**
 * A content-free, canonical representation of an Obsidian note handoff.
 *
 * Only the parameters needed to identify a note are retained. In particular,
 * note content, clipboard flags, save behavior, silent-open flags, and
 * callback parameters are deliberately discarded.
 */
internal class ObsidianNoteTarget private constructor(
    private val kind: Kind,
    @get:JvmName("vault") val vault: String?,
    @get:JvmName("file") val file: String?,
    @get:JvmName("path") val path: String?,
) {
    private enum class Kind {
        NEW,
        DAILY,
        OPEN_FILE,
        OPEN_PATH,
    }

    /** A canonical, content-free URI suitable for durable identity/storage. */
    @get:JvmName("handoffKey")
    val handoffKey: String

    /** A sanitized URI that opens this note, or null for daily saves. */
    @get:JvmName("openUri")
    val openUri: String?

    /** A compact vault/note label for history UI. */
    @get:JvmName("noteLabel")
    val noteLabel: String?

    init {
        when (kind) {
            Kind.NEW -> {
                handoffKey = buildUri("new", file, vault, null, fileFirst = true)
                openUri = buildUri("open", file, vault, null, fileFirst = false)
                noteLabel = fileLabel(vault, file)
            }
            Kind.DAILY -> {
                handoffKey = if (vault == null) "obsidian://daily" else "obsidian://daily?vault=" + encode(vault)
                openUri = null
                noteLabel = if (vault == null) "Daily note" else "$vault · Daily note"
            }
            Kind.OPEN_FILE -> {
                handoffKey = buildUri("open", file, vault, null, fileFirst = false)
                openUri = handoffKey
                noteLabel = fileLabel(vault, file)
            }
            Kind.OPEN_PATH -> {
                handoffKey = buildUri("open", null, null, path, fileFirst = false)
                openUri = handoffKey
                noteLabel = path
            }
        }
    }

    val isDaily: Boolean
        get() = kind == Kind.DAILY

    /** True only for an actual `obsidian://open` callback target. */
    val isActualOpenTarget: Boolean
        get() = kind == Kind.OPEN_FILE || kind == Kind.OPEN_PATH

    val isSaveTarget: Boolean
        get() = kind == Kind.NEW || kind == Kind.DAILY

    override fun equals(other: Any?): Boolean =
        this === other || (other is ObsidianNoteTarget && handoffKey == other.handoffKey)

    override fun hashCode(): Int = handoffKey.hashCode()

    override fun toString(): String = handoffKey

    private class ParsedUri(val command: String, val parameters: Map<String, String>)

    companion object {
        /**
         * Parses a save handoff produced by Obsidian Web Clipper.
         *
         * @return a sanitized target for `obsidian://new` or `obsidian://daily`,
         *         or null when unsupported
         */
        @JvmStatic
        fun parseSaveUri(rawUri: String?): ObsidianNoteTarget? {
            val parsed = parseObsidianUri(rawUri) ?: return null
            return when (parsed.command) {
                "new" -> {
                    val file = parsed.parameters["file"]
                    val vault = emptyToNull(parsed.parameters["vault"])
                    if (!isSafeNonBlank(file) || !isSafeOptional(vault)) {
                        null
                    } else {
                        ObsidianNoteTarget(Kind.NEW, vault, file, null)
                    }
                }
                "daily" -> {
                    val vault = emptyToNull(parsed.parameters["vault"])
                    if (!isSafeOptional(vault)) null else ObsidianNoteTarget(Kind.DAILY, vault, null, null)
                }
                else -> null
            }
        }

        /**
         * Parses the actual note returned by a successful Obsidian callback.
         *
         * An open target must contain either a vault and file, or an absolute
         * path. If a path is present it takes precedence, matching Obsidian's
         * URI behavior.
         */
        @JvmStatic
        fun parseOpenUri(rawUri: String?): ObsidianNoteTarget? {
            val parsed = parseObsidianUri(rawUri)
            if (parsed == null || parsed.command != "open") {
                return null
            }

            val path = emptyToNull(parsed.parameters["path"])
            if (path != null) {
                if (!isSafeNonBlank(path) || !isAbsolutePath(path)) {
                    return null
                }
                return ObsidianNoteTarget(Kind.OPEN_PATH, null, null, path)
            }

            val vault = emptyToNull(parsed.parameters["vault"])
            val file = parsed.parameters["file"]
            if (!isSafeOptional(vault) || !isSafeNonBlank(file)) {
                return null
            }
            return ObsidianNoteTarget(Kind.OPEN_FILE, vault, file, null)
        }

        /** The open target for a note found in the vault; null if the name is unsafe. */
        @JvmStatic
        fun forOpenFile(vault: String?, file: String?): ObsidianNoteTarget? {
            if (!isSafeOptional(vault) || !isSafeNonBlank(file)) {
                return null
            }
            return ObsidianNoteTarget(Kind.OPEN_FILE, vault, file, null)
        }

        @JvmStatic
        fun parsePersistedTarget(rawUri: String?): ObsidianNoteTarget? = parseSaveUri(rawUri) ?: parseOpenUri(rawUri)

        /**
         * Adds an encoded x-success callback while preserving the save URI's
         * existing query parameters.
         *
         * @throws IllegalArgumentException if either argument is not a usable
         *         URI, or the first argument is not a save URI
         */
        @JvmStatic
        fun appendXSuccessCallback(saveUri: String?, callbackUri: String?): String {
            require(parseSaveUri(saveUri) != null && isSyntacticallyValidUri(callbackUri)) {
                "Expected a valid save URI and callback URI"
            }
            saveUri!!
            callbackUri!!

            val fragmentStart = saveUri.indexOf('#')
            val withoutFragment = if (fragmentStart >= 0) saveUri.substring(0, fragmentStart) else saveUri
            val fragment = if (fragmentStart >= 0) saveUri.substring(fragmentStart) else ""

            val queryStart = withoutFragment.indexOf('?')
            if (queryStart >= 0) {
                val rawQuery = withoutFragment.substring(queryStart + 1)
                val replacedQuery = StringBuilder(rawQuery.length)
                var replaced = false
                var includedPieces = 0

                for (piece in rawQuery.split("&")) {
                    val equals = piece.indexOf('=')
                    val rawKey = if (equals >= 0) piece.substring(0, equals) else piece
                    val isXSuccess = try {
                        "x-success".equals(decode(rawKey), ignoreCase = true)
                    } catch (exception: IllegalArgumentException) {
                        throw IllegalArgumentException("Malformed save URI", exception)
                    }

                    if (isXSuccess && replaced) {
                        continue
                    }
                    if (includedPieces > 0) {
                        replacedQuery.append('&')
                    }
                    if (isXSuccess) {
                        replacedQuery.append("x-success=").append(encode(callbackUri))
                        replaced = true
                    } else {
                        replacedQuery.append(piece)
                    }
                    includedPieces++
                }

                if (replaced) {
                    return withoutFragment.substring(0, queryStart + 1) + replacedQuery + fragment
                }
            }

            val separator = when {
                queryStart < 0 -> "?"
                withoutFragment.endsWith("?") || withoutFragment.endsWith("&") -> ""
                else -> "&"
            }
            return withoutFragment + separator + "x-success=" + encode(callbackUri) + fragment
        }

        private fun parseObsidianUri(rawUri: String?): ParsedUri? {
            if (rawUri.isNullOrBlank()) {
                return null
            }
            val uri = try {
                URI(rawUri)
            } catch (exception: URISyntaxException) {
                return null
            }

            val authority: String? = uri.rawAuthority
            if (!"obsidian".equals(uri.scheme, ignoreCase = true) ||
                uri.isOpaque ||
                authority.isNullOrBlank() ||
                authority.indexOf('@') >= 0 ||
                authority.indexOf(':') >= 0
            ) {
                return null
            }
            val rawPath: String? = uri.rawPath
            if (!rawPath.isNullOrEmpty() && rawPath != "/") {
                return null
            }

            val command = authority.lowercase(Locale.ROOT)
            val parameters = parseParameters(uri.rawQuery) ?: return null
            return ParsedUri(command, parameters)
        }

        private fun parseParameters(rawQuery: String?): Map<String, String>? {
            val parameters = HashMap<String, String>()
            if (rawQuery.isNullOrEmpty()) {
                return parameters
            }

            for (piece in rawQuery.split("&")) {
                if (piece.isEmpty()) {
                    continue
                }
                val equals = piece.indexOf('=')
                val rawKey = if (equals >= 0) piece.substring(0, equals) else piece
                val key = try {
                    decode(rawKey).lowercase(Locale.ROOT)
                } catch (exception: IllegalArgumentException) {
                    return null
                }

                if (key != "file" && key != "vault" && key != "path") {
                    continue
                }
                if (parameters.containsKey(key)) {
                    return null
                }

                val rawValue = if (equals >= 0) piece.substring(equals + 1) else ""
                parameters[key] = try {
                    decode(rawValue)
                } catch (exception: IllegalArgumentException) {
                    return null
                }
            }
            return parameters
        }

        private fun buildUri(
            command: String,
            file: String?,
            vault: String?,
            path: String?,
            fileFirst: Boolean,
        ): String {
            val result = StringBuilder("obsidian://").append(command)
            if (path != null) {
                return result.append("?path=").append(encode(path)).toString()
            }

            result.append('?')
            if (fileFirst) {
                result.append("file=").append(encode(file))
                if (vault != null) {
                    result.append("&vault=").append(encode(vault))
                }
            } else {
                if (vault != null) {
                    result.append("vault=").append(encode(vault)).append('&')
                }
                result.append("file=").append(encode(file))
            }
            return result.toString()
        }

        private fun fileLabel(vault: String?, file: String?): String? = if (vault == null) file else "$vault · $file"

        private fun isSyntacticallyValidUri(rawUri: String?): Boolean {
            if (rawUri.isNullOrBlank() || containsControl(rawUri)) {
                return false
            }
            return try {
                val scheme: String? = URI(rawUri).scheme
                !scheme.isNullOrBlank()
            } catch (exception: URISyntaxException) {
                false
            }
        }

        private fun isSafeNonBlank(value: String?): Boolean = !value.isNullOrBlank() && !containsControl(value)

        private fun isSafeOptional(value: String?): Boolean =
            value == null || (value.isNotBlank() && !containsControl(value))

        private fun containsControl(value: String): Boolean = value.any { Character.isISOControl(it) }

        private fun isAbsolutePath(value: String): Boolean {
            if (value.startsWith("/") || value.startsWith("\\\\")) {
                return true
            }
            return value.length >= 3 &&
                Character.isLetter(value[0]) &&
                value[1] == ':' &&
                (value[2] == '/' || value[2] == '\\')
        }

        private fun emptyToNull(value: String?): String? = if (value.isNullOrEmpty()) null else value

        private fun encode(value: String?): String {
            requireNotNull(value) { "value" }
            return URLEncoder.encode(value, "UTF-8").replace("+", "%20").replace("%7E", "~")
        }

        private fun decode(value: String): String = URLDecoder.decode(value, "UTF-8")
    }
}
