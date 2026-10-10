package dev.huju.geckoclipper;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * Remembers, per history entry, whether its note currently exists in the
 * vault. Results are in memory only: the vault can change at any time.
 */
final class NotePresenceTracker {
    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private Map<String, NotePresence> cache = new HashMap<>();

    NotePresenceTracker(Context context) {
        this.context = context.getApplicationContext();
    }

    /** Main thread only. */
    NotePresence presence(String entryId) {
        NotePresence known = cache.get(entryId);
        return known == null ? NotePresence.UNKNOWN : known;
    }

    /** Rechecks every sent entry; calls onChanged on the main thread if any result differs. */
    void refresh(List<ClipHistoryEntry> entries, Runnable onChanged) {
        String folder = AppSettings.vaultFolderUri(context);
        List<ClipHistoryEntry> sent = new ArrayList<>();
        for (ClipHistoryEntry entry : entries) {
            if (entry.isSent()) {
                sent.add(entry);
            }
        }
        executor.execute(() -> {
            VaultFiles files = new SafVaultFiles(context.getContentResolver(), folder);
            Map<String, NotePresence> next = new HashMap<>();
            for (ClipHistoryEntry entry : sent) {
                NotePresence presence = NotePresenceResolver.resolve(entry.target(), files);
                if (presence != NotePresence.UNKNOWN) {
                    next.put(entry.id(), presence);
                }
            }
            main.post(() -> {
                boolean changed = !next.equals(cache);
                cache = next;
                if (changed) {
                    onChanged.run();
                }
            });
        });
    }

    /** Checks one entry now and reports the result on the main thread. */
    void check(ClipHistoryEntry entry, Consumer<NotePresence> callback) {
        String folder = AppSettings.vaultFolderUri(context);
        executor.execute(() -> {
            NotePresence presence = NotePresenceResolver.resolve(
                    entry.target(),
                    new SafVaultFiles(context.getContentResolver(), folder)
            );
            main.post(() -> callback.accept(presence));
        });
    }
}
