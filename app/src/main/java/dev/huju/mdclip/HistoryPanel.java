package dev.huju.mdclip;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.format.DateFormat;
import android.text.format.DateUtils;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityEvent;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.time.ZoneId;
import java.util.Date;
import java.util.List;
import java.util.function.Function;

/** Native history surface layered above the live Gecko page. */
@SuppressLint("ViewConstructor") // This programmatic-only view requires a listener.
final class HistoryPanel extends LinearLayout {
    interface Listener {
        void onClose();

        void onClearRequested();

        void onOpenPage(ClipHistoryEntry entry);

        void onOpenNote(ClipHistoryEntry entry);

        /** The row's entry plus the repeats folded into it. */
        void onDeleteRequested(List<ClipHistoryEntry> entries);
    }

    private final Listener listener;
    private Function<String, NotePresence> presenceLookup = id -> NotePresence.UNKNOWN;
    private Function<String, android.graphics.Bitmap> faviconLookup = host -> null;
    private final LinearLayout list;
    private final ImageButton backButton;
    private final Button clearButton;

    HistoryPanel(Context context, Listener listener) {
        super(context);
        this.listener = listener;
        setOrientation(VERTICAL);
        setBackgroundColor(context.getColor(R.color.clipper_background));
        setElevation(dp(16));

        Ui.Header header = Ui.header(context, R.string.history_title, view -> listener.onClose());
        backButton = header.back;
        clearButton = Ui.textButton(context, R.string.action_clear);
        android.graphics.drawable.Drawable trash = context.getDrawable(R.drawable.ic_delete);
        if (trash != null) {
            trash = trash.mutate();
            trash.setTint(context.getColor(R.color.clipper_primary));
            trash.setBounds(0, 0, Ui.dp(context, 18), Ui.dp(context, 18));
        }
        clearButton.setCompoundDrawablesRelative(trash, null, null, null);
        clearButton.setCompoundDrawablePadding(Ui.dp(context, 6));
        clearButton.setOnClickListener(view -> listener.onClearRequested());
        header.addAction(clearButton);
        addView(header.view, new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        ));

        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        list = new LinearLayout(context);
        list.setOrientation(VERTICAL);
        list.setPadding(0, 0, 0, dp(24));
        scroll.addView(list, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        ));
        addView(scroll, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
    }

    void setFaviconLookup(Function<String, android.graphics.Bitmap> lookup) {
        faviconLookup = lookup;
    }

    void setPresenceLookup(Function<String, NotePresence> lookup) {
        presenceLookup = lookup;
    }

    void render(List<ClipHistoryEntry> entries) {
        list.removeAllViews();
        boolean empty = entries == null || entries.isEmpty();
        clearButton.setVisibility(empty ? GONE : VISIBLE);
        if (empty) {
            list.addView(createEmptyState());
            return;
        }
        long now = System.currentTimeMillis();
        ZoneId zone = ZoneId.systemDefault();
        long currentGroup = Long.MIN_VALUE;
        View previousRow = null;
        for (HistoryCardModel.Row row : HistoryCardModel.rows(entries)) {
            long time = HistoryCardModel.activityTime(row.entry);
            long days = HistoryCardModel.daysAgo(time, now, zone);
            long group = Math.max(0, days);
            if (group != currentGroup) {
                currentGroup = group;
                list.addView(Ui.sectionLabel(getContext(), dayLabel(getContext(), time, days)));
                previousRow = null;
            }
            if (previousRow != null) {
                list.addView(Ui.divider(getContext(), 72));
            }
            previousRow = createRow(row);
            list.addView(previousRow);
        }
        TextView hint = Ui.text(
                getContext(),
                getContext().getString(R.string.history_delete_hint),
                13,
                R.color.clipper_text_muted
        );
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(dp(20), dp(20), dp(20), 0);
        list.addView(hint);
    }

    void focusForAccessibility() {
        backButton.requestFocus();
        backButton.sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_FOCUSED);
    }

    /** "Today", "Yesterday", or the weekday and date. */
    static String dayLabel(Context context, long time, long daysAgo) {
        if (daysAgo <= 0) {
            return context.getString(R.string.history_today);
        }
        if (daysAgo == 1) {
            return context.getString(R.string.history_yesterday);
        }
        return DateUtils.formatDateTime(
                context,
                time,
                DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_SHOW_WEEKDAY
                        | DateUtils.FORMAT_ABBREV_ALL
        );
    }

    /** Status word and colour for a row, preferring a missing-note explanation. */
    static int[] status(ClipHistoryEntry entry, NotePresence presence) {
        switch (HistoryCardModel.missingNote(entry, presence)) {
            case REMOVED:
                return new int[] {R.string.history_row_removed, R.color.clipper_error};
            case NEVER_ARRIVED:
                if (HistoryCardModel.chip(entry, presence, System.currentTimeMillis())
                        == HistoryCardModel.Chip.NOT_CONFIRMED) {
                    return new int[] {R.string.history_row_never_arrived, R.color.clipper_error};
                }
                break;
            default:
                break;
        }
        switch (HistoryCardModel.chip(entry, presence, System.currentTimeMillis())) {
            case SAVED:
                return new int[] {R.string.history_row_saved, R.color.clipper_success};
            case NOT_CONFIRMED:
                return new int[] {R.string.history_row_unconfirmed, R.color.clipper_error};
            case SENT:
                return new int[] {R.string.history_row_sent, R.color.clipper_sent};
            case SHARED:
                return new int[] {R.string.history_row_shared, R.color.clipper_shared};
            default:
                return new int[] {R.string.history_row_opened, R.color.clipper_text_muted};
        }
    }

    private View createRow(HistoryCardModel.Row row) {
        ClipHistoryEntry entry = row.entry;
        NotePresence presence = presenceLookup.apply(entry.id());
        String noteOpenUri = presence.canOpenNote() ? entry.openUri() : null;
        String host = HistoryCardModel.host(HistoryCardModel.displayUrl(entry));

        LinearLayout item = new LinearLayout(getContext());
        item.setGravity(Gravity.CENTER_VERTICAL);
        item.setMinimumHeight(dp(72));
        item.setPadding(dp(20), dp(10), dp(8), dp(10));
        item.setBackgroundResource(R.drawable.bg_row);
        item.setOnClickListener(view -> listener.onOpenPage(entry));
        item.setOnLongClickListener(view -> {
            listener.onDeleteRequested(row.entries);
            return true;
        });

        android.graphics.Bitmap favicon = faviconLookup.apply(host);
        View badge;
        if (favicon != null) {
            android.widget.ImageView icon = new android.widget.ImageView(getContext());
            icon.setImageBitmap(favicon);
            icon.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
            icon.setPadding(dp(7), dp(7), dp(7), dp(7));
            badge = icon;
        } else {
            TextView letter = Ui.text(getContext(), HistoryCardModel.initial(host), 15,
                    R.color.clipper_primary);
            letter.setTypeface(Typeface.DEFAULT_BOLD);
            letter.setGravity(Gravity.CENTER);
            badge = letter;
        }
        badge.setBackgroundResource(R.drawable.bg_favicon);
        badge.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        item.addView(badge, new LayoutParams(dp(36), dp(36)));

        LinearLayout text = new LinearLayout(getContext());
        text.setOrientation(VERTICAL);
        LayoutParams textParams = new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        textParams.setMarginStart(dp(16));
        item.addView(text, textParams);

        TextView title = Ui.text(getContext(), displayTitle(entry, host), 15, R.color.clipper_text);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);
        text.addView(title);

        int[] status = status(entry, presence);
        String time = DateFormat.getTimeFormat(getContext())
                .format(new Date(HistoryCardModel.activityTime(entry)));
        SpannableStringBuilder meta = new SpannableStringBuilder();
        meta.append("\u25CF ");
        meta.setSpan(
                new ForegroundColorSpan(getContext().getColor(status[1])),
                0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        );
        meta.append(getContext().getString(status[0]))
                .append(" \u00B7 ")
                .append(time);

        if (host != null && !host.isBlank() && !host.equals(displayTitle(entry, host))) {
            TextView hostView = Ui.text(getContext(), host, 13, R.color.clipper_text_muted);
            hostView.setMaxLines(1);
            hostView.setEllipsize(TextUtils.TruncateAt.END);
            LayoutParams hostParams = new LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            hostParams.topMargin = dp(1);
            text.addView(hostView, hostParams);
        }

        LinearLayout metaLine = new LinearLayout(getContext());
        metaLine.setGravity(Gravity.CENTER_VERTICAL);
        LayoutParams metaLineParams = new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        metaLineParams.topMargin = dp(2);
        text.addView(metaLine, metaLineParams);

        TextView metaView = Ui.text(getContext(), meta, 13, R.color.clipper_text_muted);
        metaView.setMaxLines(1);
        metaView.setEllipsize(TextUtils.TruncateAt.END);
        metaLine.addView(metaView, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        if (noteOpenUri != null && !noteOpenUri.isBlank()) {
            metaLine.addView(createNoteButton(entry), noteButtonParams());
        }

        item.setContentDescription(displayTitle(entry, host) + ", "
                + getContext().getString(status[0]) + ", " + time + ", " + host);
        return item;
    }

    /** A small outlined "Open note" chip at the end of the status line. */
    private Button createNoteButton(ClipHistoryEntry entry) {
        Button note = Ui.textButton(getContext(), R.string.history_open_note);
        note.setTextSize(12);
        note.setBackgroundResource(R.drawable.bg_tool_chip);
        note.setPadding(dp(8), 0, dp(10), 0);
        note.setCompoundDrawablePadding(dp(4));
        android.graphics.drawable.Drawable icon = getContext().getDrawable(R.drawable.ic_note);
        if (icon != null) {
            icon = icon.mutate();
            icon.setBounds(0, 0, dp(14), dp(14));
        }
        note.setCompoundDrawablesRelative(icon, null, null, null);
        note.setContentDescription(getContext().getString(R.string.history_open_note_description));
        note.setTooltipText(note.getContentDescription());
        note.setOnClickListener(view -> listener.onOpenNote(entry));
        return note;
    }

    private LayoutParams noteButtonParams() {
        LayoutParams params = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(24));
        params.setMarginStart(dp(8));
        params.setMarginEnd(dp(12));
        return params;
    }

    private LinearLayout createEmptyState() {
        LinearLayout empty = new LinearLayout(getContext());
        empty.setOrientation(VERTICAL);
        empty.setGravity(Gravity.CENTER_HORIZONTAL);
        empty.setPadding(dp(32), dp(64), dp(32), dp(28));

        TextView title = Ui.text(getContext(),
                getContext().getString(R.string.history_empty_title), 18, R.color.clipper_text);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setGravity(Gravity.CENTER);
        empty.addView(title);

        TextView message = Ui.text(getContext(),
                getContext().getString(R.string.history_empty_message), 14,
                R.color.clipper_text_muted);
        message.setGravity(Gravity.CENTER);
        LayoutParams messageParams = new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        );
        messageParams.topMargin = dp(8);
        empty.addView(message, messageParams);
        return empty;
    }

    private static String displayTitle(ClipHistoryEntry entry, String host) {
        if (entry.title() != null && !entry.title().isBlank()) {
            return entry.title();
        }
        return host != null && !host.isBlank() ? host : HistoryCardModel.displayUrl(entry);
    }

    private int dp(int value) {
        return Ui.dp(getContext(), value);
    }
}
