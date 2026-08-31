package dev.huju.geckoclipper;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public final class AppSettingsTest {
    @Test
    public void missingAndUnknownThemePreferencesFallBackToSystem() {
        assertEquals(
                AppSettings.ThemeMode.SYSTEM,
                AppSettings.ThemeMode.fromPreference(null)
        );
        assertEquals(
                AppSettings.ThemeMode.SYSTEM,
                AppSettings.ThemeMode.fromPreference("future-value")
        );
    }

    @Test
    public void knownThemePreferencesRoundTrip() {
        assertEquals(
                AppSettings.ThemeMode.LIGHT,
                AppSettings.ThemeMode.fromPreference("light")
        );
        assertEquals(
                AppSettings.ThemeMode.DARK,
                AppSettings.ThemeMode.fromPreference("dark")
        );
    }
}
