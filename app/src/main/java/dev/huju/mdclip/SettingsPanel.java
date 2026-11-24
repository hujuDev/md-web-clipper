package dev.huju.mdclip;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityEvent;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Native settings and nested about surface layered above GeckoView. */
@SuppressLint("ViewConstructor")
final class SettingsPanel extends LinearLayout {
    interface Listener {
        void onClose();

        void onThemeSelected(AppSettings.ThemeMode mode);

        void onChooseVaultFolder();

        void onClearVaultFolder();

        /** Opens the clipper's own settings page at a section, e.g. "reader". */
        void onOpenClipperSettings(String section);

        void onAutoOpenClipperChanged(boolean enabled);

        void onOpenInReaderChanged(boolean enabled);

        /** On: let the user create or pick a file. Off: stop following it. */
        void onSettingsFileSyncChanged(boolean enabled);

        void onChangeSettingsFile();
    }

    private final Listener listener;
    private final String versionName;
    private final Ui.Header header;
    private final LinearLayout content;
    private AppSettings.ThemeMode themeMode;
    private boolean autoOpenClipper;
    private boolean openInReader;
    private String vaultFolderLabel;
    private String settingsFileLabel;
    private boolean showingAbout;

    SettingsPanel(
            Context context,
            String versionName,
            AppSettings.ThemeMode themeMode,
            String vaultFolderLabel,
            boolean autoOpenClipper,
            boolean openInReader,
            String settingsFileLabel,
            Listener listener
    ) {
        super(context);
        this.settingsFileLabel = settingsFileLabel;
        this.autoOpenClipper = autoOpenClipper;
        this.openInReader = openInReader;
        this.vaultFolderLabel = vaultFolderLabel;
        this.versionName = versionName;
        this.themeMode = themeMode;
        this.listener = listener;
        setOrientation(VERTICAL);
        setBackgroundColor(context.getColor(R.color.clipper_background));
        setElevation(dp(16));

        header = Ui.header(context, R.string.settings_title, view -> {
            if (!navigateBack()) {
                listener.onClose();
            }
        });
        addView(header.view, new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        ));

        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        content = new LinearLayout(context);
        content.setOrientation(VERTICAL);
        content.setPadding(0, 0, 0, dp(28));
        scroll.addView(content, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        ));
        addView(scroll, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        showSettings();
    }

    void showSettings() {
        showingAbout = false;
        header.title.setText(R.string.settings_title);
        content.removeAllViews();

        // Two groups: the Web Clipper's own settings (shared with the browser
        // extension), then everything that only exists in this app, including
        // syncing those clipper settings through a file.
        content.addView(groupHeader(R.drawable.ic_clip,
                R.string.settings_group_clipper, R.string.settings_group_clipper_summary, false));
        content.addView(createClipperButton());

        content.addView(groupHeader(R.drawable.ic_phone,
                R.string.settings_group_app, R.string.settings_group_app_summary, true));
        content.addView(Ui.sectionLabel(getContext(),
                getContext().getString(R.string.settings_sync_section)));
        content.addView(switchRow(
                getContext().getString(R.string.settings_file_title),
                settingsFileLabel != null
                        ? getContext().getString(R.string.settings_file_following, settingsFileLabel)
                        : getContext().getString(R.string.settings_file_summary),
                settingsFileLabel != null,
                listener::onSettingsFileSyncChanged
        ));
        if (settingsFileLabel != null) {
            content.addView(Ui.divider(getContext(), 20));
            content.addView(row(
                    getContext().getString(R.string.settings_file_change_title),
                    getContext().getString(R.string.settings_file_change_summary),
                    view -> listener.onChangeSettingsFile()
            ));
        }

        content.addView(Ui.sectionLabel(getContext(),
                getContext().getString(R.string.settings_opening_section)));
        content.addView(switchRow(
                getContext().getString(R.string.settings_auto_open_title),
                getContext().getString(R.string.settings_auto_open_summary),
                autoOpenClipper,
                enabled -> {
                    autoOpenClipper = enabled;
                    listener.onAutoOpenClipperChanged(enabled);
                }
        ));
        content.addView(Ui.divider(getContext(), 20));
        content.addView(switchRow(
                getContext().getString(R.string.settings_reader_title),
                getContext().getString(R.string.settings_reader_summary),
                openInReader,
                enabled -> {
                    openInReader = enabled;
                    listener.onOpenInReaderChanged(enabled);
                }
        ));

        content.addView(Ui.sectionLabel(getContext(),
                getContext().getString(R.string.settings_appearance)));
        content.addView(createThemeSwitch());

        content.addView(Ui.sectionLabel(getContext(),
                getContext().getString(R.string.settings_vault_section)));
        content.addView(row(
                getContext().getString(R.string.settings_vault_title),
                vaultFolderLabel != null
                        ? vaultFolderLabel
                        : getContext().getString(R.string.settings_vault_none),
                view -> listener.onChooseVaultFolder()
        ));
        if (vaultFolderLabel != null) {
            content.addView(Ui.divider(getContext(), 20));
            Button clear = Ui.textButton(getContext(), R.string.settings_vault_clear);
            clear.setTextColor(getContext().getColor(R.color.clipper_error));
            clear.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            clear.setPadding(dp(20), 0, dp(20), 0);
            clear.setBackgroundResource(R.drawable.bg_row);
            clear.setOnClickListener(view -> listener.onClearVaultFolder());
            content.addView(clear, new LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(52)));
        }
        TextView vaultHelp = Ui.text(getContext(),
                getContext().getString(R.string.settings_vault_summary), 13,
                R.color.clipper_text_muted);
        vaultHelp.setLineSpacing(0, 1.12f);
        vaultHelp.setPadding(dp(20), dp(6), dp(20), 0);
        content.addView(vaultHelp);

        content.addView(Ui.sectionLabel(getContext(),
                getContext().getString(R.string.settings_about_section)));
        content.addView(row(
                getContext().getString(R.string.settings_about_title),
                getContext().getString(R.string.about_version, versionName),
                view -> showAbout()
        ));
    }

    /** An info card explaining the clipper, holding the button to its settings. */
    /**
     * A group heading: larger than the section labels below it, with an icon
     * and a one-line explanation. {@code separated} adds a rule above it.
     */
    private View groupHeader(int iconResource, int title, int summary, boolean separated) {
        LinearLayout group = new LinearLayout(getContext());
        group.setOrientation(VERTICAL);
        if (separated) {
            View rule = new View(getContext());
            rule.setBackgroundColor(getContext().getColor(R.color.clipper_border));
            LayoutParams ruleParams = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
            ruleParams.topMargin = dp(28);
            group.addView(rule, ruleParams);
        }
        LinearLayout heading = new LinearLayout(getContext());
        heading.setGravity(Gravity.CENTER_VERTICAL);
        heading.setPadding(dp(20), dp(separated ? 22 : 16), dp(20), 0);
        android.widget.ImageView icon = new android.widget.ImageView(getContext());
        icon.setImageResource(iconResource);
        icon.setImageTintList(android.content.res.ColorStateList.valueOf(
                getContext().getColor(R.color.clipper_primary)));
        icon.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        LayoutParams iconParams = new LayoutParams(dp(24), dp(24));
        iconParams.setMarginEnd(dp(12));
        heading.addView(icon, iconParams);
        TextView titleView = Ui.text(getContext(), getContext().getString(title), 20,
                R.color.clipper_text);
        titleView.setTypeface(Typeface.DEFAULT_BOLD);
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            titleView.setAccessibilityHeading(true);
        }
        heading.addView(titleView);
        group.addView(heading);
        TextView summaryView = Ui.text(getContext(), getContext().getString(summary), 13,
                R.color.clipper_text_muted);
        summaryView.setLineSpacing(0, 1.12f);
        summaryView.setPadding(dp(56), dp(2), dp(20), 0);
        group.addView(summaryView);
        return group;
    }

    /** A real button, so it's clearly the way into the clipper's own settings. */
    private View createClipperButton() {
        Button open = Ui.textButton(getContext(), R.string.settings_clipper_open);
        open.setBackgroundResource(R.drawable.bg_soft_button);
        open.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        open.setPadding(dp(14), 0, dp(14), 0);
        open.setCompoundDrawablePadding(dp(10));
        android.graphics.drawable.Drawable gear = getContext().getDrawable(R.drawable.ic_settings);
        android.graphics.drawable.Drawable chevron = getContext().getDrawable(R.drawable.ic_chevron_right);
        int primary = getContext().getColor(R.color.clipper_primary);
        if (gear != null) {
            gear = gear.mutate();
            gear.setTint(primary);
            gear.setBounds(0, 0, dp(20), dp(20));
        }
        if (chevron != null) {
            chevron = chevron.mutate();
            chevron.setTint(primary);
            chevron.setBounds(0, 0, dp(20), dp(20));
        }
        open.setCompoundDrawablesRelative(gear, null, chevron, null);
        open.setOnClickListener(view -> listener.onOpenClipperSettings(null));
        LayoutParams openParams = new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52));
        openParams.setMargins(dp(16), dp(14), dp(16), dp(4));
        open.setLayoutParams(openParams);
        return open;
    }

    /** Updates the followed settings file; null means sync is off. */
    void setSettingsFileLabel(String label) {
        settingsFileLabel = label;
        if (!showingAbout) {
            showSettings();
        }
    }

    /** Updates the shown vault folder; null means none is granted. */
    void setVaultFolderLabel(String label) {
        vaultFolderLabel = label;
        if (!showingAbout) {
            showSettings();
        }
    }

    void showAbout() {
        showingAbout = true;
        header.title.setText(R.string.about_title);
        content.removeAllViews();
        content.addView(createAboutPage());
        header.back.requestFocus();
        header.back.sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_FOCUSED);
    }

    boolean navigateBack() {
        if (!showingAbout) {
            return false;
        }
        showSettings();
        return true;
    }

    void focusForAccessibility() {
        header.back.requestFocus();
        header.back.sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_FOCUSED);
    }

    /** A two-line row with an on/off switch; tapping anywhere toggles it. */
    private View switchRow(
            String title,
            String subtitle,
            boolean checked,
            java.util.function.Consumer<Boolean> onChange
    ) {
        LinearLayout row = new LinearLayout(getContext());
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(64));
        row.setPadding(dp(20), dp(10), dp(14), dp(10));
        row.setBackgroundResource(R.drawable.bg_row);

        LinearLayout text = new LinearLayout(getContext());
        text.setOrientation(VERTICAL);
        row.addView(text, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        text.addView(Ui.text(getContext(), title, 16, R.color.clipper_text));
        TextView subtitleView = Ui.text(getContext(), subtitle, 13, R.color.clipper_text_muted);
        LayoutParams subtitleParams = new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subtitleParams.topMargin = dp(2);
        text.addView(subtitleView, subtitleParams);

        android.widget.Switch toggle = new android.widget.Switch(getContext());
        toggle.setChecked(checked);
        int[][] states = {{android.R.attr.state_checked}, {}};
        toggle.setThumbTintList(new android.content.res.ColorStateList(states, new int[]{
                getContext().getColor(R.color.clipper_primary),
                getContext().getColor(R.color.clipper_text_muted)}));
        toggle.setTrackTintList(new android.content.res.ColorStateList(states, new int[]{
                getContext().getColor(R.color.clipper_primary),
                getContext().getColor(R.color.clipper_border_strong)}));
        toggle.setContentDescription(title);
        toggle.setOnCheckedChangeListener((button, isChecked) -> onChange.accept(isChecked));
        LayoutParams toggleParams = new LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        toggleParams.setMarginStart(dp(12));
        row.addView(toggle, toggleParams);
        row.setOnClickListener(view -> toggle.toggle());
        return row;
    }

    /** A tappable two-line row with a chevron. */
    private View row(String title, String subtitle, OnClickListener onClick) {
        LinearLayout row = new LinearLayout(getContext());
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(64));
        row.setPadding(dp(20), dp(10), dp(14), dp(10));
        row.setBackgroundResource(R.drawable.bg_row);
        row.setOnClickListener(onClick);

        LinearLayout text = new LinearLayout(getContext());
        text.setOrientation(VERTICAL);
        row.addView(text, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        TextView titleView = Ui.text(getContext(), title, 16, R.color.clipper_text);
        text.addView(titleView);
        TextView subtitleView = Ui.text(getContext(), subtitle, 13, R.color.clipper_text_muted);
        LayoutParams subtitleParams = new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subtitleParams.topMargin = dp(2);
        text.addView(subtitleView, subtitleParams);

        ImageView chevron = new ImageView(getContext());
        chevron.setImageResource(R.drawable.ic_chevron_right);
        chevron.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        LayoutParams chevronParams = new LayoutParams(dp(20), dp(20));
        chevronParams.setMarginStart(dp(8));
        row.addView(chevron, chevronParams);
        row.setContentDescription(title + ", " + subtitle);
        return row;
    }

    /** System / Light / Dark as one segmented switch. */
    private View createThemeSwitch() {
        LinearLayout group = new LinearLayout(getContext());
        group.setBackgroundResource(R.drawable.bg_segment_group);
        group.setPadding(dp(4), dp(4), dp(4), dp(4));
        addSegment(group, R.string.settings_theme_system, AppSettings.ThemeMode.SYSTEM);
        addSegment(group, R.string.settings_theme_light, AppSettings.ThemeMode.LIGHT);
        addSegment(group, R.string.settings_theme_dark, AppSettings.ThemeMode.DARK);

        LinearLayout wrapper = new LinearLayout(getContext());
        wrapper.setPadding(dp(20), dp(6), dp(20), dp(6));
        wrapper.addView(group, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));
        return wrapper;
    }

    private void addSegment(LinearLayout group, int labelResource, AppSettings.ThemeMode mode) {
        TextView segment = Ui.text(getContext(), getContext().getString(labelResource), 14,
                R.color.clipper_text);
        segment.setGravity(Gravity.CENTER);
        segment.setBackgroundResource(R.drawable.bg_segment);
        boolean selected = mode == themeMode;
        segment.setSelected(selected);
        segment.setTypeface(Typeface.create(
                selected ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        if (!selected) {
            segment.setTextColor(getContext().getColor(R.color.clipper_text_muted));
        }
        segment.setAccessibilityDelegate(new AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(
                    View host,
                    android.view.accessibility.AccessibilityNodeInfo info
            ) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setCheckable(true);
                info.setChecked(host.isSelected());
            }
        });
        segment.setOnClickListener(view -> {
            if (mode == themeMode) {
                return;
            }
            themeMode = mode;
            showSettings();
            listener.onThemeSelected(mode);
        });
        group.addView(segment, new LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
    }

    private LinearLayout createAboutPage() {
        LinearLayout page = new LinearLayout(getContext());
        page.setOrientation(VERTICAL);
        page.setGravity(Gravity.CENTER_HORIZONTAL);
        page.setPadding(dp(28), dp(32), dp(28), dp(16));

        ImageView icon = new ImageView(getContext());
        icon.setImageResource(R.drawable.ic_launcher);
        icon.setContentDescription(null);
        page.addView(icon, new LayoutParams(dp(76), dp(76)));

        TextView name = Ui.text(getContext(), getContext().getString(R.string.app_name), 22,
                R.color.clipper_text);
        name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        name.setGravity(Gravity.CENTER);
        LayoutParams nameParams = wrapContent();
        nameParams.topMargin = dp(16);
        page.addView(name, nameParams);

        TextView version = centered(getContext().getString(R.string.about_version, versionName));
        LayoutParams versionParams = wrapContent();
        versionParams.topMargin = dp(4);
        page.addView(version, versionParams);

        TextView description = centered(getContext().getString(R.string.about_description));
        LayoutParams descriptionParams = wrapContent();
        descriptionParams.topMargin = dp(18);
        page.addView(description, descriptionParams);

        TextView privacy = centered(getContext().getString(R.string.about_privacy));
        LayoutParams privacyParams = wrapContent();
        privacyParams.topMargin = dp(14);
        page.addView(privacy, privacyParams);
        return page;
    }

    private TextView centered(String text) {
        TextView view = Ui.text(getContext(), text, 14, R.color.clipper_text_muted);
        view.setGravity(Gravity.CENTER);
        view.setLineSpacing(0, 1.12f);
        return view;
    }

    private LayoutParams wrapContent() {
        return new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        );
    }

    private int dp(int value) {
        return Ui.dp(getContext(), value);
    }
}
