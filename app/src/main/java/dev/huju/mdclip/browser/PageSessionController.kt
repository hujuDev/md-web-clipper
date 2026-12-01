package dev.huju.mdclip.browser

import android.util.Log
import dev.huju.mdclip.R
import dev.huju.mdclip.util.LOG_TAG
import java.util.Collections
import java.util.WeakHashMap
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.ContentPermission
import org.mozilla.geckoview.WebRequestError
import org.mozilla.geckoview.WebResponse

/**
 * The Gecko session showing the page, and the delegates of every session the
 * app creates (the page, the clipper popup, extension tabs).
 *
 * It creates, replaces and (de)activates the page session, remembers the
 * [ClipContext] each session belongs to, and filters Gecko's callbacks: page
 * events reach [Listener] only when they come from the current page session
 * and navigation generation, and not from an app link that was intercepted.
 * What the app does about them stays with the listener (the activity).
 */
internal class PageSessionController(
    private val runtime: GeckoRuntime,
    private val chrome: BrowserChrome,
    private val navigation: ClipNavigationCoordinator,
    private val promptDelegate: GeckoSession.PromptDelegate,
    private val listener: Listener,
) {
    interface Listener {
        /** Lets the clipper extension see [session] as a tab, once the extension is installed. */
        fun registerSessionDelegates(session: GeckoSession)

        /** The page session is gone or stuck: replace it and load the current URL again. */
        fun recoverPageSession()

        // Any session

        fun onExternalResponse(response: WebResponse)

        /** True when the app handled [uri] itself and Gecko must not load it. */
        fun onLoadRequest(session: GeckoSession, uri: String): Boolean

        /** A page in [session] opened a new window (target=_blank, window.open). */
        fun onNewSession(session: GeckoSession): GeckoSession

        /** A non-primary session asked to close. Called on Gecko's thread. */
        fun onAuxiliaryCloseRequest(session: GeckoSession)

        /** A session crashed or was killed. Called on Gecko's thread; recheck [isCurrentCallback]. */
        fun onSessionUnavailable(session: GeckoSession, isPrimaryPage: Boolean, generation: Long, reason: String)

        // The current page only

        fun onFirstContentfulPaint(generation: Long)

        fun onTitleChange(session: GeckoSession, generation: Long, title: String?)

        fun onPaintStatusReset(generation: Long)

        /** The page moved to the web URL [url] (redirects, history.pushState…). */
        fun onLocationChange(session: GeckoSession, generation: Long, url: String)

        fun onPageStart(session: GeckoSession, generation: Long, url: String)

        fun onProgressChange(progress: Int)

        fun onPageStop(generation: Long, success: Boolean)
    }

    /** The session showing the page, if one was created. */
    var session: GeckoSession? = null
        private set

    var canGoBack = false

    /**
     * The document the page session is loading or showed last. A new session
     * first loads about:blank, whose "page stop" comes before the real page.
     */
    var documentUrl: String? = null
        private set

    private val clipContexts: MutableMap<GeckoSession, ClipContext> =
        Collections.synchronizedMap(WeakHashMap())

    /** Generation whose load failed because the host doesn't exist, else -1. */
    private var unknownHostGeneration = -1L

    /**
     * Generation whose latest page start was an app link (webclipper: or
     * obsidian:) that onLoadRequest denied. Gecko still reports a start and a
     * failed stop for it; neither is a page load.
     */
    private var interceptedLoadGeneration = -1L

    val isOpen: Boolean get() = session?.isOpen == true

    fun isPageSession(session: GeckoSession?): Boolean = session != null && session === this.session

    fun isCurrentCallback(source: GeckoSession, generation: Long): Boolean =
        source === session && navigation.isCurrent(generation)

    fun isUnknownHost(generation: Long): Boolean = unknownHostGeneration == generation

    fun clipContextOf(session: GeckoSession): ClipContext? = clipContexts[session]

    fun setClipContext(session: GeckoSession, context: ClipContext) {
        clipContexts[session] = context
    }

    /** A session with the app's delegates; [open] false leaves opening it to Gecko. */
    fun createSession(
        isPrimaryPage: Boolean,
        generation: Long,
        clipContext: ClipContext?,
        open: Boolean = true,
    ): GeckoSession {
        val session = GeckoSession()
        if (clipContext != null) {
            clipContexts[session] = clipContext
        }
        session.promptDelegate = promptDelegate
        session.contentDelegate = ContentDelegate(isPrimaryPage, generation)
        session.navigationDelegate = NavigationDelegate(generation)
        session.progressDelegate = ProgressDelegate(generation)
        if (open) {
            session.open(runtime)
        }
        return session
    }

    /** Closes the page session and shows a new one for [generation]. */
    fun replace(generation: Long, clipContext: ClipContext): GeckoSession {
        val pageView = chrome.pageView
        if (pageView.session != null) {
            pageView.releaseSession()
        }
        session?.let { previous ->
            setTabActive(previous, false)
            if (previous.isOpen) {
                previous.setActive(false)
                previous.close()
            }
        }
        val session = createSession(true, generation, clipContext)
        this.session = session
        pageView.setSession(session)
        pageView.coverUntilFirstPaint(pageView.context.getColor(R.color.clipper_background))
        setActive(true)
        listener.registerSessionDelegates(session)
        return session
    }

    /** Back in the foreground: show the page session again, or recover it. */
    fun ensureReady() {
        val session = session
        if (session == null || !session.isOpen || navigation.needsRecovery()) {
            listener.recoverPageSession()
            return
        }
        val pageView = chrome.pageView
        if (pageView.session !== session) {
            if (pageView.session != null) {
                pageView.releaseSession()
            }
            pageView.setSession(session)
        }
        setActive(true)
    }

    fun setActive(active: Boolean) {
        val session = session?.takeIf { it.isOpen } ?: return
        session.setActive(active)
        setTabActive(session, active)
    }

    private fun setTabActive(session: GeckoSession, active: Boolean) {
        try {
            runtime.webExtensionController.setTabActive(session, active)
        } catch (error: IllegalStateException) {
            Log.d(LOG_TAG, "Ignoring tab-active update for a closed session", error)
        }
    }

    fun close() {
        session?.takeIf { it.isOpen }?.close()
    }

    // --- Gecko delegates ----------------------------------------------------

    private inner class ContentDelegate(private val isPrimaryPage: Boolean, private val generation: Long) :
        GeckoSession.ContentDelegate {
        override fun onExternalResponse(session: GeckoSession, response: WebResponse) {
            listener.onExternalResponse(response)
        }

        override fun onCloseRequest(session: GeckoSession) {
            if (!isPrimaryPage) {
                listener.onAuxiliaryCloseRequest(session)
            }
        }

        override fun onCrash(session: GeckoSession) {
            listener.onSessionUnavailable(session, isPrimaryPage, generation, "crashed")
        }

        override fun onKill(session: GeckoSession) {
            listener.onSessionUnavailable(session, isPrimaryPage, generation, "was released")
        }

        override fun onFirstContentfulPaint(session: GeckoSession) {
            if (isCurrentCallback(session, generation)) {
                listener.onFirstContentfulPaint(generation)
            }
        }

        override fun onTitleChange(session: GeckoSession, title: String?) {
            if (isCurrentCallback(session, generation)) {
                listener.onTitleChange(session, generation, title)
            }
        }

        override fun onPaintStatusReset(session: GeckoSession) {
            Log.d(LOG_TAG, "Paint status reset, current=" + isCurrentCallback(session, generation))
            if (isCurrentCallback(session, generation)) {
                listener.onPaintStatusReset(generation)
            } else if (chrome.popupView.session === session) {
                chrome.popupView.coverUntilFirstPaint(chrome.popupView.context.getColor(R.color.clipper_surface))
            }
        }
    }

    private inner class NavigationDelegate(private val generation: Long) : GeckoSession.NavigationDelegate {
        override fun onLoadRequest(
            session: GeckoSession,
            request: GeckoSession.NavigationDelegate.LoadRequest,
        ): GeckoResult<AllowOrDeny> =
            if (listener.onLoadRequest(session, request.uri)) GeckoResult.deny() else GeckoResult.allow()

        override fun onLocationChange(
            session: GeckoSession,
            url: String?,
            perms: List<ContentPermission>,
            hasUserGesture: Boolean,
        ) {
            if (isCurrentCallback(session, generation) && url != null && AppLinks.isWebUrl(url)) {
                listener.onLocationChange(session, generation, url)
            }
        }

        override fun onLoadError(session: GeckoSession, uri: String?, error: WebRequestError): GeckoResult<String>? {
            if (error.code == WebRequestError.ERROR_UNKNOWN_HOST && isCurrentCallback(session, generation)) {
                unknownHostGeneration = generation
            }
            return null
        }

        override fun onCanGoBack(session: GeckoSession, value: Boolean) {
            if (isCurrentCallback(session, generation)) {
                canGoBack = value
            }
        }

        override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession> =
            GeckoResult.fromValue(listener.onNewSession(session))
    }

    private inner class ProgressDelegate(private val generation: Long) : GeckoSession.ProgressDelegate {
        override fun onPageStart(session: GeckoSession, url: String) {
            val current = isCurrentCallback(session, generation)
            Log.d(
                LOG_TAG,
                "Page start gen=$generation current=$current " + if (url.startsWith("data:")) "data:…" else url,
            )
            if (!current) {
                return
            }
            if (AppLinks.isAppLink(url)) {
                interceptedLoadGeneration = generation
                return
            }
            interceptedLoadGeneration = -1
            documentUrl = url
            listener.onPageStart(session, generation, url)
        }

        override fun onProgressChange(session: GeckoSession, progress: Int) {
            if (isCurrentCallback(session, generation)) {
                listener.onProgressChange(progress)
            }
        }

        override fun onPageStop(session: GeckoSession, success: Boolean) {
            val current = isCurrentCallback(session, generation)
            Log.d(LOG_TAG, "Page stop gen=$generation current=$current success=$success")
            if (!current) {
                return
            }
            if (interceptedLoadGeneration == generation) {
                // The page under the denied app link is still showing.
                interceptedLoadGeneration = -1
                return
            }
            listener.onPageStop(generation, success)
        }
    }
}
