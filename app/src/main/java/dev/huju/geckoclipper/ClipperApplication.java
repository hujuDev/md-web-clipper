package dev.huju.geckoclipper;

import android.app.Application;

import org.mozilla.geckoview.GeckoRuntime;
import org.mozilla.geckoview.GeckoRuntimeSettings;

public final class ClipperApplication extends Application {
    private GeckoRuntime runtime;

    @Override
    public void onCreate() {
        super.onCreate();
        GeckoRuntimeSettings settings = new GeckoRuntimeSettings.Builder()
                .remoteDebuggingEnabled(true)
                .build();
        runtime = GeckoRuntime.create(this, settings);
        runtime.warmUp();
    }

    public GeckoRuntime getRuntime() {
        return runtime;
    }
}

