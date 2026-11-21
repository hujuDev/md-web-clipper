package dev.huju.mdclip;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * Checks history entries against the vault. A sent clip whose note shows up
 * is recorded as saved for good; whether the note still exists is kept in
 * memory only, because the vault can change at any time.
 */
final class NotePresenceTracker {
    private static final String TAG = "MarkdownClipper";

    private final Context context;
    private final ClipHistoryRepository repository;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private Map<String, NotePresence> cache = new HashMap<>();

    NotePresenceTracker(Context context, ClipHistoryRepository repository) {
        this.context = context.getApplicationContext();
        this.repository = repository;
    }

    /** Main thread only. */
    NotePresence presence(String entryId) {
        NotePresence known = cache.get(entryId);
        return known == null ? NotePresence.UNKNOWN : known;
    }

    /** Rechecks every sent entry; calls onChanged on the main thread if anything changed. */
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
            long now = System.currentTimeMillis();
            Map<ClipHistoryEntry, NotePresenceResolver.EntryCheck> checks = new HashMap<>();
            for (ClipHistoryEntry entry : sent) {
                checks.put(entry, NotePresenceResolver.check(entry, files, now));
            }
            main.post(() -> {
                Map<String, NotePresence> next = new HashMap<>();
                boolean recorded = false;
                for (Map.Entry<ClipHistoryEntry, NotePresenceResolver.EntryCheck> item
                        : checks.entrySet()) {
                    ClipHistoryEntry entry = item.getKey();
                    recorded |= record(entry, item.getValue());
                    if (item.getValue().presence != NotePresence.UNKNOWN) {
                        next.put(entry.id(), item.getValue().presence);
                    }
                }
                boolean changed = recorded || !next.equals(cache);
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
            NotePresenceResolver.EntryCheck result = NotePresenceResolver.check(
                    entry,
                    new SafVaultFiles(context.getContentResolver(), folder),
                    System.currentTimeMillis()
            );
            main.post(() -> {
                record(entry, result);
                callback.accept(result.presence);
            });
        });
    }

    /**
     * Lists the vaults in the granted vault folder and reports them on the
     * main thread; null when there is no folder or no vault was found.
     */
    void vaultNames(Consumer<List<String>> callback) {
        String folder = AppSettings.vaultFolderUri(context);
        executor.execute(() -> {
            List<String> names = new SafVaultFiles(
                    context.getContentResolver(),
                    folder
            ).vaultNames();
            main.post(() -> callback.accept(names));
        });
    }

    /** Persists a vault-confirmed save. @return true if history changed. */
    private boolean record(ClipHistoryEntry entry, NotePresenceResolver.EntryCheck result) {
        if (result.actualTarget == null) {
            return false;
        }
        try {
            boolean changed = repository.markSaved(
                    entry.id(),
                    result.actualTarget,
                    result.savedAtMillis
            );
            if (changed) {
                Log.d(TAG, "Found clipped note in the vault: " + result.actualTarget.noteLabel());
            }
            return changed;
        } catch (RuntimeException error) {
            Log.e(TAG, "Could not record the saved note", error);
            return false;
        }
    }
}
