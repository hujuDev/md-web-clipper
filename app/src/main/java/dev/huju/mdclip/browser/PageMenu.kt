package dev.huju.mdclip.browser

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Parcelable
import android.view.View
import android.widget.PopupMenu
import android.widget.Toast
import androidx.core.net.toUri
import dev.huju.mdclip.MainActivity
import dev.huju.mdclip.R

/** The page's overflow menu: open in the default browser, share or copy the link. */
internal class PageMenu(private val activity: Activity) {
    fun show(anchor: View, url: String, title: String?) {
        val menu = PopupMenu(activity, anchor)
        menu.menu.add(0, OPEN_IN_BROWSER, 0, R.string.menu_open_in_browser)
        menu.menu.add(0, SHARE, 1, R.string.menu_share_link)
        menu.menu.add(0, COPY, 2, R.string.menu_copy_link)
        menu.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                OPEN_IN_BROWSER -> openInBrowser(url)
                SHARE -> share(url, title)
                COPY -> copy(url)
                else -> return@setOnMenuItemClickListener false
            }
            true
        }
        menu.show()
    }

    /**
     * Hands the page to the user's default browser: the app Android picks for
     * a plain web link. If that is this app or the "choose an app" screen,
     * a chooser without this app is shown instead.
     */
    private fun openInBrowser(url: String) {
        val view = Intent(Intent.ACTION_VIEW, url.toUri()).addCategory(Intent.CATEGORY_BROWSABLE)
        val preferred = activity.packageManager.resolveActivity(view, PackageManager.MATCH_DEFAULT_ONLY)
        val browser = preferred?.activityInfo?.packageName
        try {
            if (browser != null && browser != activity.packageName && browser != "android") {
                activity.startActivity(Intent(view).setPackage(browser))
                return
            }
            val excluded = arrayOf<Parcelable>(ComponentName(activity, MainActivity::class.java))
            activity.startActivity(
                Intent.createChooser(view, activity.getString(R.string.menu_open_in_browser))
                    .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, excluded),
            )
        } catch (error: ActivityNotFoundException) {
            Toast.makeText(activity, R.string.toast_no_browser, Toast.LENGTH_SHORT).show()
        }
    }

    private fun share(url: String, title: String?) {
        val share = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url)
        if (!title.isNullOrBlank()) {
            share.putExtra(Intent.EXTRA_SUBJECT, title)
        }
        activity.startActivity(Intent.createChooser(share, null))
    }

    private fun copy(url: String) {
        val clipboard = activity.getSystemService(ClipboardManager::class.java) ?: return
        clipboard.setPrimaryClip(ClipData.newRawUri(null, url.toUri()))
        // Android 13+ shows its own copy confirmation.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            Toast.makeText(activity, R.string.toast_link_copied, Toast.LENGTH_SHORT).show()
        }
    }

    private companion object {
        const val OPEN_IN_BROWSER = 1
        const val SHARE = 2
        const val COPY = 3
    }
}
