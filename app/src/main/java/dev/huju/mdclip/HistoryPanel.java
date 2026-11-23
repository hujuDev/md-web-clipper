package dev.huju.mdclip;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Typeface;
import android.net.Uri;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityEvent;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.text.DateFormat;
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

        void onDeleteRequested(ClipHistoryEntry entry);
    }

    private final Listener listener;
    private Function<String, NotePresence> presenceLookup = id -> NotePresence.UNKNOWN;
    private final LinearLayout list;
    private final Button closeButton;

    HistoryPanel(Context context, Listener listener) {
        super(context);
        this.listener = listener;
        setOrientation(VERTICAL);
        setBackgroundColor(context.getColor(R.color.clipper_background));
        setElevation(dp(16));

        LinearLayout header = new LinearLayout(context);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(16), dp(7), dp(10), dp(7));
        header.setBackgroundColor(context.getColor(R.color.clipper_surface_muted));

        TextView title = new TextView(context);
        title.setText(R.string.history_title);
        title.setTextColor(context.getColor(R.color.clipper_text));
        title.setTextSize(19);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        header.addView(
                title,
                new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1)
        );

        Button clear = secondaryButton(context, context.getString(R.string.action_clear));
        clear.setOnClickListener(view -> listener.onClearRequested());
        header.addView(clear, new LayoutParams(dp(68), dp(48)));

        closeButton = secondaryButton(context, context.getString(R.string.action_close));
        closeButton.setOnClickListener(view -> listener.onClose());
        LayoutParams closeParams = new LayoutParams(dp(72), dp(48));
        closeParams.setMarginStart(dp(7));
        header.addView(closeButton, closeParams);

        addView(
                header,
                new LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                )
        );

        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        list = new LinearLayout(context);
        list.setOrientation(VERTICAL);
        list.setPadding(dp(14), dp(14), dp(14), dp(24));
        scroll.addView(
                list,
                new ScrollView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                )
        );
        addView(
                scroll,
                new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1)
        );
    }

    void setPresenceLookup(Function<String, NotePresence> lookup) {
        presenceLookup = lookup;
    }

    void render(List<ClipHistoryEntry> entries) {
        list.removeAllViews();
        if (entries == null || entries.isEmpty()) {
            list.addView(createEmptyState());
            return;
        }
        for (ClipHistoryEntry entry : HistoryCardModel.newestFirst(entries)) {
            list.addView(createEntryCard(entry), cardLayoutParams());
        }
    }

    void focusForAccessibility() {
        closeButton.requestFocus();
        closeButton.sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_FOCUSED);
    }

    private LinearLayout createEmptyState() {
        LinearLayout empty = new LinearLayout(getContext());
        empty.setOrientation(VERTICAL);
        empty.setGravity(Gravity.CENTER_HORIZONTAL);
        empty.setPadding(dp(24), dp(28), dp(24), dp(28));
        empty.setBackgroundResource(R.drawable.bg_state_card);

        TextView title = new TextView(getContext());
        title.setText(R.string.history_empty_title);
        title.setTextColor(getContext().getColor(R.color.clipper_text));
        title.setTextSize(19);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        empty.addView(title);

        TextView message = new TextView(getContext());
        message.setText(R.string.history_empty_message);
        message.setTextColor(getContext().getColor(R.color.clipper_text_muted));
        message.setTextSize(14);
        message.setGravity(Gravity.CENTER);
        LayoutParams messageParams = new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        );
        messageParams.topMargin = dp(8);
        empty.addView(message, messageParams);
        return empty;
    }

    private LinearLayout createEntryCard(ClipHistoryEntry entry) {
        NotePresence presence = presenceLookup.apply(entry.id());
        String noteOpenUri = presence.canOpenNote() ? entry.openUri() : null;
        LinearLayout card = new LinearLayout(getContext());
        card.setOrientation(VERTICAL);
        card.setPadding(dp(15), dp(14), dp(15), dp(14));
        card.setBackgroundResource(R.drawable.bg_history_card);

        LinearLayout meta = new LinearLayout(getContext());
        meta.setGravity(Gravity.CENTER_VERTICAL);
        TextView status = statusChip(entry, presence);
        meta.addView(
                status,
                new LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                )
        );

        TextView time = new TextView(getContext());
        time.setText(formatTime(HistoryCardModel.activityTime(entry)));
        time.setTextColor(getContext().getColor(R.color.clipper_text_muted));
        time.setTextSize(12);
        time.setGravity(Gravity.END);
        LayoutParams timeParams = new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        timeParams.setMarginStart(dp(8));
        meta.addView(time, timeParams);

        ImageButton delete = new ImageButton(getContext());
        delete.setImageResource(R.drawable.ic_delete);
        delete.setBackgroundResource(R.drawable.bg_toolbar_button);
        delete.setContentDescription(getContext().getString(R.string.action_delete));
        delete.setTooltipText(getContext().getString(R.string.action_delete));
        delete.setPadding(dp(10), dp(10), dp(10), dp(10));
        delete.setOnClickListener(view -> listener.onDeleteRequested(entry));
        LayoutParams deleteParams = new LayoutParams(dp(42), dp(42));
        deleteParams.setMarginStart(dp(4));
        meta.addView(delete, deleteParams);
        card.addView(meta);

        TextView title = new TextView(getContext());
        title.setText(displayTitle(entry));
        title.setTextColor(getContext().getColor(R.color.clipper_text));
        title.setTextSize(17);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        LayoutParams titleParams = new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        );
        titleParams.topMargin = dp(11);
        card.addView(title, titleParams);

        TextView url = new TextView(getContext());
        url.setText(HistoryCardModel.host(displayUrl(entry)));
        url.setTooltipText(displayUrl(entry));
        url.setTextColor(getContext().getColor(R.color.clipper_text_muted));
        url.setTextSize(13);
        url.setMaxLines(1);
        url.setEllipsize(TextUtils.TruncateAt.END);
        LayoutParams urlParams = new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        );
        urlParams.topMargin = dp(4);
        card.addView(url, urlParams);

        if (entry.isSent() && entry.noteLabel() != null && !entry.noteLabel().isBlank()) {
            TextView note = new TextView(getContext());
            note.setText(entry.noteLabel());
            note.setTextSize(13);
            note.setMaxLines(2);
            note.setEllipsize(TextUtils.TruncateAt.END);
            // Colour carries the vault state; a missing note also gets an
            // explanation below, so it doesn't rely on colour alone.
            switch (presence) {
                case PRESENT:
                    note.setTextColor(getContext().getColor(R.color.clipper_success));
                    break;
                case MISSING:
                    note.setTextColor(getContext().getColor(R.color.clipper_error));
                    note.setContentDescription(getContext().getString(
                            R.string.history_note_missing,
                            entry.noteLabel()
                    ));
                    break;
                default:
                    note.setTextColor(getContext().getColor(R.color.clipper_text_muted));
                    break;
            }
            LayoutParams noteParams = new LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
            );
            noteParams.topMargin = dp(8);
            card.addView(note, noteParams);

            HistoryCardModel.MissingNote missing = HistoryCardModel.missingNote(entry, presence);
            if (missing != HistoryCardModel.MissingNote.NONE) {
                TextView hint = new TextView(getContext());
                hint.setText(missing == HistoryCardModel.MissingNote.REMOVED
                        ? R.string.history_note_removed
                        : R.string.history_note_never_arrived);
                hint.setTextColor(getContext().getColor(R.color.clipper_text_muted));
                hint.setTextSize(13);
                LayoutParams hintParams = new LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                );
                hintParams.topMargin = dp(2);
                card.addView(hint, hintParams);
            }
        }

        LinearLayout actions = new LinearLayout(getContext());
        actions.setGravity(Gravity.CENTER_VERTICAL);
        Button openPage = secondaryButton(
                getContext(),
                getContext().getString(R.string.action_open_page)
        );
        openPage.setOnClickListener(view -> listener.onOpenPage(entry));
        actions.addView(openPage, new LayoutParams(0, dp(48), 1));

        if (noteOpenUri != null && !noteOpenUri.isBlank()) {
            Button openNote = primaryButton(
                    getContext(),
                    getContext().getString(R.string.action_open_note)
            );
            openNote.setOnClickListener(view -> listener.onOpenNote(entry));
            LayoutParams openNoteParams = new LayoutParams(0, dp(48), 1);
            openNoteParams.setMarginStart(dp(8));
            actions.addView(openNote, openNoteParams);
        }
        LayoutParams actionsParams = new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        );
        actionsParams.topMargin = dp(13);
        card.addView(actions, actionsParams);
        return card;
    }

    private TextView statusChip(ClipHistoryEntry entry, NotePresence presence) {
        TextView chip = new TextView(getContext());
        chip.setTextSize(12);
        chip.setTypeface(Typeface.DEFAULT_BOLD);
        chip.setPadding(dp(9), dp(5), dp(9), dp(5));
        switch (HistoryCardModel.chip(entry, presence, System.currentTimeMillis())) {
            case SAVED:
                chip.setText(R.string.history_status_saved);
                chip.setTextColor(getContext().getColor(R.color.clipper_success));
                chip.setBackgroundResource(R.drawable.bg_chip_saved);
                break;
            case NOT_CONFIRMED:
                chip.setText(R.string.history_status_unconfirmed);
                chip.setTextColor(getContext().getColor(R.color.clipper_error));
                chip.setBackgroundResource(R.drawable.bg_chip_opened);
                break;
            case SENT:
                chip.setText(R.string.history_status_sent);
                chip.setTextColor(getContext().getColor(R.color.clipper_sent));
                chip.setBackgroundResource(R.drawable.bg_chip_sent);
                break;
            case SHARED:
                chip.setText(R.string.history_status_shared);
                chip.setTextColor(getContext().getColor(R.color.clipper_shared));
                chip.setBackgroundResource(R.drawable.bg_chip_shared);
                break;
            default:
                chip.setText(R.string.history_status_opened);
                chip.setTextColor(getContext().getColor(R.color.clipper_text_muted));
                chip.setBackgroundResource(R.drawable.bg_chip_opened);
                break;
        }
        return chip;
    }

    private String displayTitle(ClipHistoryEntry entry) {
        if (entry.title() != null && !entry.title().isBlank()) {
            return entry.title();
        }
        Uri uri = Uri.parse(displayUrl(entry));
        String host = uri.getHost();
        return host != null && !host.isBlank() ? host : displayUrl(entry);
    }

    private static String displayUrl(ClipHistoryEntry entry) {
        if (entry.resolvedUrl() != null && !entry.resolvedUrl().isBlank()) {
            return entry.resolvedUrl();
        }
        return entry.originalUrl();
    }

    private static String formatTime(long timestamp) {
        return DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                .format(new Date(timestamp));
    }

    private LayoutParams cardLayoutParams() {
        LayoutParams params = new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        );
        params.bottomMargin = dp(11);
        return params;
    }

    private static Button primaryButton(Context context, String text) {
        Button button = baseButton(context, text);
        button.setBackgroundResource(R.drawable.bg_button_primary);
        button.setTextColor(context.getColor(android.R.color.white));
        button.setTypeface(Typeface.DEFAULT_BOLD);
        return button;
    }

    private static Button secondaryButton(Context context, String text) {
        Button button = baseButton(context, text);
        button.setBackgroundResource(R.drawable.bg_button_secondary);
        button.setTextColor(context.getColor(R.color.clipper_text));
        return button;
    }

    private static Button baseButton(Context context, String text) {
        Button button = new Button(context);
        button.setText(text);
        button.setTextSize(13);
        button.setAllCaps(false);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setPadding(dp(context, 7), 0, dp(context, 7), 0);
        return button;
    }

    private int dp(int value) {
        return dp(getContext(), value);
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
