package dev.huju.mdclip.settings

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import dev.huju.mdclip.R
import dev.huju.mdclip.ui.Ui

/** Native settings and nested about surface layered above GeckoView. */
@SuppressLint("ViewConstructor")
internal class SettingsPanel(
    context: Context,
    private val versionName: String?,
    private var themeMode: AppSettings.ThemeMode,
    private var vaultFolderLabel: String?,
    private var autoOpenClipper: Boolean,
    private var openInReader: Boolean,
    private var settingsFileLabel: String?,
    private val listener: Listener,
) : LinearLayout(context) {
    interface Listener {
        fun onClose()

        fun onThemeSelected(mode: AppSettings.ThemeMode)

        fun onChooseVaultFolder()

        fun onClearVaultFolder()

        /** Opens the clipper's own settings page at a section, e.g. "reader". */
        fun onOpenClipperSettings(section: String?)

        fun onAutoOpenClipperChanged(enabled: Boolean)

        fun onOpenInReaderChanged(enabled: Boolean)

        /** On: let the user create or pick a file. Off: stop following it. */
        fun onSettingsFileSyncChanged(enabled: Boolean)

        fun onChangeSettingsFile()
    }

    private val header: Ui.Header
    private val content: LinearLayout
    private var showingAbout = false

    init {
        orientation = VERTICAL
        setBackgroundColor(context.getColor(R.color.clipper_background))
        elevation = dp(16).toFloat()

        header = Ui.header(context, R.string.settings_title) {
            if (!navigateBack()) {
                listener.onClose()
            }
        }
        addView(header.view, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val scroll = ScrollView(context).apply {
            isFillViewport = true
            clipToPadding = false
        }
        content = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(0, 0, 0, dp(28))
        }
        scroll.addView(
            content,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        addView(scroll, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        showSettings()
    }

    fun showSettings() {
        showingAbout = false
        header.title.setText(R.string.settings_title)
        content.removeAllViews()

        // Two groups: the Web Clipper's own settings (shared with the browser
        // extension), then everything that only exists in this app, including
        // syncing those clipper settings through a file.
        content.addView(
            groupHeader(
                R.drawable.ic_clip,
                R.string.settings_group_clipper,
                R.string.settings_group_clipper_summary,
                false,
            ),
        )
        content.addView(createClipperButton())

        content.addView(
            groupHeader(R.drawable.ic_phone, R.string.settings_group_app, R.string.settings_group_app_summary, true),
        )
        content.addView(Ui.sectionLabel(context, string(R.string.settings_appearance)))
        content.addView(createThemeSwitch())

        content.addView(Ui.sectionLabel(context, string(R.string.settings_vault_section)))
        content.addView(
            row(string(R.string.settings_vault_title), vaultFolderLabel ?: string(R.string.settings_vault_none)) {
                listener.onChooseVaultFolder()
            },
        )
        if (vaultFolderLabel != null) {
            content.addView(Ui.divider(context, 20))
            val clear = Ui.textButton(context, R.string.settings_vault_clear).apply {
                setTextColor(context.getColor(R.color.clipper_error))
                gravity = Gravity.CENTER_VERTICAL or Gravity.START
                setPadding(dp(20), 0, dp(20), 0)
                setBackgroundResource(R.drawable.bg_row)
                setOnClickListener { listener.onClearVaultFolder() }
            }
            content.addView(clear, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)))
        }
        content.addView(
            Ui.text(context, string(R.string.settings_vault_summary), 13f, R.color.clipper_text_muted).apply {
                setLineSpacing(0f, 1.12f)
                setPadding(dp(20), dp(6), dp(20), 0)
            },
        )

        content.addView(Ui.sectionLabel(context, string(R.string.settings_sync_section)))
        val fileLabel = settingsFileLabel
        content.addView(
            switchRow(
                string(R.string.settings_file_title),
                if (fileLabel != null) {
                    context.getString(R.string.settings_file_following, fileLabel)
                } else {
                    string(R.string.settings_file_summary)
                },
                fileLabel != null,
            ) { listener.onSettingsFileSyncChanged(it) },
        )
        if (fileLabel != null) {
            content.addView(Ui.divider(context, 20))
            content.addView(
                row(string(R.string.settings_file_change_title), string(R.string.settings_file_change_summary)) {
                    listener.onChangeSettingsFile()
                },
            )
        }

        content.addView(Ui.sectionLabel(context, string(R.string.settings_opening_section)))
        content.addView(
            switchRow(
                string(R.string.settings_auto_open_title),
                string(R.string.settings_auto_open_summary),
                autoOpenClipper,
            ) { enabled ->
                autoOpenClipper = enabled
                listener.onAutoOpenClipperChanged(enabled)
            },
        )
        content.addView(Ui.divider(context, 20))
        content.addView(
            switchRow(
                string(R.string.settings_reader_title),
                string(R.string.settings_reader_summary),
                openInReader,
            ) { enabled ->
                openInReader = enabled
                listener.onOpenInReaderChanged(enabled)
            },
        )

        content.addView(Ui.sectionLabel(context, string(R.string.settings_about_section)))
        content.addView(
            row(string(R.string.settings_about_title), context.getString(R.string.about_version, versionName)) {
                showAbout()
            },
        )
    }

    /** Updates the followed settings file; null means sync is off. */
    fun setSettingsFileLabel(label: String?) {
        settingsFileLabel = label
        if (!showingAbout) {
            showSettings()
        }
    }

    /** Updates the shown vault folder; null means none is granted. */
    fun setVaultFolderLabel(label: String?) {
        vaultFolderLabel = label
        if (!showingAbout) {
            showSettings()
        }
    }

    fun showAbout() {
        showingAbout = true
        header.title.setText(R.string.about_title)
        content.removeAllViews()
        content.addView(createAboutPage())
        focusForAccessibility()
    }

    fun navigateBack(): Boolean {
        if (!showingAbout) {
            return false
        }
        showSettings()
        return true
    }

    fun focusForAccessibility() {
        header.back.requestFocus()
        header.back.sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_FOCUSED)
    }

    /**
     * A group heading: larger than the section labels below it, with an icon
     * and a one-line explanation. [separated] adds a rule above it.
     */
    private fun groupHeader(iconResource: Int, title: Int, summary: Int, separated: Boolean): View {
        val group = LinearLayout(context).apply { orientation = VERTICAL }
        if (separated) {
            val rule = View(context).apply { setBackgroundColor(context.getColor(R.color.clipper_border)) }
            val ruleParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
            ruleParams.topMargin = dp(28)
            group.addView(rule, ruleParams)
        }
        val heading = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(if (separated) 22 else 16), dp(20), 0)
        }
        val icon = ImageView(context).apply {
            setImageResource(iconResource)
            imageTintList = ColorStateList.valueOf(context.getColor(R.color.clipper_primary))
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val iconParams = LayoutParams(dp(24), dp(24))
        iconParams.marginEnd = dp(12)
        heading.addView(icon, iconParams)
        val titleView = Ui.text(context, string(title), 20f, R.color.clipper_text).apply {
            typeface = Typeface.DEFAULT_BOLD
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                isAccessibilityHeading = true
            }
        }
        heading.addView(titleView)
        group.addView(heading)
        group.addView(
            Ui.text(context, string(summary), 13f, R.color.clipper_text_muted).apply {
                setLineSpacing(0f, 1.12f)
                setPadding(dp(56), dp(2), dp(20), 0)
            },
        )
        return group
    }

    /** A real button, so it's clearly the way into the clipper's own settings. */
    private fun createClipperButton(): View {
        val primary = context.getColor(R.color.clipper_primary)
        fun tinted(resource: Int) = context.getDrawable(resource)?.mutate()?.apply {
            setTint(primary)
            setBounds(0, 0, dp(20), dp(20))
        }
        return Ui.textButton(context, R.string.settings_clipper_open).apply {
            setBackgroundResource(R.drawable.bg_soft_button)
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            setPadding(dp(14), 0, dp(14), 0)
            compoundDrawablePadding = dp(10)
            setCompoundDrawablesRelative(
                tinted(R.drawable.ic_settings),
                null,
                tinted(R.drawable.ic_chevron_right),
                null,
            )
            setOnClickListener { listener.onOpenClipperSettings(null) }
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)).apply {
                setMargins(dp(16), dp(14), dp(16), dp(4))
            }
        }
    }

    /** A two-line row with an on/off switch; tapping anywhere toggles it. */
    private fun switchRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit): View {
        val row = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(64)
            setPadding(dp(20), dp(10), dp(14), dp(10))
            setBackgroundResource(R.drawable.bg_row)
        }
        row.addView(twoLineText(title, subtitle), LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        val toggle = Switch(context).apply {
            isChecked = checked
            thumbTintList = ColorStateList(
                states,
                intArrayOf(context.getColor(R.color.clipper_primary), context.getColor(R.color.clipper_text_muted)),
            )
            trackTintList = ColorStateList(
                states,
                intArrayOf(context.getColor(R.color.clipper_primary), context.getColor(R.color.clipper_border_strong)),
            )
            contentDescription = title
            setOnCheckedChangeListener { _, isChecked -> onChange(isChecked) }
        }
        val toggleParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        toggleParams.marginStart = dp(12)
        row.addView(toggle, toggleParams)
        row.setOnClickListener { toggle.toggle() }
        return row
    }

    /** A tappable two-line row with a chevron. */
    private fun row(title: String, subtitle: String, onClick: OnClickListener): View {
        val row = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(64)
            setPadding(dp(20), dp(10), dp(14), dp(10))
            setBackgroundResource(R.drawable.bg_row)
            setOnClickListener(onClick)
        }
        row.addView(twoLineText(title, subtitle), LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val chevron = ImageView(context).apply {
            setImageResource(R.drawable.ic_chevron_right)
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val chevronParams = LayoutParams(dp(20), dp(20))
        chevronParams.marginStart = dp(8)
        row.addView(chevron, chevronParams)
        row.contentDescription = "$title, $subtitle"
        return row
    }

    private fun twoLineText(title: String, subtitle: String): LinearLayout {
        val text = LinearLayout(context).apply { orientation = VERTICAL }
        text.addView(Ui.text(context, title, 16f, R.color.clipper_text))
        val subtitleParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        subtitleParams.topMargin = dp(2)
        text.addView(Ui.text(context, subtitle, 13f, R.color.clipper_text_muted), subtitleParams)
        return text
    }

    /** System / Light / Dark as one segmented switch. */
    private fun createThemeSwitch(): View {
        val group = LinearLayout(context).apply {
            setBackgroundResource(R.drawable.bg_segment_group)
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        addSegment(group, R.string.settings_theme_system, AppSettings.ThemeMode.SYSTEM)
        addSegment(group, R.string.settings_theme_light, AppSettings.ThemeMode.LIGHT)
        addSegment(group, R.string.settings_theme_dark, AppSettings.ThemeMode.DARK)

        val wrapper = LinearLayout(context).apply { setPadding(dp(20), dp(6), dp(20), dp(6)) }
        wrapper.addView(group, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)))
        return wrapper
    }

    private fun addSegment(group: LinearLayout, labelResource: Int, mode: AppSettings.ThemeMode) {
        val selected = mode == themeMode
        val segment = Ui.text(context, string(labelResource), 14f, R.color.clipper_text).apply {
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.bg_segment)
            isSelected = selected
            typeface = Typeface.create(if (selected) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
            if (!selected) {
                setTextColor(context.getColor(R.color.clipper_text_muted))
            }
            accessibilityDelegate = object : AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.isCheckable = true
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
                        info.setChecked(
                            if (host.isSelected) {
                                AccessibilityNodeInfo.CHECKED_STATE_TRUE
                            } else {
                                AccessibilityNodeInfo.CHECKED_STATE_FALSE
                            },
                        )
                    } else {
                        @Suppress("DEPRECATION")
                        info.isChecked = host.isSelected
                    }
                }
            }
            setOnClickListener {
                if (mode == themeMode) {
                    return@setOnClickListener
                }
                themeMode = mode
                showSettings()
                listener.onThemeSelected(mode)
            }
        }
        group.addView(segment, LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
    }

    private fun createAboutPage(): LinearLayout {
        val page = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(28), dp(32), dp(28), dp(16))
        }

        val icon = ImageView(context).apply {
            setImageResource(R.drawable.ic_launcher)
            contentDescription = null
        }
        page.addView(icon, LayoutParams(dp(76), dp(76)))

        val name = Ui.text(context, string(R.string.app_name), 22f, R.color.clipper_text).apply {
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
        }
        page.addView(name, wrapContent(topMarginDp = 16))
        page.addView(centered(context.getString(R.string.about_version, versionName)), wrapContent(topMarginDp = 4))
        page.addView(centered(string(R.string.about_description)), wrapContent(topMarginDp = 18))
        page.addView(centered(string(R.string.about_privacy)), wrapContent(topMarginDp = 14))
        return page
    }

    private fun centered(text: String): TextView = Ui.text(context, text, 14f, R.color.clipper_text_muted).apply {
        gravity = Gravity.CENTER
        setLineSpacing(0f, 1.12f)
    }

    private fun wrapContent(topMarginDp: Int): LayoutParams =
        LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(topMarginDp)
        }

    private fun string(resource: Int): String = context.getString(resource)

    private fun dp(value: Int): Int = Ui.dp(context, value.toFloat())
}
