package dev.huju.mdclip

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.util.Log
import dev.huju.mdclip.obsidian.ClipCallbackContract
import dev.huju.mdclip.obsidian.ObsidianNoteTarget

/** Receives Obsidian's x-success response without pulling the user out of Obsidian. */
class ClipSavedCallbackActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleCallback(intent)
        finish()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleCallback(intent)
        finish()
    }

    private fun handleCallback(intent: Intent?) {
        if (intent == null || intent.action != Intent.ACTION_VIEW) {
            return
        }
        val data = intent.data ?: return
        if (!ClipCallbackContract.SCHEME.equals(data.scheme, ignoreCase = true) ||
            !ClipCallbackContract.SAVED_HOST.equals(data.host, ignoreCase = true)
        ) {
            return
        }

        val pathSegments = data.pathSegments
        if (pathSegments.size != 1 || pathSegments[0].isBlank()) {
            return
        }
        val entryId = pathSegments[0]
        val actualTarget = ObsidianNoteTarget.parseOpenUri(data.getQueryParameter("url"))
        if (actualTarget == null) {
            Log.w(TAG, "Ignoring Obsidian callback without a safe note target")
            return
        }

        val changed = try {
            appContainer.history.markSaved(entryId, actualTarget)
        } catch (error: RuntimeException) {
            Log.e(TAG, "Could not persist Obsidian save callback", error)
            return
        }
        Log.d(
            TAG,
            if (changed) {
                "Confirmed saved Obsidian note in clip history"
            } else {
                "Ignored stale or duplicate Obsidian save callback"
            },
        )
    }

    private companion object {
        const val TAG = "MarkdownClipper"
    }
}
