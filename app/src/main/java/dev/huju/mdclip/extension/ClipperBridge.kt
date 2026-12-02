package dev.huju.mdclip.extension

import android.os.Handler
import android.os.Looper
import android.util.Log
import dev.huju.mdclip.util.LOG_TAG
import org.json.JSONException
import org.json.JSONObject
import org.mozilla.geckoview.WebExtension

/**
 * A message the bundled clipper's Android bridge (`extension/android-bridge.ts`)
 * sends to the app over the "webclipper" native port.
 */
internal sealed interface ClipperEvent {
    /** Whether the reading view and the highlighter are on in the active tab. */
    data class State(val reader: Boolean, val highlighter: Boolean) : ClipperEvent

    /** The page's own icon link for [host], or null when it has none. */
    data class Favicon(val host: String?, val iconUrl: String?) : ClipperEvent

    /** The clipper's answer to [ClipperBridge.importSettings]. */
    data class SettingsImported(val ok: Boolean, val error: String?) : ClipperEvent

    /** The clipper's answer to [ClipperBridge.exportSettings]; null when the export failed. */
    data class SettingsExport(val json: String?) : ClipperEvent

    /** The settings were changed in the clipper; [json] is a fresh "Export all settings". */
    data class SettingsChanged(val json: String) : ClipperEvent

    companion object {
        /** Reads a port message; null for anything the app doesn't know. */
        @JvmStatic
        fun parse(message: Any?): ClipperEvent? {
            if (message !is JSONObject) {
                return null
            }
            return when (message.optString("type")) {
                "state" -> State(message.optBoolean("reader"), message.optBoolean("highlighter"))
                "favicon" -> Favicon(message.optStringOrNull("host"), message.optStringOrNull("iconUrl"))
                "settingsImported" -> SettingsImported(message.optBoolean("ok"), message.optStringOrNull("error"))
                "settingsExport" -> SettingsExport(message.optStringOrNull("json"))
                "settingsChanged" -> message.optStringOrNull("json")?.let(::SettingsChanged)
                else -> null
            }
        }

        private fun JSONObject.optStringOrNull(key: String): String? =
            if (!has(key) || isNull(key)) null else optString(key)
    }
}

/**
 * The app's end of the native port to the bundled clipper: typed commands
 * out, [ClipperEvent]s in. The extension connects when its background script
 * starts and again after a disconnect; until then commands are dropped.
 *
 * Register [messageDelegate] with the extension for the "webclipper" native
 * app. Listener calls arrive on the main thread.
 */
internal class ClipperBridge(private val listener: Listener) {
    interface Listener {
        fun onClipperConnected()

        fun onClipperDisconnected()

        fun onClipperEvent(event: ClipperEvent)
    }

    private val main = Handler(Looper.getMainLooper())
    private var port: WebExtension.Port? = null

    val isConnected: Boolean
        get() = port != null

    val messageDelegate: WebExtension.MessageDelegate = object : WebExtension.MessageDelegate {
        override fun onConnect(port: WebExtension.Port) {
            Log.d(LOG_TAG, "Clipper port connected")
            onMain {
                this@ClipperBridge.port = port
                port.setDelegate(portDelegate)
                listener.onClipperConnected()
            }
        }
    }

    private val portDelegate = object : WebExtension.PortDelegate {
        override fun onPortMessage(message: Any, port: WebExtension.Port) {
            val event = ClipperEvent.parse(message) ?: return
            onMain { listener.onClipperEvent(event) }
        }

        override fun onDisconnect(port: WebExtension.Port) {
            Log.d(LOG_TAG, "Clipper port disconnected")
            onMain {
                if (this@ClipperBridge.port === port) {
                    this@ClipperBridge.port = null
                    listener.onClipperDisconnected()
                }
            }
        }
    }

    fun requestState() = post("getState")

    fun toggleReader() = post("toggleReader")

    fun toggleHighlighter() = post("toggleHighlighter")

    fun setReader(enabled: Boolean) = post("setReader") { put("enabled", enabled) }

    /** Asks for the page's own icon link; the answer is a [ClipperEvent.Favicon]. */
    fun requestFavicon(host: String) = post("getFavicon") { put("host", host) }

    /** Hands an "Export all settings" file to the clipper; false if it isn't connected. */
    fun importSettings(json: String): Boolean = post("importSettings") { put("json", json) }

    /** Asks for the clipper's settings; false if it isn't connected. */
    fun exportSettings(): Boolean = post("exportSettings")

    /**
     * Closes the port. It outlives the activity (the runtime is app-wide), so
     * closing it lets the bridge reconnect and the next activity (after a
     * theme change, for example) get its own port.
     */
    fun close() {
        port?.let {
            it.setDelegate(null)
            it.disconnect()
        }
        port = null
    }

    /** @return false when the clipper isn't connected or the message couldn't be sent */
    private fun post(action: String, fill: JSONObject.() -> Unit = {}): Boolean {
        val target = port ?: return false
        return try {
            target.postMessage(JSONObject().put("action", action).apply(fill))
            true
        } catch (error: JSONException) {
            Log.w(LOG_TAG, "Could not message the clipper ($action)", error)
            false
        } catch (error: RuntimeException) {
            Log.w(LOG_TAG, "Could not message the clipper ($action)", error)
            false
        }
    }

    /** Like Activity.runOnUiThread: runs now on the main thread, else posts. */
    private fun onMain(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) action() else main.post(action)
    }

    companion object {
        /** The native app name the extension connects to. */
        const val NATIVE_APP = "webclipper"
    }
}
