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
import android.widget.RadioButton;
import android.widget.RadioGroup;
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

        void onOpenClipperSettings();
    }

    private final Listener listener;
    private final String versionName;
    private final TextView headerTitle;
    private final Button backButton;
    private final Button closeButton;
    private final LinearLayout content;
    private AppSettings.ThemeMode themeMode;
    private String vaultFolderLabel;
    private boolean showingAbout;

    SettingsPanel(
            Context context,
            String versionName,
            AppSettings.ThemeMode themeMode,
            String vaultFolderLabel,
            Listener listener
    ) {
        super(context);
        this.vaultFolderLabel = vaultFolderLabel;
        this.versionName = versionName;
        this.themeMode = themeMode;
        this.listener = listener;
        setOrientation(VERTICAL);
        setBackgroundColor(context.getColor(R.color.clipper_background));
        setElevation(dp(16));

        LinearLayout header = new LinearLayout(context);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(10), dp(7), dp(10), dp(7));
        header.setBackgroundColor(context.getColor(R.color.clipper_surface_muted));

        backButton = secondaryButton(context, "‹");
        backButton.setTextSize(24);
        backButton.setContentDescription(context.getString(R.string.action_back));
        backButton.setOnClickListener(view -> showSettings());
        header.addView(backButton, new LayoutParams(dp(48), dp(48)));

        headerTitle = new TextView(context);
        headerTitle.setTextColor(context.getColor(R.color.clipper_text));
        headerTitle.setTextSize(19);
        headerTitle.setTypeface(Typeface.DEFAULT_BOLD);
        LayoutParams titleParams = new LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1
        );
        titleParams.setMarginStart(dp(8));
        header.addView(headerTitle, titleParams);

        closeButton = secondaryButton(context, context.getString(R.string.action_close));
        closeButton.setOnClickListener(view -> listener.onClose());
        header.addView(closeButton, new LayoutParams(dp(72), dp(48)));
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
        content = new LinearLayout(context);
        content.setOrientation(VERTICAL);
        content.setPadding(dp(16), dp(18), dp(16), dp(28));
        scroll.addView(
                content,
                new ScrollView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                )
        );
        addView(scroll, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        showSettings();
    }

    void showSettings() {
        showingAbout = false;
        headerTitle.setText(R.string.settings_title);
        backButton.setVisibility(View.INVISIBLE);
        content.removeAllViews();
        content.addView(sectionTitle(R.string.settings_clipper_section));
        content.addView(createClipperCard(), cardLayoutParams());
        content.addView(sectionTitle(R.string.settings_appearance));
        content.addView(createThemeCard(), cardLayoutParams());
        content.addView(sectionTitle(R.string.settings_vault_section));
        content.addView(createVaultCard(), cardLayoutParams());
        content.addView(sectionTitle(R.string.settings_about_section));
        content.addView(createAboutCard(), cardLayoutParams());
    }

    /** Updates the shown vault folder; null means none is granted. */
    void setVaultFolderLabel(String label) {
        vaultFolderLabel = label;
        if (!showingAbout) {
            showSettings();
        }
    }

    private LinearLayout createClipperCard() {
        LinearLayout card = card();
        card.addView(bodyTitle(R.string.settings_clipper_title));

        TextView summary = bodyText(R.string.settings_clipper_summary);
        LayoutParams summaryParams = wrapContent();
        summaryParams.topMargin = dp(4);
        card.addView(summary, summaryParams);

        Button open = secondaryButton(
                getContext(),
                getContext().getString(R.string.settings_clipper_open)
        );
        open.setOnClickListener(view -> listener.onOpenClipperSettings());
        LayoutParams openParams = new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(48)
        );
        openParams.topMargin = dp(12);
        card.addView(open, openParams);
        return card;
    }

    private LinearLayout createVaultCard() {
        LinearLayout card = card();
        card.addView(bodyTitle(R.string.settings_vault_title));

        TextView summary = bodyText(R.string.settings_vault_summary);
        LayoutParams summaryParams = wrapContent();
        summaryParams.topMargin = dp(4);
        card.addView(summary, summaryParams);

        TextView current = bodyText(vaultFolderLabel != null
                ? vaultFolderLabel
                : getContext().getString(R.string.settings_vault_none));
        current.setTextColor(getContext().getColor(R.color.clipper_text));
        LayoutParams currentParams = wrapContent();
        currentParams.topMargin = dp(10);
        card.addView(current, currentParams);

        LinearLayout actions = new LinearLayout(getContext());
        Button choose = secondaryButton(
                getContext(),
                getContext().getString(R.string.settings_vault_choose)
        );
        choose.setOnClickListener(view -> listener.onChooseVaultFolder());
        actions.addView(choose, new LayoutParams(0, dp(48), 1));
        if (vaultFolderLabel != null) {
            Button clear = secondaryButton(
                    getContext(),
                    getContext().getString(R.string.settings_vault_clear)
            );
            clear.setOnClickListener(view -> listener.onClearVaultFolder());
            LayoutParams clearParams = new LayoutParams(0, dp(48), 1);
            clearParams.setMarginStart(dp(8));
            actions.addView(clear, clearParams);
        }
        LayoutParams actionsParams = wrapContent();
        actionsParams.topMargin = dp(12);
        card.addView(actions, actionsParams);
        return card;
    }

    void showAbout() {
        showingAbout = true;
        headerTitle.setText(R.string.about_title);
        backButton.setVisibility(View.VISIBLE);
        content.removeAllViews();
        content.addView(createAboutPage(), cardLayoutParams());
        backButton.requestFocus();
        backButton.sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_FOCUSED);
    }

    boolean navigateBack() {
        if (!showingAbout) {
            return false;
        }
        showSettings();
        return true;
    }

    void focusForAccessibility() {
        closeButton.requestFocus();
        closeButton.sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_FOCUSED);
    }

    private LinearLayout createThemeCard() {
        LinearLayout card = card();
        TextView title = bodyTitle(R.string.settings_theme_title);
        card.addView(title);

        TextView summary = bodyText(R.string.settings_theme_summary);
        LayoutParams summaryParams = wrapContent();
        summaryParams.topMargin = dp(4);
        card.addView(summary, summaryParams);

        RadioGroup choices = new RadioGroup(getContext());
        choices.setOrientation(VERTICAL);
        addThemeChoice(
                choices,
                R.string.settings_theme_system,
                AppSettings.ThemeMode.SYSTEM
        );
        addThemeChoice(
                choices,
                R.string.settings_theme_light,
                AppSettings.ThemeMode.LIGHT
        );
        addThemeChoice(
                choices,
                R.string.settings_theme_dark,
                AppSettings.ThemeMode.DARK
        );
        for (int index = 0; index < choices.getChildCount(); index++) {
            RadioButton button = (RadioButton) choices.getChildAt(index);
            if (button.getTag() == themeMode) {
                button.setChecked(true);
            }
        }
        choices.setOnCheckedChangeListener((group, checkedId) -> {
            View checked = group.findViewById(checkedId);
            if (checked == null || !(checked.getTag() instanceof AppSettings.ThemeMode)) {
                return;
            }
            AppSettings.ThemeMode selected = (AppSettings.ThemeMode) checked.getTag();
            if (selected == themeMode) {
                return;
            }
            themeMode = selected;
            listener.onThemeSelected(selected);
        });
        LayoutParams choicesParams = wrapContent();
        choicesParams.topMargin = dp(10);
        card.addView(choices, choicesParams);
        return card;
    }

    private void addThemeChoice(
            RadioGroup group,
            int labelResource,
            AppSettings.ThemeMode mode
    ) {
        RadioButton button = new RadioButton(getContext());
        button.setId(View.generateViewId());
        button.setText(labelResource);
        button.setTextColor(getContext().getColor(R.color.clipper_text));
        button.setTextSize(15);
        button.setTag(mode);
        button.setMinHeight(dp(48));
        group.addView(
                button,
                new RadioGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                )
        );
    }

    private LinearLayout createAboutCard() {
        LinearLayout card = card();
        TextView title = bodyTitle(R.string.settings_about_title);
        card.addView(title);

        TextView version = bodyText(
                getContext().getString(R.string.about_version, versionName)
        );
        LayoutParams versionParams = wrapContent();
        versionParams.topMargin = dp(4);
        card.addView(version, versionParams);

        Button open = secondaryButton(
                getContext(),
                getContext().getString(R.string.settings_open_about)
        );
        open.setOnClickListener(view -> showAbout());
        LayoutParams buttonParams = new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(48)
        );
        buttonParams.topMargin = dp(14);
        card.addView(open, buttonParams);
        return card;
    }

    private LinearLayout createAboutPage() {
        LinearLayout card = card();
        card.setGravity(Gravity.CENTER_HORIZONTAL);

        ImageView icon = new ImageView(getContext());
        icon.setImageResource(R.drawable.ic_launcher);
        icon.setContentDescription(null);
        card.addView(icon, new LayoutParams(dp(76), dp(76)));

        TextView name = bodyTitle(R.string.app_name);
        name.setTextSize(22);
        name.setGravity(Gravity.CENTER);
        LayoutParams nameParams = wrapContent();
        nameParams.topMargin = dp(16);
        card.addView(name, nameParams);

        TextView version = bodyText(
                getContext().getString(R.string.about_version, versionName)
        );
        version.setGravity(Gravity.CENTER);
        LayoutParams versionParams = wrapContent();
        versionParams.topMargin = dp(4);
        card.addView(version, versionParams);

        TextView description = bodyText(R.string.about_description);
        description.setGravity(Gravity.CENTER);
        LayoutParams descriptionParams = wrapContent();
        descriptionParams.topMargin = dp(18);
        card.addView(description, descriptionParams);

        TextView privacy = bodyText(R.string.about_privacy);
        privacy.setGravity(Gravity.CENTER);
        LayoutParams privacyParams = wrapContent();
        privacyParams.topMargin = dp(14);
        card.addView(privacy, privacyParams);
        return card;
    }

    private TextView sectionTitle(int textResource) {
        TextView title = new TextView(getContext());
        title.setText(textResource);
        title.setTextColor(getContext().getColor(R.color.clipper_primary));
        title.setTextSize(13);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setAllCaps(true);
        title.setPadding(dp(4), dp(5), dp(4), dp(8));
        return title;
    }

    private TextView bodyTitle(int textResource) {
        TextView title = new TextView(getContext());
        title.setText(textResource);
        title.setTextColor(getContext().getColor(R.color.clipper_text));
        title.setTextSize(17);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        return title;
    }

    private TextView bodyText(int textResource) {
        return bodyText(getContext().getString(textResource));
    }

    private TextView bodyText(String text) {
        TextView body = new TextView(getContext());
        body.setText(text);
        body.setTextColor(getContext().getColor(R.color.clipper_text_muted));
        body.setTextSize(14);
        body.setLineSpacing(0, 1.12f);
        return body;
    }

    private LinearLayout card() {
        LinearLayout card = new LinearLayout(getContext());
        card.setOrientation(VERTICAL);
        card.setPadding(dp(17), dp(16), dp(17), dp(16));
        card.setBackgroundResource(R.drawable.bg_history_card);
        return card;
    }

    private LayoutParams cardLayoutParams() {
        LayoutParams params = new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        );
        params.bottomMargin = dp(18);
        return params;
    }

    private LayoutParams wrapContent() {
        return new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        );
    }

    private static Button secondaryButton(Context context, String text) {
        Button button = new Button(context);
        button.setText(text);
        button.setTextSize(13);
        button.setTextColor(context.getColor(R.color.clipper_text));
        button.setAllCaps(false);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setPadding(dp(context, 7), 0, dp(context, 7), 0);
        button.setBackgroundResource(R.drawable.bg_button_secondary);
        return button;
    }

    private int dp(int value) {
        return dp(getContext(), value);
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
