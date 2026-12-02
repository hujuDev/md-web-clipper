package dev.huju.mdclip.settings

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.util.Log
import androidx.core.net.toUri
import dev.huju.mdclip.R
import dev.huju.mdclip.util.LOG_TAG
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.Executor
import java.util.function.BooleanSupplier
import java.util.function.Predicate

/**
 * Keeps the clipper's settings in step with an "Export all settings" file the
 * user picked (usually in their vault, synced from the desktop). Opt-in: does
 * nothing until a file is chosen. Each check reads the file; when its content
 * differs from the last one applied, it is handed to the clipper. Changes
 * made in the clipper are written back to the file, unless the file changed
 * elsewhere meanwhile: then the file wins.
 *
 * @param sendToClipper sends the file's JSON to the clipper; false when the
 *                      clipper isn't connected yet (the check is retried later)
 */
internal class SettingsFileSync(
    context: Context,
    private val sendToClipper: Predicate<String>,
    private val requestExport: BooleanSupplier,
    private val listener: Listener,
    private val executor: Executor,
) {
    interface Listener {
        /** A new version was applied; the clipper's pages should reload. */
        fun onSettingsApplied(fileName: String?)

        /** The clipper's changed settings were written to the file. */
        fun onSettingsWritten(fileName: String?)

        /** Reading or applying failed; [message] is user-facing. */
        fun onSettingsSyncProblem(message: String)

        /** A new file was written with the current settings and is now followed. */
        fun onSettingsFileCreated(uri: Uri, fileName: String?)

        /** Writing a new file failed; the caller cleans up the empty file. */
        fun onSettingsFileCreateFailed(uri: Uri, message: String)
    }

    private val context: Context = context.applicationContext
    private val mainThread = Handler(Looper.getMainLooper())

    /** A just-created file waiting for the clipper's export. */
    private var pendingCreate: Uri? = null

    /** A write-back in progress; checks wait for it. */
    private var writing = false

    /** Hash of the content sent to the clipper and not yet confirmed. */
    private var pendingHash: String? = null
    private var reading = false

    /** Last content that failed, so a broken file is reported once, not on every resume. */
    private var failedHash: String? = null
    private var reportedUnreadable = false

    /** Reads the chosen file and applies it if it changed. Main thread. */
    fun check() {
        val uri = AppSettings.settingsFileUri(context)
        if (uri == null || reading || writing || pendingHash != null) {
            return
        }
        reading = true
        executor.execute {
            val content = try {
                read(uri.toUri())
            } catch (error: IOException) {
                Log.w(LOG_TAG, "Could not read the settings file", error)
                null
            } catch (error: RuntimeException) {
                Log.w(LOG_TAG, "Could not read the settings file", error)
                null
            }
            val contentHash = content?.let { sha256(it) }
            mainThread.post {
                reading = false
                if (uri != AppSettings.settingsFileUri(context)) {
                    return@post // Turned off or replaced meanwhile.
                }
                if (content == null || contentHash == null) {
                    if (!reportedUnreadable) {
                        reportedUnreadable = true
                        listener.onSettingsSyncProblem(
                            context.getString(R.string.settings_file_unreadable, displayName(uri)),
                        )
                    }
                    return@post
                }
                reportedUnreadable = false
                if (contentHash == AppSettings.settingsFileHash(context) || contentHash == failedHash) {
                    return@post
                }
                if (sendToClipper.test(content)) {
                    pendingHash = contentHash
                }
            }
        }
    }

    /** The clipper's reply to the last send. Main thread. */
    fun onImported(ok: Boolean, error: String?) {
        val hash = pendingHash ?: return
        pendingHash = null
        val name = displayName(AppSettings.settingsFileUri(context))
        if (ok) {
            failedHash = null
            AppSettings.setSettingsFileHash(context, hash)
            listener.onSettingsApplied(name)
        } else {
            failedHash = hash
            listener.onSettingsSyncProblem(context.getString(R.string.settings_file_invalid, name))
            Log.w(LOG_TAG, "Clipper rejected the settings file: $error")
        }
    }

    /**
     * The settings were changed in the clipper: write [json] to the file. If
     * the file no longer holds the version last applied, someone else changed
     * it; it is applied instead and the clipper's change is dropped.
     * Main thread.
     */
    fun onClipperChanged(json: String) {
        val uri = AppSettings.settingsFileUri(context)
        if (uri == null || pendingCreate != null) {
            return
        }
        if (reading || writing || pendingHash != null) {
            // A file is being applied and replaces the clipper's settings anyway.
            Log.d(LOG_TAG, "Settings changed in the clipper while the file was being applied")
            return
        }
        writing = true
        val appliedHash = AppSettings.settingsFileHash(context)
        executor.execute {
            val outcome = try {
                val current = sha256(read(uri.toUri()))
                if (current != appliedHash) {
                    WriteOutcome.FILE_CHANGED
                } else {
                    val out = context.contentResolver.openOutputStream(uri.toUri(), "wt")
                        ?: throw IOException("No stream")
                    out.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                    WriteOutcome.WRITTEN
                }
            } catch (error: IOException) {
                Log.w(LOG_TAG, "Could not write the settings file", error)
                WriteOutcome.FAILED
            } catch (error: RuntimeException) {
                Log.w(LOG_TAG, "Could not write the settings file", error)
                WriteOutcome.FAILED
            }
            mainThread.post {
                writing = false
                if (uri != AppSettings.settingsFileUri(context)) {
                    return@post // Turned off or replaced meanwhile.
                }
                val name = displayName(uri)
                when (outcome) {
                    WriteOutcome.WRITTEN -> {
                        failedHash = null
                        AppSettings.setSettingsFileHash(context, sha256(json))
                        listener.onSettingsWritten(name)
                    }
                    WriteOutcome.FILE_CHANGED -> {
                        listener.onSettingsSyncProblem(
                            context.getString(R.string.settings_file_changed_elsewhere, name),
                        )
                        check()
                    }
                    WriteOutcome.FAILED ->
                        listener.onSettingsSyncProblem(context.getString(R.string.settings_file_write_failed, name))
                }
            }
        }
    }

    private enum class WriteOutcome { WRITTEN, FILE_CHANGED, FAILED }

    /** The clipper disconnected; an unconfirmed send is retried on the next check. */
    fun onClipperDisconnected() {
        pendingHash = null
        val uri = pendingCreate ?: return
        pendingCreate = null
        listener.onSettingsFileCreateFailed(uri, context.getString(R.string.settings_file_clipper_not_ready))
    }

    /**
     * Fills a new, empty file (from the system's "save as" picker) with the
     * clipper's current settings; then it becomes the followed file.
     */
    fun createFile(uri: Uri) {
        pendingCreate = uri
        if (!requestExport.asBoolean) {
            pendingCreate = null
            listener.onSettingsFileCreateFailed(uri, context.getString(R.string.settings_file_clipper_not_ready))
        }
    }

    /** The clipper's export for [createFile]. Main thread. */
    fun onExport(json: String?) {
        val uri = pendingCreate ?: return
        pendingCreate = null
        if (json == null) {
            listener.onSettingsFileCreateFailed(uri, context.getString(R.string.settings_file_create_failed))
            return
        }
        executor.execute {
            val written = try {
                val out = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("No stream")
                out.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                true
            } catch (error: IOException) {
                Log.w(LOG_TAG, "Could not write the settings file", error)
                false
            } catch (error: RuntimeException) {
                Log.w(LOG_TAG, "Could not write the settings file", error)
                false
            }
            mainThread.post {
                if (!written) {
                    listener.onSettingsFileCreateFailed(uri, context.getString(R.string.settings_file_create_failed))
                    return@post
                }
                // It already matches the clipper, so the next check is a no-op.
                pendingHash = null
                failedHash = null
                reportedUnreadable = false
                AppSettings.setSettingsFileUri(context, uri.toString())
                AppSettings.setSettingsFileHash(context, sha256(json))
                listener.onSettingsFileCreated(uri, displayName(uri.toString()))
            }
        }
    }

    /** Forget the applied version, e.g. after a new file was picked. */
    fun reset() {
        pendingHash = null
        failedHash = null
        reportedUnreadable = false
        AppSettings.setSettingsFileHash(context, null)
    }

    /** The file's name as the picker shows it, or a fallback. */
    fun displayName(uri: String?): String? {
        if (uri == null) {
            return null
        }
        try {
            context.contentResolver.query(uri.toUri(), arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                .use { cursor ->
                    if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) {
                        return cursor.getString(0)
                    }
                }
        } catch (ignored: RuntimeException) {
            // Permission gone or provider unavailable.
        }
        return context.getString(R.string.settings_file_fallback_name)
    }

    private fun read(uri: Uri): String {
        val input = context.contentResolver.openInputStream(uri) ?: throw IOException("No stream")
        input.use {
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val read = it.read(buffer)
                if (read == -1) break
                out.write(buffer, 0, read)
                if (out.size() > MAX_BYTES) {
                    throw IOException("Settings file is too large")
                }
            }
            return out.toString(Charsets.UTF_8.name())
        }
    }

    private companion object {
        const val MAX_BYTES = 5 * 1024 * 1024

        fun sha256(text: String): String = MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }
}
