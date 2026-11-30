package dev.huju.mdclip

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Site icons for history rows, one 64px PNG per host in the app's files.
 * Icons come straight from the site (the page's own icon link, then
 * /favicon.ico); no third-party favicon service sees the history.
 */
internal class FaviconStore(context: Context) {
    private val directory = File(context.filesDir, "favicons")
    private val executor: ExecutorService = Executors.newSingleThreadExecutor()
    private val mainThread = Handler(Looper.getMainLooper())
    private val memory = HashMap<String, Bitmap>()
    private val missing = HashSet<String>()
    private val inFlight = HashSet<String>()

    /** Hosts whose icon could not be fetched this session; not retried. */
    private val failed = HashSet<String>()

    /** The stored icon for a host, or null. Cheap after the first call. */
    fun get(host: String?): Bitmap? {
        val key = key(host) ?: return null
        val cached = memory[key]
        if (cached != null || key in missing) {
            return cached
        }
        val file = file(key)
        val bitmap = if (file.isFile) BitmapFactory.decodeFile(file.path) else null
        if (bitmap != null) {
            memory[key] = bitmap
        } else {
            missing.add(key)
        }
        return bitmap
    }

    /** The icon as a data: URI for the HTML home page, or null. */
    fun dataUri(host: String?): String? {
        val bitmap = get(host) ?: return null
        val png = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, png)
        return "data:image/png;base64," + Base64.encodeToString(png.toByteArray(), Base64.NO_WRAP)
    }

    /** Whether the host's icon is missing or old enough to fetch again. */
    fun needsFetch(host: String?): Boolean {
        val key = key(host)
        if (key == null || key in inFlight || key in failed) {
            return false
        }
        val file = file(key)
        return !file.isFile || System.currentTimeMillis() - file.lastModified() > REFRESH_AFTER_MS
    }

    /**
     * Downloads the icon in the background: [iconUrl] first (the page's own
     * icon link, may be null), then https://host/favicon.ico. Runs [onSaved]
     * on the main thread when a new icon was stored.
     */
    fun fetch(host: String?, iconUrl: String?, onSaved: Runnable?) {
        val key = key(host)
        if (key == null || !inFlight.add(key)) {
            return
        }
        val candidates = buildList {
            if (iconUrl != null && (iconUrl.startsWith("https://") || iconUrl.startsWith("http://"))) {
                add(iconUrl)
            }
            add("https://$host/favicon.ico")
        }
        executor.execute {
            val icon = candidates.firstNotNullOfOrNull { download(it) }
            val saved = icon?.let { save(key, it) }
            mainThread.post {
                inFlight.remove(key)
                if (saved == null) {
                    failed.add(key)
                } else {
                    memory[key] = saved
                    missing.remove(key)
                    onSaved?.run()
                }
            }
        }
    }

    private fun download(address: String): Bitmap? {
        var connection: HttpURLConnection? = null
        try {
            connection = URL(address).openConnection() as HttpURLConnection
            connection.connectTimeout = 5000
            connection.readTimeout = 5000
            connection.instanceFollowRedirects = true
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                return null
            }
            val bytes = connection.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val read = input.read(buffer)
                    if (read == -1) break
                    out.write(buffer, 0, read)
                    if (out.size() > MAX_BYTES) {
                        return null
                    }
                }
                out.toByteArray()
            }
            // Android's decoder reads PNG, JPEG, WebP, GIF and ICO; SVG icons
            // return null and fall through to /favicon.ico.
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            return if (bitmap != null && bitmap.width >= 8) bitmap else null
        } catch (error: IOException) {
            return null
        } catch (error: RuntimeException) {
            return null
        } finally {
            connection?.disconnect()
        }
    }

    private fun save(key: String, icon: Bitmap): Bitmap? {
        val scaled = Bitmap.createScaledBitmap(icon, SIZE_PX, SIZE_PX, true)
        if (!directory.isDirectory && !directory.mkdirs()) {
            return null
        }
        return try {
            FileOutputStream(file(key)).use { out -> scaled.compress(Bitmap.CompressFormat.PNG, 100, out) }
            scaled
        } catch (error: IOException) {
            Log.w(TAG, "Could not store a site icon", error)
            null
        }
    }

    private fun file(key: String) = File(directory, "$key.png")

    private companion object {
        const val TAG = "MarkdownClipper"
        const val SIZE_PX = 64
        const val MAX_BYTES = 512 * 1024
        const val REFRESH_AFTER_MS = 14L * 24 * 60 * 60 * 1000
        val HOST_KEY = Regex("[a-z0-9.-]{1,253}")

        /** A filesystem-safe key; null for anything that isn't a plain host. */
        fun key(host: String?): String? {
            val key = host?.trim()?.lowercase(Locale.ROOT) ?: return null
            return if (HOST_KEY.matches(key)) key else null
        }
    }
}
