package dev.huju.mdclip.obsidian

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import dev.huju.mdclip.history.ClipHistoryEntry
import dev.huju.mdclip.history.ClipHistoryRepository
import dev.huju.mdclip.settings.AppSettings
import java.util.concurrent.Executor
import java.util.function.Consumer

/**
 * Checks history entries against the vault. A sent clip whose note shows up
 * is recorded as saved for good; whether the note still exists is kept in
 * memory only, because the vault can change at any time.
 */
internal class NotePresenceTracker(
    context: Context,
    private val repository: ClipHistoryRepository,
    private val executor: Executor,
) {
    private val context: Context = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var cache: Map<String, NotePresence> = HashMap()

    /** Main thread only. */
    fun presence(entryId: String?): NotePresence = cache[entryId] ?: NotePresence.UNKNOWN

    /** Rechecks every sent entry; calls onChanged on the main thread if anything changed. */
    fun refresh(entries: List<ClipHistoryEntry>, onChanged: Runnable) {
        val folder = AppSettings.vaultFolderUri(context)
        val sent = entries.filter { it.isSent }
        executor.execute {
            val files = vaultFiles(folder)
            val now = System.currentTimeMillis()
            val checks = sent.associateWith { NotePresenceResolver.check(it, files, now) }
            main.post {
                val next = HashMap<String, NotePresence>()
                var recorded = false
                for ((entry, check) in checks) {
                    recorded = record(entry, check) or recorded
                    if (check.presence != NotePresence.UNKNOWN) {
                        next[entry.id] = check.presence
                    }
                }
                val changed = recorded || next != cache
                cache = next
                if (changed) {
                    onChanged.run()
                }
            }
        }
    }

    /** Checks one entry now and reports the result on the main thread. */
    fun check(entry: ClipHistoryEntry, callback: Consumer<NotePresence>) {
        val folder = AppSettings.vaultFolderUri(context)
        executor.execute {
            val result = NotePresenceResolver.check(entry, vaultFiles(folder), System.currentTimeMillis())
            main.post {
                record(entry, result)
                callback.accept(result.presence)
            }
        }
    }

    /**
     * Lists the vaults in the granted vault folder and reports them on the
     * main thread; null when there is no folder or no vault was found.
     */
    fun vaultNames(callback: Consumer<List<String>?>) {
        val folder = AppSettings.vaultFolderUri(context)
        executor.execute {
            val names = vaultFiles(folder).vaultNames()
            main.post { callback.accept(names) }
        }
    }

    private fun vaultFiles(folder: String?) = SafVaultFiles(context.contentResolver, folder)

    /** Persists a vault-confirmed save. @return true if history changed. */
    private fun record(entry: ClipHistoryEntry, result: NotePresenceResolver.EntryCheck): Boolean {
        val actual = result.actualTarget ?: return false
        return try {
            repository.markSaved(entry.id, actual, result.savedAtMillis).also { changed ->
                if (changed) {
                    Log.d(TAG, "Found clipped note in the vault: " + actual.noteLabel)
                }
            }
        } catch (error: RuntimeException) {
            Log.e(TAG, "Could not record the saved note", error)
            false
        }
    }

    private companion object {
        const val TAG = "MarkdownClipper"
    }
}
