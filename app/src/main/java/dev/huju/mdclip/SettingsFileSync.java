package dev.huju.mdclip;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

/**
 * Keeps the clipper's settings in step with an "Export all settings" file the
 * user picked (usually in their vault, synced from the desktop). Opt-in: does
 * nothing until a file is chosen. Each check reads the file; when its content
 * differs from the last one applied, it is handed to the clipper.
 */
final class SettingsFileSync {
    interface Listener {
        /** A new version was applied; the clipper's pages should reload. */
        void onSettingsApplied(String fileName);

        /** Reading or applying failed; {@code message} is user-facing. */
        void onSettingsSyncProblem(String message);

        /** A new file was written with the current settings and is now followed. */
        void onSettingsFileCreated(Uri uri, String fileName);

        /** Writing a new file failed; the caller cleans up the empty file. */
        void onSettingsFileCreateFailed(Uri uri, String message);
    }

    private static final String TAG = "MarkdownClipper";
    private static final int MAX_BYTES = 5 * 1024 * 1024;

    private final Context context;
    private final Predicate<String> sendToClipper;
    private final BooleanSupplier requestExport;
    /** A just-created file waiting for the clipper's export. */
    private Uri pendingCreate;
    private final Listener listener;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainThread = new Handler(Looper.getMainLooper());

    /** Hash of the content sent to the clipper and not yet confirmed. */
    private String pendingHash;
    private boolean reading;
    /** Last content that failed, so a broken file is reported once, not on every resume. */
    private String failedHash;
    private boolean reportedUnreadable;

    /**
     * @param sendToClipper sends the file's JSON to the clipper; false when the
     *                      clipper isn't connected yet (the check is retried later)
     */
    SettingsFileSync(
            Context context,
            Predicate<String> sendToClipper,
            BooleanSupplier requestExport,
            Listener listener
    ) {
        this.context = context.getApplicationContext();
        this.sendToClipper = sendToClipper;
        this.requestExport = requestExport;
        this.listener = listener;
    }

    /** Reads the chosen file and applies it if it changed. Main thread. */
    void check() {
        String uri = AppSettings.settingsFileUri(context);
        if (uri == null || reading || pendingHash != null) {
            return;
        }
        reading = true;
        executor.execute(() -> {
            String json = null;
            String hash = null;
            try {
                json = read(Uri.parse(uri));
                hash = sha256(json);
            } catch (IOException | RuntimeException error) {
                Log.w(TAG, "Could not read the settings file", error);
            }
            String content = json;
            String contentHash = hash;
            mainThread.post(() -> {
                reading = false;
                if (!uri.equals(AppSettings.settingsFileUri(context))) {
                    return; // Turned off or replaced meanwhile.
                }
                if (content == null) {
                    if (!reportedUnreadable) {
                        reportedUnreadable = true;
                        listener.onSettingsSyncProblem(context.getString(
                                R.string.settings_file_unreadable, displayName(uri)));
                    }
                    return;
                }
                reportedUnreadable = false;
                if (contentHash.equals(AppSettings.settingsFileHash(context))
                        || contentHash.equals(failedHash)) {
                    return;
                }
                if (sendToClipper.test(content)) {
                    pendingHash = contentHash;
                }
            });
        });
    }

    /** The clipper's reply to the last send. Main thread. */
    void onImported(boolean ok, String error) {
        String hash = pendingHash;
        pendingHash = null;
        if (hash == null) {
            return;
        }
        String uri = AppSettings.settingsFileUri(context);
        String name = displayName(uri);
        if (ok) {
            failedHash = null;
            AppSettings.setSettingsFileHash(context, hash);
            listener.onSettingsApplied(name);
        } else {
            failedHash = hash;
            listener.onSettingsSyncProblem(context.getString(
                    R.string.settings_file_invalid, name));
            Log.w(TAG, "Clipper rejected the settings file: " + error);
        }
    }

    /** The clipper disconnected; an unconfirmed send is retried on the next check. */
    void onClipperDisconnected() {
        pendingHash = null;
        if (pendingCreate != null) {
            Uri uri = pendingCreate;
            pendingCreate = null;
            listener.onSettingsFileCreateFailed(uri,
                    context.getString(R.string.settings_file_clipper_not_ready));
        }
    }

    /**
     * Fills a new, empty file (from the system's "save as" picker) with the
     * clipper's current settings; then it becomes the followed file.
     */
    void createFile(Uri uri) {
        pendingCreate = uri;
        if (!requestExport.getAsBoolean()) {
            pendingCreate = null;
            listener.onSettingsFileCreateFailed(uri,
                    context.getString(R.string.settings_file_clipper_not_ready));
        }
    }

    /** The clipper's export for {@link #createFile}. Main thread. */
    void onExport(String json) {
        Uri uri = pendingCreate;
        pendingCreate = null;
        if (uri == null) {
            return;
        }
        if (json == null) {
            listener.onSettingsFileCreateFailed(uri,
                    context.getString(R.string.settings_file_create_failed));
            return;
        }
        executor.execute(() -> {
            boolean written;
            try (OutputStream out = context.getContentResolver().openOutputStream(uri, "wt")) {
                if (out == null) {
                    throw new IOException("No stream");
                }
                out.write(json.getBytes(StandardCharsets.UTF_8));
                written = true;
            } catch (IOException | RuntimeException error) {
                Log.w(TAG, "Could not write the settings file", error);
                written = false;
            }
            boolean ok = written;
            mainThread.post(() -> {
                if (!ok) {
                    listener.onSettingsFileCreateFailed(uri,
                            context.getString(R.string.settings_file_create_failed));
                    return;
                }
                // It already matches the clipper, so the next check is a no-op.
                pendingHash = null;
                failedHash = null;
                reportedUnreadable = false;
                AppSettings.setSettingsFileUri(context, uri.toString());
                AppSettings.setSettingsFileHash(context, sha256(json));
                listener.onSettingsFileCreated(uri, displayName(uri.toString()));
            });
        });
    }

    /** Forget the applied version, e.g. after a new file was picked. */
    void reset() {
        pendingHash = null;
        failedHash = null;
        reportedUnreadable = false;
        AppSettings.setSettingsFileHash(context, null);
    }

    /** The file's name as the picker shows it, or a fallback. */
    String displayName(String uri) {
        if (uri == null) {
            return null;
        }
        try (Cursor cursor = context.getContentResolver().query(
                Uri.parse(uri),
                new String[] {OpenableColumns.DISPLAY_NAME},
                null, null, null)) {
            if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) {
                return cursor.getString(0);
            }
        } catch (RuntimeException ignored) {
            // Permission gone or provider unavailable.
        }
        return context.getString(R.string.settings_file_fallback_name);
    }

    private String read(Uri uri) throws IOException {
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            if (in == null) {
                throw new IOException("No stream");
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[16 * 1024];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
                if (out.size() > MAX_BYTES) {
                    throw new IOException("Settings file is too large");
                }
            }
            return out.toString(StandardCharsets.UTF_8.name());
        }
    }

    private static String sha256(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : digest) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }
}
