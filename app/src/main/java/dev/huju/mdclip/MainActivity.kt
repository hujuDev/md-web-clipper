package dev.huju.mdclip

import android.app.AlertDialog
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import dev.huju.mdclip.browser.AppLinks
import dev.huju.mdclip.browser.BrowserChrome
import dev.huju.mdclip.browser.ClipContext
import dev.huju.mdclip.browser.ClipNavigationCoordinator
import dev.huju.mdclip.browser.FileTransferController
import dev.huju.mdclip.browser.HomePage
import dev.huju.mdclip.browser.HomeScreen
import dev.huju.mdclip.browser.PageLoadRequest
import dev.huju.mdclip.browser.PageMenu
import dev.huju.mdclip.browser.ShareUrlExtractor
import dev.huju.mdclip.browser.TypedUrl
import dev.huju.mdclip.browser.WebPrompts
import dev.huju.mdclip.extension.ClipperBridge
import dev.huju.mdclip.extension.ClipperEvent
import dev.huju.mdclip.history.ClipHistoryEntry
import dev.huju.mdclip.history.ClipHistoryRepository
import dev.huju.mdclip.history.FaviconStore
import dev.huju.mdclip.history.HistoryCardModel
import dev.huju.mdclip.history.HistoryPanel
import dev.huju.mdclip.history.Origin
import dev.huju.mdclip.obsidian.NotePresenceTracker
import dev.huju.mdclip.obsidian.SaveHandoffController
import dev.huju.mdclip.settings.AppSettings
import dev.huju.mdclip.settings.SettingsFileSync
import dev.huju.mdclip.settings.SettingsPanel
import dev.huju.mdclip.settings.StorageAccessController
import java.util.Collections
import java.util.WeakHashMap
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.ContentPermission
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebRequestError
import org.mozilla.geckoview.WebResponse

/**
 * The browser: one page session showing the shared or typed page, the bundled
 * Web Clipper's popup layered on top as the clip view, and native history and
 * settings panels. Helpers own the separable jobs (see [BrowserChrome],
 * [ClipperBridge], [SaveHandoffController], [StorageAccessController],
 * [FileTransferController]); this class keeps the Gecko sessions and the
 * state that ties a page, its clip view and its history entry together.
 */
