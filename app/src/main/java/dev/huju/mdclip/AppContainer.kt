package dev.huju.mdclip

import android.content.Context
import androidx.core.content.edit
import dev.huju.mdclip.history.ClipHistoryRepository
import dev.huju.mdclip.history.FaviconStore
import dev.huju.mdclip.obsidian.NotePresenceTracker
import dev.huju.mdclip.util.SerialExecutor
import java.util.UUID
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * App-wide objects, created once per process on first use and shared by every
 * activity (an activity is recreated on theme changes and rotation).
 */
internal class AppContainer(context: Context) {
    private val app: Context = context.applicationContext

    /**
     * Background work for all components: vault checks, site icons, settings
     * file and download I/O. A few threads, so a slow icon download can't hold
     * up a vault check; idle threads exit.
     */
    val background: ExecutorService = ThreadPoolExecutor(
        BACKGROUND_THREADS,
        BACKGROUND_THREADS,
        IDLE_SECONDS,
        TimeUnit.SECONDS,
        LinkedBlockingQueue(),
        NamedThreadFactory("mdclip-io"),
    ).apply { allowCoreThreadTimeOut(true) }

    /** Clip history, persisted in SharedPreferences. */
    val history: ClipHistoryRepository by lazy { createHistory() }

    val notePresence: NotePresenceTracker by lazy { NotePresenceTracker(app, history, serialLane()) }

    val favicons: FaviconStore by lazy { FaviconStore(app, serialLane()) }

    /**
     * A lane on the shared threads that runs its tasks one at a time, in
     * order, for components whose work must not overlap or reorder.
     */
    fun serialLane(): Executor = SerialExecutor(background)

    private fun createHistory(): ClipHistoryRepository {
        val preferences = app.getSharedPreferences(HISTORY_PREFERENCES, Context.MODE_PRIVATE)
        val storage = object : ClipHistoryRepository.Storage {
            override fun load(): String? = preferences.getString(HISTORY_KEY, null)

            override fun save(payload: String) {
                preferences.edit { putString(HISTORY_KEY, payload) }
            }
        }
        return ClipHistoryRepository(
            storage,
            { System.currentTimeMillis() },
            { UUID.randomUUID().toString() },
            ClipHistoryRepository.MAX_ENTRIES,
        )
    }

    private class NamedThreadFactory(private val prefix: String) : ThreadFactory {
        private val count = AtomicInteger()

        override fun newThread(runnable: Runnable): Thread = Thread(runnable, "$prefix-${count.incrementAndGet()}")
    }

    private companion object {
        const val BACKGROUND_THREADS = 3
        const val IDLE_SECONDS = 30L
        const val HISTORY_PREFERENCES = "clip_history"
        const val HISTORY_KEY = "entries_v2"
    }
}

/** The process's [AppContainer]. */
internal val Context.appContainer: AppContainer
    get() = (applicationContext as ClipperApplication).container
