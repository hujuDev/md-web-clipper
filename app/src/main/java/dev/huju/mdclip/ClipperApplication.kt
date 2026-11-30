package dev.huju.mdclip

import android.app.ActivityManager
import android.app.Application
import android.os.Build
import android.os.Process
import android.util.Log
import dev.huju.mdclip.settings.AppSettings
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings

class ClipperApplication : Application() {
    private var runtime: GeckoRuntime? = null

    /** App-wide objects; only used in the main process. */
    internal val container: AppContainer by lazy { AppContainer(this) }

    override fun onCreate() {
        super.onCreate()
        if (!isMainProcess()) {
            Log.d(TAG, "Skipping GeckoRuntime initialization in " + currentProcessName())
        }
    }

    /** The shared Gecko runtime, created on first use in the main process. */
    fun getRuntime(): GeckoRuntime {
        runtime?.let { return it }
        check(isMainProcess()) { "GeckoRuntime is only available in the main app process" }
        val settings = GeckoRuntimeSettings.Builder()
            .remoteDebuggingEnabled(true)
            .consoleOutput(BuildConfig.DEBUG)
            .preferredColorScheme(geckoColorScheme(AppSettings.themeMode(this)))
            .build()
        return GeckoRuntime.create(this, settings).also {
            it.warmUp()
            runtime = it
        }
    }

    private fun isMainProcess(): Boolean = applicationInfo.processName == currentProcessName()

    private fun currentProcessName(): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return getProcessName()
        }
        val pid = Process.myPid()
        val manager = getSystemService(ActivityManager::class.java)
        return manager?.runningAppProcesses?.firstOrNull { it.pid == pid }?.processName
    }

    companion object {
        private const val TAG = "MarkdownClipper"

        /**
         * Pages, the clipper and its reading view ("auto" appearance) follow the
         * app's theme choice rather than only the system's.
         */
        @JvmStatic
        fun geckoColorScheme(mode: AppSettings.ThemeMode): Int = when (mode) {
            AppSettings.ThemeMode.LIGHT -> GeckoRuntimeSettings.COLOR_SCHEME_LIGHT
            AppSettings.ThemeMode.DARK -> GeckoRuntimeSettings.COLOR_SCHEME_DARK
            AppSettings.ThemeMode.SYSTEM -> GeckoRuntimeSettings.COLOR_SCHEME_SYSTEM
        }
    }
}
