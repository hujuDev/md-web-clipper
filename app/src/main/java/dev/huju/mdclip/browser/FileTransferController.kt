package dev.huju.mdclip.browser

import android.content.ActivityNotFoundException
import android.net.Uri
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import dev.huju.mdclip.R
import dev.huju.mdclip.appContainer
import dev.huju.mdclip.util.LOG_TAG
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.Locale
import java.util.concurrent.Executor
import java.util.function.BooleanSupplier
import java.util.function.Consumer
import org.mozilla.geckoview.WebResponse

/**
 * Moves files between web pages and the device: file inputs open the system
 * document picker, and downloads (for example the clipper's settings export)
 * are saved to a file the user picks.
 *
 * Construct it while the activity is being created: it registers activity
 * result launchers, which must happen before the activity starts.
 *
 * @param isDestroying true once the activity is going away; late results are dropped
 */
internal class FileTransferController(
    private val activity: ComponentActivity,
    private val isDestroying: BooleanSupplier,
) {
    private var pendingFilePick: Consumer<Array<Uri>?>? = null

    /** A finished download in the app cache, waiting for the user to pick where it goes. */
    private var pendingDownload: File? = null

    /** Downloads are spooled and saved in order; created on first use (the activity isn't attached yet). */
    private val io: Executor by lazy { activity.appContainer.serialLane() }

    private val singleFilePicker = activity.registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        deliverFilePick(uri?.let { arrayOf(it) })
    }
    private val multipleFilePicker =
        activity.registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            deliverFilePick(uris.toTypedArray())
        }
    private val downloadSaver = activity.registerForActivityResult(
        ActivityResultContracts.CreateDocument("*/*"),
    ) { target -> writePendingDownload(target) }

    /** Opens the document picker for a web page's file input. */
    fun pickFiles(mimeTypes: Array<String>, multiple: Boolean, onResult: Consumer<Array<Uri>?>) {
        pendingFilePick?.accept(null)
        pendingFilePick = onResult
        try {
            if (multiple) {
                multipleFilePicker.launch(mimeTypes)
            } else {
                singleFilePicker.launch(mimeTypes)
            }
        } catch (error: ActivityNotFoundException) {
            Log.w(LOG_TAG, "No document picker available", error)
            deliverFilePick(null)
        }
    }

    private fun deliverFilePick(uris: Array<Uri>?) {
        val callback = pendingFilePick
        pendingFilePick = null
        callback?.accept(uris)
    }

    /**
     * Saves a download to a file the user picks. Pages create these with a
     * download link to a blob URL. The body is spooled to a cache file first
     * (Gecko's stream times out while a picker is open), then copied to the
     * chosen document; neither step holds the file in memory or runs on the
     * main thread.
     */
    fun saveDownload(response: WebResponse) {
        var fileName = FileTypes.downloadFileName(header(response, "Content-Disposition"))
        val contentType = header(response, "Content-Type")
        if (fileName == FileTypes.DEFAULT_DOWNLOAD_NAME &&
            contentType != null &&
            contentType.lowercase(Locale.ROOT).contains("json")
        ) {
            fileName = FileTypes.DEFAULT_DOWNLOAD_NAME + ".json"
        }
        val body = response.body
        if (body == null) {
            showFailure()
            return
        }
        io.execute {
            val spooled = try {
                spool(body)
            } catch (error: IOException) {
                Log.w(LOG_TAG, "Reading download failed", error)
                null
            }
            activity.runOnUiThread {
                if (isDestroying.asBoolean) {
                    spooled?.delete()
                    return@runOnUiThread
                }
                if (spooled == null) {
                    showFailure()
                    return@runOnUiThread
                }
                discardPendingDownload()
                pendingDownload = spooled
                try {
                    downloadSaver.launch(fileName)
                } catch (error: ActivityNotFoundException) {
                    discardPendingDownload()
                    showFailure()
                }
            }
        }
    }

    private fun writePendingDownload(target: Uri?) {
        val spooled = pendingDownload
        pendingDownload = null
        if (spooled == null) {
            return
        }
        if (target == null) {
            spooled.delete()
            return
        }
        io.execute {
            val saved = try {
                val out = activity.contentResolver.openOutputStream(target, "wt")
                    ?: throw IOException("No output stream for $target")
                out.use { output -> spooled.inputStream().use { it.copyTo(output) } }
                true
            } catch (error: IOException) {
                Log.w(LOG_TAG, "Saving download failed", error)
                false
            } catch (error: SecurityException) {
                Log.w(LOG_TAG, "Saving download failed", error)
                false
            } finally {
                spooled.delete()
            }
            activity.runOnUiThread {
                if (saved) {
                    Toast.makeText(activity, R.string.download_saved, Toast.LENGTH_SHORT).show()
                } else {
                    showFailure()
                }
            }
        }
    }

    private fun discardPendingDownload() {
        pendingDownload?.delete()
        pendingDownload = null
    }

    /** Copies the body into a fresh cache file, giving up past [MAX_DOWNLOAD_BYTES]. */
    private fun spool(body: InputStream): File {
        val directory = File(activity.cacheDir, DOWNLOAD_CACHE).apply { mkdirs() }
        // Leftovers from a process that died between spooling and saving.
        val stale = System.currentTimeMillis() - STALE_AFTER_MS
        directory.listFiles()?.filter { it.lastModified() < stale }?.forEach { it.delete() }
        val file = File.createTempFile("download", ".part", directory)
        try {
            body.use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        total += read
                        if (total > MAX_DOWNLOAD_BYTES) {
                            throw IOException("Download is larger than $MAX_DOWNLOAD_BYTES bytes")
                        }
                        output.write(buffer, 0, read)
                    }
                }
            }
            return file
        } catch (error: IOException) {
            file.delete()
            throw error
        }
    }

    private fun showFailure() {
        Toast.makeText(activity, R.string.download_failed, Toast.LENGTH_LONG).show()
    }

    private companion object {
        const val DOWNLOAD_CACHE = "downloads"
        const val STALE_AFTER_MS = 60 * 60 * 1000L

        /** Largest download spooled to the cache; guards the disk, not memory. */
        const val MAX_DOWNLOAD_BYTES = 512L * 1024 * 1024

        fun header(response: WebResponse, name: String): String? =
            response.headers.entries.firstOrNull { name.equals(it.key, ignoreCase = true) }?.value
    }
}
