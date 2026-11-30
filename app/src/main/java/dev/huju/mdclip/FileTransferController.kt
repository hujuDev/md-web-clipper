package dev.huju.mdclip

import android.content.ActivityNotFoundException
import android.net.Uri
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.Locale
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
    private var pendingDownload: ByteArray? = null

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
            Log.w(TAG, "No document picker available", error)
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
     * download link to a blob URL.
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
        Thread({
            val downloaded = try {
                body.use { readLimited(it, MAX_DOWNLOAD_BYTES) }
            } catch (error: IOException) {
                Log.w(TAG, "Reading download failed", error)
                null
            }
            activity.runOnUiThread {
                if (isDestroying.asBoolean) {
                    return@runOnUiThread
                }
                if (downloaded == null) {
                    showFailure()
                    return@runOnUiThread
                }
                pendingDownload = downloaded
                try {
                    downloadSaver.launch(fileName)
                } catch (error: ActivityNotFoundException) {
                    pendingDownload = null
                    showFailure()
                }
            }
        }, "download-reader").start()
    }

    private fun writePendingDownload(target: Uri?) {
        val bytes = pendingDownload
        pendingDownload = null
        if (target == null || bytes == null) {
            return
        }
        try {
            val out = activity.contentResolver.openOutputStream(target, "wt")
                ?: throw IOException("No output stream for $target")
            out.use { it.write(bytes) }
            Toast.makeText(activity, R.string.download_saved, Toast.LENGTH_SHORT).show()
        } catch (error: IOException) {
            Log.w(TAG, "Saving download failed", error)
            showFailure()
        } catch (error: SecurityException) {
            Log.w(TAG, "Saving download failed", error)
            showFailure()
        }
    }

    private fun showFailure() {
        Toast.makeText(activity, R.string.download_failed, Toast.LENGTH_LONG).show()
    }

    private companion object {
        const val TAG = "MarkdownClipper"

        /** Largest download the app keeps in memory before asking where to save it. */
        const val MAX_DOWNLOAD_BYTES = 20 * 1024 * 1024

        fun header(response: WebResponse, name: String): String? =
            response.headers.entries.firstOrNull { name.equals(it.key, ignoreCase = true) }?.value

        fun readLimited(input: InputStream, limit: Int): ByteArray {
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                if (out.size() + read > limit) {
                    throw IOException("Download is larger than $limit bytes")
                }
                out.write(buffer, 0, read)
            }
            return out.toByteArray()
        }
    }
}
