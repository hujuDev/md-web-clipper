package dev.huju.mdclip;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;

/** Small app-owned preference store, intentionally separate from clip history. */
final class AppSettings {
    private static final String PREFERENCES = "app_settings";
    private static final String THEME_KEY = "theme";
    private static final String VAULT_FOLDER_KEY = "vault_folder_uri";
    private static final String AUTO_OPEN_CLIPPER_KEY = "auto_open_clipper";
    private static final String OPEN_IN_READER_KEY = "open_in_reader";
    private static final String SETTINGS_FILE_KEY = "settings_file_uri";
    private static final String SETTINGS_FILE_HASH_KEY = "settings_file_hash";

    enum ThemeMode {
        SYSTEM("system"),
        LIGHT("light"),
        DARK("dark");

        private final String preferenceValue;

        ThemeMode(String preferenceValue) {
            this.preferenceValue = preferenceValue;
        }

        static ThemeMode fromPreference(String value) {
            for (ThemeMode mode : values()) {
                if (mode.preferenceValue.equals(value)) {
                    return mode;
                }
            }
            return SYSTEM;
        }
    }

    private AppSettings() {
    }

    static ThemeMode themeMode(Context context) {
        return ThemeMode.fromPreference(preferences(context).getString(THEME_KEY, null));
    }

    static void setThemeMode(Context context, ThemeMode mode) {
        preferences(context).edit().putString(THEME_KEY, mode.preferenceValue).apply();
    }

    /** Whether shared and pasted links open the clip view once loaded. */
    static boolean autoOpenClipper(Context context) {
        return preferences(context).getBoolean(AUTO_OPEN_CLIPPER_KEY, true);
    }

    static void setAutoOpenClipper(Context context, boolean enabled) {
        preferences(context).edit().putBoolean(AUTO_OPEN_CLIPPER_KEY, enabled).apply();
    }

    /** Whether shared and pasted pages switch to the reading view once loaded. */
    static boolean openInReader(Context context) {
        return preferences(context).getBoolean(OPEN_IN_READER_KEY, false);
    }

    static void setOpenInReader(Context context, boolean enabled) {
        preferences(context).edit().putBoolean(OPEN_IN_READER_KEY, enabled).apply();
    }

    /** The clipper settings file the app follows (opt-in), or null. */
    static String settingsFileUri(Context context) {
        return preferences(context).getString(SETTINGS_FILE_KEY, null);
    }

    static void setSettingsFileUri(Context context, String uri) {
        putOrRemove(context, SETTINGS_FILE_KEY, uri);
    }

    /** SHA-256 of the settings file content last applied to the clipper. */
    static String settingsFileHash(Context context) {
        return preferences(context).getString(SETTINGS_FILE_HASH_KEY, null);
    }

    static void setSettingsFileHash(Context context, String hash) {
        putOrRemove(context, SETTINGS_FILE_HASH_KEY, hash);
    }

    private static void putOrRemove(Context context, String key, String value) {
        SharedPreferences.Editor editor = preferences(context).edit();
        if (value == null) {
            editor.remove(key);
        } else {
            editor.putString(key, value);
        }
        editor.apply();
    }

    /** The document-tree URI of the vault folder the user granted, or null. */
    static String vaultFolderUri(Context context) {
        return preferences(context).getString(VAULT_FOLDER_KEY, null);
    }

    static void setVaultFolderUri(Context context, String uri) {
        SharedPreferences.Editor editor = preferences(context).edit();
        if (uri == null) {
            editor.remove(VAULT_FOLDER_KEY);
        } else {
            editor.putString(VAULT_FOLDER_KEY, uri);
        }
        editor.apply();
    }

    /** Applies an activity-local override while leaving System truly system-driven. */
    static Context themedContext(Context base) {
        ThemeMode mode = themeMode(base);
        if (mode == ThemeMode.SYSTEM) {
            return base;
        }
        int nightMode = mode == ThemeMode.DARK
                ? Configuration.UI_MODE_NIGHT_YES
                : Configuration.UI_MODE_NIGHT_NO;
        Configuration configuration = new Configuration(
                base.getResources().getConfiguration()
        );
        configuration.uiMode = (configuration.uiMode
                & ~Configuration.UI_MODE_NIGHT_MASK) | nightMode;
        return base.createConfigurationContext(configuration);
    }

    private static SharedPreferences preferences(Context context) {
        return context.getApplicationContext().getSharedPreferences(
                PREFERENCES,
                Context.MODE_PRIVATE
        );
    }
}
