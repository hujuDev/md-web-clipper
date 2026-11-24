package dev.huju.mdclip;

import android.app.ActivityManager;
import android.app.Application;
import android.os.Build;
import android.os.Process;
import android.util.Log;

import org.mozilla.geckoview.GeckoRuntime;
import org.mozilla.geckoview.GeckoRuntimeSettings;

import java.util.List;

public final class ClipperApplication extends Application {
    private static final String TAG = "MarkdownClipper";

    private GeckoRuntime runtime;

    @Override
    public void onCreate() {
        super.onCreate();
        if (!isMainProcess()) {
            Log.d(TAG, "Skipping GeckoRuntime initialization in " + currentProcessName());
        }
    }

    private void initializeRuntime() {
        if (runtime != null) {
            return;
        }
        GeckoRuntimeSettings settings = new GeckoRuntimeSettings.Builder()
                .remoteDebuggingEnabled(true)
                .consoleOutput(BuildConfig.DEBUG)
                .preferredColorScheme(geckoColorScheme(AppSettings.themeMode(this)))
                .build();
        runtime = GeckoRuntime.create(this, settings);
        runtime.warmUp();
    }

    /**
     * Pages, the clipper and its reading view ("auto" appearance) follow the
     * app's theme choice rather than only the system's.
     */
    static int geckoColorScheme(AppSettings.ThemeMode mode) {
        switch (mode) {
            case LIGHT:
                return GeckoRuntimeSettings.COLOR_SCHEME_LIGHT;
            case DARK:
                return GeckoRuntimeSettings.COLOR_SCHEME_DARK;
            default:
                return GeckoRuntimeSettings.COLOR_SCHEME_SYSTEM;
        }
    }

    public GeckoRuntime getRuntime() {
        if (runtime == null) {
            if (!isMainProcess()) {
                throw new IllegalStateException(
                        "GeckoRuntime is only available in the main app process"
                );
            }
            initializeRuntime();
        }
        return runtime;
    }

    private boolean isMainProcess() {
        return getApplicationInfo().processName.equals(currentProcessName());
    }

    private String currentProcessName() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return Application.getProcessName();
        }

        int pid = Process.myPid();
        ActivityManager manager = getSystemService(ActivityManager.class);
        List<ActivityManager.RunningAppProcessInfo> processes =
                manager != null ? manager.getRunningAppProcesses() : null;
        if (processes == null) {
            return null;
        }
        for (ActivityManager.RunningAppProcessInfo process : processes) {
            if (process.pid == pid) {
                return process.processName;
            }
        }
        return null;
    }
}
