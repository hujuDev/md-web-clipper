package dev.huju.mdclip;

import android.app.AlertDialog;
import android.content.Context;
import android.net.Uri;
import android.text.InputType;
import android.widget.EditText;
import android.widget.FrameLayout;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import org.mozilla.geckoview.GeckoResult;
import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.GeckoSession.PromptDelegate.AlertPrompt;
import org.mozilla.geckoview.GeckoSession.PromptDelegate.ButtonPrompt;
import org.mozilla.geckoview.GeckoSession.PromptDelegate.ChoicePrompt;
import org.mozilla.geckoview.GeckoSession.PromptDelegate.FilePrompt;
import org.mozilla.geckoview.GeckoSession.PromptDelegate.PromptResponse;
import org.mozilla.geckoview.GeckoSession.PromptDelegate.TextPrompt;

/**
 * Shows web page dialogs as Android dialogs.
 *
 * <p>Without a prompt delegate GeckoView dismisses {@code alert()},
 * {@code confirm()}, {@code <select>} menus and file inputs on its own, so the
 * clipper's settings page could not confirm an import or pick a file.
 */
final class WebPrompts implements GeckoSession.PromptDelegate {

    /** Opens the system document picker on behalf of a file input. */
    interface FilePicker {
        void pick(String[] mimeTypes, boolean multiple, Consumer<Uri[]> onResult);
    }

    private final Context context;
    private final FilePicker filePicker;

    WebPrompts(Context context, FilePicker filePicker) {
        this.context = context;
        this.filePicker = filePicker;
    }

    @Override
    public GeckoResult<PromptResponse> onAlertPrompt(
            GeckoSession session,
            AlertPrompt prompt
    ) {
        GeckoResult<PromptResponse> result = new GeckoResult<>();
        new AlertDialog.Builder(context)
                .setTitle(emptyToNull(prompt.title))
                .setMessage(prompt.message)
                .setPositiveButton(android.R.string.ok, null)
                .setOnDismissListener(dialog -> dismissIfOpen(result, prompt))
                .show();
        return result;
    }

    @Override
    public GeckoResult<PromptResponse> onButtonPrompt(
            GeckoSession session,
            ButtonPrompt prompt
    ) {
        GeckoResult<PromptResponse> result = new GeckoResult<>();
        new AlertDialog.Builder(context)
                .setTitle(emptyToNull(prompt.title))
                .setMessage(prompt.message)
                .setPositiveButton(
                        android.R.string.ok,
                        (dialog, which) -> complete(
                                result,
                                prompt.confirm(ButtonPrompt.Type.POSITIVE)
                        )
                )
                .setNegativeButton(
                        android.R.string.cancel,
                        (dialog, which) -> complete(
                                result,
                                prompt.confirm(ButtonPrompt.Type.NEGATIVE)
                        )
                )
                .setOnDismissListener(dialog -> dismissIfOpen(result, prompt))
                .show();
        return result;
    }

    @Override
    public GeckoResult<PromptResponse> onTextPrompt(
            GeckoSession session,
            TextPrompt prompt
    ) {
        GeckoResult<PromptResponse> result = new GeckoResult<>();
        EditText input = new EditText(context);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setText(prompt.defaultValue);
        input.setSelectAllOnFocus(true);
        FrameLayout frame = new FrameLayout(context);
        int padding = Math.round(20 * context.getResources().getDisplayMetrics().density);
        frame.setPadding(padding, 0, padding, 0);
        frame.addView(input);
        new AlertDialog.Builder(context)
                .setTitle(emptyToNull(prompt.title))
                .setMessage(prompt.message)
                .setView(frame)
                .setPositiveButton(
                        android.R.string.ok,
                        (dialog, which) -> complete(
                                result,
                                prompt.confirm(input.getText().toString())
                        )
                )
                .setNegativeButton(android.R.string.cancel, null)
                .setOnDismissListener(dialog -> dismissIfOpen(result, prompt))
                .show();
        return result;
    }

