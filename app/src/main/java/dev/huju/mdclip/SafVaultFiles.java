package dev.huju.mdclip;

import android.content.ContentResolver;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;

import java.util.ArrayList;
import java.util.List;

/**
 * Checks vault files through a folder the user granted with the system picker.
 * The grant may be the vault itself or a folder that contains the vaults.
 */
final class SafVaultFiles implements VaultFiles {
    private static final String CONFIG_FOLDER = ".obsidian";

    private final ContentResolver resolver;
    private final Uri treeUri;

    SafVaultFiles(ContentResolver resolver, String treeUri) {
        this.resolver = resolver;
        this.treeUri = treeUri == null || treeUri.isBlank()
                ? null
                : Uri.parse(treeUri);
    }

    @Override
    public Long lastModified(String vaultName, List<String> relativePath) {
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
                    return -1L;
                }
            }
            return modifiedAt(current);
        } catch (RuntimeException error) {
            // Revoked grant, provider gone, or a malformed stored URI.
            return null;
        }
    }

    /** Last-modified time, or 0 when the provider doesn't report one. */
    private long modifiedAt(String documentId) {
        Uri document = DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId);
        try (Cursor cursor = resolver.query(
                document,
                new String[] {DocumentsContract.Document.COLUMN_LAST_MODIFIED},
                null,
                null,
                null
        )) {
            if (cursor == null || !cursor.moveToFirst() || cursor.isNull(0)) {
                return 0;
            }
            return Math.max(0, cursor.getLong(0));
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

    /**
     * Names of the vaults in the granted folder: the folder itself when it
     * holds a {@code .obsidian} config folder, otherwise its subfolders that
     * do. Null when there is no grant, it can't be read, or no vault is found.
     */
    List<String> vaultNames() {
        if (treeUri == null) {
            return null;
        }
        try {
            String rootId = DocumentsContract.getTreeDocumentId(treeUri);
            List<String[]> entries = children(rootId);
            if (containsName(entries, CONFIG_FOLDER)) {
                String name = displayName(rootId);
                return name == null ? null : List.of(name);
            }
            List<String> names = new ArrayList<>();
            for (String[] entry : entries) {
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(entry[2])
                        && entry[1] != null
                        && !entry[1].startsWith(".")
                        && containsName(children(entry[0]), CONFIG_FOLDER)) {
                    names.add(entry[1]);
                }
            }
            return names.isEmpty() ? null : names;
        } catch (RuntimeException error) {
            return null;
        }
    }

    private String child(String parentId, String name) {
        for (String[] entry : children(parentId)) {
            if (name.equalsIgnoreCase(entry[1])) {
                return entry[0];
            }
        }
        return null;
    }

    private static boolean containsName(List<String[]> entries, String name) {
        for (String[] entry : entries) {
            if (name.equals(entry[1])) {
                return true;
            }
        }
        return false;
    }

    /** Document id, display name and MIME type of each child. */
    private List<String[]> children(String parentId) {
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(
                treeUri,
                parentId
        );
        List<String[]> result = new ArrayList<>();
        try (Cursor cursor = resolver.query(
                children,
                new String[] {
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        DocumentsContract.Document.COLUMN_MIME_TYPE
                },
                null,
                null,
                null
        )) {
            if (cursor == null) {
                throw new IllegalStateException("Document provider unavailable");
            }
            while (cursor.moveToNext()) {
                result.add(new String[] {
                        cursor.getString(0),
                        cursor.getString(1),
                        cursor.getString(2)
                });
            }
        }
        return result;
    }
}
