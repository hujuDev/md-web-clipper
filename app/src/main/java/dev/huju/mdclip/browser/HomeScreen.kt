package dev.huju.mdclip.browser

import android.content.Context
import android.net.Uri
import android.text.format.DateUtils
import dev.huju.mdclip.R
import dev.huju.mdclip.history.ClipHistoryRepository
import dev.huju.mdclip.history.FaviconStore
import dev.huju.mdclip.history.HistoryCardModel
import dev.huju.mdclip.history.HistoryPanel
import dev.huju.mdclip.obsidian.NotePresenceTracker
import java.util.Locale

/**
 * Builds the app's home page (see [HomePage]) from the current theme colors
 * and the most recent history rows, as a `data:` URL for the page session.
 */
internal class HomeScreen(
    private val context: Context,
    private val history: ClipHistoryRepository,
    private val notePresence: NotePresenceTracker,
    private val favicons: FaviconStore,
) {
    fun dataUrl(): String {
        val theme = HomePage.Theme(
            hexColor(R.color.clipper_background),
            hexColor(R.color.clipper_surface_muted),
            hexColor(R.color.clipper_text),
            hexColor(R.color.clipper_text_muted),
            hexColor(R.color.clipper_border),
            hexColor(R.color.clipper_primary),
            hexColor(R.color.clipper_on_primary),
        )
        return "data:text/html;charset=utf-8," + Uri.encode(HomePage.html(theme, recentItems()))
    }

    private fun recentItems(): List<HomePage.Item> {
        val now = System.currentTimeMillis()
        return HistoryCardModel.rows(history.entries()).take(RECENT_ROWS).map { row ->
            val entry = row.entry
            val presence = notePresence.presence(entry.id)
            val status = HistoryPanel.status(entry, presence)
            val host = HistoryCardModel.host(HistoryCardModel.displayUrl(entry))
            val title = entry.title?.takeIf { it.isNotBlank() } ?: host
            val time = HistoryCardModel.activityTime(entry)
            HomePage.Item(
                entry.id,
                title,
                host,
                HistoryCardModel.initial(host),
                context.getString(status[0]),
                hexColor(status[1]),
                DateUtils.getRelativeTimeSpanString(
                    time,
                    now,
                    DateUtils.MINUTE_IN_MILLIS,
                    DateUtils.FORMAT_ABBREV_RELATIVE,
                ).toString(),
                presence.canOpenNote() && !entry.openUri.isNullOrBlank(),
            ).apply { iconDataUri = favicons.dataUri(host) }
        }
    }

    private fun hexColor(colorResource: Int): String =
        String.format(Locale.ROOT, "#%06X", 0xFFFFFF and context.getColor(colorResource))

    private companion object {
        const val RECENT_ROWS = 10
    }
}
