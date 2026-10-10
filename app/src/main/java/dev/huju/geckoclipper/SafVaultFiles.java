package dev.huju.geckoclipper;

import android.content.ContentResolver;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;

import java.util.List;

/**
 * Checks vault files through a folder the user granted with the system picker.
 * The grant may be the vault itself or a folder that contains the vaults.
 */
final class SafVaultFiles implements VaultFiles {
    private final ContentResolver resolver;
    private final Uri treeUri;

    SafVaultFiles(ContentResolver resolver, String treeUri) {
        this.resolver = resolver;
        this.treeUri = treeUri == null || treeUri.isBlank()
                ? null
                : Uri.parse(treeUri);
    }

    @Override
    public Boolean exists(String vaultName, List<String> relativePath) {
        if (treeUri == null) {
            return null;
        }
        try {
            String rootId = DocumentsContract.getTreeDocumentId(treeUri);
            String current = rootId;
            if (vaultName != null && !vaultName.equalsIgnoreCase(displayName(rootId))) {
                current = child(rootId, vaultName);
                if (current == null) {
                    return null;
                }
            }
            for (String segment : relativePath) {
                current = child(current, segment);
                if (current == null) {
                    return false;
                }
            }
            return true;
        } catch (RuntimeException error) {
            // Revoked grant, provider gone, or a malformed stored URI.
            return null;
        }
    }

    private String displayName(String documentId) {
        Uri document = DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId);
        try (Cursor cursor = resolver.query(
                document,
                new String[] {DocumentsContract.Document.COLUMN_DISPLAY_NAME},
                null,
                null,
                null
        )) {
            return cursor != null && cursor.moveToFirst() ? cursor.getString(0) : null;
        }
    }

    private String child(String parentId, String name) {
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(
                treeUri,
                parentId
        );
        try (Cursor cursor = resolver.query(
                children,
                new String[] {
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME
                },
                null,
                null,
                null
        )) {
            if (cursor == null) {
                throw new IllegalStateException("Document provider unavailable");
            }
            while (cursor.moveToNext()) {
                if (name.equalsIgnoreCase(cursor.getString(1))) {
                    return cursor.getString(0);
                }
            }
        }
        return null;
    }
}
