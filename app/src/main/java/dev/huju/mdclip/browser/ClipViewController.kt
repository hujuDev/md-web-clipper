package dev.huju.mdclip.browser

import android.os.Handler
import android.util.Log
import android.view.View
import dev.huju.mdclip.R
import dev.huju.mdclip.util.LOG_TAG
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession

/**
 * The clip view: the bundled clipper's popup layered over the page, and the
 * extension pages (clipper settings, tabs it opens) shown in its place.
 *
 * It owns which surface is selected, the popup's Gecko session, the sessions
 * Gecko has not shown yet, and the [ClipContext] the popup was opened for.
 * The activity keeps the page session and decides when the clipper may open;
 * [Host] is what this class needs from it.
 */
internal class ClipViewController(
    private val chrome: BrowserChrome,
    private val page: PageState,
    private val uiHandler: Handler,
    private val host: Host,
) {
    interface Host {
        /** A new, non-primary session with the page's delegates; [open] false leaves opening to Gecko. */
        fun createSession(clipContext: ClipContext?, open: Boolean): GeckoSession

        /** Lets the clipper extension see [session] as a tab, once the extension is installed. */
        fun registerSessionDelegates(session: GeckoSession)

        /** The clip context [session] was created or last navigated with. */
        fun clipContextOf(session: GeckoSession): ClipContext?

        fun isDestroying(): Boolean

        fun hideHistory()

        fun showStatus(messageResource: Int)

        /** The surface or popup changed: restyle the toggle and show or hide the popup. */
        fun onClipViewChanged()
    }

    enum class Surface {
        WEBSITE,
        CLIP,
    }

    var surface = Surface.WEBSITE

    /** The request the next popup callback belongs to, set when the user taps Clip. */
    var pendingContext: ClipContext? = null

    /** The request the popup showing now belongs to. */
    var activeContext: ClipContext? = null
        private set

    private var session: GeckoSession? = null

    /** Sessions Gecko asked for (tabs.create, window.open) and not shown yet. */
    private val detachedSessions = ArrayList<GeckoSession>()

    /** The popup shows an extension page (settings…) rather than the clipper. */
    var isAuxiliary = false
        private set

    /** That page was opened from the clip view, so closing it reopens the clipper. */
    var auxiliaryReturnsToClip = false
        private set

    /** The extension page was opened from the app's Settings; back returns there. */
    var auxiliaryReturnsToSettings = false
        private set

    val hasSession: Boolean get() = session != null

    fun isPopupSession(session: GeckoSession): Boolean = session === this.session

    /** The clipper for the current document is open in the popup (shown or not). */
    fun isReady(): Boolean {
        val session = session ?: return false
        return session.isOpen &&
            chrome.popupView.session === session &&
            page.isCurrentClipContext(activeContext)
    }

    fun isVisible(): Boolean = surface == Surface.CLIP && isReady() && chrome.popupContainer.visibility == View.VISIBLE

    fun setSessionActive(active: Boolean) {
        // Rendering activity is separate from the WebExtension's logical
        // active tab. The pageSession must remain the tab queried by the
        // popup; otherwise it would try to clip its own moz-extension page.
        session?.takeIf { it.isOpen }?.setActive(active)
    }

    /** Reloads an open clipper, for example so it shows new templates. */
    fun reload() {
        session?.takeIf { it.isOpen }?.reload()
    }

    /** The extension page now in the popup came from the app's Settings. */
    fun markReturnsToSettings() {
        auxiliaryReturnsToSettings = true
        setAuxiliary(true, false)
    }

    // --- Popup sessions ---------------------------------------------------

    /** Gecko's onTogglePopup: the clipper's action asked to show or hide the popup. */
    fun togglePopup(): GeckoResult<GeckoSession>? {
        if (isReady()) {
            surface = Surface.CLIP
            host.onClipViewChanged()
            return GeckoResult.fromValue(session)
        }
        return createExtensionPopupSession()
    }

    /** Gecko's onOpenPopup. */
    fun openPopup(): GeckoResult<GeckoSession>? {
        if (isReady()) {
            if (surface == Surface.CLIP) {
                host.onClipViewChanged()
            }
            return GeckoResult.fromValue(session)
        }
        return createExtensionPopupSession()
    }

    private fun createExtensionPopupSession(): GeckoResult<GeckoSession>? {
        val popupContext = pendingContext
        if (popupContext == null) {
            surface = Surface.WEBSITE
            host.onClipViewChanged()
            Log.d(LOG_TAG, "Ignoring popup callback without a current native request")
            return null
        }
        pendingContext = null
        val showWhenReady = surface == Surface.CLIP
        releaseSession()
        val session = host.createSession(popupContext, true)
        this.session = session
        activeContext = popupContext
        host.registerSessionDelegates(session)
        attach(session, showWhenReady)
        if (showWhenReady) {
            host.showStatus(R.string.status_clipper_open)
        }
        return GeckoResult.fromValue(session)
    }

    /**
     * A session for GeckoView to open itself (tabs.create, window.open).
     * GeckoView requires it unopened, and fails the request otherwise
     * ("tabs.create is not supported"). Shown in the popup once Gecko has
     * opened it.
     */
    fun createPendingSession(clipContext: ClipContext?): GeckoSession {
        val session = host.createSession(clipContext, false)
        detachedSessions.add(session)
        showWhenOpen(session, 0)
        return session
    }

    private fun showWhenOpen(session: GeckoSession, attempt: Int) {
        uiHandler.postDelayed({
            if (host.isDestroying() || !detachedSessions.contains(session)) {
                return@postDelayed
            }
            when {
                session.isOpen -> {
                    host.registerSessionDelegates(session)
                    showInPopup(session)
                }
                attempt < 100 -> showWhenOpen(session, attempt + 1)
                else -> {
                    Log.w(LOG_TAG, "A new tab was never opened by Gecko")
                    detachedSessions.remove(session)
                }
            }
        }, 30)
    }

    /** An open session for an extension page the app loads itself. */
    fun createDetachedSession(clipContext: ClipContext?): GeckoSession {
        val session = host.createSession(clipContext, true)
        detachedSessions.add(session)
        host.registerSessionDelegates(session)
        return session
    }

    /** Shows an extension page (settings, new tab) in place of the clipper. */
    fun showInPopup(session: GeckoSession) {
        val fromClip = auxiliaryReturnsToClip ||
            (!isAuxiliary && this.session != null && surface == Surface.CLIP)
        attach(session, true)
        setAuxiliary(true, fromClip)
    }

    private fun attach(session: GeckoSession, show: Boolean) {
        if (show) {
            host.hideHistory()
        }
        setAuxiliary(false, false)
        val sessionContext = host.clipContextOf(session)
        val popupView = chrome.popupView
        if (popupView.session !== session) {
            val old = popupView.releaseSession()
            if (old != null && old.isOpen) {
                old.close()
            }
            popupView.setSession(session)
        }
        detachedSessions.remove(session)
        this.session = session
        activeContext = sessionContext
        popupView.coverUntilFirstPaint(popupView.context.getColor(R.color.clipper_surface))
        if (show) {
            surface = Surface.CLIP
        }
        host.onClipViewChanged()
    }

    private fun setAuxiliary(auxiliary: Boolean, returnsToClip: Boolean) {
        isAuxiliary = auxiliary
        auxiliaryReturnsToClip = auxiliary && returnsToClip
        if (!auxiliary) {
            auxiliaryReturnsToSettings = false
        }
        chrome.popupHeader.title.setText(
            when {
                auxiliaryReturnsToSettings -> R.string.popup_back_to_settings
                auxiliaryReturnsToClip -> R.string.popup_back_to_clipper
                else -> R.string.action_back
            },
        )
        chrome.popupHeader.view.visibility = if (auxiliary) View.VISIBLE else View.GONE
    }

    // --- Closing ----------------------------------------------------------

    /** A non-primary session asked to close, crashed or was killed. */
    fun dismiss(session: GeckoSession) {
        if (session === this.session || chrome.popupView.session === session) {
            discard()
            return
        }
        detachedSessions.remove(session)
        if (session.isOpen) {
            session.close()
        }
    }

    /** Gecko's onCloseTab; denies sessions that aren't the popup's. */
    fun closeTab(session: GeckoSession): GeckoResult<AllowOrDeny> {
        if (session === this.session) {
            discard()
            return GeckoResult.allow()
        }
        if (detachedSessions.remove(session)) {
            if (session.isOpen) {
                session.close()
            }
            return GeckoResult.allow()
        }
        return GeckoResult.deny()
    }

    /** Closes the popup and forgets its request; the page shows again. */
    fun discard() {
        pendingContext = null
        releaseSession()
        surface = Surface.WEBSITE
        host.onClipViewChanged()
    }

    /** The activity is going away: close the popup and every session not shown yet. */
    fun destroy() {
        discard()
        for (session in detachedSessions) {
            if (session.isOpen) {
                session.close()
            }
        }
        detachedSessions.clear()
    }

    private fun releaseSession() {
        setAuxiliary(false, false)
        chrome.popupContainer.visibility = View.GONE
        val released = chrome.popupView.releaseSession()
        if (released != null) {
            detachedSessions.remove(released)
            if (released.isOpen) {
                released.setActive(false)
                released.close()
            }
        }
        val popup = session
        if (popup != null && popup !== released && popup.isOpen) {
            popup.setActive(false)
            popup.close()
        }
        session = null
        activeContext = null
    }
}
