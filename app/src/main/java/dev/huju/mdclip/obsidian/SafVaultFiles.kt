package dev.huju.mdclip.obsidian

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.core.net.toUri
import kotlin.math.max

/**
 * Checks vault files through a folder the user granted with the system picker.
 * The grant may be the vault itself or a folder that contains the vaults.
 */
internal class SafVaultFiles(private val resolver: ContentResolver, treeUri: String?) : VaultFiles {
    private val treeUri: Uri? = if (treeUri.isNullOrBlank()) null else treeUri.toUri()

    /** One child document: id, display name and MIME type. */
    private class Child(val id: String?, val name: String?, val mimeType: String?)

    override fun lastModified(vaultName: String?, relativePath: List<String>?): Long? {
        val tree = treeUri ?: return null
        return try {
            val rootId = DocumentsContract.getTreeDocumentId(tree)
            var current: String? = rootId
            if (vaultName != null && !vaultName.equals(displayName(tree, rootId), ignoreCase = true)) {
                current = child(tree, rootId, vaultName) ?: return null
            }
            for (segment in relativePath!!) {
                current = child(tree, current!!, segment) ?: return -1L
            }
            modifiedAt(tree, current!!)
        } catch (error: RuntimeException) {
            // Revoked grant, provider gone, or a malformed stored URI.
            null
        }
    }

    /**
     * Names of the vaults in the granted folder: the folder itself when it
     * holds a `.obsidian` config folder, otherwise its subfolders that do.
     * Null when there is no grant, it can't be read, or no vault is found.
     */
    fun vaultNames(): List<String>? {
        val tree = treeUri ?: return null
        return try {
            val rootId = DocumentsContract.getTreeDocumentId(tree)
            val entries = children(tree, rootId)
            if (entries.containsName(CONFIG_FOLDER)) {
                return displayName(tree, rootId)?.let { listOf(it) }
            }
            entries.filter {
                it.mimeType == Document.MIME_TYPE_DIR &&
                    it.name != null &&
                    !it.name.startsWith(".") &&
                    children(tree, it.id!!).containsName(CONFIG_FOLDER)
            }.map { it.name!! }.ifEmpty { null }
        } catch (error: RuntimeException) {
            null
        }
    }

    /** Last-modified time, or 0 when the provider doesn't report one. */
    private fun modifiedAt(tree: Uri, documentId: String): Long {
        val document = DocumentsContract.buildDocumentUriUsingTree(tree, documentId)
        resolver.query(document, arrayOf(Document.COLUMN_LAST_MODIFIED), null, null, null).use { cursor ->
            if (cursor == null || !cursor.moveToFirst() || cursor.isNull(0)) {
                return 0
            }
            return max(0, cursor.getLong(0))
        }
    }

    private fun displayName(tree: Uri, documentId: String): String? {
        val document = DocumentsContract.buildDocumentUriUsingTree(tree, documentId)
        resolver.query(document, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null).use { cursor ->
            return if (cursor != null && cursor.moveToFirst()) cursor.getString(0) else null
        }
    }

    private fun child(tree: Uri, parentId: String, name: String): String? =
        children(tree, parentId).firstOrNull { name.equals(it.name, ignoreCase = true) }?.id

    private fun List<Child>.containsName(name: String): Boolean = any { it.name == name }

    private fun children(tree: Uri, parentId: String): List<Child> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        val projection = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)
        resolver.query(uri, projection, null, null, null).use { cursor ->
            checkNotNull(cursor) { "Document provider unavailable" }
            val result = ArrayList<Child>()
            while (cursor.moveToNext()) {
                result.add(Child(cursor.getString(0), cursor.getString(1), cursor.getString(2)))
            }
            return result
        }
    }

    private companion object {
        const val CONFIG_FOLDER = ".obsidian"
    }
}
