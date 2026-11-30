package dev.huju.mdclip.settings

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.net.toUri
import dev.huju.mdclip.R
import dev.huju.mdclip.util.LOG_TAG

/**
 * The files and folders the user grants the app through the system pickers:
 * the vault folder (read-only, for checking that clips arrive) and the
 * clipper settings file that [SettingsFileSync] follows. Owns the persisted
 * URI permissions, so access is released when a grant is replaced or removed.
 *
 * Construct it while the activity is being created: it registers activity
 * result launchers, which must happen before the activity starts.
 */
internal class StorageAccessController(private val activity: ComponentActivity, private val host: Host) {
    interface Host {
        /** The sync that applies the followed settings file; created in onCreate. */
        fun settingsFileSync(): SettingsFileSync

        /** The followed settings file changed; null when sync is off. */
        fun onSettingsFileLabelChanged(label: String?)

        /** The vault folder grant changed; null when none is granted. */
        fun onVaultFolderChanged(label: String?)
    }

    /** The followed file while a newly created one replaces it, else null. */
    private var settingsFileBeingReplaced: String? = null

    private val settingsFilePicker = activity.registerForActivityResult(
        object : ActivityResultContracts.OpenDocument() {
            override fun createIntent(context: Context, input: Array<String>): Intent =
                startInVault(super.createIntent(context, input))
        },
    ) { uri -> onSettingsFilePicked(uri) }

    private val settingsFileCreator = activity.registerForActivityResult(
        object : ActivityResultContracts.CreateDocument("application/json") {
            override fun createIntent(context: Context, input: String): Intent =
                startInVault(super.createIntent(context, input))
        },
    ) { uri -> onSettingsFileCreatedByPicker(uri) }

    private val vaultFolderPicker = activity.registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri -> onVaultFolderPicked(uri) }

    fun chooseVaultFolder() {
        vaultFolderPicker.launch(null)
    }

    fun clearVaultFolder() {
        releaseVaultFolder()
        AppSettings.setVaultFolderUri(activity, null)
        host.onVaultFolderChanged(null)
    }

    /** Create a new settings file or use an existing export. */
    fun chooseSettingsFile() {
        var chosen = false
        AlertDialog.Builder(activity)
            .setTitle(R.string.settings_file_dialog_title)
            .setItems(
                arrayOf<CharSequence>(
                    activity.getString(R.string.settings_file_create),
                    activity.getString(R.string.settings_file_pick),
                ),
            ) { _, which ->
                chosen = true
                if (which == 0) {
                    settingsFileCreator.launch(activity.getString(R.string.settings_file_default_name))
                } else {
                    settingsFilePicker.launch(arrayOf("*/*"))
                }
            }
            .setOnDismissListener {
                if (!chosen) {
                    restoreSettingsFileLabel()
                }
            }
            .show()
    }

    fun stopSettingsFileSync() {
        releaseSettingsFile()
        AppSettings.setSettingsFileUri(activity, null)
        host.settingsFileSync().reset()
        host.onSettingsFileLabelChanged(null)
    }

    /** [SettingsFileSync] wrote a file created with the picker; it is now followed. */
    fun onSettingsFileCreated(uri: Uri) {
        val replaced = settingsFileBeingReplaced
        if (replaced != null && replaced != uri.toString()) {
            releaseUri(replaced)
        }
        settingsFileBeingReplaced = null
    }

    /** Writing a file created with the picker failed; drop it and its access. */
    fun onSettingsFileCreateFailed(uri: Uri) {
        settingsFileBeingReplaced = null
        try {
            DocumentsContract.deleteDocument(activity.contentResolver, uri)
        } catch (ignored: Exception) {
            // Left behind; harmless.
        }
        releaseUri(uri.toString())
        restoreSettingsFileLabel()
    }

    /** Shows the followed file again, e.g. to turn the switch back after a cancel. */
    private fun restoreSettingsFileLabel() {
        val uri = AppSettings.settingsFileUri(activity)
        host.onSettingsFileLabelChanged(uri?.let { host.settingsFileSync().displayName(it) })
    }

    /** Opens the system file pickers in the vault folder, when one is granted. */
    private fun startInVault(intent: Intent): Intent {
        val tree = AppSettings.vaultFolderUri(activity) ?: return intent
        try {
            val treeUri = tree.toUri()
            intent.putExtra(
                DocumentsContract.EXTRA_INITIAL_URI,
                DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri)),
            )
        } catch (ignored: RuntimeException) {
            // Fall back to the picker's own default location.
        }
        return intent
    }

    private fun onSettingsFileCreatedByPicker(uri: Uri?) {
        if (uri == null) {
            restoreSettingsFileLabel()
            return
        }
        try {
            activity.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        } catch (error: SecurityException) {
            Log.w(LOG_TAG, "Could not keep access to the new settings file", error)
        }
        settingsFileBeingReplaced = AppSettings.settingsFileUri(activity)
        host.settingsFileSync().createFile(uri)
    }

    private fun onSettingsFilePicked(uri: Uri?) {
        if (uri == null) {
            // Cancelled: the switch goes back to how it was.
            restoreSettingsFileLabel()
            return
        }
        try {
            activity.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (error: SecurityException) {
            Log.w(LOG_TAG, "Could not keep access to the settings file", error)
        }
        releaseSettingsFile()
        AppSettings.setSettingsFileUri(activity, uri.toString())
        val sync = host.settingsFileSync()
        sync.reset()
        host.onSettingsFileLabelChanged(sync.displayName(uri.toString()))
        sync.check()
    }

    private fun releaseSettingsFile() {
        AppSettings.settingsFileUri(activity)?.let { releaseUri(it) }
    }

    /** Gives up kept access to a file, whatever access was kept. */
    private fun releaseUri(uri: String) {
        val resolver = activity.contentResolver
        for (permission in resolver.persistedUriPermissions) {
            if (permission.uri.toString() == uri) {
                val flags = (if (permission.isReadPermission) Intent.FLAG_GRANT_READ_URI_PERMISSION else 0) or
                    (if (permission.isWritePermission) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
                try {
                    resolver.releasePersistableUriPermission(permission.uri, flags)
                } catch (ignored: SecurityException) {
                    // Already gone.
                }
            }
        }
    }

    private fun onVaultFolderPicked(uri: Uri?) {
        if (uri == null) {
            return
        }
        try {
            activity.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (error: SecurityException) {
            Log.w(LOG_TAG, "Could not keep access to the vault folder", error)
            Toast.makeText(activity, R.string.settings_vault_none, Toast.LENGTH_LONG).show()
            return
        }
        releaseVaultFolder()
        AppSettings.setVaultFolderUri(activity, uri.toString())
        host.onVaultFolderChanged(vaultFolderLabel(uri.toString()))
    }

    private fun releaseVaultFolder() {
        val previous = AppSettings.vaultFolderUri(activity) ?: return
        try {
            activity.contentResolver.releasePersistableUriPermission(
                previous.toUri(),
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        } catch (ignored: SecurityException) {
            // Already gone.
        }
    }

    companion object {

        /** The granted folder's path within its storage volume, for display. */
        @JvmStatic
        fun vaultFolderLabel(treeUri: String?): String? {
            if (treeUri == null) {
                return null
            }
            return try {
                val id = DocumentsContract.getTreeDocumentId(treeUri.toUri())
                val path = id.substringAfter(':', id)
                path.ifEmpty { id }
            } catch (error: RuntimeException) {
                null
            }
        }
    }
}