class MainActivity :
    ComponentActivity(),
    WebExtension.ActionDelegate,
    WebExtension.TabDelegate,
    WebExtension.SessionTabDelegate {

    private enum class Surface {
        WEBSITE,
        CLIP,
    }

    private lateinit var runtime: GeckoRuntime
    private var pageSession: GeckoSession? = null
    private var popupSession: GeckoSession? = null
    private val detachedSessions = ArrayList<GeckoSession>()

    private lateinit var chrome: BrowserChrome
    private lateinit var historyPanel: HistoryPanel
    private lateinit var settingsPanel: SettingsPanel

    /** The popup shows an extension page (settings…) rather than the clipper. */
    private var popupIsAuxiliary = false

    /** That page was opened from the clip view, so closing it reopens the clipper. */
    private var auxiliaryReturnsToClip = false

    /** The extension page was opened from the app's Settings; back returns there. */
    private var auxiliaryReturnsToSettings = false

    /** Native port to the clipper's background script (extension/android-bridge.ts). */
    private val clipperBridge: ClipperBridge = ClipperBridge(
        object : ClipperBridge.Listener {
            override fun onClipperConnected() {
                settingsFileSync.check()
                if (::navigation.isInitialized &&
                    pendingAutoReaderGeneration == navigation.currentGeneration()
                ) {
                    maybeOpenInReader(pendingAutoReaderGeneration)
                }
                clipperBridge.requestState()
                updatePageTools()
            }

            override fun onClipperDisconnected() {
                settingsFileSync.onClipperDisconnected()
                updatePageTools()
            }

            override fun onClipperEvent(event: ClipperEvent) {
                when (event) {
                    is ClipperEvent.SettingsExport -> settingsFileSync.onExport(event.json)
                    is ClipperEvent.SettingsImported -> settingsFileSync.onImported(event.ok, event.error)
                    is ClipperEvent.Favicon -> favicons.fetch(event.host, event.iconUrl) { onFaviconSaved() }
                    is ClipperEvent.State -> {
                        readerActive = event.reader
                        highlighterActive = event.highlighter
                        updatePageTools()
                    }
                }
            }
        },
    )
    private var readerActive = false
    private var highlighterActive = false

    /** Generation the "open in reading view" setting already switched, else -1. */
    private var autoReaderGeneration = -1L

    /** A page whose auto reading view waits for the clipper to connect. */
    private var pendingAutoReaderGeneration = -1L

    private lateinit var favicons: FaviconStore
    private lateinit var homeScreen: HomeScreen
    private lateinit var settingsFileSync: SettingsFileSync
    private val storageAccess = StorageAccessController(
        this,
        object : StorageAccessController.Host {
            override fun settingsFileSync(): SettingsFileSync = settingsFileSync

            override fun onSettingsFileLabelChanged(label: String?) {
                settingsPanel.setSettingsFileLabel(label)
            }

            override fun onVaultFolderChanged(label: String?) {
                settingsPanel.setVaultFolderLabel(label)
                renderHistory()
            }
        },
    )
    private val fileTransfers = FileTransferController(this) { destroying }
    private val pageMenu = PageMenu(this)

    private var clipperExtension: WebExtension? = null
    private var defaultAction: WebExtension.Action? = null
    private var pageAction: WebExtension.Action? = null

    private lateinit var navigation: ClipNavigationCoordinator
    private lateinit var historyRepository: ClipHistoryRepository
    private lateinit var notePresence: NotePresenceTracker
    private lateinit var saveHandoff: SaveHandoffController
    private lateinit var webPrompts: WebPrompts
    private var currentHistoryEntryId: String? = null

    /** Generation of the latest load the user typed or pasted, else -1. */
    private var typedLoadGeneration = -1L

    /** Generation whose load failed because the host doesn't exist, else -1. */
    private var unknownHostGeneration = -1L

    /**
     * Generation whose latest page start was an app link (webclipper: or
     * obsidian:) that onLoadRequest denied. Gecko still reports a start and a
     * failed stop for it; neither is a page load.
     */
    private var interceptedLoadGeneration = -1L
    private var currentPageTitle: String? = null
    private var pendingPopupContext: ClipContext? = null
    private var activePopupContext: ClipContext? = null
    private val sessionClipContexts: MutableMap<GeckoSession, ClipContext> =
        Collections.synchronizedMap(WeakHashMap())
    private var canGoBack = false

    /** True from page start until page stop; the progress bar shows only then. */
    private var pageLoading = false
    private var activityStarted = false
    private val uiHandler = Handler(Looper.getMainLooper())
    private var selectedSurface = Surface.WEBSITE
    private var documentRevision = 0L
    private var refreshGeneration = -1L
    private var destroying = false

    /**
     * The document the page session is loading or showed last. A new session
     * first loads about:blank, whose "page stop" comes before the real page.
     */
    private var loadingDocumentUrl: String? = null

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppSettings.themedContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (::chrome.isInitialized && chrome.addressInput.hasFocus()) {
                        chrome.addressInput.clearFocus()
                        return
                    }
                    navigateBack()
                }
            },
        )
        runtime = (application as ClipperApplication).getRuntime()
        webPrompts = WebPrompts(this, fileTransfers::pickFiles)
        val container = appContainer
        historyRepository = container.history
        notePresence = container.notePresence
        saveHandoff = SaveHandoffController(this, historyRepository, notePresence, SaveHandoffHost())
        favicons = container.favicons
        homeScreen = HomeScreen(this, historyRepository, notePresence, favicons)
        settingsFileSync = SettingsFileSync(
            this,
            clipperBridge::importSettings,
            clipperBridge::exportSettings,
            SettingsSyncListener(),
            container.serialLane(),
        )
        if (savedInstanceState != null) {
            currentHistoryEntryId = savedInstanceState.getString(STATE_HISTORY_ENTRY_ID)
            currentPageTitle = savedInstanceState.getString(STATE_CURRENT_TITLE)
        }

        buildUi()
        navigation = ClipNavigationCoordinator(
            object : ClipNavigationCoordinator.Scheduler {
                override fun postDelayed(runnable: Runnable, delayMillis: Long) {
                    chrome.pageView.postDelayed(runnable, delayMillis)
                }

                override fun removeCallbacks(runnable: Runnable) {
                    chrome.pageView.removeCallbacks(runnable)
                }
            },
            AUTO_CLIP_SETTLE_MILLIS,
            REPAINT_RECOVERY_MILLIS,
        )

        installBundledExtension()
        val restoredUrl = savedInstanceState?.getString(STATE_CURRENT_URL)
        if (restoredUrl != null && restoredUrl.startsWith("data:")) {
            // The home page: build it again, so it has the current theme's
            // colors (e.g. after a theme change) and the latest history.
            showStartPage()
        } else if (!restoredUrl.isNullOrBlank()) {
            if (AppLinks.isWebUrl(restoredUrl)) {
                setAddressText(restoredUrl)
            }
            loadPage(PageLoadRequest.preserve(restoredUrl, false))
        } else {
            handleIntent(intent)
        }
        if (savedInstanceState?.getBoolean(STATE_SETTINGS_OPEN, false) == true) {
            showSettings()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (::navigation.isInitialized) {
            navigation.currentUrl()?.takeIf { it.isNotBlank() }?.let { outState.putString(STATE_CURRENT_URL, it) }
        }
        currentHistoryEntryId?.let { outState.putString(STATE_HISTORY_ENTRY_ID, it) }
        currentPageTitle?.takeIf { it.isNotBlank() }?.let { outState.putString(STATE_CURRENT_TITLE, it) }
        if (::settingsPanel.isInitialized && settingsPanel.visibility == View.VISIBLE) {
            outState.putBoolean(STATE_SETTINGS_OPEN, true)
        }
        super.onSaveInstanceState(outState)
    }

    override fun onStart() {
        super.onStart()
        activityStarted = true
        navigation.onHostStarted()
        ensurePageSessionReady()
        restorePendingRepaint()
        setPopupSessionActive(isClipSurfaceVisible())
        maybeAutoOpenClipper()
    }

    override fun onResume() {
        super.onResume()
        settingsFileSync.check()
        ensurePageSessionReady()
        restorePendingRepaint()
        setPopupSessionActive(isClipSurfaceVisible())
        saveHandoff.onResume()
        if (historyPanel.visibility == View.VISIBLE) {
            renderHistory()
        }
        saveHandoff.checkUnconfirmedClip()
        maybeAutoOpenClipper()
    }

    override fun onPause() {
        saveHandoff.onPause()
        super.onPause()
    }

    override fun onStop() {
        activityStarted = false
        navigation.onHostStopped()
        setPageSessionActive(false)
        setPopupSessionActive(false)
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        hideHistory()
        hideSettings()
        discardPopup()
        handleIntent(intent)
    }

    override fun onDestroy() {
        destroying = true
        finishPageRefresh()
        if (::navigation.isInitialized) {
            navigation.cancel()
        }
        clipperExtension?.let {
            it.setActionDelegate(null)
            it.setTabDelegate(null)
            it.setMessageDelegate(null, ClipperBridge.NATIVE_APP)
        }
        clipperBridge.close()
        discardPopup()
        if (::chrome.isInitialized) {
            chrome.pageView.releaseSession()
        }
        for (session in detachedSessions) {
            if (session.isOpen) {
                session.close()
            }
        }
        detachedSessions.clear()
        pageSession?.takeIf { it.isOpen }?.close()
        super.onDestroy()
    }

    // --- UI -------------------------------------------------------------

    private fun buildUi() {
        historyPanel = HistoryPanel(
            this,
            object : HistoryPanel.Listener {
                override fun onClose() = hideHistory()

                override fun onClearRequested() = confirmClearHistory()

                override fun onOpenPage(entry: ClipHistoryEntry) = openHistoryPage(entry)

                override fun onOpenNote(entry: ClipHistoryEntry) = saveHandoff.openNote(entry)

                override fun onDeleteRequested(entries: List<ClipHistoryEntry>) = confirmDeleteHistoryEntries(entries)
            },
        )
        historyPanel.setPresenceLookup(notePresence::presence)
        historyPanel.setFaviconLookup(favicons::get)
        settingsPanel = SettingsPanel(
            this,
            BuildConfig.VERSION_NAME,
            AppSettings.themeMode(this),
            StorageAccessController.vaultFolderLabel(AppSettings.vaultFolderUri(this)),
            AppSettings.autoOpenClipper(this),
            AppSettings.openInReader(this),
            settingsFileSync.displayName(AppSettings.settingsFileUri(this)),
            SettingsPanelListener(),
        )
        chrome = BrowserChrome(this, ChromeActions(), historyPanel, settingsPanel)
        setContentView(chrome.root)
    }

    /** Shows the page tool row on web pages, except while typing an address. */
    private fun updatePageTools() {
        if (!::chrome.isInitialized) {
            return
        }
        val onWebPage = ::navigation.isInitialized && AppLinks.isWebUrl(navigation.currentUrl())
        val editing = chrome.addressInput.hasFocus()
        val visibility = if (onWebPage && !editing) View.VISIBLE else View.GONE
        chrome.pageToolsRow.visibility = visibility
        chrome.pageMenuButton.visibility = visibility
        val toolsReady = clipperBridge.isConnected && pageSession?.isOpen == true
        chrome.styleToolChip(
            chrome.readerChip,
            readerActive,
            toolsReady,
            R.string.tool_reader_on,
            R.string.tool_reader_off,
        )
        chrome.styleToolChip(
            chrome.highlightChip,
            highlighterActive,
            toolsReady,
            R.string.tool_highlight_on,
            R.string.tool_highlight_off,
        )
    }

    /** Reader and Highlight act on the page, so they also bring it back into view. */
    private fun sendPageTool(command: () -> Unit) {
        if (selectedSurface != Surface.WEBSITE) {
            selectWebsiteSurface()
        }
        command()
    }

    private fun maybeOpenInReader(generation: Long) {
        if (!AppSettings.openInReader(this) ||
            autoReaderGeneration == generation ||
            !::navigation.isInitialized ||
            !AppLinks.isWebUrl(navigation.currentUrl()) ||
            !AppLinks.isWebUrl(loadingDocumentUrl)
        ) {
            return
        }
        if (!clipperBridge.isConnected) {
            // The clipper isn't connected yet (app just started): ask again
            // once it is, if this page is still the current one.
            pendingAutoReaderGeneration = generation
            return
        }
        // Once per load: turning the reader off reloads the page, which must
        // not switch it straight back on.
        autoReaderGeneration = generation
        pendingAutoReaderGeneration = -1
        clipperBridge.setReader(true)
    }

    /** Stores the site's icon for history, once per host every couple of weeks. */
    private fun maybeFetchFavicon() {
        val url = navigation.currentUrl()
        if (!AppLinks.isWebUrl(url) || !AppLinks.isWebUrl(loadingDocumentUrl)) {
            return
        }
        val host = HistoryCardModel.host(url)
        if (!favicons.needsFetch(host)) {
            return
        }
        if (clipperBridge.isConnected) {
            // The clipper reads the page's own icon link; the reply arrives
            // as a favicon event.
            clipperBridge.requestFavicon(host)
        } else {
            favicons.fetch(host, null) { onFaviconSaved() }
        }
    }

    /** Fetches /favicon.ico for listed sites that have no icon yet (older history). */
    private fun backfillFavicons(entries: List<ClipHistoryEntry>) {
        for (entry in entries) {
            val host = HistoryCardModel.host(HistoryCardModel.displayUrl(entry))
            if (favicons.get(host) == null && favicons.needsFetch(host)) {
                favicons.fetch(host, null) { onFaviconSaved() }
            }
        }
    }

    private fun onFaviconSaved() {
        if (::historyPanel.isInitialized && historyPanel.visibility == View.VISIBLE) {
            renderHistory()
        }
    }

    private fun setPopupAuxiliary(auxiliary: Boolean, returnsToClip: Boolean) {
        popupIsAuxiliary = auxiliary
        auxiliaryReturnsToClip = auxiliary && returnsToClip
        if (!auxiliary) {
            auxiliaryReturnsToSettings = false
        }
        if (::chrome.isInitialized) {
            chrome.popupHeader.title.setText(
                when {
                    auxiliaryReturnsToSettings -> R.string.popup_back_to_settings
                    auxiliaryReturnsToClip -> R.string.popup_back_to_clipper
                    else -> R.string.action_back
                },
            )
            chrome.popupHeader.view.visibility = if (auxiliary) View.VISIBLE else View.GONE
        }
    }

    /** Leaves an extension page; back to a fresh clipper if it came from one. */
    private fun closeAuxiliaryPopup() {
        val reopenClipper = auxiliaryReturnsToClip
        val reopenSettings = auxiliaryReturnsToSettings
        discardPopup()
        // tabs.create made the extension page Gecko's active tab. Hand that
        // back to the page, or the clipper has no tab to clip and the page
        // stays inactive (frozen).
        setPageSessionActive(true)
        if (reopenSettings) {
            selectWebsiteSurface()
            showSettings()
        } else if (reopenClipper) {
            openClipper()
        }
    }

    // --- Gecko sessions --------------------------------------------------

    private fun createSession(
        isPrimaryPage: Boolean,
        generation: Long,
        clipContext: ClipContext?,
        open: Boolean = true,
    ): GeckoSession {
        val session = GeckoSession()
        if (clipContext != null) {
            sessionClipContexts[session] = clipContext
        }
        session.promptDelegate = webPrompts
        session.contentDelegate = PageContentDelegate(isPrimaryPage, generation)
        session.navigationDelegate = PageNavigationDelegate(generation)
        session.progressDelegate = PageProgressDelegate(generation)
        if (open) {
            session.open(runtime)
        }
        return session
    }

    private inner class PageContentDelegate(private val isPrimaryPage: Boolean, private val generation: Long) :
        GeckoSession.ContentDelegate {
        override fun onExternalResponse(session: GeckoSession, response: WebResponse) {
            fileTransfers.saveDownload(response)
        }

        override fun onCloseRequest(session: GeckoSession) {
            if (!isPrimaryPage) {
                runOnUiThread { dismissAuxiliarySession(session) }
            }
        }

        override fun onCrash(session: GeckoSession) {
            handleSessionUnavailable(session, isPrimaryPage, generation, "crashed")
        }

        override fun onKill(session: GeckoSession) {
            handleSessionUnavailable(session, isPrimaryPage, generation, "was released")
        }

        override fun onFirstContentfulPaint(session: GeckoSession) {
            if (isCurrentPageCallback(session, generation)) {
                navigation.onFirstContentfulPaint(generation)
                finishPageRefresh(generation)
                hideBrowserState()
                setStatus(getString(R.string.status_ready))
                updateClipButton()
                maybeAutoOpenClipper()
            }
        }

        override fun onTitleChange(session: GeckoSession, title: String?) {
            if (!isCurrentPageCallback(session, generation)) {
                return
            }
            val context = contextForSession(session)
            if (!isCurrentDocumentContext(context)) {
                return
            }
            currentPageTitle = title?.trim()
            updateHistoryPage(context, navigation.currentUrl(), currentPageTitle)
        }

        override fun onPaintStatusReset(session: GeckoSession) {
            Log.d(TAG, "Paint status reset, current=" + isCurrentPageCallback(session, generation))
            if (isCurrentPageCallback(session, generation)) {
                navigation.onPaintStatusReset(generation)
                chrome.pageView.coverUntilFirstPaint(getColor(R.color.clipper_background))
                updateClipButton()
                if (activityStarted) {
                    showBrowserState(R.string.state_restoring_title, R.string.state_restoring_message, true, false)
                    navigation.maybeScheduleRepaintRecovery { recoverPageSession() }
                }
            } else if (chrome.popupView.session === session) {
                chrome.popupView.coverUntilFirstPaint(getColor(R.color.clipper_surface))
            }
        }
    }

    private inner class PageNavigationDelegate(private val generation: Long) : GeckoSession.NavigationDelegate {
        override fun onLoadRequest(
            session: GeckoSession,
            request: GeckoSession.NavigationDelegate.LoadRequest,
        ): GeckoResult<AllowOrDeny> {
            val uri = request.uri
            if (uri == SHOW_PAGE_URI) {
                // The clipper's reader and highlighter buttons ask to show
                // the page (see extension/android-source-loader.cjs).
                if (session === popupSession) {
                    runOnUiThread { selectWebsiteSurface() }
                }
                return GeckoResult.deny()
            }
            if (uri.startsWith(HomePage.SCHEME)) {
                runOnUiThread { handleHomeAction(uri) }
                return GeckoResult.deny()
            }
            if (AppLinks.isObsidianUri(uri)) {
                saveHandoff.handleSaveLink(uri, handoffContextForSession(session))
                return GeckoResult.deny()
            }
            return GeckoResult.allow()
        }

        override fun onLocationChange(
            session: GeckoSession,
            url: String?,
            perms: List<ContentPermission>,
            hasUserGesture: Boolean,
        ) {
            if (isCurrentPageCallback(session, generation) && url != null && AppLinks.isWebUrl(url)) {
                if (navigation.currentUrl() != url) {
                    pendingPopupContext = null
                    if (popupSession != null || selectedSurface == Surface.CLIP) {
                        discardPopup()
                    }
                }
                setAddressText(url)
                navigation.updateCurrentUrl(generation, url)
                sessionClipContexts[session] = ClipContext(currentHistoryEntryId, generation, url, documentRevision)
                updateHistoryPage(contextForSession(session), url, currentPageTitle)
            }
        }

        override fun onLoadError(session: GeckoSession, uri: String?, error: WebRequestError): GeckoResult<String>? {
            if (error.code == WebRequestError.ERROR_UNKNOWN_HOST && isCurrentPageCallback(session, generation)) {
                unknownHostGeneration = generation
            }
            return null
        }

        override fun onCanGoBack(session: GeckoSession, value: Boolean) {
            if (isCurrentPageCallback(session, generation)) {
                canGoBack = value
            }
        }

        override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession> =
            GeckoResult.fromValue(createPendingPopupSession(contextForSession(session)))
    }

    private inner class PageProgressDelegate(private val generation: Long) : GeckoSession.ProgressDelegate {
        override fun onPageStart(session: GeckoSession, url: String) {
            val current = isCurrentPageCallback(session, generation)
            Log.d(TAG, "Page start gen=$generation current=$current " + if (url.startsWith("data:")) "data:…" else url)
            if (!current) {
                return
            }
            if (AppLinks.isAppLink(url)) {
                interceptedLoadGeneration = generation
                return
            }
            interceptedLoadGeneration = -1
            loadingDocumentUrl = url
            documentRevision++
            currentPageTitle = null
            if (popupSession != null || pendingPopupContext != null || selectedSurface == Surface.CLIP) {
                discardPopup()
            }
            navigation.onPageStarted(generation)
            if (AppLinks.isWebUrl(url)) {
                navigation.updateCurrentUrl(generation, url)
            }
            sessionClipContexts[session] = ClipContext(
                currentHistoryEntryId,
                generation,
                if (AppLinks.isWebUrl(url)) url else navigation.currentUrl(),
                documentRevision,
            )
            pageAction = null
            setPageProgress(5, true)
            showBrowserState(R.string.state_loading_title, R.string.state_loading_message, true, false)
            setStatus(getString(R.string.status_loading))
            updateClipButton()
        }

        override fun onProgressChange(session: GeckoSession, progress: Int) {
            if (isCurrentPageCallback(session, generation)) {
                setPageProgress(progress, progress < 100)
            }
        }

        override fun onPageStop(session: GeckoSession, success: Boolean) {
            val current = isCurrentPageCallback(session, generation)
            Log.d(TAG, "Page stop gen=$generation current=$current success=$success")
            if (!current) {
                return
            }
            if (interceptedLoadGeneration == generation) {
                // The page under the denied app link is still showing.
                interceptedLoadGeneration = -1
                return
            }
            setPageProgress(if (success) 100 else 0, false)
            navigation.onPageLoaded(generation, success)
            finishPageRefresh(generation)
            if (success) {
                clipperBridge.requestState()
                maybeFetchFavicon()
                maybeOpenInReader(generation)
                // Some WebExtensions expose only a default browser action. It
                // is safe to use after this fresh tab has loaded and painted;
                // stale per-page actions were cleared at navigation start.
                if (defaultAction != null && pageAction == null) {
                    navigation.onPageActionReady(generation)
                }
                setStatus(getString(R.string.status_ready))
            } else if (unknownHostGeneration == generation && isNetworkConnected()) {
                handleUnknownHost(generation)
                return
            } else {
                showBrowserState(R.string.state_failed_title, R.string.state_failed_message, false, true)
                setStatus(getString(R.string.status_failed))
            }
            updateClipButton()
            maybeAutoOpenClipper()
        }
    }

    private fun isCurrentPageCallback(source: GeckoSession, generation: Long): Boolean =
        source === pageSession && navigation.isCurrent(generation)

    private fun handleSessionUnavailable(
        source: GeckoSession,
        isPrimaryPage: Boolean,
        generation: Long,
        reason: String,
    ) {
        runOnUiThread {
            if (destroying) {
                return@runOnUiThread
            }
            if (!isPrimaryPage) {
                dismissAuxiliarySession(source)
                setStatus("Clipper panel $reason · tap Clip to reopen")
                return@runOnUiThread
            }
            if (!isCurrentPageCallback(source, generation)) {
                return@runOnUiThread
            }
            Log.w(TAG, "Page GeckoSession $reason; generation=$generation; url=${navigation.currentUrl()}")
            navigation.onSessionUnavailable(generation)
            finishPageRefresh(generation)
            pageAction = null
            canGoBack = false
            showBrowserState(R.string.state_restoring_title, R.string.state_restoring_message, true, false)
            setStatus(getString(R.string.status_restoring))
            updateClipButton()
            if (activityStarted) {
                recoverPageSession()
            }
        }
    }

    private fun dismissAuxiliarySession(session: GeckoSession) {
        if (session === popupSession || chrome.popupView.session === session) {
            discardPopup()
            return
        }
        detachedSessions.remove(session)
        if (session.isOpen) {
            session.close()
        }
    }

    /**
     * A session for GeckoView to open itself (tabs.create, window.open).
     * GeckoView requires it unopened, and fails the request otherwise
     * ("tabs.create is not supported"). Shown in the popup once Gecko has
     * opened it.
     */
    private fun createPendingPopupSession(clipContext: ClipContext?): GeckoSession {
        val session = createSession(false, -1, clipContext, open = false)
        detachedSessions.add(session)
        showPopupSessionWhenOpen(session, 0)
        return session
    }

    private fun showPopupSessionWhenOpen(session: GeckoSession, attempt: Int) {
        uiHandler.postDelayed({
            if (destroying || !detachedSessions.contains(session)) {
                return@postDelayed
            }
            when {
                session.isOpen -> {
                    if (clipperExtension != null) {
                        registerSessionDelegates(session)
                    }
                    showSessionInPopup(session)
                }
                attempt < 100 -> showPopupSessionWhenOpen(session, attempt + 1)
                else -> {
                    Log.w(TAG, "A new tab was never opened by Gecko")
                    detachedSessions.remove(session)
                }
            }
        }, 30)
    }

    private fun createDetachedSession(clipContext: ClipContext?): GeckoSession {
        val session = createSession(false, -1, clipContext)
        detachedSessions.add(session)
        if (clipperExtension != null) {
            registerSessionDelegates(session)
        }
        return session
    }

    private fun replacePageSession(generation: Long, clipContext: ClipContext): GeckoSession {
        val pageView = chrome.pageView
        if (pageView.session != null) {
            pageView.releaseSession()
        }
        pageSession?.let { previous ->
            setTabActive(previous, false)
            if (previous.isOpen) {
                previous.setActive(false)
                previous.close()
            }
        }
        val session = createSession(true, generation, clipContext)
        pageSession = session
        pageView.setSession(session)
        pageView.coverUntilFirstPaint(getColor(R.color.clipper_background))
        setPageSessionActive(true)
        if (clipperExtension != null) {
            registerSessionDelegates(session)
        }
        return session
    }

    private fun ensurePageSessionReady() {
        if (destroying || !::navigation.isInitialized) {
            return
        }
        val session = pageSession
        if (session == null || !session.isOpen || navigation.needsRecovery()) {
            recoverPageSession()
            return
        }
        val pageView = chrome.pageView
        if (pageView.session !== session) {
            if (pageView.session != null) {
                pageView.releaseSession()
            }
            pageView.setSession(session)
        }
        setPageSessionActive(true)
    }

    private fun restorePendingRepaint() {
        if (!navigation.isRepaintPending()) {
            return
        }
        showBrowserState(R.string.state_restoring_title, R.string.state_restoring_message, true, false)
        setStatus(getString(R.string.status_restoring))
        navigation.maybeScheduleRepaintRecovery { recoverPageSession() }
    }

    private fun recoverPageSession() {
        finishPageRefresh()
        discardPopup()
        val url = navigation.currentUrl()
        if (url.isNullOrBlank()) {
            showStartPage()
            return
        }
        val generation = navigation.beginRecovery()
        Log.i(TAG, "Recovering generation=$generation; url=$url")
        pageAction = null
        canGoBack = false
        val session = replacePageSession(
            generation,
            ClipContext(currentHistoryEntryId, generation, url, documentRevision),
        )
        showBrowserState(R.string.state_restoring_title, R.string.state_restoring_message, true, false)
        setStatus(getString(R.string.status_restoring))
        session.loadUri(url)
    }

    private fun setPageSessionActive(active: Boolean) {
        val session = pageSession?.takeIf { it.isOpen } ?: return
        session.setActive(active)
        setTabActive(session, active)
    }

    private fun setPopupSessionActive(active: Boolean) {
        // Rendering activity is separate from the WebExtension's logical
        // active tab. The pageSession must remain the tab queried by the
        // popup; otherwise it would try to clip its own moz-extension page.
        popupSession?.takeIf { it.isOpen }?.setActive(active)
    }

    private fun setTabActive(session: GeckoSession, active: Boolean) {
        try {
            runtime.webExtensionController.setTabActive(session, active)
        } catch (error: IllegalStateException) {
            Log.d(TAG, "Ignoring tab-active update for a closed session", error)
        }
    }

    private fun installBundledExtension() {
        setStatus("Installing bundled clipper…")
        runtime.webExtensionController
            .ensureBuiltIn(EXTENSION_LOCATION, EXTENSION_ID)
            .accept(
                { extension ->
                    if (destroying || extension == null) {
                        return@accept
                    }
                    clipperExtension = extension
                    extension.setActionDelegate(this)
                    extension.setTabDelegate(this)
                    extension.setMessageDelegate(clipperBridge.messageDelegate, ClipperBridge.NATIVE_APP)
                    pageSession?.takeIf { it.isOpen }?.let { registerSessionDelegates(it) }
                    setStatus(getString(R.string.status_clipper_ready))
                    maybeAutoOpenClipper()
                },
                { error ->
                    if (destroying) {
                        return@accept
                    }
                    Log.e(TAG, "Bundled extension installation failed", error)
                    setStatus("Clipper install failed: " + error?.message)
                },
            )
    }

    private fun registerSessionDelegates(session: GeckoSession) {
        val extension = clipperExtension ?: return
        session.webExtensionController.setActionDelegate(extension, this)
        session.webExtensionController.setTabDelegate(extension, this)
    }

    // --- Pages ------------------------------------------------------------

    private fun handleIntent(intent: Intent?) {
        if (intent == null) {
            showStartPage()
            return
        }
        var url: String? = null
        var historyOrigin: Origin? = null
        if (intent.action == Intent.ACTION_SEND) {
            url = ShareUrlExtractor.firstWebUrl(intent.getCharSequenceExtra(Intent.EXTRA_TEXT))
            historyOrigin = Origin.SHARE
        } else if (intent.action == Intent.ACTION_VIEW && intent.data != null) {
            val candidate = intent.data.toString()
            if (AppLinks.isWebUrl(candidate)) {
                url = candidate
                historyOrigin = Origin.VIEW
            }
        }
        if (url == null) {
            showStartPage()
            if (intent.action == Intent.ACTION_SEND) {
                Toast.makeText(this, R.string.share_without_link, Toast.LENGTH_LONG).show()
            }
            return
        }
        setAddressText(url)
        loadPage(PageLoadRequest.recorded(url, true, historyOrigin))
    }

    private fun showStartPage() {
        currentHistoryEntryId = null
        currentPageTitle = null
        setAddressText("")
        loadPage(PageLoadRequest.preserve(homeScreen.dataUrl(), false))
    }

    /** Shows the home page with the latest clip, closing any panel on top. */
    private fun goHome() {
        selectWebsiteSurface()
        showStartPage()
    }

    /** Runs a button on the home page. Only the home page may send these. */
    private fun handleHomeAction(uri: String) {
        val current = navigation.currentUrl()
        if (current == null || !current.startsWith("data:")) {
            Log.w(TAG, "Ignoring a home-page link outside the home page")
            return
        }
        val action = HomePage.parseAction(uri) ?: return
        when (action.kind) {
            HomePage.Action.Kind.HISTORY -> showHistory()
            HomePage.Action.Kind.PASTE -> pasteLinkFromClipboard()
            HomePage.Action.Kind.OPEN_PAGE -> findHistoryEntry(action.entryId)?.let { openHistoryPage(it) }
            HomePage.Action.Kind.OPEN_NOTE -> findHistoryEntry(action.entryId)?.let { saveHandoff.openNote(it) }
        }
    }

    /**
     * While the address bar is focused it takes the whole toolbar and offers
     * paste; the other buttons come back when editing ends.
     */
    private fun setAddressEditing(editing: Boolean) {
        for (button in chrome.addressSideButtons) {
            button.visibility = if (editing) View.GONE else View.VISIBLE
        }
        chrome.pasteButton.visibility = if (editing) View.VISIBLE else View.GONE
        updatePageTools()
        if (!editing) {
            getSystemService(InputMethodManager::class.java)
                ?.hideSoftInputFromWindow(chrome.addressInput.windowToken, 0)
            // Drop an abandoned edit, like a browser restores the page URL.
            val current = if (::navigation.isInitialized) navigation.currentUrl() else null
            setAddressText(if (AppLinks.isWebUrl(current)) current else "")
        }
    }

    private fun loadTypedUrl() {
        val raw = chrome.addressInput.text.toString().trim()
        if (raw.isEmpty()) {
            Toast.makeText(this, R.string.address_hint, Toast.LENGTH_SHORT).show()
            return
        }
        val url = TypedUrl.normalize(raw)
        if (url == null) {
            Toast.makeText(this, R.string.address_invalid, Toast.LENGTH_SHORT).show()
            return
        }
        loadTyped(url, autoClip = false)
    }

    /** Loads the link on the clipboard and opens the clipper, like a share would. */
    private fun pasteLinkFromClipboard() {
        val clip = getSystemService(ClipboardManager::class.java)?.primaryClip
        val text = if (clip != null && clip.itemCount > 0) clip.getItemAt(0).coerceToText(this) else null
        val url = TypedUrl.fromClipboard(text)
        if (url == null) {
            Toast.makeText(this, R.string.paste_no_link, Toast.LENGTH_SHORT).show()
            return
        }
        loadTyped(url, autoClip = true)
    }

    private fun loadTyped(url: String, autoClip: Boolean) {
        chrome.addressInput.clearFocus()
        setAddressText(url)
        loadPage(PageLoadRequest.recorded(url, autoClip, Origin.TYPED))
        typedLoadGeneration = navigation.currentGeneration()
    }

    /**
     * The address has no website behind it (DNS found nothing while online).
     * A typed or pasted address was most likely not a link at all: drop its
     * history entry, go back home and say so briefly. Anything else (a share,
     * a history entry) keeps the page state, without a pointless Retry.
     */
    private fun handleUnknownHost(generation: Long) {
        val currentUrl = navigation.currentUrl()
        val shown = currentUrl?.let { Uri.parse(it).host } ?: currentUrl
        if (typedLoadGeneration == generation) {
            currentHistoryEntryId?.let { historyRepository.delete(it) }
            Toast.makeText(this, getString(R.string.no_site_toast, shown), Toast.LENGTH_LONG).show()
            showStartPage()
            return
        }
        showBrowserState(R.string.state_no_site_title, R.string.state_no_site_message, false, false)
        setStatus(getString(R.string.status_failed))
        updateClipButton()
    }

    private fun isNetworkConnected(): Boolean {
        val connectivity = getSystemService(ConnectivityManager::class.java) ?: return true
        val capabilities = connectivity.getNetworkCapabilities(connectivity.activeNetwork)
        return capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    }

    private fun refreshCurrentPage() {
        val currentUrl = navigation.currentUrl()
        if (!AppLinks.isWebUrl(currentUrl)) {
            finishPageRefresh()
            showStartPage()
            return
        }
        setAddressText(currentUrl)
        loadPage(PageLoadRequest.preserve(currentUrl, false))
        refreshGeneration = navigation.currentGeneration()
        chrome.pageRefresh.isRefreshing = true
        updateClipButton()
    }

    private fun loadPage(request: PageLoadRequest) {
        val url = request.url
        finishPageRefresh()
        hideHistory()
        hideSettings()
        discardPopup()
        pendingPopupContext = null
        activePopupContext = null
        saveHandoff.reset()
        val historyBinding = request.resolveHistory(
            currentHistoryEntryId,
            currentPageTitle,
            AppLinks.isWebUrl(url),
        ) { origin, receiptUrl -> recordHistoryReceipt(origin, receiptUrl) }
        currentHistoryEntryId = historyBinding.entryId
        currentPageTitle = historyBinding.title
        val generation = navigation.beginNavigation(
            url,
            request.autoClipRequested && AppSettings.autoOpenClipper(this),
        )
        pageAction = null
        canGoBack = false
        readerActive = false
        setPageProgress(0, true)
        showBrowserState(R.string.state_loading_title, R.string.state_loading_message, true, false)
        setStatus(getString(R.string.status_loading))
        val session = replacePageSession(
            generation,
            ClipContext(currentHistoryEntryId, generation, url, documentRevision),
        )
        session.loadUri(url)
        updateClipButton()
    }

    private fun setAddressText(value: String?) {
        chrome.addressInput.setText(value ?: "")
    }

    private fun finishPageRefresh() {
        refreshGeneration = -1
        if (::chrome.isInitialized) {
            chrome.pageRefresh.isRefreshing = false
        }
    }

    private fun finishPageRefresh(generation: Long) {
        if (refreshGeneration == generation) {
            finishPageRefresh()
        }
    }

    private fun maybeAutoOpenClipper() {
        if (!::navigation.isInitialized || !activityStarted) {
            return
        }
        Log.d(TAG, "Auto-open check: " + navigation.describeAutoOpenState())
        navigation.maybeScheduleAutoOpen {
            Log.d(TAG, "Auto-opening the clipper")
            openClipper()
        }
        updateClipButton()
    }

    // --- Clip view --------------------------------------------------------

    private fun selectWebsiteSurface() {
        hideHistory()
        hideSettings()
        selectedSurface = Surface.WEBSITE
        setPopupSessionActive(false)
        updateClipButton()
        clipperBridge.requestState()
    }

    private fun openClipper() {
        hideHistory()
        hideSettings()
        if (popupIsAuxiliary) {
            // The Clip button means the clipper, not a settings page left open.
            discardPopup()
            setPageSessionActive(true)
        }
        if (isPopupReady()) {
            selectedSurface = Surface.CLIP
            setStatus(getString(R.string.status_clipper_open))
            updateClipButton()
            return
        }
        if (pageSession?.isOpen != true) {
            selectedSurface = Surface.WEBSITE
            setStatus(getString(R.string.status_restoring))
            updateClipButton()
            recoverPageSession()
            return
        }
        val action = resolvedAction()
        if (!navigation.canClipManually() || action == null || !isActionEnabled(action)) {
            selectedSurface = Surface.WEBSITE
            setStatus("Waiting for this page to finish preparing…")
            updateClipButton()
            return
        }
        selectedSurface = Surface.CLIP
        setStatus("Opening clipper…")
        pendingPopupContext = currentClipContext()
        saveHandoff.forgetLastHandoff()
        navigation.onClipperOpened()
        updateClipButton()
        action.click()
    }

    private fun resolvedAction(): WebExtension.Action? {
        val page = pageAction
        val default = defaultAction
        return if (page != null && default != null) page.withDefault(default) else page ?: default
    }

    /** Updates the page progress bar and hides it once loading has finished. */
    private fun setPageProgress(value: Int, loading: Boolean) {
        chrome.progress.progress = value
        if (pageLoading != loading) {
            pageLoading = loading
            updateClipButton()
        }
    }

    private fun updateClipButton() {
        if (!::chrome.isInitialized) {
            return
        }
        val historyVisible = historyPanel.visibility == View.VISIBLE
        val settingsVisible = settingsPanel.visibility == View.VISIBLE
        val overlayVisible = historyVisible || settingsVisible
        val popupReady = isPopupReady()
        val clipVisible = selectedSurface == Surface.CLIP && popupReady && !overlayVisible
        val canOpenClip = ::navigation.isInitialized &&
            navigation.canClipManually() &&
            isActionEnabled(resolvedAction())

        val popupContainer = chrome.popupContainer
        popupContainer.visibility = if (clipVisible) View.VISIBLE else View.GONE
        setPopupSessionActive(activityStarted && clipVisible)
        if (clipVisible) {
            popupContainer.bringToFront()
        }

        val websiteSelected = selectedSurface == Surface.WEBSITE
        chrome.styleSurfaceToggle(websiteSelected, !websiteSelected || popupReady || canOpenClip)
        updatePageTools()
        chrome.historyButton.isSelected = historyVisible
        chrome.settingsButton.isSelected = settingsVisible

        // INVISIBLE, not GONE, while idle so the page does not shift by the
        // bar's height whenever a load starts or ends.
        chrome.progress.visibility = when {
            !websiteSelected -> View.GONE
            pageLoading -> View.VISIBLE
            else -> View.INVISIBLE
        }
        val pageInView = websiteSelected && !overlayVisible
        chrome.pageRefresh.isEnabled = pageInView &&
            ::navigation.isInitialized &&
            AppLinks.isWebUrl(navigation.currentUrl()) &&
            (chrome.stateCard.visibility != View.VISIBLE || chrome.pageRefresh.isRefreshing)
        chrome.pageRefresh.importantForAccessibility = accessibility(pageInView)
        chrome.stateCard.importantForAccessibility = accessibility(pageInView)
        popupContainer.importantForAccessibility = accessibility(clipVisible)
    }

    private fun isPopupReady(): Boolean {
        val session = popupSession ?: return false
        return session.isOpen &&
            ::chrome.isInitialized &&
            chrome.popupView.session === session &&
            isCurrentClipContext(activePopupContext)
    }

    private fun isClipSurfaceVisible(): Boolean =
        selectedSurface == Surface.CLIP && isPopupReady() && chrome.popupContainer.visibility == View.VISIBLE

    override fun onBrowserAction(extension: WebExtension, session: GeckoSession?, action: WebExtension.Action) {
        rememberAction(session, action)
    }

    override fun onPageAction(extension: WebExtension, session: GeckoSession?, action: WebExtension.Action) {
        rememberAction(session, action)
    }

    private fun rememberAction(session: GeckoSession?, action: WebExtension.Action) {
        if (session == null) {
            defaultAction = action
            if (::navigation.isInitialized) {
                navigation.onPageActionReady(navigation.currentGeneration())
            }
        } else if (session === pageSession && session.isOpen) {
            pageAction = action
            navigation.onPageActionReady(navigation.currentGeneration())
        }
        updateClipButton()
        maybeAutoOpenClipper()
    }

    override fun onTogglePopup(extension: WebExtension, action: WebExtension.Action): GeckoResult<GeckoSession>? {
        if (isPopupReady()) {
            selectedSurface = Surface.CLIP
            updateClipButton()
            return GeckoResult.fromValue(popupSession)
        }
        return createExtensionPopupSession()
    }

    override fun onOpenPopup(extension: WebExtension, action: WebExtension.Action): GeckoResult<GeckoSession>? {
        if (isPopupReady()) {
            if (selectedSurface == Surface.CLIP) {
                updateClipButton()
            }
            return GeckoResult.fromValue(popupSession)
        }
        return createExtensionPopupSession()
    }

    private fun createExtensionPopupSession(): GeckoResult<GeckoSession>? {
        val popupContext = pendingPopupContext
        if (popupContext == null) {
            selectedSurface = Surface.WEBSITE
            updateClipButton()
            Log.d(TAG, "Ignoring popup callback without a current native request")
            return null
        }
        pendingPopupContext = null
        val showWhenReady = selectedSurface == Surface.CLIP
        releasePopupSession()
        val session = createSession(false, -1, popupContext)
        popupSession = session
        activePopupContext = popupContext
        registerSessionDelegates(session)
        attachSessionToPopup(session, showWhenReady)
        if (showWhenReady) {
            setStatus(getString(R.string.status_clipper_open))
        }
        return GeckoResult.fromValue(session)
    }

    /** Shows an extension page (settings, new tab) in place of the clipper. */
    private fun showSessionInPopup(session: GeckoSession) {
        val fromClip = auxiliaryReturnsToClip ||
            (!popupIsAuxiliary && popupSession != null && selectedSurface == Surface.CLIP)
        attachSessionToPopup(session, true)
        setPopupAuxiliary(true, fromClip)
    }

    private fun attachSessionToPopup(session: GeckoSession, show: Boolean) {
        if (show) {
            hideHistory()
        }
        setPopupAuxiliary(false, false)
        val sessionContext = sessionClipContexts[session]
        val popupView = chrome.popupView
        if (popupView.session !== session) {
            val old = popupView.releaseSession()
            if (old != null && old.isOpen) {
                old.close()
            }
            popupView.setSession(session)
        }
        detachedSessions.remove(session)
        popupSession = session
        activePopupContext = sessionContext
        popupView.coverUntilFirstPaint(getColor(R.color.clipper_surface))
        if (show) {
            selectedSurface = Surface.CLIP
        }
        updateClipButton()
    }

    private fun releasePopupSession() {
        setPopupAuxiliary(false, false)
        var released: GeckoSession? = null
        if (::chrome.isInitialized) {
            chrome.popupContainer.visibility = View.GONE
            released = chrome.popupView.releaseSession()
        }
        if (released != null) {
            detachedSessions.remove(released)
            if (released.isOpen) {
                released.setActive(false)
                released.close()
            }
        }
        val popup = popupSession
        if (popup != null && popup !== released && popup.isOpen) {
            popup.setActive(false)
            popup.close()
        }
        popupSession = null
        activePopupContext = null
    }

    private fun discardPopup() {
        pendingPopupContext = null
        releasePopupSession()
        selectedSurface = Surface.WEBSITE
        updateClipButton()
    }

    override fun onNewTab(source: WebExtension, details: WebExtension.CreateTabDetails): GeckoResult<GeckoSession>? {
        val clipContext = activePopupContext ?: currentClipContext()
        return GeckoResult.fromValue(createPendingPopupSession(clipContext))
    }

    override fun onOpenOptionsPage(source: WebExtension) {
        // The clipper popup's settings button calls runtime.openOptionsPage().
        // GeckoView leaves showing the page to the app.
        openClipperSettings()
    }

    /**
     * Shows the bundled clipper's own settings page, optionally at one of its
     * sections (general, properties, highlighter, reader, interpreter).
     */
    private fun openClipperSettings(section: String? = null, fromAppSettings: Boolean = false) {
        var optionsUrl = clipperExtension?.metaData?.optionsPageUrl
        if (optionsUrl != null && section != null) {
            optionsUrl = Uri.parse(optionsUrl).buildUpon().appendQueryParameter("section", section).build().toString()
        }
        if (optionsUrl == null) {
            Toast.makeText(this, R.string.clipper_settings_unavailable, Toast.LENGTH_LONG).show()
            return
        }
        hideSettings()
        val session = createDetachedSession(currentClipContext())
        showSessionInPopup(session)
        if (fromAppSettings) {
            auxiliaryReturnsToSettings = true
            setPopupAuxiliary(true, false)
        }
        session.loadUri(optionsUrl)
    }

    override fun onUpdateTab(
        extension: WebExtension,
        session: GeckoSession,
        details: WebExtension.UpdateTabDetails,
    ): GeckoResult<AllowOrDeny> {
        val url = details.url
        if (url != null && AppLinks.isObsidianUri(url)) {
            saveHandoff.handleSaveLink(url, handoffContextForSession(session))
            return GeckoResult.deny()
        }
        return GeckoResult.allow()
    }

    override fun onCloseTab(source: WebExtension?, session: GeckoSession): GeckoResult<AllowOrDeny> {
        if (session === popupSession) {
            discardPopup()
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

    // --- History and settings panels ----------------------------------------

    private fun showHistory() {
        selectWebsiteSurface()
        renderHistory()
        chrome.pageView.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        chrome.stateCard.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        historyPanel.visibility = View.VISIBLE
        historyPanel.bringToFront()
        historyPanel.focusForAccessibility()
        updateClipButton()
    }

    private fun showSettings() {
        hideHistory()
        settingsPanel.showSettings()
        chrome.pageView.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        chrome.stateCard.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        chrome.popupContainer.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        settingsPanel.visibility = View.VISIBLE
        settingsPanel.bringToFront()
        settingsPanel.focusForAccessibility()
        updateClipButton()
    }

    private fun hideHistory() {
        if (!::historyPanel.isInitialized) {
            return
        }
        historyPanel.visibility = View.GONE
        restorePageAccessibility()
        updateClipButton()
    }

    private fun hideSettings() {
        if (!::settingsPanel.isInitialized) {
            return
        }
        settingsPanel.visibility = View.GONE
        restorePageAccessibility()
        updateClipButton()
    }

    private fun restorePageAccessibility() {
        if (::chrome.isInitialized) {
            chrome.pageView.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            chrome.stateCard.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        }
    }

    private fun confirmClearHistory() {
        AlertDialog.Builder(this)
            .setTitle(R.string.history_clear_title)
            .setMessage(R.string.history_clear_message)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.history_clear_confirm) { _, _ ->
                historyRepository.clear()
                currentHistoryEntryId = null
                renderHistory()
            }
            .show()
    }

    private fun confirmDeleteHistoryEntries(entries: List<ClipHistoryEntry>) {
        AlertDialog.Builder(this)
            .setTitle(R.string.history_delete_title)
            .setMessage(R.string.history_delete_message)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.history_delete_confirm) { _, _ ->
                for (entry in entries) {
                    if (historyRepository.delete(entry.id) && entry.id == currentHistoryEntryId) {
                        currentHistoryEntryId = null
                    }
                }
                renderHistory()
            }
            .show()
    }

    private fun renderHistory() {
        val entries = historyRepository.entries()
        historyPanel.render(entries)
        backfillFavicons(entries)
        notePresence.refresh(entries) {
            if (historyPanel.visibility == View.VISIBLE) {
                historyPanel.render(historyRepository.entries())
            }
        }
    }

    private fun openHistoryPage(entry: ClipHistoryEntry) {
        val request = PageLoadRequest.reopenHistory(entry)
        if (!AppLinks.isWebUrl(request.url)) {
            return
        }
        setAddressText(request.url)
        loadPage(request)
    }

    // --- Clip contexts ------------------------------------------------------

    private fun updateHistoryPage(context: ClipContext?, resolvedUrl: String?, title: String?) {
        val entryId = context?.historyEntryId ?: return
        try {
            historyRepository.updatePage(entryId, resolvedUrl, title)
        } catch (error: IllegalArgumentException) {
            Log.w(TAG, "Skipping oversized page metadata in clip history")
        }
    }

    private fun currentClipContext(): ClipContext? {
        if (!::navigation.isInitialized) {
            return null
        }
        return ClipContext(
            currentHistoryEntryId,
            navigation.currentGeneration(),
            navigation.currentUrl(),
            documentRevision,
        )
    }

    private fun contextForSession(session: GeckoSession?): ClipContext? {
        session?.let { sessionClipContexts[it] }?.let { return it }
        if (session === pageSession) {
            return currentClipContext()
        }
        return activePopupContext
    }

    private fun handoffContextForSession(session: GeckoSession?): ClipContext? {
        // The extension updates the primary tab when saving, but the authority
        // for that navigation is the popup request that is still visible. A
        // page reload clears activePopupContext, so a delayed old request
        // cannot be rebound to the page session's new document revision.
        if (session == null || session === pageSession) {
            return activePopupContext
        }
        return contextForSession(session)
    }

    private fun resolveHandoffContext(context: ClipContext?): ClipContext? {
        if (context == null) {
            return null
        }
        val generation = context.navigationGeneration
        // A delayed delegate from an older share must never launch over the
        // page that replaced it or mutate that older history entry.
        if (!navigation.isCurrent(generation)) {
            return null
        }
        val currentUrl = navigation.currentUrl()
        if (context.sourceUrl != currentUrl || context.documentRevision != documentRevision) {
            return null
        }

        val suppliedEntry = findHistoryEntry(context.historyEntryId)
        val currentEntry = findHistoryEntry(currentHistoryEntryId)

        if (suppliedEntry != null && !suppliedEntry.isSent) {
            if (currentEntry != null && currentEntry.id != suppliedEntry.id) {
                return null
            }
            currentHistoryEntryId = suppliedEntry.id
            return ClipContext(suppliedEntry.id, generation, currentUrl, documentRevision)
        }

        // Reuse the rebound entry created after Clear History or a failed
        // repeat handoff. Otherwise every retry would create another row.
        if (currentEntry != null && !currentEntry.isSent) {
            return ClipContext(currentEntry.id, generation, currentUrl, documentRevision)
        }

        // No usable receipt remains, or this page has already been clipped.
        // Fork a fresh attempt so every Add-to-Obsidian action gets its own
        // callback ID and exact resulting note target.
        val url = navigation.currentUrl()
        if (!AppLinks.isWebUrl(url)) {
            return null
        }
        currentHistoryEntryId = recordHistoryReceipt(Origin.VIEW, url!!)
        val replacement = ClipContext(currentHistoryEntryId, navigation.currentGeneration(), url, documentRevision)
        updateHistoryPage(replacement, url, currentPageTitle)
        return replacement
    }

    private fun recordHistoryReceipt(origin: Origin, url: String): String? = try {
        historyRepository.recordReceived(origin, url)
    } catch (error: RuntimeException) {
        // History must never prevent the browser/clipper workflow. Very
        // large URLs or an unavailable preference store remain usable,
        // but that individual attempt is left untracked.
        Log.w(TAG, "Continuing without a clip-history entry", error)
        null
    }

    private fun findHistoryEntry(entryId: String?): ClipHistoryEntry? {
        if (entryId == null) {
            return null
        }
        return historyRepository.entries().firstOrNull { it.id == entryId }
    }

    private fun isCurrentClipContext(context: ClipContext?): Boolean = context != null &&
        context.isCurrentAttempt(
            navigation.isCurrent(context.navigationGeneration),
            navigation.currentUrl(),
            documentRevision,
            currentHistoryEntryId,
        )

    private fun isCurrentDocumentContext(context: ClipContext?): Boolean = context != null &&
        context.isSameDocument(
            navigation.isCurrent(context.navigationGeneration),
            navigation.currentUrl(),
            documentRevision,
        )

    // --- Back, load state, status -------------------------------------------

    private fun navigateBack() {
        val session = pageSession
        when {
            settingsPanel.visibility == View.VISIBLE -> if (!settingsPanel.navigateBack()) hideSettings()
            historyPanel.visibility == View.VISIBLE -> hideHistory()
            selectedSurface == Surface.CLIP && popupIsAuxiliary -> closeAuxiliaryPopup()
            selectedSurface == Surface.CLIP -> selectWebsiteSurface()
            session != null && session.isOpen && canGoBack -> session.goBack()
            else -> finish()
        }
    }

    private fun showBrowserState(titleResource: Int, messageResource: Int, loading: Boolean, showRetry: Boolean) {
        chrome.stateTitle.setText(titleResource)
        chrome.stateMessage.setText(messageResource)
        chrome.stateSpinner.visibility = if (loading) View.VISIBLE else View.GONE
        chrome.retryButton.visibility = if (showRetry) View.VISIBLE else View.GONE
        chrome.stateCard.visibility = View.VISIBLE
        chrome.stateCard.bringToFront()
        when {
            chrome.popupContainer.visibility == View.VISIBLE -> chrome.popupContainer.bringToFront()
            settingsPanel.visibility == View.VISIBLE -> settingsPanel.bringToFront()
            historyPanel.visibility == View.VISIBLE -> historyPanel.bringToFront()
        }
        updateClipButton()
    }

    private fun hideBrowserState() {
        chrome.stateCard.visibility = View.GONE
        updateClipButton()
    }

    /** Progress and problems for the log (the smoke test reads these lines). */
    private fun setStatus(message: String) {
        Log.d(TAG, message)
    }

    // --- Listeners --------------------------------------------------------

    private inner class ChromeActions : BrowserChrome.Actions {
        override fun onRefresh() = refreshCurrentPage()

        override fun onToggleReader() = sendPageTool(clipperBridge::toggleReader)

        override fun onToggleHighlighter() = sendPageTool(clipperBridge::toggleHighlighter)

        override fun onAddressFocusChanged(hasFocus: Boolean) = setAddressEditing(hasFocus)

        override fun onAddressSubmitted() = loadTypedUrl()

        override fun onPaste() = pasteLinkFromClipboard()

        override fun onHome() = goHome()

        override fun onHistoryButton() {
            if (historyPanel.visibility == View.VISIBLE) hideHistory() else showHistory()
        }

        override fun onSettingsButton() {
            if (settingsPanel.visibility == View.VISIBLE) hideSettings() else showSettings()
        }

        override fun onPageMenu(anchor: View) {
            val url = navigation.currentUrl()
            if (AppLinks.isWebUrl(url)) {
                pageMenu.show(anchor, url!!, currentPageTitle)
            }
        }

        override fun onSurfaceToggle() {
            if (selectedSurface == Surface.WEBSITE) openClipper() else selectWebsiteSurface()
        }

        override fun onCloseAuxiliaryPopup() = closeAuxiliaryPopup()
    }

    private inner class SettingsPanelListener : SettingsPanel.Listener {
        override fun onClose() = hideSettings()

        override fun onThemeSelected(mode: AppSettings.ThemeMode) {
            AppSettings.setThemeMode(this@MainActivity, mode)
            runtime.settings.setPreferredColorScheme(ClipperApplication.geckoColorScheme(mode))
            // Native views take their colors when built; recreate rebuilds
            // them and comes back to Settings.
            recreate()
        }

        override fun onChooseVaultFolder() = storageAccess.chooseVaultFolder()

        override fun onClearVaultFolder() = storageAccess.clearVaultFolder()

        override fun onOpenClipperSettings(section: String?) = openClipperSettings(section, fromAppSettings = true)

        override fun onAutoOpenClipperChanged(enabled: Boolean) =
            AppSettings.setAutoOpenClipper(this@MainActivity, enabled)

        override fun onOpenInReaderChanged(enabled: Boolean) = AppSettings.setOpenInReader(this@MainActivity, enabled)

        override fun onSettingsFileSyncChanged(enabled: Boolean) {
            if (enabled) storageAccess.chooseSettingsFile() else storageAccess.stopSettingsFileSync()
        }

        override fun onChangeSettingsFile() = storageAccess.chooseSettingsFile()
    }

    private inner class SettingsSyncListener : SettingsFileSync.Listener {
        override fun onSettingsApplied(fileName: String?) {
            // Reload an open clipper page so it shows the new templates.
            popupSession?.takeIf { it.isOpen }?.reload()
            Toast.makeText(this@MainActivity, getString(R.string.settings_file_applied, fileName), Toast.LENGTH_SHORT)
                .show()
        }

        override fun onSettingsSyncProblem(message: String) {
            Toast.makeText(this@MainActivity, message, Toast.LENGTH_LONG).show()
        }

        override fun onSettingsFileCreated(uri: Uri, fileName: String?) {
            storageAccess.onSettingsFileCreated(uri)
            settingsPanel.setSettingsFileLabel(fileName)
            Toast.makeText(this@MainActivity, getString(R.string.settings_file_created, fileName), Toast.LENGTH_SHORT)
                .show()
        }

        override fun onSettingsFileCreateFailed(uri: Uri, message: String) {
            // Drop the empty file the picker made and the access to it.
            storageAccess.onSettingsFileCreateFailed(uri)
            Toast.makeText(this@MainActivity, message, Toast.LENGTH_LONG).show()
        }
    }

    private inner class SaveHandoffHost : SaveHandoffController.Host {
        override fun activePopupContext(): ClipContext? = activePopupContext

        override fun resolveHandoffContext(popupContext: ClipContext?): ClipContext? =
            this@MainActivity.resolveHandoffContext(popupContext)

        override fun isCurrentClipContext(context: ClipContext?): Boolean =
            this@MainActivity.isCurrentClipContext(context)

        override fun onSaveHandedOff(popupContext: ClipContext?, isCurrentContext: Boolean) {
            if (isCurrentContext) {
                navigation.onSaveHandoff()
            }
            // Tear down the overlay deterministically in this UI turn. A
            // delayed View callback raced the Activity pause and could leave
            // a dead full-screen Gecko surface on return.
            if (popupContext == activePopupContext) {
                discardPopup()
            }
        }

        override fun onNoteOpened() = navigation.onExternalActivityLaunched()

        override fun onReturnedFromHandoff() = discardPopup()

        override fun currentHistoryEntryId(): String? = currentHistoryEntryId

        override fun setStatus(message: String, colorResource: Int) = this@MainActivity.setStatus(message)

        override fun openClipperSettings() = this@MainActivity.openClipperSettings()

        override fun openHistoryPage(entry: ClipHistoryEntry) = this@MainActivity.openHistoryPage(entry)

        override fun refreshHistory(force: Boolean) {
            if (force || historyPanel.visibility == View.VISIBLE) {
                renderHistory()
            }
        }

        override fun isDestroying(): Boolean = destroying
    }

    private companion object {
        const val TAG = "MarkdownClipper"
        const val EXTENSION_ID = "md-clip@huju.dev"
        const val EXTENSION_LOCATION = "resource://android/assets/extensions/md-clip/"
        const val STATE_CURRENT_URL = "current_url"
        const val STATE_SETTINGS_OPEN = "settings_open"
        const val STATE_CURRENT_TITLE = "current_title"
        const val STATE_HISTORY_ENTRY_ID = "history_entry_id"
        const val AUTO_CLIP_SETTLE_MILLIS = 700L
        const val REPAINT_RECOVERY_MILLIS = 2_500L

        /** Loaded by the clipper popup to switch back to the page. */
        const val SHOW_PAGE_URI = "webclipper:show-page"

        private fun isActionEnabled(action: WebExtension.Action?): Boolean = action != null && action.enabled != false

        private fun accessibility(visible: Boolean): Int = if (visible) {
            View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        } else {
            View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
    }
}
