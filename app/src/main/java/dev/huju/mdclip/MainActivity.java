package dev.huju.mdclip;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.ComponentActivity;
import androidx.activity.OnBackPressedCallback;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import org.mozilla.geckoview.AllowOrDeny;
import org.mozilla.geckoview.GeckoResult;
import org.mozilla.geckoview.GeckoRuntime;
import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.WebRequestError;
import org.mozilla.geckoview.GeckoView;
import org.mozilla.geckoview.WebExtension;

import org.mozilla.geckoview.WebResponse;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.WeakHashMap;

public final class MainActivity extends ComponentActivity implements
        WebExtension.ActionDelegate,
        WebExtension.TabDelegate,
        WebExtension.SessionTabDelegate {

    private static final String TAG = "MarkdownClipper";
    private static final String EXTENSION_ID = "md-clip@huju.dev";
    private static final String EXTENSION_LOCATION =
            "resource://android/assets/extensions/md-clip/";
    private static final String STATE_CURRENT_URL = "current_url";
    private static final String STATE_SETTINGS_OPEN = "settings_open";
    private static final String STATE_CURRENT_TITLE = "current_title";
    private static final String STATE_HISTORY_ENTRY_ID = "history_entry_id";
    private static final long AUTO_CLIP_SETTLE_MILLIS = 700;
    private static final long REPAINT_RECOVERY_MILLIS = 2_500;

    private enum Surface {
        WEBSITE,
        CLIP
    }

    private GeckoRuntime runtime;
    private GeckoSession pageSession;
    private GeckoSession popupSession;
    private final List<GeckoSession> detachedSessions = new ArrayList<>();

    private BrowserChrome chrome;
    private PullRefreshGeckoView pageView;
    private GeckoView popupView;
    private SwipeRefreshLayout pageRefresh;
    private View popupContainer;
    /** Back bar above extension pages shown in the popup, such as clipper settings. */
    private Ui.Header popupHeader;
    /** The popup shows an extension page (settings…) rather than the clipper. */
    private boolean popupIsAuxiliary;
    /** That page was opened from the clip view, so closing it reopens the clipper. */
    private boolean auxiliaryReturnsToClip;
    /** The extension page was opened from the app's Settings; back returns there. */
    private boolean auxiliaryReturnsToSettings;
    private EditText addressInput;
    private ImageButton pasteButton;
    /** Toolbar buttons hidden while the address bar is being edited. */
    private List<View> addressSideButtons;
    private ProgressBar progress;
    private Button surfaceToggleButton;
    /** Row above the bottom bar on web pages: Reader, Highlight and Clip/Page. */
    private LinearLayout pageToolsRow;
    private Button readerChip;
    private Button highlightChip;
    /** Native port to the clipper's background script (extension/android-bridge.ts). */
    private final ClipperBridge clipperBridge = new ClipperBridge(new ClipperBridge.Listener() {
        @Override
        public void onClipperConnected() {
            settingsFileSync.check();
            if (navigation != null
                    && pendingAutoReaderGeneration == navigation.currentGeneration()) {
                maybeOpenInReader(pendingAutoReaderGeneration);
            }
            clipperBridge.requestState();
            updatePageTools();
        }

        @Override
        public void onClipperDisconnected() {
            settingsFileSync.onClipperDisconnected();
            updatePageTools();
        }

        @Override
        public void onClipperEvent(ClipperEvent event) {
            if (event instanceof ClipperEvent.SettingsExport) {
                settingsFileSync.onExport(((ClipperEvent.SettingsExport) event).getJson());
            } else if (event instanceof ClipperEvent.SettingsImported) {
                ClipperEvent.SettingsImported imported = (ClipperEvent.SettingsImported) event;
                settingsFileSync.onImported(imported.getOk(), imported.getError());
            } else if (event instanceof ClipperEvent.Favicon) {
                ClipperEvent.Favicon favicon = (ClipperEvent.Favicon) event;
                favicons.fetch(favicon.getHost(), favicon.getIconUrl(), MainActivity.this::onFaviconSaved);
            } else if (event instanceof ClipperEvent.State) {
                ClipperEvent.State state = (ClipperEvent.State) event;
                readerActive = state.getReader();
                highlighterActive = state.getHighlighter();
                updatePageTools();
            }
        }
    });
    private boolean readerActive;
    private boolean highlighterActive;
    /** Generation the "open in reading view" setting already switched, else -1. */
    private long autoReaderGeneration = -1;
    private FaviconStore favicons;
    private HomeScreen homeScreen;
    private SettingsFileSync settingsFileSync;
    /** The followed file while a new one is being written; released once that worked. */
    private final StorageAccessController storageAccess =
            new StorageAccessController(this, new StorageAccessController.Host() {
                @Override
                public SettingsFileSync settingsFileSync() {
                    return settingsFileSync;
                }

                @Override
                public void onSettingsFileLabelChanged(String label) {
                    settingsPanel.setSettingsFileLabel(label);
                }

                @Override
                public void onVaultFolderChanged(String label) {
                    settingsPanel.setVaultFolderLabel(label);
                    renderHistory();
                }
            });
    private ImageButton historyButton;
    private ImageButton pageMenuButton;
    private ImageButton settingsButton;
    private HistoryPanel historyPanel;
    private SettingsPanel settingsPanel;
    private LinearLayout stateCard;
    private TextView stateTitle;
    private TextView stateMessage;
    private ProgressBar stateSpinner;
    private Button retryButton;

    private WebExtension clipperExtension;
    private WebExtension.Action defaultAction;
    private WebExtension.Action pageAction;

    private ClipNavigationCoordinator navigation;
    private ClipHistoryRepository historyRepository;
    private String currentHistoryEntryId;
    /** Generation of the latest load the user typed or pasted, else -1. */
    private long typedLoadGeneration = -1;
    /** Generation whose load failed because the host doesn't exist, else -1. */
    private long unknownHostGeneration = -1;
    /**
     * Generation whose latest page start was an app link (webclipper: or
     * obsidian:) that onLoadRequest denied. Gecko still reports a start and a
     * failed stop for it; neither is a page load.
     */
    private long interceptedLoadGeneration = -1;
    private String currentPageTitle;
    private ClipContext pendingPopupContext;
    private ClipContext activePopupContext;
    private final Map<GeckoSession, ClipContext> sessionClipContexts =
            Collections.synchronizedMap(new WeakHashMap<>());
    private boolean canGoBack;
    /** True from page start until page stop; the progress bar shows only then. */
    private boolean pageLoading;
    private boolean activityStarted;
    private SaveHandoffController saveHandoff;
    private NotePresenceTracker notePresence;
    private WebPrompts webPrompts;
    private final FileTransferController fileTransfers =
            new FileTransferController(this, () -> this.destroying);
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    /** Loaded by the clipper popup to switch back to the page. */
    static final String SHOW_PAGE_URI = "webclipper:show-page";
    private Surface selectedSurface = Surface.WEBSITE;
    private long documentRevision;
    private long refreshGeneration = -1;
    private boolean destroying;

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(AppSettings.themedContext(newBase));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getOnBackPressedDispatcher().addCallback(
                this,
                new OnBackPressedCallback(true) {
                    @Override
                    public void handleOnBackPressed() {
                        if (addressInput != null && addressInput.hasFocus()) {
                            addressInput.clearFocus();
                            return;
                        }
                        navigateBack();
                    }
                }
        );
        runtime = ((ClipperApplication) getApplication()).getRuntime();
        webPrompts = new WebPrompts(this, fileTransfers::pickFiles);
        historyRepository = ClipHistoryRepositories.create(this);
        notePresence = new NotePresenceTracker(this, historyRepository);
        saveHandoff = new SaveHandoffController(this, historyRepository, notePresence,
                new SaveHandoffController.Host() {
                    @Override
                    public ClipContext activePopupContext() {
                        return activePopupContext;
                    }

                    @Override
                    public ClipContext resolveHandoffContext(ClipContext popupContext) {
                        return MainActivity.this.resolveHandoffContext(popupContext);
                    }

                    @Override
                    public boolean isCurrentClipContext(ClipContext context) {
                        return MainActivity.this.isCurrentClipContext(context);
                    }

                    @Override
                    public void onSaveHandedOff(ClipContext popupContext, boolean isCurrentContext) {
                        if (isCurrentContext) {
                            navigation.onSaveHandoff();
                        }
                        // Tear down the overlay deterministically in this UI turn. A
                        // delayed View callback raced the Activity pause and could
                        // leave a dead full-screen Gecko surface on return.
                        if (Objects.equals(popupContext, activePopupContext)) {
                            discardPopup();
                        }
                    }

                    @Override
                    public void onNoteOpened() {
                        navigation.onExternalActivityLaunched();
                    }

                    @Override
                    public void onReturnedFromHandoff() {
                        discardPopup();
                    }

                    @Override
                    public String currentHistoryEntryId() {
                        return currentHistoryEntryId;
                    }

                    @Override
                    public void setStatus(String message, int colorResource) {
                        MainActivity.this.setStatus(message, colorResource);
                    }

                    @Override
                    public void openClipperSettings() {
                        MainActivity.this.openClipperSettings();
                    }

                    @Override
                    public void openHistoryPage(ClipHistoryEntry entry) {
                        MainActivity.this.openHistoryPage(entry);
                    }

                    @Override
                    public void refreshHistory(boolean force) {
                        if (force || historyPanel.getVisibility() == View.VISIBLE) {
                            renderHistory();
                        }
                    }

                    @Override
                    public boolean isDestroying() {
                        return destroying;
                    }
                });
        favicons = new FaviconStore(this);
        homeScreen = new HomeScreen(this, historyRepository, notePresence, favicons);
        settingsFileSync = new SettingsFileSync(this, clipperBridge::importSettings,
                clipperBridge::exportSettings,
                new SettingsFileSync.Listener() {
                    @Override
                    public void onSettingsApplied(String fileName) {
                        // Reload an open clipper page so it shows the new templates.
                        if (popupSession != null && popupSession.isOpen()) {
                            popupSession.reload();
                        }
                        Toast.makeText(MainActivity.this,
                                getString(R.string.settings_file_applied, fileName),
                                Toast.LENGTH_SHORT).show();
                    }

                    @Override
                    public void onSettingsSyncProblem(String message) {
                        Toast.makeText(MainActivity.this, message, Toast.LENGTH_LONG).show();
                    }

                    @Override
                    public void onSettingsFileCreated(Uri uri, String fileName) {
                        storageAccess.onSettingsFileCreated(uri);
                        settingsPanel.setSettingsFileLabel(fileName);
                        Toast.makeText(MainActivity.this,
                                getString(R.string.settings_file_created, fileName),
                                Toast.LENGTH_SHORT).show();
                    }

                    @Override
                    public void onSettingsFileCreateFailed(Uri uri, String message) {
                        // Drop the empty file the picker made and the access to it.
                        storageAccess.onSettingsFileCreateFailed(uri);
                        Toast.makeText(MainActivity.this, message, Toast.LENGTH_LONG).show();
                    }
                });
        if (savedInstanceState != null) {
            currentHistoryEntryId = savedInstanceState.getString(
                    STATE_HISTORY_ENTRY_ID
            );
            currentPageTitle = savedInstanceState.getString(STATE_CURRENT_TITLE);
        }

        buildUi();
        navigation = new ClipNavigationCoordinator(
                new ClipNavigationCoordinator.Scheduler() {
                    @Override
                    public void postDelayed(Runnable runnable, long delayMillis) {
                        pageView.postDelayed(runnable, delayMillis);
                    }

                    @Override
                    public void removeCallbacks(Runnable runnable) {
                        pageView.removeCallbacks(runnable);
                    }
                },
                AUTO_CLIP_SETTLE_MILLIS,
                REPAINT_RECOVERY_MILLIS
        );

        installBundledExtension();
        String restoredUrl = savedInstanceState != null
                ? savedInstanceState.getString(STATE_CURRENT_URL)
                : null;
        if (restoredUrl != null && restoredUrl.startsWith("data:")) {
            // The home page: build it again, so it has the current theme's
            // colors (e.g. after a theme change) and the latest history.
            showStartPage();
        } else if (restoredUrl != null && !restoredUrl.isBlank()) {
            if (AppLinks.isWebUrl(restoredUrl)) {
                setAddressText(restoredUrl);
            }
            loadPage(PageLoadRequest.preserve(restoredUrl, false));
        } else {
            handleIntent(getIntent());
        }
        if (savedInstanceState != null
                && savedInstanceState.getBoolean(STATE_SETTINGS_OPEN, false)) {
            showSettings();
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        if (navigation != null
                && navigation.currentUrl() != null
                && !navigation.currentUrl().isBlank()) {
            outState.putString(STATE_CURRENT_URL, navigation.currentUrl());
        }
        if (currentHistoryEntryId != null) {
            outState.putString(STATE_HISTORY_ENTRY_ID, currentHistoryEntryId);
        }
        if (currentPageTitle != null && !currentPageTitle.isBlank()) {
            outState.putString(STATE_CURRENT_TITLE, currentPageTitle);
        }
        if (settingsPanel != null && settingsPanel.getVisibility() == View.VISIBLE) {
            outState.putBoolean(STATE_SETTINGS_OPEN, true);
        }
        super.onSaveInstanceState(outState);
    }

    @Override
    protected void onStart() {
        super.onStart();
        activityStarted = true;
        navigation.onHostStarted();
        ensurePageSessionReady();
        restorePendingRepaint();
        setPopupSessionActive(isClipSurfaceVisible());
        maybeAutoOpenClipper();
    }

    @Override
    protected void onResume() {
        super.onResume();
        settingsFileSync.check();
        ensurePageSessionReady();
        restorePendingRepaint();
        setPopupSessionActive(isClipSurfaceVisible());
        saveHandoff.onResume();
        if (historyPanel.getVisibility() == View.VISIBLE) {
            renderHistory();
        }
        saveHandoff.checkUnconfirmedClip();
        maybeAutoOpenClipper();
    }

    @Override
    protected void onPause() {
        saveHandoff.onPause();
        super.onPause();
    }

    @Override
    protected void onStop() {
        activityStarted = false;
        navigation.onHostStopped();
        setPageSessionActive(false);
        setPopupSessionActive(false);
        super.onStop();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        hideHistory();
        hideSettings();
        discardPopup();
        handleIntent(intent);
    }

    private void buildUi() {
        historyPanel = new HistoryPanel(this, new HistoryPanel.Listener() {
            @Override
            public void onClose() {
                hideHistory();
            }

            @Override
            public void onClearRequested() {
                confirmClearHistory();
            }

            @Override
            public void onOpenPage(ClipHistoryEntry entry) {
                openHistoryPage(entry);
            }

            @Override
            public void onOpenNote(ClipHistoryEntry entry) {
                saveHandoff.openNote(entry);
            }

            @Override
            public void onDeleteRequested(List<ClipHistoryEntry> entries) {
                confirmDeleteHistoryEntries(entries);
            }
        });
        historyPanel.setPresenceLookup(notePresence::presence);
        historyPanel.setFaviconLookup(favicons::get);
        settingsPanel = new SettingsPanel(
                this,
                BuildConfig.VERSION_NAME,
                AppSettings.themeMode(this),
                StorageAccessController.vaultFolderLabel(AppSettings.vaultFolderUri(this)),
                AppSettings.autoOpenClipper(this),
                AppSettings.openInReader(this),
                settingsFileSync.displayName(AppSettings.settingsFileUri(this)),
                new SettingsPanel.Listener() {
                    @Override
                    public void onClose() {
                        hideSettings();
                    }

                    @Override
                    public void onThemeSelected(AppSettings.ThemeMode mode) {
                        AppSettings.setThemeMode(MainActivity.this, mode);
                        runtime.getSettings().setPreferredColorScheme(
                                ClipperApplication.geckoColorScheme(mode));
                        // Native views take their colors when built; recreate
                        // rebuilds them and comes back to Settings.
                        recreate();
                    }

                    @Override
                    public void onChooseVaultFolder() {
                        storageAccess.chooseVaultFolder();
                    }

                    @Override
                    public void onClearVaultFolder() {
                        storageAccess.clearVaultFolder();
                    }

                    @Override
                    public void onOpenClipperSettings(String section) {
                        openClipperSettings(section, true);
                    }

                    @Override
                    public void onAutoOpenClipperChanged(boolean enabled) {
                        AppSettings.setAutoOpenClipper(MainActivity.this, enabled);
                    }

                    @Override
                    public void onOpenInReaderChanged(boolean enabled) {
                        AppSettings.setOpenInReader(MainActivity.this, enabled);
                    }

                    @Override
                    public void onSettingsFileSyncChanged(boolean enabled) {
                        if (enabled) {
                            storageAccess.chooseSettingsFile();
                        } else {
                            storageAccess.stopSettingsFileSync();
                        }
                    }

                    @Override
                    public void onChangeSettingsFile() {
                        storageAccess.chooseSettingsFile();
                    }
                }
        );
        chrome = new BrowserChrome(this, new BrowserChrome.Actions() {
            @Override
            public void onRefresh() {
                refreshCurrentPage();
            }

            @Override
            public void onToggleReader() {
                sendPageTool(clipperBridge::toggleReader);
            }

            @Override
            public void onToggleHighlighter() {
                sendPageTool(clipperBridge::toggleHighlighter);
            }

            @Override
            public void onAddressFocusChanged(boolean hasFocus) {
                setAddressEditing(hasFocus);
            }

            @Override
            public void onAddressSubmitted() {
                loadTypedUrl();
            }

            @Override
            public void onPaste() {
                pasteLinkFromClipboard();
            }

            @Override
            public void onHome() {
                goHome();
            }

            @Override
            public void onHistoryButton() {
                if (historyPanel.getVisibility() == View.VISIBLE) {
                    hideHistory();
                } else {
                    showHistory();
                }
            }

            @Override
            public void onSettingsButton() {
                if (settingsPanel.getVisibility() == View.VISIBLE) {
                    hideSettings();
                } else {
                    showSettings();
                }
            }

            @Override
            public void onPageMenu(View anchor) {
                showPageMenu(anchor);
            }

            @Override
            public void onSurfaceToggle() {
                if (selectedSurface == Surface.WEBSITE) {
                    openClipper();
                } else {
                    selectWebsiteSurface();
                }
            }

            @Override
            public void onCloseAuxiliaryPopup() {
                closeAuxiliaryPopup();
            }
        }, historyPanel, settingsPanel);
        pageView = chrome.pageView;
        pageRefresh = chrome.pageRefresh;
        popupContainer = chrome.popupContainer;
        popupHeader = chrome.popupHeader;
        popupView = chrome.popupView;
        addressInput = chrome.addressInput;
        pasteButton = chrome.pasteButton;
        addressSideButtons = chrome.addressSideButtons;
        progress = chrome.progress;
        surfaceToggleButton = chrome.surfaceToggleButton;
        pageToolsRow = chrome.pageToolsRow;
        readerChip = chrome.readerChip;
        highlightChip = chrome.highlightChip;
        historyButton = chrome.historyButton;
        pageMenuButton = chrome.pageMenuButton;
        settingsButton = chrome.settingsButton;
        stateCard = chrome.stateCard;
        stateTitle = chrome.stateTitle;
        stateMessage = chrome.stateMessage;
        stateSpinner = chrome.stateSpinner;
        retryButton = chrome.retryButton;
        setContentView(chrome.root);
    }

    /** Shows the page tool row on web pages, except while typing an address. */
    private void updatePageTools() {
        if (pageToolsRow == null) {
            return;
        }
        boolean onWebPage = navigation != null && AppLinks.isWebUrl(navigation.currentUrl());
        boolean editing = addressInput != null && addressInput.hasFocus();
        pageToolsRow.setVisibility(onWebPage && !editing ? View.VISIBLE : View.GONE);
        if (pageMenuButton != null) {
            pageMenuButton.setVisibility(onWebPage && !editing ? View.VISIBLE : View.GONE);
        }
        boolean toolsReady = clipperBridge.isConnected() && pageSession != null && pageSession.isOpen();
        chrome.styleToolChip(readerChip, readerActive, toolsReady,
                R.string.tool_reader_on, R.string.tool_reader_off);
        chrome.styleToolChip(highlightChip, highlighterActive, toolsReady,
                R.string.tool_highlight_on, R.string.tool_highlight_off);
    }

    private void showPageMenu(View anchor) {
        String url = navigation != null ? navigation.currentUrl() : null;
        if (!AppLinks.isWebUrl(url)) {
            return;
        }
        android.widget.PopupMenu menu = new android.widget.PopupMenu(this, anchor);
        menu.getMenu().add(0, 1, 0, R.string.menu_open_in_browser);
        menu.getMenu().add(0, 2, 1, R.string.menu_share_link);
        menu.getMenu().add(0, 3, 2, R.string.menu_copy_link);
        menu.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 1:
                    openInBrowser(url);
                    return true;
                case 2:
                    Intent share = new Intent(Intent.ACTION_SEND)
                            .setType("text/plain")
                            .putExtra(Intent.EXTRA_TEXT, url);
                    if (currentPageTitle != null && !currentPageTitle.isBlank()) {
                        share.putExtra(Intent.EXTRA_SUBJECT, currentPageTitle);
                    }
                    startActivity(Intent.createChooser(share, null));
                    return true;
                case 3:
                    android.content.ClipboardManager clipboard =
                            getSystemService(android.content.ClipboardManager.class);
                    if (clipboard != null) {
                        clipboard.setPrimaryClip(
                                android.content.ClipData.newRawUri(null, Uri.parse(url)));
                        // Android 13+ shows its own copy confirmation.
                        if (android.os.Build.VERSION.SDK_INT < 33) {
                            Toast.makeText(this, R.string.toast_link_copied,
                                    Toast.LENGTH_SHORT).show();
                        }
                    }
                    return true;
                default:
                    return false;
            }
        });
        menu.show();
    }

    /**
     * Hands the page to the user's default browser: the app Android picks for
     * a plain web link. If that is this app or the "choose an app" screen,
     * a chooser without this app is shown instead.
     */
    private void openInBrowser(String url) {
        Uri uri = Uri.parse(url);
        Intent view = new Intent(Intent.ACTION_VIEW, uri)
                .addCategory(Intent.CATEGORY_BROWSABLE);
        android.content.pm.PackageManager packages = getPackageManager();
        android.content.pm.ResolveInfo preferred = packages.resolveActivity(
                view, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY);
        String browser = preferred != null && preferred.activityInfo != null
                ? preferred.activityInfo.packageName
                : null;
        try {
            if (browser != null
                    && !browser.equals(getPackageName())
                    && !browser.equals("android")) {
                startActivity(new Intent(view).setPackage(browser));
                return;
            }
            List<android.os.Parcelable> excluded = new ArrayList<>();
            excluded.add(new android.content.ComponentName(this, MainActivity.class));
            Intent chooser = Intent.createChooser(view, getString(R.string.menu_open_in_browser))
                    .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS,
                            excluded.toArray(new android.os.Parcelable[0]));
            startActivity(chooser);
        } catch (android.content.ActivityNotFoundException error) {
            Toast.makeText(this, R.string.toast_no_browser, Toast.LENGTH_SHORT).show();
        }
    }

    /** Reader and Highlight act on the page, so they also bring it back into view. */
    private void sendPageTool(Runnable command) {
        if (selectedSurface != Surface.WEBSITE) {
            selectWebsiteSurface();
        }
        command.run();
    }

    /**
     * The document the page session is loading or showed last. A new session
     * first loads about:blank, whose "page stop" comes before the real page.
     */
    private String loadingDocumentUrl;

    /** A page whose auto reading view waits for the clipper to connect. */
    private long pendingAutoReaderGeneration = -1;

    private void maybeOpenInReader(long generation) {
        if (!AppSettings.openInReader(this)
                || autoReaderGeneration == generation
                || navigation == null
                || !AppLinks.isWebUrl(navigation.currentUrl())
                || !AppLinks.isWebUrl(loadingDocumentUrl)) {
            return;
        }
        if (!clipperBridge.isConnected()) {
            // The clipper isn't connected yet (app just started): ask again
            // once it is, if this page is still the current one.
            pendingAutoReaderGeneration = generation;
            return;
        }
        // Once per load: turning the reader off reloads the page, which must
        // not switch it straight back on.
        autoReaderGeneration = generation;
        pendingAutoReaderGeneration = -1;
        clipperBridge.setReader(true);
    }

    /** Stores the site's icon for history, once per host every couple of weeks. */
    private void maybeFetchFavicon() {
        String url = navigation != null ? navigation.currentUrl() : null;
        if (!AppLinks.isWebUrl(url) || !AppLinks.isWebUrl(loadingDocumentUrl)) {
            return;
        }
        String host = HistoryCardModel.host(url);
        if (!favicons.needsFetch(host)) {
            return;
        }
        if (clipperBridge.isConnected()) {
            // The clipper reads the page's own icon link; the reply arrives
            // as a favicon event.
            clipperBridge.requestFavicon(host);
        } else {
            favicons.fetch(host, null, this::onFaviconSaved);
        }
    }

    /** Fetches /favicon.ico for listed sites that have no icon yet (older history). */
    private void backfillFavicons(List<ClipHistoryEntry> entries) {
        for (ClipHistoryEntry entry : entries) {
            String host = HistoryCardModel.host(HistoryCardModel.displayUrl(entry));
            if (favicons.get(host) == null && favicons.needsFetch(host)) {
                favicons.fetch(host, null, this::onFaviconSaved);
            }
        }
    }

    private void onFaviconSaved() {
        if (historyPanel != null && historyPanel.getVisibility() == View.VISIBLE) {
            renderHistory();
        }
    }

    private void setPopupAuxiliary(boolean auxiliary, boolean returnsToClip) {
        popupIsAuxiliary = auxiliary;
        auxiliaryReturnsToClip = auxiliary && returnsToClip;
        if (!auxiliary) {
            auxiliaryReturnsToSettings = false;
        }
        if (popupHeader != null) {
            popupHeader.title.setText(auxiliaryReturnsToSettings
                    ? R.string.popup_back_to_settings
                    : auxiliaryReturnsToClip
                    ? R.string.popup_back_to_clipper
                    : R.string.action_back);
            popupHeader.view.setVisibility(auxiliary ? View.VISIBLE : View.GONE);
        }
    }

    /** Leaves an extension page; back to a fresh clipper if it came from one. */
    private void closeAuxiliaryPopup() {
        boolean reopenClipper = auxiliaryReturnsToClip;
        boolean reopenSettings = auxiliaryReturnsToSettings;
        discardPopup();
        // tabs.create made the extension page Gecko's active tab. Hand that
        // back to the page, or the clipper has no tab to clip and the page
        // stays inactive (frozen).
        setPageSessionActive(true);
        if (reopenSettings) {
            selectWebsiteSurface();
            showSettings();
        } else if (reopenClipper) {
            openClipper();
        }
    }

    private GeckoSession createSession(
            boolean isPrimaryPage,
            long generation,
            ClipContext clipContext
    ) {
        return createSession(isPrimaryPage, generation, clipContext, true);
    }

    private GeckoSession createSession(
            boolean isPrimaryPage,
            long generation,
            ClipContext clipContext,
            boolean open
    ) {
        GeckoSession session = new GeckoSession();
        if (clipContext != null) {
            sessionClipContexts.put(session, clipContext);
        }
        session.setPromptDelegate(webPrompts);
        session.setContentDelegate(new GeckoSession.ContentDelegate() {
            @Override
            public void onExternalResponse(GeckoSession source, WebResponse response) {
                fileTransfers.saveDownload(response);
            }

            @Override
            public void onCloseRequest(GeckoSession source) {
                if (!isPrimaryPage) {
                    runOnUiThread(() -> dismissAuxiliarySession(source));
                }
            }

            @Override
            public void onCrash(GeckoSession source) {
                handleSessionUnavailable(source, isPrimaryPage, generation, "crashed");
            }

            @Override
            public void onKill(GeckoSession source) {
                handleSessionUnavailable(source, isPrimaryPage, generation, "was released");
            }

            @Override
            public void onFirstContentfulPaint(GeckoSession source) {
                if (isCurrentPageCallback(source, generation)) {
                    navigation.onFirstContentfulPaint(generation);
                    finishPageRefresh(generation);
                    hideBrowserState();
                    setStatus(getString(R.string.status_ready), R.color.clipper_text_muted);
                    updateClipButton();
                    maybeAutoOpenClipper();
                }
            }

            @Override
            public void onTitleChange(GeckoSession source, String title) {
                if (!isCurrentPageCallback(source, generation)) {
                    return;
                }
                ClipContext context = contextForSession(source);
                if (!isCurrentDocumentContext(context)) {
                    return;
                }
                currentPageTitle = title != null ? title.trim() : null;
                updateHistoryPage(
                        context,
                        navigation.currentUrl(),
                        currentPageTitle
                );
            }

            @Override
            public void onPaintStatusReset(GeckoSession source) {
                Log.d(TAG, "Paint status reset, current=" + isCurrentPageCallback(source, generation));
                if (isCurrentPageCallback(source, generation)) {
                    navigation.onPaintStatusReset(generation);
                    pageView.coverUntilFirstPaint(
                            getColor(R.color.clipper_background)
                    );
                    updateClipButton();
                    if (activityStarted) {
                        showBrowserState(
                                R.string.state_restoring_title,
                                R.string.state_restoring_message,
                                true,
                                false
                        );
                        navigation.maybeScheduleRepaintRecovery(
                                MainActivity.this::recoverPageSession
                        );
                    }
                } else if (popupView.getSession() == source) {
                    popupView.coverUntilFirstPaint(
                            getColor(R.color.clipper_surface)
                    );
                }
            }
        });
        session.setNavigationDelegate(new GeckoSession.NavigationDelegate() {
            @Override
            public GeckoResult<AllowOrDeny> onLoadRequest(
                    GeckoSession source,
                LoadRequest request
            ) {
                if (SHOW_PAGE_URI.equals(request.uri)) {
                    // The clipper's reader and highlighter buttons ask to
                    // show the page (see extension/android-source-loader.cjs).
                    if (source == popupSession) {
                        runOnUiThread(MainActivity.this::selectWebsiteSurface);
                    }
                    return GeckoResult.deny();
                }
                if (request.uri != null && request.uri.startsWith(HomePage.SCHEME)) {
                    String uri = request.uri;
                    runOnUiThread(() -> handleHomeAction(uri));
                    return GeckoResult.deny();
                }
                if (AppLinks.isObsidianUri(request.uri)) {
                    saveHandoff.handleSaveLink(
                            request.uri,
                            handoffContextForSession(source)
                    );
                    return GeckoResult.deny();
                }
                return GeckoResult.allow();
            }

            @Override
            public void onLocationChange(
                    GeckoSession source,
                    String url,
                    List<GeckoSession.PermissionDelegate.ContentPermission> permissions,
                    Boolean hasUserGesture
            ) {
                if (isCurrentPageCallback(source, generation)
                        && url != null
                        && AppLinks.isWebUrl(url)) {
                    String previousUrl = navigation.currentUrl();
                    if (!Objects.equals(previousUrl, url)) {
                        pendingPopupContext = null;
                        if (popupSession != null || selectedSurface == Surface.CLIP) {
                            discardPopup();
                        }
                    }
                    setAddressText(url);
                    navigation.updateCurrentUrl(generation, url);
                    sessionClipContexts.put(
                            source,
                            new ClipContext(
                                    currentHistoryEntryId,
                                    generation,
                                    url,
                                    documentRevision
                            )
                    );
                    updateHistoryPage(
                            contextForSession(source),
                            url,
                            currentPageTitle
                    );
                }
            }

            @Override
            public GeckoResult<String> onLoadError(
                    GeckoSession source,
                    String uri,
                    WebRequestError error
            ) {
                if (error != null
                        && error.code == WebRequestError.ERROR_UNKNOWN_HOST
                        && isCurrentPageCallback(source, generation)) {
                    unknownHostGeneration = generation;
                }
                return null;
            }

            @Override
            public void onCanGoBack(GeckoSession source, boolean value) {
                if (isCurrentPageCallback(source, generation)) {
                    canGoBack = value;
                }
            }

            @Override
            public GeckoResult<GeckoSession> onNewSession(
                    GeckoSession source,
                    String uri
            ) {
                return GeckoResult.fromValue(
                        createPendingPopupSession(contextForSession(source))
                );
            }
        });
        session.setProgressDelegate(new GeckoSession.ProgressDelegate() {
            @Override
            public void onPageStart(GeckoSession source, String url) {
                Log.d(TAG, "Page start gen=" + generation + " current=" + isCurrentPageCallback(source, generation) + " " + (url != null && url.startsWith("data:") ? "data:…" : url));
                if (isCurrentPageCallback(source, generation) && AppLinks.isAppLink(url)) {
                    interceptedLoadGeneration = generation;
                    return;
                }
                if (isCurrentPageCallback(source, generation)) {
                    interceptedLoadGeneration = -1;
                    loadingDocumentUrl = url;
                    documentRevision++;
                    currentPageTitle = null;
                    if (popupSession != null
                            || pendingPopupContext != null
                            || selectedSurface == Surface.CLIP) {
                        discardPopup();
                    }
                    navigation.onPageStarted(generation);
                    if (AppLinks.isWebUrl(url)) {
                        navigation.updateCurrentUrl(generation, url);
                    }
                    sessionClipContexts.put(
                            source,
                            new ClipContext(
                                    currentHistoryEntryId,
                                    generation,
                                    AppLinks.isWebUrl(url) ? url : navigation.currentUrl(),
                                    documentRevision
                            )
                    );
                    pageAction = null;
                    setPageProgress(5, true);
                    showBrowserState(
                            R.string.state_loading_title,
                            R.string.state_loading_message,
                            true,
                            false
                    );
                    setStatus(getString(R.string.status_loading), R.color.clipper_text_muted);
                    updateClipButton();
                }
            }

            @Override
            public void onProgressChange(GeckoSession source, int value) {
                if (isCurrentPageCallback(source, generation)) {
                    setPageProgress(value, value < 100);
                }
            }

            @Override
            public void onPageStop(GeckoSession source, boolean success) {
                Log.d(TAG, "Page stop gen=" + generation + " current=" + isCurrentPageCallback(source, generation) + " success=" + success);
                if (isCurrentPageCallback(source, generation)
                        && interceptedLoadGeneration == generation) {
                    // The page under the denied app link is still showing.
                    interceptedLoadGeneration = -1;
                    return;
                }
                if (isCurrentPageCallback(source, generation)) {
                    setPageProgress(success ? 100 : 0, false);
                    navigation.onPageLoaded(generation, success);
                    finishPageRefresh(generation);
                    if (success) {
                        clipperBridge.requestState();
                        maybeFetchFavicon();
                        maybeOpenInReader(generation);
                        // Some WebExtensions expose only a default browser
                        // action. It is safe to use after this fresh tab has
                        // loaded and painted; stale per-page actions were
                        // cleared at navigation start.
                        if (defaultAction != null && pageAction == null) {
                            navigation.onPageActionReady(generation);
                        }
                        setStatus(
                                getString(R.string.status_ready),
                                R.color.clipper_text_muted
                        );
                    } else if (unknownHostGeneration == generation
                            && isNetworkConnected()) {
                        handleUnknownHost(generation);
                        return;
                    } else {
                        showBrowserState(
                                R.string.state_failed_title,
                                R.string.state_failed_message,
                                false,
                                true
                        );
                        setStatus(
                                getString(R.string.status_failed),
                                R.color.clipper_error
                        );
                    }
                    updateClipButton();
                    maybeAutoOpenClipper();
                }
            }
        });
        if (open) {
            session.open(runtime);
        }
        return session;
    }

    private boolean isCurrentPageCallback(GeckoSession source, long generation) {
        return source == pageSession && navigation.isCurrent(generation);
    }

    private void handleSessionUnavailable(
            GeckoSession source,
            boolean isPrimaryPage,
            long generation,
            String reason
    ) {
        runOnUiThread(() -> {
            if (destroying) {
                return;
            }
            if (!isPrimaryPage) {
                dismissAuxiliarySession(source);
                setStatus("Clipper panel " + reason + " · tap Clip to reopen", R.color.clipper_error);
                return;
            }
            if (!isCurrentPageCallback(source, generation)) {
                return;
            }

            Log.w(
                    TAG,
                    "Page GeckoSession " + reason
                            + "; generation=" + generation
                            + "; url=" + navigation.currentUrl()
            );
            navigation.onSessionUnavailable(generation);
            finishPageRefresh(generation);
            pageAction = null;
            canGoBack = false;
            showBrowserState(
                    R.string.state_restoring_title,
                    R.string.state_restoring_message,
                    true,
                    false
            );
            setStatus(getString(R.string.status_restoring), R.color.clipper_error);
            updateClipButton();
            if (activityStarted) {
                recoverPageSession();
            }
        });
    }

    private void dismissAuxiliarySession(GeckoSession session) {
        if (session == popupSession || popupView.getSession() == session) {
            discardPopup();
            return;
        }
        detachedSessions.remove(session);
        if (session != null && session.isOpen()) {
            session.close();
        }
    }

    /**
     * A session for GeckoView to open itself (tabs.create, window.open).
     * GeckoView requires it unopened, and fails the request otherwise
     * ("tabs.create is not supported"). Shown in the popup once Gecko has
     * opened it.
     */
    private GeckoSession createPendingPopupSession(ClipContext clipContext) {
        GeckoSession session = createSession(false, -1, clipContext, false);
        detachedSessions.add(session);
        showPopupSessionWhenOpen(session, 0);
        return session;
    }

    private void showPopupSessionWhenOpen(GeckoSession session, int attempt) {
        uiHandler.postDelayed(() -> {
            if (destroying || !detachedSessions.contains(session)) {
                return;
            }
            if (session.isOpen()) {
                if (clipperExtension != null) {
                    registerSessionDelegates(session);
                }
                showSessionInPopup(session);
            } else if (attempt < 100) {
                showPopupSessionWhenOpen(session, attempt + 1);
            } else {
                Log.w(TAG, "A new tab was never opened by Gecko");
                detachedSessions.remove(session);
            }
        }, 30);
    }

    private GeckoSession createDetachedSession(ClipContext clipContext) {
        GeckoSession session = createSession(false, -1, clipContext);
        detachedSessions.add(session);
        if (clipperExtension != null) {
            registerSessionDelegates(session);
        }
        return session;
    }

    private void replacePageSession(long generation, ClipContext clipContext) {
        GeckoSession attached = pageView.getSession();
        if (attached != null) {
            pageView.releaseSession();
        }

        GeckoSession previous = pageSession;
        if (previous != null) {
            setTabActive(previous, false);
            if (previous.isOpen()) {
                previous.setActive(false);
                previous.close();
            }
        }

        pageSession = createSession(true, generation, clipContext);
        pageView.setSession(pageSession);
        pageView.coverUntilFirstPaint(getColor(R.color.clipper_background));
        setPageSessionActive(true);
        if (clipperExtension != null) {
            registerSessionDelegates(pageSession);
        }
    }

    private void ensurePageSessionReady() {
        if (destroying || navigation == null) {
            return;
        }
        if (pageSession == null || !pageSession.isOpen() || navigation.needsRecovery()) {
            recoverPageSession();
            return;
        }
        if (pageView.getSession() != pageSession) {
            if (pageView.getSession() != null) {
                pageView.releaseSession();
            }
            pageView.setSession(pageSession);
        }
        setPageSessionActive(true);
    }

    private void restorePendingRepaint() {
        if (!navigation.isRepaintPending()) {
            return;
        }
        showBrowserState(
                R.string.state_restoring_title,
                R.string.state_restoring_message,
                true,
                false
        );
        setStatus(getString(R.string.status_restoring), R.color.clipper_text_muted);
        navigation.maybeScheduleRepaintRecovery(this::recoverPageSession);
    }

    private void recoverPageSession() {
        finishPageRefresh();
        discardPopup();
        String url = navigation.currentUrl();
        if (url == null || url.isBlank()) {
            showStartPage();
            return;
        }

        long generation = navigation.beginRecovery();
        Log.i(TAG, "Recovering generation=" + generation + "; url=" + url);
        pageAction = null;
        canGoBack = false;
        replacePageSession(
                generation,
                new ClipContext(
                        currentHistoryEntryId,
                        generation,
                        url,
                        documentRevision
                )
        );
        showBrowserState(
                R.string.state_restoring_title,
                R.string.state_restoring_message,
                true,
                false
        );
        setStatus(getString(R.string.status_restoring), R.color.clipper_text_muted);
        pageSession.loadUri(url);
    }

    private void setPageSessionActive(boolean active) {
        if (pageSession == null || !pageSession.isOpen()) {
            return;
        }
        pageSession.setActive(active);
        setTabActive(pageSession, active);
    }

    private void setPopupSessionActive(boolean active) {
        if (popupSession == null || !popupSession.isOpen()) {
            return;
        }
        // Rendering activity is separate from the WebExtension's logical
        // active tab. The pageSession must remain the tab queried by the
        // popup; otherwise it would try to clip its own moz-extension page.
        popupSession.setActive(active);
    }

    private void setTabActive(GeckoSession session, boolean active) {
        try {
            runtime.getWebExtensionController().setTabActive(session, active);
        } catch (IllegalStateException error) {
            Log.d(TAG, "Ignoring tab-active update for a closed session", error);
        }
    }

    private void installBundledExtension() {
        setStatus("Installing bundled clipper…", R.color.clipper_text_muted);
        runtime.getWebExtensionController()
                .ensureBuiltIn(EXTENSION_LOCATION, EXTENSION_ID)
                .accept(
                        extension -> {
                            if (destroying) {
                                return;
                            }
                            clipperExtension = extension;
                            extension.setActionDelegate(this);
                            extension.setTabDelegate(this);
                            extension.setMessageDelegate(clipperBridge.getMessageDelegate(), ClipperBridge.NATIVE_APP);
                            if (pageSession != null && pageSession.isOpen()) {
                                registerSessionDelegates(pageSession);
                            }
                            setStatus(
                                    getString(R.string.status_clipper_ready),
                                    R.color.clipper_success
                            );
                            maybeAutoOpenClipper();
                        },
                        error -> {
                            if (destroying) {
                                return;
                            }
                            Log.e(TAG, "Bundled extension installation failed", error);
                            setStatus(
                                    "Clipper install failed: " + error.getMessage(),
                                    R.color.clipper_error
                            );
                        }
                );
    }

    private void registerSessionDelegates(GeckoSession session) {
        session.getWebExtensionController().setActionDelegate(
                clipperExtension,
                this
        );
        session.getWebExtensionController().setTabDelegate(
                clipperExtension,
                this
        );
    }

    private void handleIntent(Intent intent) {
        if (intent == null) {
            showStartPage();
            return;
        }

        String url = null;
        Origin historyOrigin = null;
        if (Intent.ACTION_SEND.equals(intent.getAction())) {
            CharSequence shared = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
            url = ShareUrlExtractor.firstWebUrl(shared);
            historyOrigin = Origin.SHARE;
        } else if (Intent.ACTION_VIEW.equals(intent.getAction())
                && intent.getData() != null) {
            String candidate = intent.getData().toString();
            if (AppLinks.isWebUrl(candidate)) {
                url = candidate;
                historyOrigin = Origin.VIEW;
            }
        }

        if (url == null) {
            showStartPage();
            if (Intent.ACTION_SEND.equals(intent.getAction())) {
                Toast.makeText(
                        this,
                        "The shared text did not contain an HTTP or HTTPS URL.",
                        Toast.LENGTH_LONG
                ).show();
            }
            return;
        }

        setAddressText(url);
        loadPage(PageLoadRequest.recorded(url, true, historyOrigin));
    }

    private void showStartPage() {
        currentHistoryEntryId = null;
        currentPageTitle = null;
        setAddressText("");
        loadPage(PageLoadRequest.preserve(homeScreen.dataUrl(), false));
    }

    /** Shows the home page with the latest clip, closing any panel on top. */
    private void goHome() {
        selectWebsiteSurface();
        showStartPage();
    }

    /** Runs a button on the home page. Only the home page may send these. */
    private void handleHomeAction(String uri) {
        String current = navigation != null ? navigation.currentUrl() : null;
        if (current == null || !current.startsWith("data:")) {
            Log.w(TAG, "Ignoring a home-page link outside the home page");
            return;
        }
        HomePage.Action action = HomePage.parseAction(uri);
        if (action == null) {
            return;
        }
        if (action.kind == HomePage.Action.Kind.HISTORY) {
            showHistory();
            return;
        }
        if (action.kind == HomePage.Action.Kind.PASTE) {
            pasteLinkFromClipboard();
            return;
        }
        ClipHistoryEntry entry = findHistoryEntry(action.entryId);
        if (entry == null) {
            return;
        }
        if (action.kind == HomePage.Action.Kind.OPEN_PAGE) {
            openHistoryPage(entry);
        } else {
            saveHandoff.openNote(entry);
        }
    }

    /**
     * While the address bar is focused it takes the whole toolbar and offers
     * paste; the other buttons come back when editing ends.
     */
    private void setAddressEditing(boolean editing) {
        for (View button : addressSideButtons) {
            button.setVisibility(editing ? View.GONE : View.VISIBLE);
        }
        pasteButton.setVisibility(editing ? View.VISIBLE : View.GONE);
        updatePageTools();
        if (!editing) {
            InputMethodManager keyboard = getSystemService(InputMethodManager.class);
            if (keyboard != null) {
                keyboard.hideSoftInputFromWindow(addressInput.getWindowToken(), 0);
            }
            // Drop an abandoned edit, like a browser restores the page URL.
            String current = navigation != null ? navigation.currentUrl() : null;
            setAddressText(AppLinks.isWebUrl(current) ? current : "");
        }
    }

    private void loadTypedUrl() {
        String raw = addressInput.getText().toString().trim();
        if (raw.isEmpty()) {
            Toast.makeText(this, R.string.address_hint, Toast.LENGTH_SHORT).show();
            return;
        }
        String url = TypedUrl.normalize(raw);
        if (url == null) {
            Toast.makeText(this, R.string.address_invalid, Toast.LENGTH_SHORT).show();
            return;
        }
        addressInput.clearFocus();
        setAddressText(url);
        loadPage(PageLoadRequest.recorded(url, false, Origin.TYPED));
        typedLoadGeneration = navigation.currentGeneration();
    }

    /** Loads the link on the clipboard and opens the clipper, like a share would. */
    private void pasteLinkFromClipboard() {
        ClipboardManager clipboard = getSystemService(ClipboardManager.class);
        ClipData clip = clipboard != null ? clipboard.getPrimaryClip() : null;
        CharSequence text = clip != null && clip.getItemCount() > 0
                ? clip.getItemAt(0).coerceToText(this)
                : null;
        String url = TypedUrl.fromClipboard(text);
        if (url == null) {
            Toast.makeText(this, R.string.paste_no_link, Toast.LENGTH_SHORT).show();
            return;
        }
        addressInput.clearFocus();
        setAddressText(url);
        loadPage(PageLoadRequest.recorded(url, true, Origin.TYPED));
        typedLoadGeneration = navigation.currentGeneration();
    }

    /**
     * The address has no website behind it (DNS found nothing while online).
     * A typed or pasted address was most likely not a link at all: drop its
     * history entry, go back home and say so briefly. Anything else (a share,
     * a history entry) keeps the page state, without a pointless Retry.
     */
    private void handleUnknownHost(long generation) {
        String host = Uri.parse(navigation.currentUrl()).getHost();
        String shown = host != null ? host : navigation.currentUrl();
        if (typedLoadGeneration == generation) {
            String entryId = currentHistoryEntryId;
            if (entryId != null) {
                historyRepository.delete(entryId);
            }
            Toast.makeText(
                    this,
                    getString(R.string.no_site_toast, shown),
                    Toast.LENGTH_LONG
            ).show();
            showStartPage();
            return;
        }
        showBrowserState(
                R.string.state_no_site_title,
                R.string.state_no_site_message,
                false,
                false
        );
        setStatus(getString(R.string.status_failed), R.color.clipper_error);
        updateClipButton();
    }

    private boolean isNetworkConnected() {
        android.net.ConnectivityManager connectivity =
                getSystemService(android.net.ConnectivityManager.class);
        if (connectivity == null) {
            return true;
        }
        android.net.NetworkCapabilities capabilities =
                connectivity.getNetworkCapabilities(connectivity.getActiveNetwork());
        return capabilities != null && capabilities.hasCapability(
                android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED);
    }

    private void refreshCurrentPage() {
        String currentUrl = navigation.currentUrl();
        if (!AppLinks.isWebUrl(currentUrl)) {
            finishPageRefresh();
            showStartPage();
            return;
        }

        setAddressText(currentUrl);
        loadPage(PageLoadRequest.preserve(currentUrl, false));
        refreshGeneration = navigation.currentGeneration();
        pageRefresh.setRefreshing(true);
        updateClipButton();
    }

    private void loadPage(PageLoadRequest request) {
        String url = request.url();
        finishPageRefresh();
        hideHistory();
        hideSettings();
        discardPopup();
        pendingPopupContext = null;
        activePopupContext = null;
        saveHandoff.reset();
        PageLoadRequest.HistoryBinding historyBinding = request.resolveHistory(
                currentHistoryEntryId,
                currentPageTitle,
                AppLinks.isWebUrl(url),
                this::recordHistoryReceipt
        );
        currentHistoryEntryId = historyBinding.entryId();
        currentPageTitle = historyBinding.title();
        long generation = navigation.beginNavigation(
                url,
                request.autoClipRequested() && AppSettings.autoOpenClipper(this)
        );
        pageAction = null;
        canGoBack = false;
        readerActive = false;
        setPageProgress(0, true);
        showBrowserState(
                R.string.state_loading_title,
                R.string.state_loading_message,
                true,
                false
        );
        setStatus(getString(R.string.status_loading), R.color.clipper_text_muted);
        replacePageSession(
                generation,
                new ClipContext(
                        currentHistoryEntryId,
                        generation,
                        url,
                        documentRevision
                )
        );
        pageSession.loadUri(url);
        updateClipButton();
    }

    private void setAddressText(String value) {
        addressInput.setText(value != null ? value : "");
    }

    private void finishPageRefresh() {
        refreshGeneration = -1;
        if (pageRefresh != null) {
            pageRefresh.setRefreshing(false);
        }
    }

    private void finishPageRefresh(long generation) {
        if (refreshGeneration == generation) {
            finishPageRefresh();
        }
    }

    private void maybeAutoOpenClipper() {
        if (navigation == null || !activityStarted) {
            return;
        }
        Log.d(TAG, "Auto-open check: " + navigation.describeAutoOpenState());
        navigation.maybeScheduleAutoOpen(() -> {
            Log.d(TAG, "Auto-opening the clipper");
            openClipper();
        });
        updateClipButton();
    }

    private void selectWebsiteSurface() {
        hideHistory();
        hideSettings();
        selectedSurface = Surface.WEBSITE;
        setPopupSessionActive(false);
        updateClipButton();
        clipperBridge.requestState();
    }

    private void openClipper() {
        hideHistory();
        hideSettings();
        if (popupIsAuxiliary) {
            // The Clip button means the clipper, not a settings page left open.
            discardPopup();
            setPageSessionActive(true);
        }
        if (isPopupReady()) {
            selectedSurface = Surface.CLIP;
            setStatus(getString(R.string.status_clipper_open), R.color.clipper_success);
            updateClipButton();
            return;
        }
        if (pageSession == null || !pageSession.isOpen()) {
            selectedSurface = Surface.WEBSITE;
            setStatus(getString(R.string.status_restoring), R.color.clipper_error);
            updateClipButton();
            recoverPageSession();
            return;
        }
        WebExtension.Action action = resolvedAction();
        if (!navigation.canClipManually() || !isActionEnabled(action)) {
            selectedSurface = Surface.WEBSITE;
            setStatus("Waiting for this page to finish preparing…", R.color.clipper_text_muted);
            updateClipButton();
            return;
        }
        selectedSurface = Surface.CLIP;
        setStatus("Opening clipper…", R.color.clipper_text_muted);
        pendingPopupContext = currentClipContext();
        saveHandoff.forgetLastHandoff();
        navigation.onClipperOpened();
        updateClipButton();
        action.click();
    }

    private WebExtension.Action resolvedAction() {
        if (pageAction != null && defaultAction != null) {
            return pageAction.withDefault(defaultAction);
        }
        return pageAction != null ? pageAction : defaultAction;
    }

    /** Updates the page progress bar and hides it once loading has finished. */
    private void setPageProgress(int value, boolean loading) {
        progress.setProgress(value);
        if (pageLoading != loading) {
            pageLoading = loading;
            updateClipButton();
        }
    }

    private void updateClipButton() {
        if (surfaceToggleButton == null) {
            return;
        }

        boolean historyVisible = historyPanel != null
                && historyPanel.getVisibility() == View.VISIBLE;
        boolean settingsVisible = settingsPanel != null
                && settingsPanel.getVisibility() == View.VISIBLE;
        boolean overlayVisible = historyVisible || settingsVisible;
        boolean popupReady = isPopupReady();
        boolean clipVisible = selectedSurface == Surface.CLIP
                && popupReady
                && !overlayVisible;
        boolean canOpenClip = navigation != null
                && navigation.canClipManually()
                && isActionEnabled(resolvedAction());

        popupContainer.setVisibility(clipVisible ? View.VISIBLE : View.GONE);
        setPopupSessionActive(activityStarted && clipVisible);
        if (clipVisible) {
            popupContainer.bringToFront();
        }

        boolean websiteSelected = selectedSurface == Surface.WEBSITE;
        chrome.styleSurfaceToggle(websiteSelected, !websiteSelected || popupReady || canOpenClip);
        updatePageTools();
        historyButton.setSelected(historyVisible);
        settingsButton.setSelected(settingsVisible);

        // INVISIBLE, not GONE, while idle so the page does not shift by the
        // bar's height whenever a load starts or ends.
        progress.setVisibility(!websiteSelected
                ? View.GONE
                : pageLoading ? View.VISIBLE : View.INVISIBLE);
        boolean canPullRefresh = websiteSelected
                && !overlayVisible
                && navigation != null
                && AppLinks.isWebUrl(navigation.currentUrl())
                && (stateCard.getVisibility() != View.VISIBLE
                || pageRefresh.isRefreshing());
        pageRefresh.setEnabled(canPullRefresh);
        pageRefresh.setImportantForAccessibility(
                websiteSelected && !overlayVisible
                        ? View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                        : View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        );
        stateCard.setImportantForAccessibility(
                websiteSelected && !overlayVisible
                        ? View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                        : View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        );
        popupContainer.setImportantForAccessibility(
                clipVisible
                        ? View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                        : View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        );
    }

    private boolean isPopupReady() {
        return popupSession != null
                && popupSession.isOpen()
                && popupView != null
                && popupView.getSession() == popupSession
                && isCurrentClipContext(activePopupContext);
    }

    private boolean isClipSurfaceVisible() {
        return selectedSurface == Surface.CLIP
                && isPopupReady()
                && popupContainer != null
                && popupContainer.getVisibility() == View.VISIBLE;
    }

    private static boolean isActionEnabled(WebExtension.Action action) {
        return action != null && !Boolean.FALSE.equals(action.enabled);
    }

    @Override
    public void onBrowserAction(
            WebExtension extension,
            GeckoSession session,
            WebExtension.Action action
    ) {
        rememberAction(session, action);
    }

    @Override
    public void onPageAction(
            WebExtension extension,
            GeckoSession session,
            WebExtension.Action action
    ) {
        rememberAction(session, action);
    }

    private void rememberAction(
            GeckoSession session,
            WebExtension.Action action
    ) {
        if (session == null) {
            defaultAction = action;
            if (navigation != null) {
                navigation.onPageActionReady(navigation.currentGeneration());
            }
        } else if (session == pageSession && pageSession.isOpen()) {
            pageAction = action;
            navigation.onPageActionReady(navigation.currentGeneration());
        }
        updateClipButton();
        maybeAutoOpenClipper();
    }

    @Override
    public GeckoResult<GeckoSession> onTogglePopup(
            WebExtension extension,
            WebExtension.Action action
    ) {
        if (isPopupReady()) {
            selectedSurface = Surface.CLIP;
            updateClipButton();
            return GeckoResult.fromValue(popupSession);
        }
        return createExtensionPopupSession();
    }

    @Override
    public GeckoResult<GeckoSession> onOpenPopup(
            WebExtension extension,
            WebExtension.Action action
    ) {
        if (isPopupReady()) {
            if (selectedSurface == Surface.CLIP) {
                updateClipButton();
            }
            return GeckoResult.fromValue(popupSession);
        }
        return createExtensionPopupSession();
    }

    private GeckoResult<GeckoSession> createExtensionPopupSession() {
        ClipContext popupContext = pendingPopupContext;
        if (popupContext == null) {
            selectedSurface = Surface.WEBSITE;
            updateClipButton();
            Log.d(TAG, "Ignoring popup callback without a current native request");
            return null;
        }
        pendingPopupContext = null;
        boolean showWhenReady = selectedSurface == Surface.CLIP;
        releasePopupSession();
        popupSession = createSession(false, -1, popupContext);
        activePopupContext = popupContext;
        registerSessionDelegates(popupSession);
        attachSessionToPopup(popupSession, showWhenReady);
        if (showWhenReady) {
            setStatus(getString(R.string.status_clipper_open), R.color.clipper_success);
        }
        return GeckoResult.fromValue(popupSession);
    }

    /** Shows an extension page (settings, new tab) in place of the clipper. */
    private void showSessionInPopup(GeckoSession session) {
        boolean fromClip = auxiliaryReturnsToClip
                || (!popupIsAuxiliary && popupSession != null
                        && selectedSurface == Surface.CLIP);
        attachSessionToPopup(session, true);
        setPopupAuxiliary(true, fromClip);
    }

    private void attachSessionToPopup(GeckoSession session, boolean show) {
        if (show) {
            hideHistory();
        }
        setPopupAuxiliary(false, false);
        ClipContext sessionContext = sessionClipContexts.get(session);
        GeckoSession attached = popupView.getSession();
        if (attached != session) {
            GeckoSession old = popupView.releaseSession();
            if (old != null && old.isOpen()) {
                old.close();
            }
            popupView.setSession(session);
        }
        detachedSessions.remove(session);
        popupSession = session;
        activePopupContext = sessionContext;
        popupView.coverUntilFirstPaint(getColor(R.color.clipper_surface));
        if (show) {
            selectedSurface = Surface.CLIP;
        }
        updateClipButton();
    }

    private void releasePopupSession() {
        setPopupAuxiliary(false, false);
        if (popupContainer != null) {
            popupContainer.setVisibility(View.GONE);
        }
        GeckoSession released = popupView != null ? popupView.releaseSession() : null;
        if (released != null) {
            detachedSessions.remove(released);
            if (released.isOpen()) {
                released.setActive(false);
                released.close();
            }
        }
        if (popupSession != null && popupSession != released && popupSession.isOpen()) {
            popupSession.setActive(false);
            popupSession.close();
        }
        popupSession = null;
        activePopupContext = null;
    }

    private void discardPopup() {
        pendingPopupContext = null;
        releasePopupSession();
        selectedSurface = Surface.WEBSITE;
        updateClipButton();
    }

    private void showHistory() {
        selectWebsiteSurface();
        renderHistory();
        pageView.setImportantForAccessibility(
                View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        );
        stateCard.setImportantForAccessibility(
                View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        );
        historyPanel.setVisibility(View.VISIBLE);
        historyPanel.bringToFront();
        historyPanel.focusForAccessibility();
        updateClipButton();
    }

    private void showSettings() {
        hideHistory();
        settingsPanel.showSettings();
        pageView.setImportantForAccessibility(
                View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        );
        stateCard.setImportantForAccessibility(
                View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        );
        popupContainer.setImportantForAccessibility(
                View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        );
        settingsPanel.setVisibility(View.VISIBLE);
        settingsPanel.bringToFront();
        settingsPanel.focusForAccessibility();
        updateClipButton();
    }

    private void hideHistory() {
        if (historyPanel == null) {
            return;
        }
        historyPanel.setVisibility(View.GONE);
        if (pageView != null) {
            pageView.setImportantForAccessibility(
                    View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            );
        }
        if (stateCard != null) {
            stateCard.setImportantForAccessibility(
                    View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            );
        }
        updateClipButton();
    }

    private void hideSettings() {
        if (settingsPanel == null) {
            return;
        }
        settingsPanel.setVisibility(View.GONE);
        if (pageView != null) {
            pageView.setImportantForAccessibility(
                    View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            );
        }
        if (stateCard != null) {
            stateCard.setImportantForAccessibility(
                    View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            );
        }
        updateClipButton();
    }

    private void confirmClearHistory() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.history_clear_title)
                .setMessage(R.string.history_clear_message)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(
                        R.string.history_clear_confirm,
                        (dialog, which) -> {
                            historyRepository.clear();
                            currentHistoryEntryId = null;
                            renderHistory();
                        }
                )
                .show();
    }

    private void confirmDeleteHistoryEntries(List<ClipHistoryEntry> entries) {
        new AlertDialog.Builder(this)
                .setTitle(R.string.history_delete_title)
                .setMessage(R.string.history_delete_message)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(
                        R.string.history_delete_confirm,
                        (dialog, which) -> {
                            for (ClipHistoryEntry entry : entries) {
                                if (historyRepository.delete(entry.id())
                                        && entry.id().equals(currentHistoryEntryId)) {
                                    currentHistoryEntryId = null;
                                }
                            }
                            renderHistory();
                        }
                )
                .show();
    }

    private void renderHistory() {
        List<ClipHistoryEntry> entries = historyRepository.entries();
        historyPanel.render(entries);
        backfillFavicons(entries);
        notePresence.refresh(entries, () -> {
            if (historyPanel.getVisibility() == View.VISIBLE) {
                historyPanel.render(historyRepository.entries());
            }
        });
    }



    private void openHistoryPage(ClipHistoryEntry entry) {
        PageLoadRequest request = PageLoadRequest.reopenHistory(entry);
        if (!AppLinks.isWebUrl(request.url())) {
            return;
        }
        setAddressText(request.url());
        loadPage(request);
    }


    @Override
    public GeckoResult<GeckoSession> onNewTab(
            WebExtension source,
            WebExtension.CreateTabDetails details
    ) {
        ClipContext clipContext = activePopupContext != null
                ? activePopupContext
                : currentClipContext();
        return GeckoResult.fromValue(createPendingPopupSession(clipContext));
    }

    @Override
    public void onOpenOptionsPage(WebExtension source) {
        // The clipper popup's settings button calls runtime.openOptionsPage().
        // GeckoView leaves showing the page to the app.
        openClipperSettings();
    }

    private void openClipperSettings() {
        openClipperSettings(null, false);
    }

    /**
     * Shows the bundled clipper's own settings page, optionally at one of its
     * sections (general, properties, highlighter, reader, interpreter).
     */
    private void openClipperSettings(String section, boolean fromAppSettings) {
        String optionsUrl = clipperExtension != null
                ? clipperExtension.metaData.optionsPageUrl
                : null;
        if (optionsUrl != null && section != null) {
            optionsUrl = Uri.parse(optionsUrl).buildUpon()
                    .appendQueryParameter("section", section)
                    .build()
                    .toString();
        }
        if (optionsUrl == null) {
            Toast.makeText(
                    this,
                    R.string.clipper_settings_unavailable,
                    Toast.LENGTH_LONG
            ).show();
            return;
        }
        hideSettings();
        GeckoSession session = createDetachedSession(currentClipContext());
        showSessionInPopup(session);
        if (fromAppSettings) {
            auxiliaryReturnsToSettings = true;
            setPopupAuxiliary(true, false);
        }
        session.loadUri(optionsUrl);
    }

    @Override
    public GeckoResult<AllowOrDeny> onUpdateTab(
            WebExtension extension,
            GeckoSession session,
        WebExtension.UpdateTabDetails details
    ) {
        if (details.url != null && AppLinks.isObsidianUri(details.url)) {
            ClipContext handoffContext = handoffContextForSession(session);
            saveHandoff.handleSaveLink(details.url, handoffContext);
            return GeckoResult.deny();
        }
        return GeckoResult.allow();
    }

    @Override
    public GeckoResult<AllowOrDeny> onCloseTab(
            WebExtension source,
            GeckoSession session
    ) {
        if (session == popupSession) {
            discardPopup();
            return GeckoResult.allow();
        }
        if (detachedSessions.remove(session)) {
            if (session.isOpen()) {
                session.close();
            }
            return GeckoResult.allow();
        }
        return GeckoResult.deny();
    }




    private void updateHistoryPage(
            ClipContext context,
            String resolvedUrl,
            String title
    ) {
        if (context == null || context.historyEntryId == null) {
            return;
        }
        try {
            historyRepository.updatePage(
                    context.historyEntryId,
                    resolvedUrl,
                    title
            );
        } catch (IllegalArgumentException error) {
            Log.w(TAG, "Skipping oversized page metadata in clip history");
        }
    }

    private ClipContext currentClipContext() {
        if (navigation == null) {
            return null;
        }
        return new ClipContext(
                currentHistoryEntryId,
                navigation.currentGeneration(),
                navigation.currentUrl(),
                documentRevision
        );
    }

    private ClipContext contextForSession(GeckoSession session) {
        ClipContext context = session != null ? sessionClipContexts.get(session) : null;
        if (context != null) {
            return context;
        }
        if (session == pageSession) {
            return currentClipContext();
        }
        return activePopupContext;
    }

    private ClipContext handoffContextForSession(GeckoSession session) {
        // The extension updates the primary tab when saving, but the authority
        // for that navigation is the popup request that is still visible. A
        // page reload clears activePopupContext, so a delayed old request
        // cannot be rebound to the page session's new document revision.
        if (session == null || session == pageSession) {
            return activePopupContext;
        }
        return contextForSession(session);
    }

    private ClipContext resolveHandoffContext(ClipContext context) {
        if (context == null) {
            return null;
        }
        long generation = context.navigationGeneration;
        // A delayed delegate from an older share must never launch over the
        // page that replaced it or mutate that older history entry.
        if (!navigation.isCurrent(generation)) {
            return null;
        }
        String currentUrl = navigation.currentUrl();
        if (context != null && !Objects.equals(context.sourceUrl, currentUrl)) {
            return null;
        }
        if (context.documentRevision != documentRevision) {
            return null;
        }

        ClipHistoryEntry suppliedEntry = context != null
                ? findHistoryEntry(context.historyEntryId)
                : null;
        ClipHistoryEntry currentEntry = findHistoryEntry(currentHistoryEntryId);

        if (suppliedEntry != null && !suppliedEntry.isSent()) {
            if (currentEntry != null
                    && !currentEntry.id().equals(suppliedEntry.id())) {
                return null;
            }
            currentHistoryEntryId = suppliedEntry.id();
            return new ClipContext(
                    suppliedEntry.id(),
                    generation,
                    currentUrl,
                    documentRevision
            );
        }

        // Reuse the rebound entry created after Clear History or a failed
        // repeat handoff. Otherwise every retry would create another row.
        if (currentEntry != null && !currentEntry.isSent()) {
            return new ClipContext(
                    currentEntry.id(),
                    generation,
                    currentUrl,
                    documentRevision
            );
        }

        // No usable receipt remains, or this page has already been clipped.
        // Fork a fresh attempt so every Add-to-Obsidian action gets its own
        // callback ID and exact resulting note target.
        String url = navigation.currentUrl();
        if (!AppLinks.isWebUrl(url)) {
            return null;
        }
        currentHistoryEntryId = recordHistoryReceipt(Origin.VIEW, url);
        ClipContext replacement = new ClipContext(
                currentHistoryEntryId,
                navigation.currentGeneration(),
                url,
                documentRevision
        );
        updateHistoryPage(replacement, url, currentPageTitle);
        return replacement;
    }

    private String recordHistoryReceipt(Origin origin, String url) {
        try {
            return historyRepository.recordReceived(origin, url);
        } catch (RuntimeException error) {
            // History must never prevent the browser/clipper workflow. Very
            // large URLs or an unavailable preference store remain usable,
            // but that individual attempt is left untracked.
            Log.w(TAG, "Continuing without a clip-history entry", error);
            return null;
        }
    }

    private ClipHistoryEntry findHistoryEntry(String entryId) {
        if (entryId == null) {
            return null;
        }
        for (ClipHistoryEntry entry : historyRepository.entries()) {
            if (entryId.equals(entry.id())) {
                return entry;
            }
        }
        return null;
    }

    private boolean isCurrentClipContext(ClipContext context) {
        return context != null && context.isCurrentAttempt(
                navigation.isCurrent(context.navigationGeneration),
                navigation.currentUrl(),
                documentRevision,
                currentHistoryEntryId
        );
    }

    private boolean isCurrentDocumentContext(ClipContext context) {
        return context != null && context.isSameDocument(
                navigation.isCurrent(context.navigationGeneration),
                navigation.currentUrl(),
                documentRevision
        );
    }

    private void navigateBack() {
        if (settingsPanel.getVisibility() == View.VISIBLE) {
            if (!settingsPanel.navigateBack()) {
                hideSettings();
            }
        } else if (historyPanel.getVisibility() == View.VISIBLE) {
            hideHistory();
        } else if (selectedSurface == Surface.CLIP && popupIsAuxiliary) {
            closeAuxiliaryPopup();
        } else if (selectedSurface == Surface.CLIP) {
            selectWebsiteSurface();
        } else if (pageSession != null && pageSession.isOpen() && canGoBack) {
            pageSession.goBack();
        } else {
            finish();
        }
    }

    private void showBrowserState(
            int titleResource,
            int messageResource,
            boolean loading,
            boolean showRetry
    ) {
        stateTitle.setText(titleResource);
        stateMessage.setText(messageResource);
        stateSpinner.setVisibility(loading ? View.VISIBLE : View.GONE);
        retryButton.setVisibility(showRetry ? View.VISIBLE : View.GONE);
        stateCard.setVisibility(View.VISIBLE);
        stateCard.bringToFront();
        if (popupContainer.getVisibility() == View.VISIBLE) {
            popupContainer.bringToFront();
        } else if (settingsPanel.getVisibility() == View.VISIBLE) {
            settingsPanel.bringToFront();
        } else if (historyPanel.getVisibility() == View.VISIBLE) {
            historyPanel.bringToFront();
        }
        updateClipButton();
    }

    private void hideBrowserState() {
        stateCard.setVisibility(View.GONE);
        updateClipButton();
    }

    @Override
    protected void onDestroy() {
        destroying = true;
        finishPageRefresh();
        if (navigation != null) {
            navigation.cancel();
        }
        if (clipperExtension != null) {
            clipperExtension.setActionDelegate(null);
            clipperExtension.setTabDelegate(null);
            clipperExtension.setMessageDelegate(null, ClipperBridge.NATIVE_APP);
        }
        clipperBridge.close();
        discardPopup();
        if (pageView != null) {
            pageView.releaseSession();
        }
        for (GeckoSession session : detachedSessions) {
            if (session.isOpen()) {
                session.close();
            }
        }
        detachedSessions.clear();
        if (pageSession != null && pageSession.isOpen()) {
            pageSession.close();
        }
        super.onDestroy();
    }

    private void setStatus(String message, int colorResource) {
        Log.d(TAG, message);
    }

    private int dp(int value) {
        return Math.round(
                value * getResources().getDisplayMetrics().density
        );
    }
}
