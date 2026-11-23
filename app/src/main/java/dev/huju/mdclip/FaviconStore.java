package dev.huju.mdclip;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Site icons for history rows, one 64px PNG per host in the app's files.
 * Icons come straight from the site (the page's own icon link, then
 * /favicon.ico); no third-party favicon service sees the history.
 */
final class FaviconStore {
    private static final String TAG = "MarkdownClipper";
    private static final int SIZE_PX = 64;
    private static final int MAX_BYTES = 512 * 1024;
    private static final long REFRESH_AFTER_MS = 14L * 24 * 60 * 60 * 1000;

    private final File directory;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainThread = new Handler(Looper.getMainLooper());
    private final Map<String, Bitmap> memory = new HashMap<>();
    private final Set<String> missing = new HashSet<>();
    private final Set<String> inFlight = new HashSet<>();
    /** Hosts whose icon could not be fetched this session; not retried. */
    private final Set<String> failed = new HashSet<>();

    FaviconStore(Context context) {
        directory = new File(context.getFilesDir(), "favicons");
    }

    /** The stored icon for a host, or null. Cheap after the first call. */
    Bitmap get(String host) {
        String key = key(host);
        if (key == null) {
            return null;
        }
        Bitmap cached = memory.get(key);
        if (cached != null || missing.contains(key)) {
            return cached;
        }
        File file = file(key);
        Bitmap bitmap = file.isFile() ? BitmapFactory.decodeFile(file.getPath()) : null;
        if (bitmap != null) {
            memory.put(key, bitmap);
        } else {
            missing.add(key);
        }
        return bitmap;
    }

    /** The icon as a data: URI for the HTML home page, or null. */
    String dataUri(String host) {
        Bitmap bitmap = get(host);
        if (bitmap == null) {
            return null;
        }
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, png);
        return "data:image/png;base64," + Base64.encodeToString(png.toByteArray(), Base64.NO_WRAP);
    }

    /** Whether the host's icon is missing or old enough to fetch again. */
    boolean needsFetch(String host) {
        String key = key(host);
        if (key == null || inFlight.contains(key) || failed.contains(key)) {
            return false;
        }
        File file = file(key);
        return !file.isFile()
                || System.currentTimeMillis() - file.lastModified() > REFRESH_AFTER_MS;
    }

    /**
     * Downloads the icon in the background: {@code iconUrl} first (the page's
     * own icon link, may be null), then https://host/favicon.ico. Runs
     * {@code onSaved} on the main thread when a new icon was stored.
     */
    void fetch(String host, String iconUrl, Runnable onSaved) {
        String key = key(host);
        if (key == null || !inFlight.add(key)) {
            return;
        }
        List<String> candidates = new ArrayList<>();
        if (iconUrl != null && (iconUrl.startsWith("https://") || iconUrl.startsWith("http://"))) {
            candidates.add(iconUrl);
        }
        candidates.add("https://" + host + "/favicon.ico");
        executor.execute(() -> {
            Bitmap icon = null;
            for (String candidate : candidates) {
                icon = download(candidate);
                if (icon != null) {
                    break;
                }
            }
            Bitmap saved = icon != null ? save(key, icon) : null;
            mainThread.post(() -> {
                inFlight.remove(key);
                if (saved == null) {
                    failed.add(key);
                }
                if (saved != null) {
                    memory.put(key, saved);
                    missing.remove(key);
                    if (onSaved != null) {
                        onSaved.run();
                    }
                }
            });
        });
    }

    private Bitmap download(String address) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(address).openConnection();
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(5000);
            connection.setInstanceFollowRedirects(true);
            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) {
                return null;
            }
            byte[] bytes;
            try (InputStream in = connection.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                    if (out.size() > MAX_BYTES) {
                        return null;
                    }
                }
                bytes = out.toByteArray();
            }
            // Android's decoder reads PNG, JPEG, WebP, GIF and ICO; SVG icons
            // return null and fall through to /favicon.ico.
            Bitmap bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
            return bitmap != null && bitmap.getWidth() >= 8 ? bitmap : null;
        } catch (IOException | RuntimeException error) {
            return null;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private Bitmap save(String key, Bitmap icon) {
        Bitmap scaled = Bitmap.createScaledBitmap(icon, SIZE_PX, SIZE_PX, true);
        if (!directory.isDirectory() && !directory.mkdirs()) {
            return null;
        }
        try (FileOutputStream out = new FileOutputStream(file(key))) {
            scaled.compress(Bitmap.CompressFormat.PNG, 100, out);
            return scaled;
        } catch (IOException error) {
            Log.w(TAG, "Could not store a site icon", error);
            return null;
        }
    }

    private File file(String key) {
        return new File(directory, key + ".png");
    }

    /** A filesystem-safe key; null for anything that isn't a plain host. */
    private static String key(String host) {
        if (host == null) {
            return null;
        }
        String key = host.trim().toLowerCase(Locale.ROOT);
        return key.matches("[a-z0-9.-]{1,253}") ? key : null;
    }
}
