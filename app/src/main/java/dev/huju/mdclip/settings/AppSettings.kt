package dev.huju.mdclip.settings

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration

/** Small app-owned preference store, intentionally separate from clip history. */
object AppSettings {
    private const val PREFERENCES = "app_settings"
    private const val THEME_KEY = "theme"
    private const val VAULT_FOLDER_KEY = "vault_folder_uri"
    private const val AUTO_OPEN_CLIPPER_KEY = "auto_open_clipper"
    private const val OPEN_IN_READER_KEY = "open_in_reader"
    private const val SETTINGS_FILE_KEY = "settings_file_uri"
    private const val SETTINGS_FILE_HASH_KEY = "settings_file_hash"

    enum class ThemeMode(val preferenceValue: String) {
        SYSTEM("system"),
        LIGHT("light"),
        DARK("dark"),
        ;

        companion object {
            @JvmStatic
            fun fromPreference(value: String?): ThemeMode =
                entries.firstOrNull { it.preferenceValue == value } ?: SYSTEM
        }
    }

    @JvmStatic
    fun themeMode(context: Context): ThemeMode =
        ThemeMode.fromPreference(preferences(context).getString(THEME_KEY, null))

    @JvmStatic
    fun setThemeMode(context: Context, mode: ThemeMode) {
        preferences(context).edit().putString(THEME_KEY, mode.preferenceValue).apply()
    }

    /** Whether shared and pasted links open the clip view once loaded. */
    @JvmStatic
    fun autoOpenClipper(context: Context): Boolean = preferences(context).getBoolean(AUTO_OPEN_CLIPPER_KEY, true)

    @JvmStatic
    fun setAutoOpenClipper(context: Context, enabled: Boolean) {
        preferences(context).edit().putBoolean(AUTO_OPEN_CLIPPER_KEY, enabled).apply()
    }

    /** Whether shared and pasted pages switch to the reading view once loaded. */
    @JvmStatic
    fun openInReader(context: Context): Boolean = preferences(context).getBoolean(OPEN_IN_READER_KEY, false)

    @JvmStatic
    fun setOpenInReader(context: Context, enabled: Boolean) {
        preferences(context).edit().putBoolean(OPEN_IN_READER_KEY, enabled).apply()
    }

    /** The clipper settings file the app follows (opt-in), or null. */
    @JvmStatic
    fun settingsFileUri(context: Context): String? = preferences(context).getString(SETTINGS_FILE_KEY, null)

    @JvmStatic
    fun setSettingsFileUri(context: Context, uri: String?) {
        putOrRemove(context, SETTINGS_FILE_KEY, uri)
    }

    /** SHA-256 of the settings file content last applied to the clipper. */
    @JvmStatic
    fun settingsFileHash(context: Context): String? = preferences(context).getString(SETTINGS_FILE_HASH_KEY, null)

    @JvmStatic
    fun setSettingsFileHash(context: Context, hash: String?) {
        putOrRemove(context, SETTINGS_FILE_HASH_KEY, hash)
    }

    /** The document-tree URI of the vault folder the user granted, or null. */
    @JvmStatic
    fun vaultFolderUri(context: Context): String? = preferences(context).getString(VAULT_FOLDER_KEY, null)

    @JvmStatic
    fun setVaultFolderUri(context: Context, uri: String?) {
        putOrRemove(context, VAULT_FOLDER_KEY, uri)
    }

    /** Applies an activity-local override while leaving System truly system-driven. */
    @JvmStatic
    fun themedContext(base: Context): Context {
        val mode = themeMode(base)
        if (mode == ThemeMode.SYSTEM) {
            return base
        }
        val nightMode = if (mode == ThemeMode.DARK) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        val configuration = Configuration(base.resources.configuration)
        configuration.uiMode = (configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or nightMode
        return base.createConfigurationContext(configuration)
    }

    private fun putOrRemove(context: Context, key: String, value: String?) {
        val editor = preferences(context).edit()
        if (value == null) editor.remove(key) else editor.putString(key, value)
        editor.apply()
    }

    private fun preferences(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
}
