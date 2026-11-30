package dev.huju.mdclip.browser

import android.app.AlertDialog
import android.content.Context
import android.net.Uri
import android.text.InputType
import android.widget.EditText
import android.widget.FrameLayout
import java.util.function.Consumer
import kotlin.math.roundToInt
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.PromptDelegate.AlertPrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.BasePrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.ButtonPrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.ChoicePrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.FilePrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.PromptResponse
import org.mozilla.geckoview.GeckoSession.PromptDelegate.TextPrompt

/**
 * Shows web page dialogs as Android dialogs.
 *
 * Without a prompt delegate GeckoView dismisses `alert()`, `confirm()`,
 * `<select>` menus and file inputs on its own, so the clipper's settings page
 * could not confirm an import or pick a file.
 */
internal class WebPrompts(private val context: Context, private val filePicker: FilePicker) :
    GeckoSession.PromptDelegate {
    /** Opens the system document picker on behalf of a file input. */
    fun interface FilePicker {
        fun pick(mimeTypes: Array<String>, multiple: Boolean, onResult: Consumer<Array<Uri>?>)
    }

    override fun onAlertPrompt(session: GeckoSession, prompt: AlertPrompt): GeckoResult<PromptResponse> {
        val result = GeckoResult<PromptResponse>()
        AlertDialog.Builder(context)
            .setTitle(emptyToNull(prompt.title))
            .setMessage(prompt.message)
            .setPositiveButton(android.R.string.ok, null)
            .setOnDismissListener { dismissIfOpen(result, prompt) }
            .show()
        return result
    }

    override fun onButtonPrompt(session: GeckoSession, prompt: ButtonPrompt): GeckoResult<PromptResponse> {
        val result = GeckoResult<PromptResponse>()
        AlertDialog.Builder(context)
            .setTitle(emptyToNull(prompt.title))
            .setMessage(prompt.message)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                complete(result, prompt.confirm(ButtonPrompt.Type.POSITIVE))
            }
            .setNegativeButton(android.R.string.cancel) { _, _ ->
                complete(result, prompt.confirm(ButtonPrompt.Type.NEGATIVE))
            }
            .setOnDismissListener { dismissIfOpen(result, prompt) }
            .show()
        return result
    }

    override fun onTextPrompt(session: GeckoSession, prompt: TextPrompt): GeckoResult<PromptResponse> {
        val result = GeckoResult<PromptResponse>()
        val input = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_TEXT
            setText(prompt.defaultValue)
            setSelectAllOnFocus(true)
        }
        val padding = (20 * context.resources.displayMetrics.density).roundToInt()
        val frame = FrameLayout(context).apply {
            setPadding(padding, 0, padding, 0)
            addView(input)
        }
        AlertDialog.Builder(context)
            .setTitle(emptyToNull(prompt.title))
            .setMessage(prompt.message)
            .setView(frame)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                complete(result, prompt.confirm(input.text.toString()))
            }
            .setNegativeButton(android.R.string.cancel, null)
            .setOnDismissListener { dismissIfOpen(result, prompt) }
            .show()
        return result
    }

    override fun onChoicePrompt(session: GeckoSession, prompt: ChoicePrompt): GeckoResult<PromptResponse> {
        val result = GeckoResult<PromptResponse>()
        val choices = ArrayList<ChoicePrompt.Choice>()
        flatten(prompt.choices, choices)
        val labels = Array<CharSequence>(choices.size) { choices[it].label }
        val checked = BooleanArray(choices.size) { choices[it].selected }
        val selectedIndex = checked.indexOfFirst { it }

        val builder = AlertDialog.Builder(context)
            .setTitle(emptyToNull(prompt.title ?: prompt.message))
            .setOnDismissListener { dismissIfOpen(result, prompt) }
        if (prompt.type == ChoicePrompt.Type.MULTIPLE) {
            builder
                .setMultiChoiceItems(labels, checked) { _, which, isChecked -> checked[which] = isChecked }
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    val picked = choices.filterIndexed { index, _ -> checked[index] }
                    complete(result, prompt.confirm(picked.toTypedArray()))
                }
                .setNegativeButton(android.R.string.cancel, null)
        } else {
            builder.setSingleChoiceItems(labels, selectedIndex) { dialog, which ->
                val choice = choices[which]
                if (!choice.disabled) {
                    complete(result, prompt.confirm(choice))
                    dialog.dismiss()
                }
            }
        }
        builder.show()
        return result
    }

    override fun onFilePrompt(session: GeckoSession, prompt: FilePrompt): GeckoResult<PromptResponse> {
        if (prompt.type == FilePrompt.Type.FOLDER) {
            return GeckoResult.fromValue(prompt.dismiss())
        }
        val result = GeckoResult<PromptResponse>()
        val multiple = prompt.type == FilePrompt.Type.MULTIPLE
        filePicker.pick(FileTypes.pickerMimeTypes(prompt.mimeTypes), multiple) { uris ->
            when {
                uris.isNullOrEmpty() -> dismissIfOpen(result, prompt)
                multiple -> complete(result, prompt.confirm(context, uris))
                else -> complete(result, prompt.confirm(context, uris[0]))
            }
        }
        return result
    }

    private companion object {
        fun flatten(source: Array<ChoicePrompt.Choice>?, out: MutableList<ChoicePrompt.Choice>) {
            for (choice in source.orEmpty()) {
                if (choice.items != null) {
                    // Option group: list its options, not the group label.
                    flatten(choice.items, out)
                } else if (!choice.separator) {
                    out.add(choice)
                }
            }
        }

        /** Answers a prompt that no button has answered yet, e.g. back or tap outside. */
        fun dismissIfOpen(result: GeckoResult<PromptResponse>, prompt: BasePrompt) {
            if (!prompt.isComplete) {
                complete(result, prompt.dismiss())
            }
        }

        /** Completes a prompt once; later dismiss callbacks are ignored. */
        fun complete(result: GeckoResult<PromptResponse>, response: PromptResponse) {
            try {
                result.complete(response)
            } catch (alreadyCompleted: IllegalStateException) {
                // The dialog's dismiss listener runs after a button already answered.
            }
        }

        fun emptyToNull(value: String?): String? = if (value.isNullOrEmpty()) null else value
    }
}