    @Override
    public GeckoResult<PromptResponse> onChoicePrompt(
            GeckoSession session,
            ChoicePrompt prompt
    ) {
        GeckoResult<PromptResponse> result = new GeckoResult<>();
        List<ChoicePrompt.Choice> choices = new ArrayList<>();
        flatten(prompt.choices, choices);
        CharSequence[] labels = new CharSequence[choices.size()];
        boolean[] checked = new boolean[choices.size()];
        int selectedIndex = -1;
        for (int i = 0; i < choices.size(); i++) {
            labels[i] = choices.get(i).label;
            checked[i] = choices.get(i).selected;
            if (checked[i] && selectedIndex < 0) {
                selectedIndex = i;
            }
        }

        AlertDialog.Builder builder = new AlertDialog.Builder(context)
                .setTitle(emptyToNull(prompt.title != null ? prompt.title : prompt.message))
                .setOnDismissListener(dialog -> dismissIfOpen(result, prompt));
        if (prompt.type == ChoicePrompt.Type.MULTIPLE) {
            builder.setMultiChoiceItems(
                            labels,
                            checked,
                            (dialog, which, isChecked) -> checked[which] = isChecked
                    )
                    .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                        List<ChoicePrompt.Choice> picked = new ArrayList<>();
                        for (int i = 0; i < checked.length; i++) {
                            if (checked[i]) {
                                picked.add(choices.get(i));
                            }
                        }
                        complete(
                                result,
                                prompt.confirm(picked.toArray(new ChoicePrompt.Choice[0]))
                        );
                    })
                    .setNegativeButton(android.R.string.cancel, null);
        } else {
            builder.setSingleChoiceItems(labels, selectedIndex, (dialog, which) -> {
                ChoicePrompt.Choice choice = choices.get(which);
                if (!choice.disabled) {
                    complete(result, prompt.confirm(choice));
                    dialog.dismiss();
                }
            });
        }
        builder.show();
        return result;
    }

    @Override
    public GeckoResult<PromptResponse> onFilePrompt(
            GeckoSession session,
            FilePrompt prompt
    ) {
        if (prompt.type == FilePrompt.Type.FOLDER) {
            return GeckoResult.fromValue(prompt.dismiss());
        }
        GeckoResult<PromptResponse> result = new GeckoResult<>();
        filePicker.pick(
                FileTypes.pickerMimeTypes(prompt.mimeTypes),
                prompt.type == FilePrompt.Type.MULTIPLE,
                uris -> {
                    if (uris == null || uris.length == 0) {
                        dismissIfOpen(result, prompt);
                    } else if (prompt.type == FilePrompt.Type.MULTIPLE) {
                        complete(result, prompt.confirm(context, uris));
                    } else {
                        complete(result, prompt.confirm(context, uris[0]));
                    }
                }
        );
        return result;
    }

    private static void flatten(ChoicePrompt.Choice[] source, List<ChoicePrompt.Choice> out) {
        if (source == null) {
            return;
        }
        for (ChoicePrompt.Choice choice : source) {
            if (choice.items != null) {
                // Option group: list its options, not the group label.
                flatten(choice.items, out);
            } else if (!choice.separator) {
                out.add(choice);
            }
        }
    }

    /** Answers a prompt that no button has answered yet, e.g. back or tap outside. */
    private static void dismissIfOpen(
            GeckoResult<PromptResponse> result,
            GeckoSession.PromptDelegate.BasePrompt prompt
    ) {
        if (!prompt.isComplete()) {
            complete(result, prompt.dismiss());
        }
    }

    /** Completes a prompt once; later dismiss callbacks are ignored. */
    private static void complete(GeckoResult<PromptResponse> result, PromptResponse response) {
        try {
            result.complete(response);
        } catch (IllegalStateException alreadyCompleted) {
            // The dialog's dismiss listener runs after a button already answered.
        }
    }

    private static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }
}
