package dev.huju.geckoclipper;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.UUID;

/** Android persistence wiring for the otherwise platform-independent history. */
final class ClipHistoryRepositories {
    private static final String PREFERENCES = "clip_history";
    private static final String ENTRIES_KEY = "entries_v2";
    private static volatile ClipHistoryRepository instance;

    private ClipHistoryRepositories() {
    }

    static ClipHistoryRepository create(Context context) {
        ClipHistoryRepository existing = instance;
        if (existing != null) {
            return existing;
        }

        synchronized (ClipHistoryRepositories.class) {
            existing = instance;
            if (existing == null) {
                existing = createRepository(context.getApplicationContext());
                instance = existing;
            }
            return existing;
        }
    }

    private static ClipHistoryRepository createRepository(Context context) {
        SharedPreferences preferences = context
                .getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE);
        ClipHistoryRepository.Storage storage = new ClipHistoryRepository.Storage() {
            @Override
            public String load() {
                return preferences.getString(ENTRIES_KEY, null);
            }

            @Override
            public void save(String payload) {
                preferences.edit().putString(ENTRIES_KEY, payload).apply();
            }
        };
        return new ClipHistoryRepository(
                storage,
                System::currentTimeMillis,
                () -> UUID.randomUUID().toString(),
                ClipHistoryRepository.MAX_ENTRIES
        );
    }
}
