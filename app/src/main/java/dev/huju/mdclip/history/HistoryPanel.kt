package dev.huju.mdclip.history

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.format.DateFormat
import android.text.format.DateUtils
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityEvent
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.huju.mdclip.R
import dev.huju.mdclip.obsidian.NotePresence
import dev.huju.mdclip.ui.Ui
import java.time.ZoneId
import java.util.Date
import java.util.function.Function
import kotlin.math.max

/** Native history surface layered above the live Gecko page. */
@SuppressLint("ViewConstructor") // This programmatic-only view requires a listener.
internal class HistoryPanel(context: Context, private val listener: Listener) : LinearLayout(context) {
    interface Listener {
        fun onClose()

        fun onClearRequested()

        fun onOpenPage(entry: ClipHistoryEntry)

        fun onOpenNote(entry: ClipHistoryEntry)

        /** The row's entry plus the repeats folded into it. */
        fun onDeleteRequested(entries: List<ClipHistoryEntry>)
    }

    private var presenceLookup: Function<String, NotePresence> = Function { NotePresence.UNKNOWN }
    private var faviconLookup: Function<String, Bitmap?> = Function { null }
    private val list: LinearLayout
    private val backButton: ImageButton
    private val clearButton: Button

    init {
        orientation = VERTICAL
        setBackgroundColor(context.getColor(R.color.clipper_background))
        elevation = dp(16).toFloat()

        val header = Ui.header(context, R.string.history_title) { listener.onClose() }
        backButton = header.back
        clearButton = Ui.textButton(context, R.string.action_clear)
        val trash = context.getDrawable(R.drawable.ic_delete)?.mutate()?.apply {
            setTint(context.getColor(R.color.clipper_primary))
            setBounds(0, 0, dp(18), dp(18))
        }
        clearButton.setCompoundDrawablesRelative(trash, null, null, null)
        clearButton.compoundDrawablePadding = dp(6)
        clearButton.setOnClickListener { listener.onClearRequested() }
        header.addAction(clearButton)
        addView(header.view, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val scroll = ScrollView(context).apply {
            isFillViewport = true
            clipToPadding = false
        }
        list = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(0, 0, 0, dp(24))
        }
        scroll.addView(
            list,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        addView(scroll, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
    }

    fun setFaviconLookup(lookup: Function<String, Bitmap?>) {
        faviconLookup = lookup
    }

    fun setPresenceLookup(lookup: Function<String, NotePresence>) {
        presenceLookup = lookup
    }

    fun render(entries: List<ClipHistoryEntry>?) {
        list.removeAllViews()
        val empty = entries.isNullOrEmpty()
        clearButton.visibility = if (empty) GONE else VISIBLE
        if (empty) {
            list.addView(createEmptyState())
            return
        }
        val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        var currentGroup = Long.MIN_VALUE
        var previousRow: View? = null
        for (row in HistoryCardModel.rows(entries!!)) {
            val time = HistoryCardModel.activityTime(row.entry)
            val days = HistoryCardModel.daysAgo(time, now, zone)
            val group = max(0, days)
            if (group != currentGroup) {
                currentGroup = group
                list.addView(Ui.sectionLabel(context, dayLabel(context, time, days)))
                previousRow = null
            }
            if (previousRow != null) {
                list.addView(Ui.divider(context, 72))
            }
            previousRow = createRow(row)
            list.addView(previousRow)
        }
        val hint = Ui.text(context, context.getString(R.string.history_delete_hint), 13f, R.color.clipper_text_muted)
        hint.gravity = Gravity.CENTER
        hint.setPadding(dp(20), dp(20), dp(20), 0)
        list.addView(hint)
    }

    fun focusForAccessibility() {
        backButton.requestFocus()
        backButton.sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_FOCUSED)
    }

    private fun createRow(row: HistoryCardModel.Row): View {
        val entry = row.entry
        val presence = presenceLookup.apply(entry.id)
        val noteOpenUri = if (presence.canOpenNote()) entry.openUri else null
        val host = HistoryCardModel.host(HistoryCardModel.displayUrl(entry))
        val title = displayTitle(entry, host)

        val item = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(72)
            setPadding(dp(20), dp(10), dp(8), dp(10))
            setBackgroundResource(R.drawable.bg_row)
            setOnClickListener { listener.onOpenPage(entry) }
            setOnLongClickListener {
                listener.onDeleteRequested(row.entries)
                true
            }
        }

        val favicon = faviconLookup.apply(host)
        val badge: View = if (favicon != null) {
            ImageView(context).apply {
                setImageBitmap(favicon)
                scaleType = ImageView.ScaleType.FIT_CENTER
                setPadding(dp(7), dp(7), dp(7), dp(7))
            }
        } else {
            Ui.text(context, HistoryCardModel.initial(host), 15f, R.color.clipper_primary).apply {
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
            }
        }
        badge.setBackgroundResource(R.drawable.bg_favicon)
        badge.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        item.addView(badge, LayoutParams(dp(36), dp(36)))

        val text = LinearLayout(context).apply { orientation = VERTICAL }
        val textParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        textParams.marginStart = dp(16)
        item.addView(text, textParams)

        text.addView(
            Ui.text(context, title, 15f, R.color.clipper_text).apply {
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            },
        )

        val status = status(entry, presence)
        val time = DateFormat.getTimeFormat(context).format(Date(HistoryCardModel.activityTime(entry)))
        val meta = SpannableStringBuilder()
        meta.append("● ")
        meta.setSpan(ForegroundColorSpan(context.getColor(status[1])), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        meta.append(context.getString(status[0])).append(" · ").append(time)

        if (host.isNotBlank() && host != title) {
            val hostView = Ui.text(context, host, 13f, R.color.clipper_text_muted).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            val hostParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            hostParams.topMargin = dp(1)
            text.addView(hostView, hostParams)
        }

        val metaLine = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        val metaLineParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        metaLineParams.topMargin = dp(2)
        text.addView(metaLine, metaLineParams)

        val metaView = Ui.text(context, meta, 13f, R.color.clipper_text_muted).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        metaLine.addView(metaView, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        if (!noteOpenUri.isNullOrBlank()) {
            metaLine.addView(createNoteButton(entry), noteButtonParams())
        }

        item.contentDescription = "$title, ${context.getString(status[0])}, $time, $host"
        return item
    }

    /** A small outlined "Open note" chip at the end of the status line. */
    private fun createNoteButton(entry: ClipHistoryEntry): Button =
        Ui.textButton(context, R.string.history_open_note).apply {
            textSize = 12f
            setBackgroundResource(R.drawable.bg_tool_chip)
            setPadding(dp(8), 0, dp(10), 0)
            compoundDrawablePadding = dp(4)
            val icon = context.getDrawable(R.drawable.ic_note)?.mutate()?.apply { setBounds(0, 0, dp(14), dp(14)) }
            setCompoundDrawablesRelative(icon, null, null, null)
            contentDescription = context.getString(R.string.history_open_note_description)
            tooltipText = contentDescription
            setOnClickListener { listener.onOpenNote(entry) }
        }

    private fun noteButtonParams(): LayoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(24)).apply {
        marginStart = dp(8)
        marginEnd = dp(12)
    }

    private fun createEmptyState(): LinearLayout {
        val empty = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(32), dp(64), dp(32), dp(28))
        }
        empty.addView(
            Ui.text(context, context.getString(R.string.history_empty_title), 18f, R.color.clipper_text).apply {
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                gravity = Gravity.CENTER
            },
        )
        val message = Ui.text(
            context,
            context.getString(R.string.history_empty_message),
            14f,
            R.color.clipper_text_muted,
        )
        message.gravity = Gravity.CENTER
        val messageParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        messageParams.topMargin = dp(8)
        empty.addView(message, messageParams)
        return empty
    }

    private fun dp(value: Int): Int = Ui.dp(context, value.toFloat())

    companion object {
        /** "Today", "Yesterday", or the weekday and date. */
        @JvmStatic
        fun dayLabel(context: Context, time: Long, daysAgo: Long): String = when {
            daysAgo <= 0 -> context.getString(R.string.history_today)
            daysAgo == 1L -> context.getString(R.string.history_yesterday)
            else -> DateUtils.formatDateTime(
                context,
                time,
                DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_ALL,
            )
        }

        /** Status word and colour resources for a row, preferring a missing-note explanation. */
        @JvmStatic
        fun status(entry: ClipHistoryEntry, presence: NotePresence?): IntArray {
            val now = System.currentTimeMillis()
            when (HistoryCardModel.missingNote(entry, presence)) {
                HistoryCardModel.MissingNote.REMOVED ->
                    return intArrayOf(R.string.history_row_removed, R.color.clipper_error)
                HistoryCardModel.MissingNote.NEVER_ARRIVED ->
                    if (HistoryCardModel.chip(entry, presence, now) == HistoryCardModel.Chip.NOT_CONFIRMED) {
                        return intArrayOf(R.string.history_row_never_arrived, R.color.clipper_error)
                    }
                HistoryCardModel.MissingNote.NONE -> Unit
            }
            return when (HistoryCardModel.chip(entry, presence, now)) {
                HistoryCardModel.Chip.SAVED -> intArrayOf(R.string.history_row_saved, R.color.clipper_success)
                HistoryCardModel.Chip.NOT_CONFIRMED -> intArrayOf(
                    R.string.history_row_unconfirmed,
                    R.color.clipper_error,
                )
                HistoryCardModel.Chip.SENT -> intArrayOf(R.string.history_row_sent, R.color.clipper_sent)
                HistoryCardModel.Chip.SHARED -> intArrayOf(R.string.history_row_shared, R.color.clipper_shared)
                HistoryCardModel.Chip.OPENED -> intArrayOf(R.string.history_row_opened, R.color.clipper_text_muted)
            }
        }

        private fun displayTitle(entry: ClipHistoryEntry, host: String?): String? = when {
            !entry.title.isNullOrBlank() -> entry.title
            !host.isNullOrBlank() -> host
            else -> HistoryCardModel.displayUrl(entry)
        }
    }
}
