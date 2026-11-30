package dev.huju.mdclip

import android.content.Context
import java.util.UUID

/** Android persistence wiring for the otherwise platform-independent history. */
internal object ClipHistoryRepositories {
    private const val PREFERENCES = "clip_history"
    private const val ENTRIES_KEY = "entries_v2"

    @Volatile
    private var instance: ClipHistoryRepository? = null

    @JvmStatic
    fun create(context: Context): ClipHistoryRepository = instance ?: synchronized(this) {
        instance ?: createRepository(context.applicationContext).also { instance = it }
    }

    private fun createRepository(context: Context): ClipHistoryRepository {
        val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        val storage = object : ClipHistoryRepository.Storage {
            override fun load(): String? = preferences.getString(ENTRIES_KEY, null)

            override fun save(payload: String) {
                preferences.edit().putString(ENTRIES_KEY, payload).apply()
            }
        }
        return ClipHistoryRepository(
            storage,
            { System.currentTimeMillis() },
            { UUID.randomUUID().toString() },
            ClipHistoryRepository.MAX_ENTRIES,
        )
    }
}
