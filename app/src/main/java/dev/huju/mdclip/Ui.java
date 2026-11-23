package dev.huju.mdclip;

import android.content.Context;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Shared building blocks for the native panels: header bar, labels, dividers. */
final class Ui {
    private Ui() {
    }

    static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    /** A flat header: back arrow, title, and room for trailing actions. */
    static final class Header {
        final LinearLayout view;
        final ImageButton back;
        final TextView title;

        Header(LinearLayout view, ImageButton back, TextView title) {
            this.view = view;
            this.back = back;
            this.title = title;
        }

        void addAction(View action) {
            view.addView(action, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    dp(view.getContext(), 44)
            ));
        }
    }

    static Header header(Context context, int titleResource, View.OnClickListener onBack) {
        LinearLayout bar = new LinearLayout(context);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(context, 4), dp(context, 6), dp(context, 8), dp(context, 6));
        bar.setBackgroundColor(context.getColor(R.color.clipper_background));

        ImageButton back = new ImageButton(context);
        back.setImageResource(R.drawable.ic_back);
        back.setBackgroundResource(R.drawable.bg_toolbar_button);
        back.setContentDescription(context.getString(R.string.action_back));
        back.setTooltipText(context.getString(R.string.action_back));
        back.setOnClickListener(onBack);
        bar.addView(back, new LinearLayout.LayoutParams(dp(context, 48), dp(context, 48)));

        TextView title = new TextView(context);
        title.setText(titleResource);
        title.setTextColor(context.getColor(R.color.clipper_text));
        title.setTextSize(20);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        titleParams.setMarginStart(dp(context, 6));
        bar.addView(title, titleParams);
        return new Header(bar, back, title);
    }

    /** A borderless text button in the accent colour. */
    static Button textButton(Context context, int textResource) {
        Button button = new Button(context);
        button.setText(textResource);
        button.setAllCaps(false);
        button.setTextSize(15);
        button.setTextColor(context.getColor(R.color.clipper_primary));
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setBackgroundResource(R.drawable.bg_toolbar_button);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(0);
        button.setMinimumHeight(0);
        button.setStateListAnimator(null);
        button.setPadding(dp(context, 14), 0, dp(context, 14), 0);
        return button;
    }

    /** A small uppercase section label. */
    static TextView sectionLabel(Context context, CharSequence text) {
        TextView label = new TextView(context);
        label.setText(text);
        label.setAllCaps(true);
        label.setLetterSpacing(0.06f);
        label.setTextSize(12);
        label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        label.setTextColor(context.getColor(R.color.clipper_text_muted));
        label.setPadding(dp(context, 20), dp(context, 18), dp(context, 20), dp(context, 6));
        return label;
    }

    /** A hairline divider, inset from the start. */
    static View divider(Context context, int insetStartDp) {
        View line = new View(context);
        line.setBackgroundColor(context.getColor(R.color.clipper_border));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(context, 0.7f)));
        params.setMarginStart(dp(context, insetStartDp));
        line.setLayoutParams(params);
        return line;
    }

    static TextView text(Context context, CharSequence value, float sizeSp, int colorResource) {
        TextView text = new TextView(context);
        text.setText(value);
        text.setTextSize(sizeSp);
        text.setTextColor(context.getColor(colorResource));
        return text;
    }
}
