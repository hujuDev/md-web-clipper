package dev.huju.mdclip.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class AppSettingsTest {
    @Test
    fun missingAndUnknownThemePreferencesFallBackToSystem() {
        assertEquals(AppSettings.ThemeMode.SYSTEM, AppSettings.ThemeMode.fromPreference(null))
        assertEquals(AppSettings.ThemeMode.SYSTEM, AppSettings.ThemeMode.fromPreference("future-value"))
    }

    @Test
    fun knownThemePreferencesRoundTrip() {
        assertEquals(AppSettings.ThemeMode.LIGHT, AppSettings.ThemeMode.fromPreference("light"))
        assertEquals(AppSettings.ThemeMode.DARK, AppSettings.ThemeMode.fromPreference("dark"))
    }
}
