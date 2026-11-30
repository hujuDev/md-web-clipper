package dev.huju.mdclip.browser

import android.content.Context
import android.graphics.Typeface
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import dev.huju.mdclip.R
import dev.huju.mdclip.ui.Ui
import kotlin.math.max
import kotlin.math.roundToInt
import org.mozilla.geckoview.GeckoView

/**
 * The app's native browser chrome, built in code: the page with
 * pull-to-refresh, the clip view overlay, the load-state card, the progress
 * bar, the page tool row (Reader, Highlight, Clip/Page) and the bottom
 * toolbar with the address bar. The history and settings panels are made by
 * the activity and layered in here.
 *
 * It only builds and styles views; what the buttons do is up to [Actions].
 */
internal class BrowserChrome(
    private val context: Context,
    private val actions: Actions,
    historyPanel: View,
    settingsPanel: View,
) {
    interface Actions {
        fun onRefresh()

        fun onToggleReader()

        fun onToggleHighlighter()

        fun onAddressFocusChanged(hasFocus: Boolean)

        fun onAddressSubmitted()

        fun onPaste()

        fun onHome()

        fun onHistoryButton()

        fun onSettingsButton()

        fun onPageMenu(anchor: View)

        fun onSurfaceToggle()

        fun onCloseAuxiliaryPopup()
    }

    @JvmField val root: LinearLayout

    @JvmField val pageView = PullRefreshGeckoView(context)

    @JvmField val pageRefresh = SwipeRefreshLayout(context)

    /** The clip view overlay: a back header for extension pages over the popup's GeckoView. */
    @JvmField val popupContainer: View

    @JvmField val popupHeader: Ui.Header

    @JvmField val popupView = GeckoView(context)

    @JvmField val addressInput: EditText

    @JvmField val pasteButton: ImageButton

    /** The buttons that make way for paste while the address is being edited. */
    @JvmField val addressSideButtons: List<View>

    @JvmField val progress: ProgressBar

    @JvmField val surfaceToggleButton: Button

    @JvmField val pageToolsRow: LinearLayout

    @JvmField val readerChip: Button

    @JvmField val highlightChip: Button

    @JvmField val historyButton: ImageButton

    @JvmField val pageMenuButton: ImageButton

    @JvmField val settingsButton: ImageButton

    @JvmField val stateCard: LinearLayout

    @JvmField val stateTitle: TextView

    @JvmField val stateMessage: TextView

    @JvmField val stateSpinner: ProgressBar

    @JvmField val retryButton: Button

    init {
        root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(context.getColor(R.color.clipper_background))
        }

        val browserFrame = FrameLayout(context).apply {
            setBackgroundColor(context.getColor(R.color.clipper_background))
        }
        pageRefresh.setColorSchemeResources(R.color.clipper_primary)
        pageRefresh.setProgressBackgroundColorSchemeResource(R.color.clipper_surface)
        pageRefresh.setOnRefreshListener { actions.onRefresh() }
        pageRefresh.setOnChildScrollUpCallback { _, _ -> pageView.shouldBlockSwipeRefresh() }
        pageRefresh.addView(pageView, ViewGroup.LayoutParams(MATCH, MATCH))
        browserFrame.addView(pageRefresh, FrameLayout.LayoutParams(MATCH, MATCH))

        stateSpinner = ProgressBar(context)
        stateTitle = TextView(context).apply {
            setTextColor(context.getColor(R.color.clipper_text))
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        }
        stateMessage = TextView(context).apply {
            setTextColor(context.getColor(R.color.clipper_text_muted))
            textSize = 14f
            gravity = Gravity.CENTER
        }
        retryButton = primaryButton(context.getString(R.string.action_retry)).apply {
            setOnClickListener { actions.onRefresh() }
        }
        stateCard = createStateCard()
        browserFrame.addView(
            stateCard,
            FrameLayout.LayoutParams(MATCH, WRAP, Gravity.CENTER).apply {
                leftMargin = dp(28)
                rightMargin = dp(28)
            },
        )

        popupHeader = Ui.header(context, R.string.popup_back_to_clipper) { actions.onCloseAuxiliaryPopup() }
        popupContainer = createPopupContainer().apply { visibility = View.GONE }
        browserFrame.addView(popupContainer, FrameLayout.LayoutParams(MATCH, MATCH))

        historyPanel.visibility = View.GONE
        browserFrame.addView(historyPanel, FrameLayout.LayoutParams(MATCH, MATCH))
        settingsPanel.visibility = View.GONE
        browserFrame.addView(settingsPanel, FrameLayout.LayoutParams(MATCH, MATCH))

        root.addView(browserFrame, LinearLayout.LayoutParams(MATCH, 0, 1f))

        progress = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
        }
        root.addView(progress, LinearLayout.LayoutParams(MATCH, dp(3)))

        pageToolsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setBackgroundColor(context.getColor(R.color.clipper_surface))
        }
        readerChip = toolChip(R.drawable.ic_reader, R.string.tool_reader).apply {
            setOnClickListener { actions.onToggleReader() }
        }
        pageToolsRow.addView(readerChip, LinearLayout.LayoutParams(WRAP, dp(36)))
        highlightChip = toolChip(R.drawable.ic_highlight, R.string.tool_highlight).apply {
            setOnClickListener { actions.onToggleHighlighter() }
        }
        pageToolsRow.addView(highlightChip, LinearLayout.LayoutParams(WRAP, dp(36)).apply { marginStart = dp(8) })
        pageToolsRow.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
        root.addView(pageToolsRow, LinearLayout.LayoutParams(MATCH, WRAP))

        val bottomToolbar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            setBackgroundResource(R.drawable.bg_bottom_toolbar)
        }

        addressInput = createAddressInput()
        bottomToolbar.addView(addressInput, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(4) })

        pasteButton = toolbarButton(R.drawable.ic_paste, R.string.action_paste).apply {
            setOnClickListener { actions.onPaste() }
            visibility = View.GONE
        }
        bottomToolbar.addView(pasteButton, LinearLayout.LayoutParams(dp(44), dp(44)))

        val homeButton = toolbarButton(R.drawable.ic_home, R.string.action_home).apply {
            setOnClickListener { actions.onHome() }
        }
        bottomToolbar.addView(homeButton, LinearLayout.LayoutParams(dp(44), dp(44)))

        historyButton = toolbarButton(R.drawable.ic_history, R.string.action_history).apply {
            setOnClickListener { actions.onHistoryButton() }
        }
        bottomToolbar.addView(historyButton, LinearLayout.LayoutParams(dp(44), dp(44)))

        settingsButton = toolbarButton(R.drawable.ic_settings, R.string.action_settings).apply {
            setOnClickListener { actions.onSettingsButton() }
        }
        bottomToolbar.addView(settingsButton, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginStart = dp(2) })

        pageMenuButton = toolbarButton(R.drawable.ic_more, R.string.action_page_menu).apply {
            setOnClickListener { actions.onPageMenu(it) }
            visibility = View.GONE
        }
        bottomToolbar.addView(pageMenuButton, LinearLayout.LayoutParams(dp(40), dp(44)))

        // The main action: a labelled pill at the thumb end of the tool row.
        surfaceToggleButton = Button(context).apply {
            isAllCaps = false
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            stateListAnimator = null
            setPadding(dp(14), 0, dp(18), 0)
            compoundDrawablePadding = dp(6)
            setOnClickListener { actions.onSurfaceToggle() }
        }
        pageToolsRow.addView(surfaceToggleButton, LinearLayout.LayoutParams(WRAP, dp(36)))
        addressSideButtons = listOf(homeButton, historyButton, settingsButton)

        root.addView(bottomToolbar, LinearLayout.LayoutParams(MATCH, WRAP))
    }

    /** Styles Reader or Highlight for its current state; the label says what a tap does. */
    fun styleToolChip(chip: Button, active: Boolean, enabled: Boolean, onLabel: Int, offLabel: Int) {
        chip.isEnabled = enabled
        chip.isSelected = active
        val color = when {
            !enabled -> R.color.clipper_text_muted
            active -> R.color.clipper_primary
            else -> R.color.clipper_text
        }
        chip.setTextColor(context.getColor(color))
        val icon = context.getDrawable(chip.tag as Int)?.mutate()?.apply {
            setBounds(0, 0, dp(18), dp(18))
            setTint(context.getColor(color))
        }
        chip.setCompoundDrawablesRelative(icon, null, null, null)
        chip.contentDescription = context.getString(if (active) onLabel else offLabel)
        chip.tooltipText = chip.contentDescription
    }

    /**
     * The main button: a filled "Clip" pill on the page (grey until the page
     * can be clipped) and an outlined "Page" pill while the clipper is shown.
     */
    fun styleSurfaceToggle(websiteSelected: Boolean, enabled: Boolean) {
        val button = surfaceToggleButton
        button.isEnabled = enabled
        button.setText(if (websiteSelected) R.string.action_clip else R.string.action_page)
        button.contentDescription = context.getString(
            if (websiteSelected) R.string.action_show_clip else R.string.action_show_website,
        )
        button.tooltipText = button.contentDescription
        val textColor = when {
            !websiteSelected -> R.color.clipper_text
            enabled -> R.color.clipper_on_primary
            else -> R.color.clipper_text_muted
        }
        button.setBackgroundResource(if (websiteSelected) R.drawable.bg_clip_pill else R.drawable.bg_page_pill)
        button.setTextColor(context.getColor(textColor))
        val icon = context.getDrawable(if (websiteSelected) R.drawable.ic_clip else R.drawable.ic_website)
            ?.mutate()
            ?.apply {
                setBounds(0, 0, dp(20), dp(20))
                setTint(context.getColor(textColor))
            }
        button.setCompoundDrawablesRelative(icon, null, null, null)
        // Keep "Clip" and "Page" the same width so the button doesn't jump:
        // pad the shorter label so icon and text stay centred together.
        val paint = button.paint
        val clipWidth = paint.measureText(context.getString(R.string.action_clip))
        val pageWidth = paint.measureText(context.getString(R.string.action_page))
        val current = if (websiteSelected) clipWidth else pageWidth
        val extra = (max(clipWidth, pageWidth) - current).roundToInt()
        button.setPaddingRelative(dp(14) + extra / 2, 0, dp(18) + extra - extra / 2, 0)
    }

    private fun createAddressInput(): EditText = object : EditText(context) {
        override fun onKeyPreIme(keyCode: Int, event: KeyEvent): Boolean {
            // Back while typing leaves editing, like a browser address bar.
            if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP && hasFocus()) {
                clearFocus()
                return true
            }
            return super.onKeyPreIme(keyCode, event)
        }
    }.apply {
        setSelectAllOnFocus(true)
        setOnFocusChangeListener { _, hasFocus -> actions.onAddressFocusChanged(hasFocus) }
        isSingleLine = true
        setHint(R.string.address_hint)
        setTextColor(context.getColor(R.color.clipper_text))
        setHintTextColor(context.getColor(R.color.clipper_text_muted))
        textSize = 14f
        setBackgroundResource(R.drawable.bg_address)
        imeOptions = EditorInfo.IME_ACTION_GO
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        setOnEditorActionListener { _, actionId, event ->
            val keyboardGo = actionId == EditorInfo.IME_ACTION_GO
            val enter = event != null && event.action == KeyEvent.ACTION_DOWN && event.keyCode == KeyEvent.KEYCODE_ENTER
            if (keyboardGo || enter) {
                actions.onAddressSubmitted()
                true
            } else {
                false
            }
        }
    }

    private fun createStateCard(): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setBackgroundResource(R.drawable.bg_state_card)
        elevation = dp(8).toFloat()
        addView(stateSpinner, LinearLayout.LayoutParams(dp(34), dp(34)))
        addView(stateTitle, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) })
        addView(stateMessage, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(7) })
        addView(retryButton, LinearLayout.LayoutParams(MATCH, dp(48)).apply { topMargin = dp(16) })
    }

    private fun createPopupContainer(): View {
        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(context.getColor(R.color.clipper_surface))
            elevation = dp(16).toFloat()
        }
        popupHeader.view.visibility = View.GONE
        // The label reads "Back to …", so the whole bar goes back, not just the arrow.
        popupHeader.view.setBackgroundResource(R.drawable.bg_row)
        popupHeader.view.setOnClickListener { actions.onCloseAuxiliaryPopup() }
        popupHeader.title.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        panel.addView(popupHeader.view, LinearLayout.LayoutParams(MATCH, WRAP))

        val content = FrameLayout(context)
        popupView.setViewBackend(GeckoView.BACKEND_TEXTURE_VIEW)
        content.addView(popupView, FrameLayout.LayoutParams(MATCH, MATCH))
        panel.addView(content, LinearLayout.LayoutParams(MATCH, 0, 1f))
        return panel
    }

    private fun toolChip(iconResource: Int, labelResource: Int): Button = Button(context).apply {
        setText(labelResource)
        isAllCaps = false
        textSize = 14f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        minWidth = 0
        minimumWidth = 0
        minHeight = 0
        minimumHeight = 0
        stateListAnimator = null
        setBackgroundResource(R.drawable.bg_tool_chip)
        setPadding(dp(12), 0, dp(14), 0)
        compoundDrawablePadding = dp(6)
        tag = iconResource
    }

    private fun toolbarButton(iconResource: Int, labelResource: Int): ImageButton = ImageButton(context).apply {
        setImageResource(iconResource)
        setBackgroundResource(R.drawable.bg_toolbar_button)
        contentDescription = context.getString(labelResource)
        tooltipText = context.getString(labelResource)
        setPadding(dp(10), dp(10), dp(10), dp(10))
    }

    private fun primaryButton(label: String): Button = Button(context).apply {
        text = label
        textSize = 13f
        isAllCaps = false
        minWidth = 0
        minimumWidth = 0
        setPadding(dp(7), 0, dp(7), 0)
        setBackgroundResource(R.drawable.bg_button_primary)
        setTextColor(context.getColor(android.R.color.white))
        typeface = Typeface.DEFAULT_BOLD
        elevation = dp(2).toFloat()
    }

    private fun dp(value: Int): Int = Ui.dp(context, value.toFloat())

    private companion object {
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
    }
}
