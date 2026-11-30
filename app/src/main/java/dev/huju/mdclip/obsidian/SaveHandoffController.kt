package dev.huju.mdclip.obsidian

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import androidx.core.net.toUri
import dev.huju.mdclip.R
import dev.huju.mdclip.browser.ClipContext
import dev.huju.mdclip.history.ClipHistoryEntry
import dev.huju.mdclip.history.ClipHistoryRepository
import dev.huju.mdclip.history.UnconfirmedClipNotice
import dev.huju.mdclip.settings.AppSettings
import dev.huju.mdclip.util.LOG_TAG

/**
 * Hands clips to Obsidian and follows up on them.
 *
 * - The clipper's `obsidian://new` save link is checked against the vaults the
 *   app can see (Obsidian silently saves nothing for an unknown vault), then
 *   opened in Obsidian with an x-success callback and recorded as sent.
 * - Duplicate deliveries of one save link are ignored.
 * - When Obsidian never confirms a recent clip and its note is missing from the
 *   vault, the user is offered to clip again.
 * - History's "Open note" opens the note in Obsidian.
 *
 * The page state that decides which history entry a save belongs to stays
 * with the activity, behind [Host].
 */
internal class SaveHandoffController(
    private val activity: Activity,
    private val history: ClipHistoryRepository,
    private val notePresence: NotePresenceTracker,
    private val host: Host,
) {
    interface Host {
        /** The clip view's context when a save link arrives without one. */
        fun activePopupContext(): ClipContext?

        /** The history entry and document a save belongs to; null if it is stale. */
        fun resolveHandoffContext(popupContext: ClipContext?): ClipContext?

        fun isCurrentClipContext(context: ClipContext?): Boolean

        /** Obsidian opened for [popupContext]'s save; tear down what showed it. */
        fun onSaveHandedOff(popupContext: ClipContext?, isCurrentContext: Boolean)

        /** Obsidian opened a note on top of the app. */
        fun onNoteOpened()

        /** Called after the activity resumed from a handoff for the current page. */
        fun onReturnedFromHandoff()

        fun currentHistoryEntryId(): String?

        fun setStatus(message: String, colorResource: Int)

        fun openClipperSettings()

        fun openHistoryPage(entry: ClipHistoryEntry)

        /** History changed or should be redrawn; render it if it is showing. */
        fun refreshHistory(force: Boolean)

        fun isDestroying(): Boolean
    }

    private val unconfirmedNotice = UnconfirmedClipNotice()
    private val handler = Handler(Looper.getMainLooper())
    private val unconfirmedCheck = Runnable { checkUnconfirmedClip() }

    private var handoffPending = false
    private var pendingHistoryEntryId: String? = null
    private var lastHandoffKey: String? = null

    /** Save link whose vault name is being checked or questioned in a dialog. */
    private var vaultCheckUrl: String? = null

    /** A new page or clip view: earlier save links no longer count as duplicates. */
    fun forgetLastHandoff() {
        lastHandoffKey = null
    }

    /** A new page was loaded: drop everything about the previous one's handoff. */
    fun reset() {
        lastHandoffKey = null
        handoffPending = false
        pendingHistoryEntryId = null
    }

    /** The clipper asked to open an `obsidian://` save link. */
    fun handleSaveLink(url: String, suppliedContext: ClipContext?) {
        activity.runOnUiThread {
            if (handoffPending || url == vaultCheckUrl) {
                Log.d(LOG_TAG, "Ignoring duplicate Obsidian handoff callback")
                return@runOnUiThread
            }
            val popupContext = suppliedContext ?: host.activePopupContext()
            val vault = ObsidianNoteTarget.parseSaveUri(url)?.vault
            if (vault == null || AppSettings.vaultFolderUri(activity) == null) {
                launch(url, popupContext)
                return@runOnUiThread
            }
            // Obsidian opens without saving anything when the named vault
            // doesn't exist, so catch a vault name that doesn't match.
            vaultCheckUrl = url
            notePresence.vaultNames { known ->
                if (host.isDestroying()) {
                    vaultCheckUrl = null
                    return@vaultNames
                }
                val alternatives = VaultNames.missingVaultAlternatives(vault, known)
                if (alternatives == null) {
                    vaultCheckUrl = null
                    launch(url, popupContext)
                } else {
                    Log.w(LOG_TAG, "Clip vault \"$vault\" not among $alternatives")
                    showVaultMissingDialog(vault, alternatives) { launch(url, popupContext) }
                }
            }
        }
    }

    /** Opens a history entry's note in Obsidian. */
    fun openNote(entry: ClipHistoryEntry) {
        val openUri = entry.openUri
        if (openUri.isNullOrBlank()) {
            return
        }
        if (openInObsidian(openUri)) {
            host.onNoteOpened()
            host.setStatus(activity.getString(R.string.status_note_opened), R.color.clipper_success)
        } else {
            reportObsidianMissing()
        }
    }

    /** Back from Obsidian: report how the handoff went, then look for unconfirmed clips. */
    fun onResume() {
        if (handoffPending) {
            handoffPending = false
            val entryId = pendingHistoryEntryId
            if (entryId != null && entryId == host.currentHistoryEntryId()) {
                host.onReturnedFromHandoff()
                val saved = history.entries().firstOrNull { it.id == entryId }?.isSaved == true
                host.setStatus(
                    activity.getString(if (saved) R.string.status_saved else R.string.status_sent),
                    R.color.clipper_success,
                )
            }
            pendingHistoryEntryId = null
        }
    }

    fun onPause() {
        handler.removeCallbacks(unconfirmedCheck)
    }

    /**
     * Offers to clip again when Obsidian never confirmed the last save. If the
     * callback may still be on its way, re-checks once the timeout elapses.
     */
    fun checkUnconfirmedClip() {
        handler.removeCallbacks(unconfirmedCheck)
        val now = System.currentTimeMillis()
        val entries = history.entries()
        val entry = unconfirmedNotice.takeUnconfirmed(entries, now)
        if (entry != null) {
            Log.w(LOG_TAG, "Obsidian never confirmed clip " + entry.id + " sent at " + entry.sentAt)
            notePresence.check(entry) { presence ->
                // Obsidian often never calls back, so only a note that is
                // absent from the vault is worth interrupting the user for.
                if (presence == NotePresence.MISSING) {
                    showUnconfirmedClipDialog(entry)
                } else {
                    Log.i(LOG_TAG, "Clip " + entry.id + " has no confirmation; note is " + presence)
                    host.refreshHistory(true)
                }
            }
            return
        }
        val newestSent = entries.firstOrNull { it.isSent } ?: return
        val wait = UnconfirmedClipNotice.millisUntilTimeout(newestSent, now)
        if (wait >= 0) {
            handler.postDelayed(unconfirmedCheck, wait + 100)
        }
    }

    /** Opens Obsidian with the save link and records the attempt in history. */
    private fun launch(url: String, popupContext: ClipContext?) {
        if (handoffPending) {
            Log.d(LOG_TAG, "Ignoring duplicate Obsidian handoff callback")
            return
        }
        val context = host.resolveHandoffContext(popupContext)
        if (context == null) {
            Log.w(LOG_TAG, "Ignoring stale or uncorrelated Obsidian handoff")
            return
        }
        val historyEntryId = context.historyEntryId
        val target = ObsidianNoteTarget.parseSaveUri(url)
        val handoffKey = (historyEntryId ?: "untracked-" + context.navigationGeneration) +
            "|" +
            (target?.handoffKey ?: Integer.toHexString(url.hashCode()))
        if (handoffKey == lastHandoffKey) {
            Log.d(LOG_TAG, "Ignoring duplicate Obsidian handoff callback")
            return
        }

        val trackSave = historyEntryId != null &&
            target != null &&
            target.handoffKey.toByteArray(Charsets.UTF_8).size <= ClipHistoryEntry.MAX_TARGET_UTF8_BYTES
        val launchUrl = if (trackSave) ClipCallbackContract.addSuccessCallback(url, historyEntryId) else url
        handoffPending = true
        pendingHistoryEntryId = historyEntryId
        lastHandoffKey = handoffKey
        if (!openInObsidian(launchUrl)) {
            handoffPending = false
            pendingHistoryEntryId = null
            lastHandoffKey = null
            if (host.isCurrentClipContext(context)) {
                reportObsidianMissing()
            }
            return
        }
        if (trackSave) {
            try {
                history.markSent(historyEntryId, target!!)
            } catch (error: RuntimeException) {
                Log.e(LOG_TAG, "Could not persist Obsidian handoff", error)
            }
        }
        val isCurrentContext = host.isCurrentClipContext(context)
        host.onSaveHandedOff(popupContext, isCurrentContext)
        if (isCurrentContext) {
            host.setStatus(activity.getString(R.string.status_sent), R.color.clipper_success)
        }
    }

    private fun showVaultMissingDialog(vault: String, existing: List<String?>, sendAnyway: Runnable) {
        if (activity.isFinishing || activity.isDestroyed) {
            vaultCheckUrl = null
            return
        }
        AlertDialog.Builder(activity)
            .setTitle(activity.getString(R.string.vault_missing_title, vault))
            .setMessage(activity.getString(R.string.vault_missing_message, vault, existing.joinToString(", ")))
            .setPositiveButton(R.string.vault_missing_open_settings) { _, _ -> host.openClipperSettings() }
            .setNeutralButton(R.string.vault_missing_send_anyway) { _, _ -> sendAnyway.run() }
            .setNegativeButton(android.R.string.cancel, null)
            .setOnDismissListener { vaultCheckUrl = null }
            .show()
        host.setStatus(activity.getString(R.string.status_vault_missing), R.color.clipper_error)
    }

    private fun showUnconfirmedClipDialog(entry: ClipHistoryEntry) {
        if (activity.isFinishing || activity.isDestroyed) {
            return
        }
        val label = entry.title ?: entry.resolvedUrl
        AlertDialog.Builder(activity)
            .setTitle(R.string.unconfirmed_title)
            .setMessage(activity.getString(R.string.unconfirmed_message, label))
            .setPositiveButton(R.string.unconfirmed_clip_again) { _, _ -> host.openHistoryPage(entry) }
            .setNegativeButton(R.string.unconfirmed_dismiss, null)
            .show()
        host.refreshHistory(false)
    }

    /** @return false when no Obsidian app could take the link */
    private fun openInObsidian(uri: String): Boolean = try {
        activity.startActivity(Intent(Intent.ACTION_VIEW, uri.toUri()).setPackage(OBSIDIAN_PACKAGE))
        true
    } catch (error: ActivityNotFoundException) {
        false
    } catch (error: SecurityException) {
        false
    }

    private fun reportObsidianMissing() {
        host.setStatus(activity.getString(R.string.status_obsidian_missing), R.color.clipper_error)
        Toast.makeText(activity, R.string.obsidian_not_installed, Toast.LENGTH_LONG).show()
    }

    private companion object {
        const val OBSIDIAN_PACKAGE = "md.obsidian"
    }
}
