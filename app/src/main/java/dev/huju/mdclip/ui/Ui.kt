package dev.huju.mdclip.ui

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import dev.huju.mdclip.R
import kotlin.math.max
import kotlin.math.roundToInt

/** Shared building blocks for the native panels: header bar, labels, dividers. */
internal object Ui {
    private val MEDIUM: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)

    @JvmStatic
    fun dp(context: Context, value: Float): Int = (value * context.resources.displayMetrics.density).roundToInt()

    /** A flat header: back arrow, title, and room for trailing actions. */
    class Header(@JvmField val view: LinearLayout, @JvmField val back: ImageButton, @JvmField val title: TextView) {
        fun addAction(action: View) {
            view.addView(
                action,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(view.context, 44f)),
            )
        }
    }

    @JvmStatic
    fun header(context: Context, titleResource: Int, onBack: View.OnClickListener): Header {
        val bar = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(context, 4f), dp(context, 6f), dp(context, 8f), dp(context, 6f))
            setBackgroundColor(context.getColor(R.color.clipper_background))
        }

        val back = ImageButton(context).apply {
            setImageResource(R.drawable.ic_back)
            setBackgroundResource(R.drawable.bg_toolbar_button)
            contentDescription = context.getString(R.string.action_back)
            tooltipText = context.getString(R.string.action_back)
            setOnClickListener(onBack)
        }
        bar.addView(back, LinearLayout.LayoutParams(dp(context, 48f), dp(context, 48f)))

        val title = TextView(context).apply {
            setText(titleResource)
            setTextColor(context.getColor(R.color.clipper_text))
            textSize = 20f
            typeface = MEDIUM
        }
        val titleParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        titleParams.marginStart = dp(context, 6f)
        bar.addView(title, titleParams)
        return Header(bar, back, title)
    }

    /** A borderless text button in the accent colour. */
    @JvmStatic
    fun textButton(context: Context, textResource: Int): Button = Button(context).apply {
        setText(textResource)
        isAllCaps = false
        textSize = 15f
        setTextColor(context.getColor(R.color.clipper_primary))
        typeface = MEDIUM
        setBackgroundResource(R.drawable.bg_toolbar_button)
        minWidth = 0
        minimumWidth = 0
        minHeight = 0
        minimumHeight = 0
        stateListAnimator = null
        setPadding(dp(context, 14f), 0, dp(context, 14f), 0)
    }

    /** A small uppercase section label. */
    @JvmStatic
    fun sectionLabel(context: Context, text: CharSequence?): TextView = TextView(context).apply {
        this.text = text
        isAllCaps = true
        letterSpacing = 0.06f
        textSize = 12f
        typeface = MEDIUM
        setTextColor(context.getColor(R.color.clipper_text_muted))
        setPadding(dp(context, 20f), dp(context, 18f), dp(context, 20f), dp(context, 6f))
    }

    /** A hairline divider, inset from the start. */
    @JvmStatic
    fun divider(context: Context, insetStartDp: Int): View = View(context).apply {
        setBackgroundColor(context.getColor(R.color.clipper_border))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, max(1, dp(context, 0.7f)))
            .apply { marginStart = dp(context, insetStartDp.toFloat()) }
    }

    @JvmStatic
    fun text(context: Context, value: CharSequence?, sizeSp: Float, colorResource: Int): TextView =
        TextView(context).apply {
            text = value
            textSize = sizeSp
            setTextColor(context.getColor(colorResource))
        }
}
