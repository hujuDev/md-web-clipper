package dev.huju.mdclip;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.ComponentActivity;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import org.mozilla.geckoview.AllowOrDeny;
import org.mozilla.geckoview.GeckoResult;
import org.mozilla.geckoview.GeckoRuntime;
import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.WebRequestError;
import org.mozilla.geckoview.GeckoView;
import org.mozilla.geckoview.WebExtension;

import org.mozilla.geckoview.WebResponse;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Consumer;

public final class MainActivity extends ComponentActivity implements
        WebExtension.ActionDelegate,
        WebExtension.TabDelegate,
        WebExtension.SessionTabDelegate {

    private static final String TAG = "MarkdownClipper";
    private static final String EXTENSION_ID = "md-clip@huju.dev";
    private static final String EXTENSION_LOCATION =
            "resource://android/assets/extensions/md-clip/";
    private static final String OBSIDIAN_PACKAGE = "md.obsidian";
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
    private final List<View> addressSideButtons = new ArrayList<>();
    private ProgressBar progress;
    private Button surfaceToggleButton;
    /** Row above the bottom bar on web pages: Reader, Highlight and Clip/Page. */
    private LinearLayout pageToolsRow;
    private Button readerChip;
    private Button appearanceChip;
    private Button highlightChip;
    /** Native port to the clipper's background script (extension/android-bridge.ts). */
    private WebExtension.Port clipperPort;
    private boolean readerActive;
    private boolean highlighterActive;
    /** Generation the "open in reading view" setting already switched, else -1. */
    private long autoReaderGeneration = -1;
    private static final String NATIVE_APP = "webclipper";
    private FaviconStore favicons;
    private SettingsFileSync settingsFileSync;
    /** The followed file while a new one is being written; released once that worked. */
    private String settingsFileBeingReplaced;
    private final ActivityResultLauncher<String[]> settingsFilePicker =
            registerForActivityResult(
                    new ActivityResultContracts.OpenDocument() {
                        @Override
                        public Intent createIntent(android.content.Context context, String[] input) {
                            return startInVault(super.createIntent(context, input));
                        }
                    },
                    this::onSettingsFilePicked
            );
    private final ActivityResultLauncher<String> settingsFileCreator =
            registerForActivityResult(
                    new ActivityResultContracts.CreateDocument("application/json") {
                        @Override
                        public Intent createIntent(android.content.Context context, String input) {
                            return startInVault(super.createIntent(context, input));
                        }
                    },
                    this::onSettingsFileCreatedByPicker
            );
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
    /** Save link whose vault name is being checked or questioned in a dialog. */
    private String vaultCheckUrl;
    private boolean activityStarted;
    private boolean handoffPending;
    private String pendingHandoffHistoryEntryId;
    private String lastHandoffKey;
    private NotePresenceTracker notePresence;
    private final ActivityResultLauncher<Uri> vaultFolderPicker =
            registerForActivityResult(
                    new ActivityResultContracts.OpenDocumentTree(),
                    this::onVaultFolderPicked
            );
    /** Largest download the app keeps in memory before asking where to save it. */
    private static final int MAX_DOWNLOAD_BYTES = 20 * 1024 * 1024;
    private WebPrompts webPrompts;
    private Consumer<Uri[]> pendingFilePick;
    private byte[] pendingDownload;
    private final ActivityResultLauncher<String[]> singleFilePicker =
            registerForActivityResult(
                    new ActivityResultContracts.OpenDocument(),
                    uri -> deliverFilePick(uri == null ? null : new Uri[] {uri})
            );
    private final ActivityResultLauncher<String[]> multipleFilePicker =
            registerForActivityResult(
                    new ActivityResultContracts.OpenMultipleDocuments(),
                    uris -> deliverFilePick(uris == null ? null : uris.toArray(new Uri[0]))
            );
    private final ActivityResultLauncher<String> downloadSaver =
            registerForActivityResult(
                    new ActivityResultContracts.CreateDocument("*/*"),
                    this::writePendingDownload
            );
    private final UnconfirmedClipNotice unconfirmedClipNotice =
            new UnconfirmedClipNotice();
    private final Handler unconfirmedHandler = new Handler(Looper.getMainLooper());
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    /** Loaded by the clipper popup to switch back to the page. */
    static final String SHOW_PAGE_URI = "webclipper:show-page";
    private final Runnable unconfirmedCheck = this::checkUnconfirmedClip;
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
        webPrompts = new WebPrompts(this, this::pickFiles);
        historyRepository = ClipHistoryRepositories.create(this);
        notePresence = new NotePresenceTracker(this, historyRepository);
        favicons = new FaviconStore(this);
        settingsFileSync = new SettingsFileSync(this, this::sendSettingsToClipper,
                this::requestSettingsExport,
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
                        if (settingsFileBeingReplaced != null
                                && !settingsFileBeingReplaced.equals(uri.toString())) {
                            releaseUri(settingsFileBeingReplaced);
                        }
                        settingsFileBeingReplaced = null;
                        settingsPanel.setSettingsFileLabel(fileName);
                        Toast.makeText(MainActivity.this,
                                getString(R.string.settings_file_created, fileName),
                                Toast.LENGTH_SHORT).show();
                    }

                    @Override
                    public void onSettingsFileCreateFailed(Uri uri, String message) {
                        settingsFileBeingReplaced = null;
                        // Drop the empty file the picker made and the access to it.
                        try {
                            DocumentsContract.deleteDocument(getContentResolver(), uri);
                        } catch (Exception ignored) {
                            // Left behind; harmless.
                        }
                        releaseUri(uri.toString());
                        restoreSettingsFileLabel();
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
            if (isWebUrl(restoredUrl)) {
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
        if (handoffPending) {
            handoffPending = false;
            if (pendingHandoffHistoryEntryId != null
                    && pendingHandoffHistoryEntryId.equals(currentHistoryEntryId)) {
                discardPopup();
                ClipHistoryEntry entry = findHistoryEntry(
                        pendingHandoffHistoryEntryId
                );
                setStatus(
                        getString(entry != null && entry.isSaved()
                                ? R.string.status_saved
                                : R.string.status_sent),
                        R.color.clipper_success
                );
            }
            pendingHandoffHistoryEntryId = null;
        }
        if (historyPanel.getVisibility() == View.VISIBLE) {
            renderHistory();
        }
        checkUnconfirmedClip();
        maybeAutoOpenClipper();
    }

    @Override
    protected void onPause() {
        unconfirmedHandler.removeCallbacks(unconfirmedCheck);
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
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(getColor(R.color.clipper_background));

        FrameLayout browserFrame = new FrameLayout(this);
        browserFrame.setBackgroundColor(getColor(R.color.clipper_background));
        pageView = new PullRefreshGeckoView(this);
        pageRefresh = new SwipeRefreshLayout(this);
        pageRefresh.setColorSchemeResources(R.color.clipper_primary);
        pageRefresh.setProgressBackgroundColorSchemeResource(
                R.color.clipper_surface
        );
        pageRefresh.setOnRefreshListener(this::refreshCurrentPage);
        pageRefresh.setOnChildScrollUpCallback(
                (parent, child) -> pageView.shouldBlockSwipeRefresh()
        );
        pageRefresh.addView(
                pageView,
                new SwipeRefreshLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                )
        );
        browserFrame.addView(
                pageRefresh,
                new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                )
        );

        browserFrame.addView(createStateCard(), stateCardLayoutParams());

        popupContainer = createPopupContainer();
        popupContainer.setVisibility(View.GONE);
        browserFrame.addView(
                popupContainer,
                new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                )
        );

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
                openHistoryNote(entry);
            }

            @Override
            public void onDeleteRequested(List<ClipHistoryEntry> entries) {
                confirmDeleteHistoryEntries(entries);
            }
        });
        historyPanel.setPresenceLookup(notePresence::presence);
        historyPanel.setFaviconLookup(favicons::get);
        historyPanel.setVisibility(View.GONE);
        browserFrame.addView(
                historyPanel,
                new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                )
        );

        settingsPanel = new SettingsPanel(
                this,
                BuildConfig.VERSION_NAME,
                AppSettings.themeMode(this),
                vaultFolderLabel(AppSettings.vaultFolderUri(this)),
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
                        vaultFolderPicker.launch(null);
                    }

                    @Override
                    public void onClearVaultFolder() {
                        releaseVaultFolder();
                        AppSettings.setVaultFolderUri(MainActivity.this, null);
                        settingsPanel.setVaultFolderLabel(null);
                        renderHistory();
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
                            chooseSettingsFile();
                        } else {
                            stopSettingsFileSync();
                        }
                    }

                    @Override
                    public void onChangeSettingsFile() {
                        chooseSettingsFile();
                    }
                }
        );
        settingsPanel.setVisibility(View.GONE);
        browserFrame.addView(
                settingsPanel,
                new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                )
        );

        root.addView(
                browserFrame,
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        0,
                        1
                )
        );

        progress = new ProgressBar(
                this,
                null,
                android.R.attr.progressBarStyleHorizontal
        );
        progress.setMax(100);
        progress.setProgress(0);
        root.addView(
                progress,
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        dp(3)
                )
        );

        pageToolsRow = new LinearLayout(this);
        pageToolsRow.setOrientation(LinearLayout.HORIZONTAL);
        pageToolsRow.setGravity(Gravity.CENTER_VERTICAL);
        pageToolsRow.setPadding(dp(10), dp(6), dp(10), dp(6));
        pageToolsRow.setBackgroundColor(getColor(R.color.clipper_surface));
        readerChip = toolChip(R.drawable.ic_reader, R.string.tool_reader);
        readerChip.setOnClickListener(view -> sendPageTool("toggleReader"));
        pageToolsRow.addView(readerChip, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)));
        // Aa: the reading view's appearance panel; shown only while it's on.
        appearanceChip = toolChip(R.drawable.ic_text_size, R.string.tool_appearance);
        appearanceChip.setText(null);
        appearanceChip.setPadding(dp(10), 0, dp(10), 0);
        appearanceChip.setCompoundDrawablePadding(0);
        appearanceChip.setVisibility(View.GONE);
        appearanceChip.setOnClickListener(view -> sendPageTool("readerAppearance"));
        LinearLayout.LayoutParams appearanceParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(36));
        appearanceParams.setMarginStart(dp(8));
        pageToolsRow.addView(appearanceChip, appearanceParams);
        highlightChip = toolChip(R.drawable.ic_highlight, R.string.tool_highlight);
        highlightChip.setOnClickListener(view -> sendPageTool("toggleHighlighter"));
        LinearLayout.LayoutParams highlightParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(36));
        highlightParams.setMarginStart(dp(8));
        pageToolsRow.addView(highlightChip, highlightParams);
        pageToolsRow.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        root.addView(
                pageToolsRow,
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                )
        );

        LinearLayout bottomToolbar = new LinearLayout(this);
        bottomToolbar.setOrientation(LinearLayout.HORIZONTAL);
        bottomToolbar.setGravity(Gravity.CENTER_VERTICAL);
        bottomToolbar.setPadding(dp(10), dp(8), dp(10), dp(8));
        bottomToolbar.setBackgroundResource(R.drawable.bg_bottom_toolbar);


        addressInput = new EditText(this) {
            @Override
            public boolean onKeyPreIme(int keyCode, KeyEvent event) {
                // Back while typing leaves editing, like a browser address bar.
                if (keyCode == KeyEvent.KEYCODE_BACK
                        && event.getAction() == KeyEvent.ACTION_UP
                        && hasFocus()) {
                    clearFocus();
                    return true;
                }
                return super.onKeyPreIme(keyCode, event);
            }
        };
        addressInput.setSelectAllOnFocus(true);
        addressInput.setOnFocusChangeListener((view, hasFocus) ->
                setAddressEditing(hasFocus));
        addressInput.setSingleLine(true);
        addressInput.setHint(R.string.address_hint);
        addressInput.setTextColor(getColor(R.color.clipper_text));
        addressInput.setHintTextColor(getColor(R.color.clipper_text_muted));
        addressInput.setTextSize(14);
        addressInput.setBackgroundResource(R.drawable.bg_address);
        addressInput.setImeOptions(EditorInfo.IME_ACTION_GO);
        addressInput.setInputType(
                android.text.InputType.TYPE_CLASS_TEXT
                        | android.text.InputType.TYPE_TEXT_VARIATION_URI
        );
        addressInput.setOnEditorActionListener((view, actionId, event) -> {
            boolean keyboardGo = actionId == EditorInfo.IME_ACTION_GO;
            boolean enter = event != null
                    && event.getAction() == KeyEvent.ACTION_DOWN
                    && event.getKeyCode() == KeyEvent.KEYCODE_ENTER;
            if (keyboardGo || enter) {
                loadTypedUrl();
                return true;
            }
            return false;
        });
        LinearLayout.LayoutParams addressParams =
                new LinearLayout.LayoutParams(0, dp(44), 1);
        addressParams.setMarginEnd(dp(4));
        bottomToolbar.addView(addressInput, addressParams);

        pasteButton = toolbarButton(R.drawable.ic_paste, R.string.action_paste);
        pasteButton.setOnClickListener(view -> pasteLinkFromClipboard());
        pasteButton.setVisibility(View.GONE);
        bottomToolbar.addView(
                pasteButton,
                new LinearLayout.LayoutParams(dp(44), dp(44))
        );

        ImageButton homeButton = toolbarButton(R.drawable.ic_home, R.string.action_home);
        homeButton.setOnClickListener(view -> goHome());
        bottomToolbar.addView(
                homeButton,
                new LinearLayout.LayoutParams(dp(44), dp(44))
        );

        historyButton = toolbarButton(R.drawable.ic_history, R.string.action_history);
        historyButton.setOnClickListener(view -> {
            if (historyPanel.getVisibility() == View.VISIBLE) {
                hideHistory();
            } else {
                showHistory();
            }
        });
        bottomToolbar.addView(
                historyButton,
                new LinearLayout.LayoutParams(dp(44), dp(44))
        );

        settingsButton = toolbarButton(R.drawable.ic_settings, R.string.action_settings);
        settingsButton.setOnClickListener(view -> {
            if (settingsPanel.getVisibility() == View.VISIBLE) {
                hideSettings();
            } else {
                showSettings();
            }
        });
        LinearLayout.LayoutParams settingsParams =
                new LinearLayout.LayoutParams(dp(44), dp(44));
        settingsParams.setMarginStart(dp(2));
        bottomToolbar.addView(settingsButton, settingsParams);
        pageMenuButton = toolbarButton(R.drawable.ic_more, R.string.action_page_menu);
        pageMenuButton.setOnClickListener(this::showPageMenu);
        pageMenuButton.setVisibility(View.GONE);
        bottomToolbar.addView(
                pageMenuButton,
                new LinearLayout.LayoutParams(dp(40), dp(44))
        );
        // The main action: a labelled pill at the thumb end of the toolbar.
        surfaceToggleButton = new Button(this);
        surfaceToggleButton.setAllCaps(false);
        surfaceToggleButton.setTextSize(15);
        surfaceToggleButton.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        surfaceToggleButton.setMinWidth(0);
        surfaceToggleButton.setMinimumWidth(0);
        surfaceToggleButton.setMinHeight(0);
        surfaceToggleButton.setMinimumHeight(0);
        surfaceToggleButton.setStateListAnimator(null);
        surfaceToggleButton.setPadding(dp(14), 0, dp(18), 0);
        surfaceToggleButton.setCompoundDrawablePadding(dp(6));
        surfaceToggleButton.setOnClickListener(view -> {
            if (selectedSurface == Surface.WEBSITE) {
                openClipper();
            } else {
                selectWebsiteSurface();
            }
        });
        LinearLayout.LayoutParams toggleParams =
                new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36));
        pageToolsRow.addView(surfaceToggleButton, toggleParams);
        addressSideButtons.add(homeButton);
        addressSideButtons.add(historyButton);
        addressSideButtons.add(settingsButton);

        root.addView(
                bottomToolbar,
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                )
        );

        setContentView(root);
    }

    private Button toolChip(int iconResource, int labelResource) {
        Button chip = new Button(this);
        chip.setText(labelResource);
        chip.setAllCaps(false);
        chip.setTextSize(14);
        chip.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        chip.setMinWidth(0);
        chip.setMinimumWidth(0);
        chip.setMinHeight(0);
        chip.setMinimumHeight(0);
        chip.setStateListAnimator(null);
        chip.setBackgroundResource(R.drawable.bg_tool_chip);
        chip.setPadding(dp(12), 0, dp(14), 0);
        chip.setCompoundDrawablePadding(dp(6));
        chip.setTag(iconResource);
        return chip;
    }

    private void styleToolChip(Button chip, boolean active, boolean enabled, int onLabel, int offLabel) {
        chip.setEnabled(enabled);
        chip.setSelected(active);
        int color = !enabled
                ? R.color.clipper_text_muted
                : active ? R.color.clipper_primary : R.color.clipper_text;
        chip.setTextColor(getColor(color));
        android.graphics.drawable.Drawable icon = getDrawable((Integer) chip.getTag());
        if (icon != null) {
            icon = icon.mutate();
            icon.setBounds(0, 0, dp(18), dp(18));
            icon.setTint(getColor(color));
        }
        chip.setCompoundDrawablesRelative(icon, null, null, null);
        chip.setContentDescription(getString(active ? onLabel : offLabel));
        chip.setTooltipText(chip.getContentDescription());
    }

    /** Shows the page tool row on web pages, except while typing an address. */
    private void updatePageTools() {
        if (pageToolsRow == null) {
            return;
        }
        boolean onWebPage = navigation != null && isWebUrl(navigation.currentUrl());
        boolean editing = addressInput != null && addressInput.hasFocus();
        pageToolsRow.setVisibility(onWebPage && !editing ? View.VISIBLE : View.GONE);
        if (pageMenuButton != null) {
            pageMenuButton.setVisibility(onWebPage && !editing ? View.VISIBLE : View.GONE);
        }
        boolean toolsReady = clipperPort != null && pageSession != null && pageSession.isOpen();
        styleToolChip(appearanceChip, false, toolsReady,
                R.string.tool_appearance, R.string.tool_appearance);
        appearanceChip.setVisibility(readerActive ? View.VISIBLE : View.GONE);
        styleToolChip(readerChip, readerActive, toolsReady,
                R.string.tool_reader_on, R.string.tool_reader_off);
        styleToolChip(highlightChip, highlighterActive, toolsReady,
                R.string.tool_highlight_on, R.string.tool_highlight_off);
    }

    private void showPageMenu(View anchor) {
        String url = navigation != null ? navigation.currentUrl() : null;
        if (!isWebUrl(url)) {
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
    private void sendPageTool(String action) {
        if (selectedSurface != Surface.WEBSITE) {
            selectWebsiteSurface();
        }
        postToClipper(action, null);
    }

    private void requestPageToolsState() {
        postToClipper("getState", null);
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
                || !isWebUrl(navigation.currentUrl())
                || !isWebUrl(loadingDocumentUrl)) {
            return;
        }
        if (clipperPort == null) {
            // The clipper isn't connected yet (app just started): ask again
            // once it is, if this page is still the current one.
            pendingAutoReaderGeneration = generation;
            return;
        }
        // Once per load: turning the reader off reloads the page, which must
        // not switch it straight back on.
        autoReaderGeneration = generation;
        pendingAutoReaderGeneration = -1;
        postToClipper("setReader", Boolean.TRUE);
    }

    /** Stores the site's icon for history, once per host every couple of weeks. */
    private void maybeFetchFavicon() {
        String url = navigation != null ? navigation.currentUrl() : null;
        if (!isWebUrl(url) || !isWebUrl(loadingDocumentUrl)) {
            return;
        }
        String host = HistoryCardModel.host(url);
        if (!favicons.needsFetch(host)) {
            return;
        }
        if (clipperPort != null) {
            // The clipper reads the page's own icon link; the reply arrives
            // as a "favicon" message.
            postToClipper("getFavicon", null, host);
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

    private void postToClipper(String action, Boolean enabled) {
        postToClipper(action, enabled, null);
    }

    private void postToClipper(String action, Boolean enabled, String host) {
        if (clipperPort == null) {
            return;
        }
        try {
            org.json.JSONObject message = new org.json.JSONObject();
            message.put("action", action);
            if (enabled != null) {
                message.put("enabled", enabled.booleanValue());
            }
            if (host != null) {
                message.put("host", host);
            }
            clipperPort.postMessage(message);
        } catch (org.json.JSONException | RuntimeException error) {
            Log.w(TAG, "Could not message the clipper", error);
        }
    }

    private final WebExtension.PortDelegate clipperPortDelegate = new WebExtension.PortDelegate() {
        @Override
        public void onPortMessage(Object message, WebExtension.Port port) {
            if (!(message instanceof org.json.JSONObject)) {
                return;
            }
            org.json.JSONObject state = (org.json.JSONObject) message;
            if ("settingsExport".equals(state.optString("type"))) {
                String json = state.isNull("json") ? null : state.optString("json", null);
                runOnUiThread(() -> settingsFileSync.onExport(json));
                return;
            }
            if ("settingsImported".equals(state.optString("type"))) {
                boolean ok = state.optBoolean("ok");
                String error = state.optString("error", null);
                runOnUiThread(() -> settingsFileSync.onImported(ok, error));
                return;
            }
            if ("favicon".equals(state.optString("type"))) {
                String host = state.optString("host", null);
                String iconUrl = state.isNull("iconUrl") ? null : state.optString("iconUrl", null);
                runOnUiThread(() -> favicons.fetch(host, iconUrl, MainActivity.this::onFaviconSaved));
                return;
            }
            if (!"state".equals(state.optString("type"))) {
                return;
            }
            runOnUiThread(() -> {
                readerActive = state.optBoolean("reader");
                highlighterActive = state.optBoolean("highlighter");
                updatePageTools();
            });
        }

        @Override
        public void onDisconnect(WebExtension.Port port) {
            Log.d(TAG, "Clipper port disconnected");
            runOnUiThread(() -> {
                if (clipperPort == port) {
                    clipperPort = null;
                    settingsFileSync.onClipperDisconnected();
                    updatePageTools();
                }
            });
        }
    };

    private final WebExtension.MessageDelegate clipperMessages = new WebExtension.MessageDelegate() {
        @Override
        public void onConnect(WebExtension.Port port) {
            Log.d(TAG, "Clipper port connected");
            runOnUiThread(() -> {
                clipperPort = port;
                port.setDelegate(clipperPortDelegate);
                settingsFileSync.check();
                if (navigation != null
                        && pendingAutoReaderGeneration == navigation.currentGeneration()) {
                    maybeOpenInReader(pendingAutoReaderGeneration);
                }
                requestPageToolsState();
                updatePageTools();
            });
        }
    };

    /**
     * The main button: a filled "Clip" pill on the page (grey until the page
     * can be clipped) and an outlined "Page" pill while the clipper is shown.
     */
    private void styleSurfaceToggle(boolean websiteSelected, boolean enabled) {
        surfaceToggleButton.setEnabled(enabled);
        surfaceToggleButton.setText(websiteSelected
                ? R.string.action_clip
                : R.string.action_page);
        surfaceToggleButton.setContentDescription(getString(websiteSelected
                ? R.string.action_show_clip
                : R.string.action_show_website));
        surfaceToggleButton.setTooltipText(surfaceToggleButton.getContentDescription());
        int textColor = !websiteSelected
                ? R.color.clipper_text
                : enabled ? R.color.clipper_on_primary : R.color.clipper_text_muted;
        surfaceToggleButton.setBackgroundResource(websiteSelected
                ? R.drawable.bg_clip_pill
                : R.drawable.bg_page_pill);
        surfaceToggleButton.setTextColor(getColor(textColor));
        android.graphics.drawable.Drawable icon = getDrawable(websiteSelected
                ? R.drawable.ic_clip
                : R.drawable.ic_website);
        if (icon != null) {
            icon = icon.mutate();
            icon.setBounds(0, 0, dp(20), dp(20));
            icon.setTint(getColor(textColor));
        }
        surfaceToggleButton.setCompoundDrawablesRelative(icon, null, null, null);
        // Keep "Clip" and "Page" the same width so the button doesn't jump:
        // pad the shorter label so icon and text stay centred together.
        android.graphics.Paint paint = surfaceToggleButton.getPaint();
        float clipWidth = paint.measureText(getString(R.string.action_clip));
        float pageWidth = paint.measureText(getString(R.string.action_page));
        float current = websiteSelected ? clipWidth : pageWidth;
        int extra = Math.round(Math.max(clipWidth, pageWidth) - current);
        surfaceToggleButton.setPaddingRelative(
                dp(14) + extra / 2, 0, dp(18) + extra - extra / 2, 0);
    }

    private ImageButton toolbarButton(int iconResource, int labelResource) {
        ImageButton button = new ImageButton(this);
        button.setImageResource(iconResource);
        button.setBackgroundResource(R.drawable.bg_toolbar_button);
        button.setContentDescription(getString(labelResource));
        button.setTooltipText(getString(labelResource));
        button.setPadding(dp(10), dp(10), dp(10), dp(10));
        return button;
    }

    private View createStateCard() {
        stateCard = new LinearLayout(this);
        stateCard.setOrientation(LinearLayout.VERTICAL);
        stateCard.setGravity(Gravity.CENTER_HORIZONTAL);
        stateCard.setBackgroundResource(R.drawable.bg_state_card);
        stateCard.setElevation(dp(8));

        stateSpinner = new ProgressBar(this);
        stateCard.addView(
                stateSpinner,
                new LinearLayout.LayoutParams(dp(34), dp(34))
        );

        stateTitle = new TextView(this);
        stateTitle.setTextColor(getColor(R.color.clipper_text));
        stateTitle.setTextSize(18);
        stateTitle.setTypeface(Typeface.DEFAULT_BOLD);
        stateTitle.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        );
        titleParams.topMargin = dp(12);
        stateCard.addView(stateTitle, titleParams);

        stateMessage = new TextView(this);
        stateMessage.setTextColor(getColor(R.color.clipper_text_muted));
        stateMessage.setTextSize(14);
        stateMessage.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams messageParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        );
        messageParams.topMargin = dp(7);
        stateCard.addView(stateMessage, messageParams);

        retryButton = primaryButton(getString(R.string.action_retry));
        retryButton.setOnClickListener(view -> refreshCurrentPage());
        LinearLayout.LayoutParams retryParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(48)
        );
        retryParams.topMargin = dp(16);
        stateCard.addView(retryButton, retryParams);
        return stateCard;
    }

    private FrameLayout.LayoutParams stateCardLayoutParams() {
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
        );
        params.leftMargin = dp(28);
        params.rightMargin = dp(28);
        return params;
    }

    private View createPopupContainer() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(getColor(R.color.clipper_surface));
        panel.setElevation(dp(16));

        popupHeader = Ui.header(this, R.string.popup_back_to_clipper, view -> closeAuxiliaryPopup());
        popupHeader.view.setVisibility(View.GONE);
        // The label reads "Back to …", so the whole bar goes back, not just the arrow.
        popupHeader.view.setBackgroundResource(R.drawable.bg_row);
        popupHeader.view.setOnClickListener(view -> closeAuxiliaryPopup());
        popupHeader.title.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        panel.addView(popupHeader.view, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        ));

        FrameLayout content = new FrameLayout(this);
        popupView = new GeckoView(this);
        popupView.setViewBackend(GeckoView.BACKEND_TEXTURE_VIEW);
        content.addView(
                popupView,
                new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                )
        );
        panel.addView(content, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        return panel;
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

    private Button primaryButton(String label) {
        Button button = baseButton(label);
        button.setBackgroundResource(R.drawable.bg_button_primary);
        button.setTextColor(getColor(android.R.color.white));
        button.setTypeface(Typeface.DEFAULT_BOLD);
        button.setElevation(dp(2));
        return button;
    }

    private Button secondaryButton(String label) {
        Button button = baseButton(label);
        button.setBackgroundResource(R.drawable.bg_button_secondary);
        button.setTextColor(getColor(R.color.clipper_text));
        return button;
    }

    private Button baseButton(String label) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextSize(13);
        button.setAllCaps(false);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setPadding(dp(7), 0, dp(7), 0);
        return button;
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
                saveDownload(response);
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
                if (isObsidianUri(request.uri)) {
                    handleSaveHandoff(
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
                        && isWebUrl(url)) {
                    String previousUrl = navigation.currentUrl();
                    if (!sameSourceUrl(previousUrl, url)) {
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
                if (isCurrentPageCallback(source, generation) && isAppLink(url)) {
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
                    if (isWebUrl(url)) {
                        navigation.updateCurrentUrl(generation, url);
                    }
                    sessionClipContexts.put(
                            source,
                            new ClipContext(
                                    currentHistoryEntryId,
                                    generation,
                                    isWebUrl(url) ? url : navigation.currentUrl(),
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
                        requestPageToolsState();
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
                            extension.setMessageDelegate(clipperMessages, NATIVE_APP);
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
            if (isWebUrl(candidate)) {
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
        HomePage.Theme theme = new HomePage.Theme(
                hexColor(R.color.clipper_background),
                hexColor(R.color.clipper_surface_muted),
                hexColor(R.color.clipper_text),
                hexColor(R.color.clipper_text_muted),
                hexColor(R.color.clipper_border),
                hexColor(R.color.clipper_primary),
                hexColor(R.color.clipper_on_primary)
        );
        String html = HomePage.html(theme, recentForHome());
        loadPage(PageLoadRequest.preserve(
                "data:text/html;charset=utf-8," + Uri.encode(html),
                false
        ));
    }

    /** Shows the home page with the latest clip, closing any panel on top. */
    private void goHome() {
        selectWebsiteSurface();
        showStartPage();
    }

    private static final int HOME_RECENT_ROWS = 10;

    private List<HomePage.Item> recentForHome() {
        List<HomePage.Item> items = new ArrayList<>();
        long now = System.currentTimeMillis();
        for (HistoryCardModel.Row row : HistoryCardModel.rows(historyRepository.entries())) {
            if (items.size() == HOME_RECENT_ROWS) {
                break;
            }
            ClipHistoryEntry entry = row.entry;
            NotePresence presence = notePresence.presence(entry.id());
            int[] status = HistoryPanel.status(entry, presence);
            String host = HistoryCardModel.host(HistoryCardModel.displayUrl(entry));
            String title = entry.title() != null && !entry.title().isBlank()
                    ? entry.title()
                    : host;
            long time = HistoryCardModel.activityTime(entry);
            boolean canOpenNote = presence.canOpenNote()
                    && entry.openUri() != null
                    && !entry.openUri().isBlank();
            HomePage.Item item = new HomePage.Item(
                    entry.id(),
                    title,
                    host,
                    HistoryCardModel.initial(host),
                    getString(status[0]),
                    hexColor(status[1]),
                    android.text.format.DateUtils.getRelativeTimeSpanString(
                            time,
                            now,
                            android.text.format.DateUtils.MINUTE_IN_MILLIS,
                            android.text.format.DateUtils.FORMAT_ABBREV_RELATIVE
                    ).toString(),
                    canOpenNote
            );
            item.iconDataUri = favicons.dataUri(host);
            items.add(item);
        }
        return items;
    }

    private String hexColor(int colorResource) {
        return String.format(Locale.ROOT, "#%06X", 0xFFFFFF & getColor(colorResource));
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
            openHistoryNote(entry);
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
            setAddressText(isWebUrl(current) ? current : "");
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
        if (!isWebUrl(currentUrl)) {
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
        lastHandoffKey = null;
        handoffPending = false;
        pendingHandoffHistoryEntryId = null;
        PageLoadRequest.HistoryBinding historyBinding = request.resolveHistory(
                currentHistoryEntryId,
                currentPageTitle,
                isWebUrl(url),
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
        requestPageToolsState();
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
        lastHandoffKey = null;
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
        styleSurfaceToggle(websiteSelected, !websiteSelected || popupReady || canOpenClip);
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
                && isWebUrl(navigation.currentUrl())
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

    /** Hands a settings export to the clipper; false if it isn't connected. */
    private boolean sendSettingsToClipper(String json) {
        if (clipperPort == null) {
            return false;
        }
        try {
            org.json.JSONObject message = new org.json.JSONObject();
            message.put("action", "importSettings");
            message.put("json", json);
            clipperPort.postMessage(message);
            return true;
        } catch (org.json.JSONException | RuntimeException error) {
            Log.w(TAG, "Could not send settings to the clipper", error);
            return false;
        }
    }

    private boolean requestSettingsExport() {
        if (clipperPort == null) {
            return false;
        }
        postToClipper("exportSettings", null);
        return true;
    }

    /** Create a new settings file or use an existing export. */
    private void chooseSettingsFile() {
        boolean[] chosen = {false};
        new AlertDialog.Builder(this)
                .setTitle(R.string.settings_file_dialog_title)
                .setItems(new CharSequence[] {
                        getString(R.string.settings_file_create),
                        getString(R.string.settings_file_pick)
                }, (dialog, which) -> {
                    chosen[0] = true;
                    if (which == 0) {
                        settingsFileCreator.launch(getString(R.string.settings_file_default_name));
                    } else {
                        settingsFilePicker.launch(new String[] {"*/*"});
                    }
                })
                .setOnDismissListener(dialog -> {
                    if (!chosen[0]) {
                        restoreSettingsFileLabel();
                    }
                })
                .show();
    }

    /** Shows the followed file again, e.g. to turn the switch back after a cancel. */
    private void restoreSettingsFileLabel() {
        String uri = AppSettings.settingsFileUri(this);
        settingsPanel.setSettingsFileLabel(uri != null ? settingsFileSync.displayName(uri) : null);
    }

    /** Opens the system file pickers in the vault folder, when one is granted. */
    private Intent startInVault(Intent intent) {
        String tree = AppSettings.vaultFolderUri(this);
        if (tree != null) {
            try {
                Uri treeUri = Uri.parse(tree);
                intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI,
                        DocumentsContract.buildDocumentUriUsingTree(
                                treeUri, DocumentsContract.getTreeDocumentId(treeUri)));
            } catch (RuntimeException ignored) {
                // Fall back to the picker's own default location.
            }
        }
        return intent;
    }

    private void onSettingsFileCreatedByPicker(Uri uri) {
        if (uri == null) {
            restoreSettingsFileLabel();
            return;
        }
        try {
            getContentResolver().takePersistableUriPermission(uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (SecurityException error) {
            Log.w(TAG, "Could not keep access to the new settings file", error);
        }
        settingsFileBeingReplaced = AppSettings.settingsFileUri(this);
        settingsFileSync.createFile(uri);
    }

    private void onSettingsFilePicked(Uri uri) {
        if (uri == null) {
            // Cancelled: the switch goes back to how it was.
            restoreSettingsFileLabel();
            return;
        }
        try {
            getContentResolver().takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (SecurityException error) {
            Log.w(TAG, "Could not keep access to the settings file", error);
        }
        releaseSettingsFile();
        AppSettings.setSettingsFileUri(this, uri.toString());
        settingsFileSync.reset();
        settingsPanel.setSettingsFileLabel(settingsFileSync.displayName(uri.toString()));
        settingsFileSync.check();
    }

    private void stopSettingsFileSync() {
        releaseSettingsFile();
        AppSettings.setSettingsFileUri(this, null);
        settingsFileSync.reset();
        settingsPanel.setSettingsFileLabel(null);
    }

    private void releaseSettingsFile() {
        String previous = AppSettings.settingsFileUri(this);
        if (previous != null) {
            releaseUri(previous);
        }
    }

    /** Gives up kept access to a file, whatever access was kept. */
    private void releaseUri(String uri) {
        for (android.content.UriPermission permission
                : getContentResolver().getPersistedUriPermissions()) {
            if (permission.getUri().toString().equals(uri)) {
                int flags = (permission.isReadPermission() ? Intent.FLAG_GRANT_READ_URI_PERMISSION : 0)
                        | (permission.isWritePermission() ? Intent.FLAG_GRANT_WRITE_URI_PERMISSION : 0);
                try {
                    getContentResolver().releasePersistableUriPermission(permission.getUri(), flags);
                } catch (SecurityException ignored) {
                    // Already gone.
                }
            }
        }
    }

    private void onVaultFolderPicked(Uri uri) {
        if (uri == null) {
            return;
        }
        try {
            getContentResolver().takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
            );
        } catch (SecurityException error) {
            Log.w(TAG, "Could not keep access to the vault folder", error);
            Toast.makeText(this, R.string.settings_vault_none, Toast.LENGTH_LONG).show();
            return;
        }
        releaseVaultFolder();
        AppSettings.setVaultFolderUri(this, uri.toString());
        settingsPanel.setVaultFolderLabel(vaultFolderLabel(uri.toString()));
        renderHistory();
    }

    private void releaseVaultFolder() {
        String previous = AppSettings.vaultFolderUri(this);
        if (previous == null) {
            return;
        }
        try {
            getContentResolver().releasePersistableUriPermission(
                    Uri.parse(previous),
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
            );
        } catch (SecurityException ignored) {
            // Already gone.
        }
    }

    private static String vaultFolderLabel(String treeUri) {
        if (treeUri == null) {
            return null;
        }
        try {
            String id = DocumentsContract.getTreeDocumentId(Uri.parse(treeUri));
            int colon = id.indexOf(':');
            String path = colon >= 0 ? id.substring(colon + 1) : id;
            return path.isEmpty() ? id : path;
        } catch (RuntimeException error) {
            return null;
        }
    }

    /**
     * Offers to clip again when Obsidian never confirmed the last save. If the
     * callback may still be on its way, re-checks once the timeout elapses.
     */
    private void checkUnconfirmedClip() {
        unconfirmedHandler.removeCallbacks(unconfirmedCheck);
        long now = System.currentTimeMillis();
        List<ClipHistoryEntry> entries = historyRepository.entries();
        ClipHistoryEntry entry = unconfirmedClipNotice.takeUnconfirmed(entries, now);
        if (entry != null) {
            Log.w(TAG, "Obsidian never confirmed clip " + entry.id()
                    + " sent at " + entry.sentAt());
            notePresence.check(entry, presence -> {
                // Obsidian often never calls back, so only a note that is
                // absent from the vault is worth interrupting the user for.
                if (presence == NotePresence.MISSING) {
                    showUnconfirmedClipDialog(entry);
                } else {
                    Log.i(TAG, "Clip " + entry.id() + " has no confirmation; note is "
                            + presence);
                    renderHistory();
                }
            });
            return;
        }
        for (ClipHistoryEntry candidate : entries) {
            if (candidate.isSent()) {
                long wait = UnconfirmedClipNotice.millisUntilTimeout(candidate, now);
                if (wait >= 0) {
                    unconfirmedHandler.postDelayed(unconfirmedCheck, wait + 100);
                }
                break;
            }
        }
    }

    private void showUnconfirmedClipDialog(ClipHistoryEntry entry) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        String label = entry.title() != null ? entry.title() : entry.resolvedUrl();
        new AlertDialog.Builder(this)
                .setTitle(R.string.unconfirmed_title)
                .setMessage(getString(R.string.unconfirmed_message, label))
                .setPositiveButton(
                        R.string.unconfirmed_clip_again,
                        (dialog, which) -> openHistoryPage(entry)
                )
                .setNegativeButton(R.string.unconfirmed_dismiss, null)
                .show();
        if (historyPanel.getVisibility() == View.VISIBLE) {
            renderHistory();
        }
    }

    private void openHistoryPage(ClipHistoryEntry entry) {
        PageLoadRequest request = PageLoadRequest.reopenHistory(entry);
        if (!isWebUrl(request.url())) {
            return;
        }
        setAddressText(request.url());
        loadPage(request);
    }

    private void openHistoryNote(ClipHistoryEntry entry) {
        String openUri = entry.openUri();
        if (openUri == null || openUri.isBlank()) {
            return;
        }
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(openUri));
            intent.setPackage(OBSIDIAN_PACKAGE);
            startActivity(intent);
            navigation.onExternalActivityLaunched();
            setStatus(
                    getString(R.string.status_note_opened),
                    R.color.clipper_success
            );
        } catch (ActivityNotFoundException | SecurityException error) {
            setStatus("Obsidian is not installed", R.color.clipper_error);
            Toast.makeText(
                    this,
                    "No app is registered for obsidian: URLs.",
                    Toast.LENGTH_LONG
            ).show();
        }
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

    private void pickFiles(String[] mimeTypes, boolean multiple, Consumer<Uri[]> onResult) {
        if (pendingFilePick != null) {
            pendingFilePick.accept(null);
        }
        pendingFilePick = onResult;
        try {
            if (multiple) {
                multipleFilePicker.launch(mimeTypes);
            } else {
                singleFilePicker.launch(mimeTypes);
            }
        } catch (ActivityNotFoundException error) {
            Log.w(TAG, "No document picker available", error);
            deliverFilePick(null);
        }
    }

    private void deliverFilePick(Uri[] uris) {
        Consumer<Uri[]> callback = pendingFilePick;
        pendingFilePick = null;
        if (callback != null) {
            callback.accept(uris);
        }
    }

    /**
     * Saves a download (for example the clipper's settings export) to a file
     * the user picks. Pages create these with a download link to a blob URL.
     */
    private void saveDownload(WebResponse response) {
        String fileName = FileTypes.downloadFileName(
                header(response, "Content-Disposition")
        );
        String contentType = header(response, "Content-Type");
        if (FileTypes.DEFAULT_DOWNLOAD_NAME.equals(fileName)
                && contentType != null
                && contentType.toLowerCase(Locale.ROOT).contains("json")) {
            fileName = FileTypes.DEFAULT_DOWNLOAD_NAME + ".json";
        }
        String saveName = fileName;
        InputStream body = response.body;
        if (body == null) {
            Toast.makeText(this, R.string.download_failed, Toast.LENGTH_LONG).show();
            return;
        }
        new Thread(() -> {
            byte[] bytes;
            try (InputStream in = body) {
                bytes = readLimited(in, MAX_DOWNLOAD_BYTES);
            } catch (IOException error) {
                Log.w(TAG, "Reading download failed", error);
                bytes = null;
            }
            byte[] downloaded = bytes;
            runOnUiThread(() -> {
                if (destroying) {
                    return;
                }
                if (downloaded == null) {
                    Toast.makeText(this, R.string.download_failed, Toast.LENGTH_LONG).show();
                    return;
                }
                pendingDownload = downloaded;
                try {
                    downloadSaver.launch(saveName);
                } catch (ActivityNotFoundException error) {
                    pendingDownload = null;
                    Toast.makeText(this, R.string.download_failed, Toast.LENGTH_LONG).show();
                }
            });
        }, "download-reader").start();
    }

    private static String header(WebResponse response, String name) {
        if (response.headers == null) {
            return null;
        }
        for (Map.Entry<String, String> entry : response.headers.entrySet()) {
            if (name.equalsIgnoreCase(entry.getKey())) {
                return entry.getValue();
            }
        }
        return null;
    }

    private static byte[] readLimited(InputStream in, int limit) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[16 * 1024];
        int read;
        while ((read = in.read(buffer)) != -1) {
            if (out.size() + read > limit) {
                throw new IOException("Download is larger than " + limit + " bytes");
            }
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }

    private void writePendingDownload(Uri target) {
        byte[] bytes = pendingDownload;
        pendingDownload = null;
        if (target == null || bytes == null) {
            return;
        }
        try (OutputStream out = getContentResolver().openOutputStream(target, "wt")) {
            if (out == null) {
                throw new IOException("No output stream for " + target);
            }
            out.write(bytes);
            Toast.makeText(this, R.string.download_saved, Toast.LENGTH_SHORT).show();
        } catch (IOException | SecurityException error) {
            Log.w(TAG, "Saving download failed", error);
            Toast.makeText(this, R.string.download_failed, Toast.LENGTH_LONG).show();
        }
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
        if (details.url != null && isObsidianUri(details.url)) {
            ClipContext handoffContext = handoffContextForSession(session);
            handleSaveHandoff(details.url, handoffContext);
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

    private void handleSaveHandoff(String url, ClipContext suppliedContext) {
        runOnUiThread(() -> {
            if (handoffPending || url.equals(vaultCheckUrl)) {
                Log.d(TAG, "Ignoring duplicate Obsidian handoff callback");
                return;
            }
            ClipContext popupContext = suppliedContext != null
                    ? suppliedContext
                    : activePopupContext;
            ObsidianNoteTarget target = ObsidianNoteTarget.parseSaveUri(url);
            String vault = target != null ? target.vault() : null;
            if (vault == null || AppSettings.vaultFolderUri(this) == null) {
                launchSaveHandoff(url, popupContext);
                return;
            }
            // Obsidian opens without saving anything when the named vault
            // doesn't exist, so catch a vault name that doesn't match.
            vaultCheckUrl = url;
            notePresence.vaultNames(known -> {
                if (destroying) {
                    vaultCheckUrl = null;
                    return;
                }
                List<String> alternatives =
                        VaultNames.missingVaultAlternatives(vault, known);
                if (alternatives == null) {
                    vaultCheckUrl = null;
                    launchSaveHandoff(url, popupContext);
                } else {
                    Log.w(TAG, "Clip vault \"" + vault + "\" not among " + alternatives);
                    showVaultMissingDialog(vault, alternatives, () ->
                            launchSaveHandoff(url, popupContext));
                }
            });
        });
    }

    private void showVaultMissingDialog(
            String vault,
            List<String> existing,
            Runnable sendAnyway
    ) {
        if (isFinishing() || isDestroyed()) {
            vaultCheckUrl = null;
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(getString(R.string.vault_missing_title, vault))
                .setMessage(getString(
                        R.string.vault_missing_message,
                        vault,
                        String.join(", ", existing)
                ))
                .setPositiveButton(
                        R.string.vault_missing_open_settings,
                        (dialog, which) -> openClipperSettings()
                )
                .setNeutralButton(
                        R.string.vault_missing_send_anyway,
                        (dialog, which) -> sendAnyway.run()
                )
                .setNegativeButton(android.R.string.cancel, null)
                .setOnDismissListener(dialog -> vaultCheckUrl = null)
                .show();
        setStatus(getString(R.string.status_vault_missing), R.color.clipper_error);
    }

    /** Opens Obsidian with the save link and records the attempt in history. */
    private void launchSaveHandoff(String url, ClipContext popupContext) {
        if (handoffPending) {
            Log.d(TAG, "Ignoring duplicate Obsidian handoff callback");
            return;
        }
        ClipContext context = resolveHandoffContext(popupContext);
        if (context == null) {
            Log.w(TAG, "Ignoring stale or uncorrelated Obsidian handoff");
            return;
        }
        String historyEntryId = context.historyEntryId;
        ObsidianNoteTarget target = ObsidianNoteTarget.parseSaveUri(url);
        String handoffKey = (historyEntryId != null
                ? historyEntryId
                : "untracked-" + context.navigationGeneration)
                + "|"
                + (target != null
                ? target.handoffKey()
                : Integer.toHexString(url.hashCode()));
        if (handoffKey.equals(lastHandoffKey)) {
            Log.d(TAG, "Ignoring duplicate Obsidian handoff callback");
            return;
        }

        boolean trackSave = historyEntryId != null
                && target != null
                && target.handoffKey().getBytes(StandardCharsets.UTF_8).length
                <= ClipHistoryEntry.MAX_TARGET_UTF8_BYTES;
        String launchUrl = trackSave
                ? ClipCallbackContract.addSuccessCallback(url, historyEntryId)
                : url;
        handoffPending = true;
        pendingHandoffHistoryEntryId = historyEntryId;
        lastHandoffKey = handoffKey;
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(launchUrl));
            intent.setPackage(OBSIDIAN_PACKAGE);
            startActivity(intent);
            if (trackSave) {
                try {
                    historyRepository.markSent(historyEntryId, target);
                } catch (RuntimeException error) {
                    Log.e(TAG, "Could not persist Obsidian handoff", error);
                }
            }
            boolean isCurrentContext = isCurrentClipContext(context);
            if (isCurrentContext) {
                navigation.onSaveHandoff();
            }
            // Tear down the overlay deterministically in this UI turn. The
            // previous delayed View callback raced the Activity pause and
            // could leave a dead full-screen Gecko surface on return.
            if (contextMatches(popupContext, activePopupContext)) {
                discardPopup();
            }
            if (isCurrentContext) {
                setStatus(
                        getString(R.string.status_sent),
                        R.color.clipper_success
                );
            }
        } catch (ActivityNotFoundException | SecurityException error) {
            handoffPending = false;
            pendingHandoffHistoryEntryId = null;
            lastHandoffKey = null;
            if (isCurrentClipContext(context)) {
                setStatus("Obsidian is not installed", R.color.clipper_error);
                Toast.makeText(
                        this,
                        "No app is registered for obsidian: URLs.",
                        Toast.LENGTH_LONG
                ).show();
            }
        }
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
        if (context != null && !sameSourceUrl(context.sourceUrl, currentUrl)) {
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
        if (!isWebUrl(url)) {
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
        if (context == null
                || !navigation.isCurrent(context.navigationGeneration)
                || !sameSourceUrl(context.sourceUrl, navigation.currentUrl())
                || context.documentRevision != documentRevision) {
            return false;
        }
        if (context.historyEntryId == null) {
            return currentHistoryEntryId == null;
        }
        return context.historyEntryId.equals(currentHistoryEntryId);
    }

    private boolean isCurrentDocumentContext(ClipContext context) {
        return context != null
                && navigation.isCurrent(context.navigationGeneration)
                && sameSourceUrl(context.sourceUrl, navigation.currentUrl())
                && context.documentRevision == documentRevision;
    }

    private static boolean contextMatches(ClipContext left, ClipContext right) {
        if (left == null || right == null) {
            return left == right;
        }
        if (left.navigationGeneration != right.navigationGeneration) {
            return false;
        }
        if (!sameSourceUrl(left.sourceUrl, right.sourceUrl)) {
            return false;
        }
        if (left.documentRevision != right.documentRevision) {
            return false;
        }
        if (left.historyEntryId == null) {
            return right.historyEntryId == null;
        }
        return left.historyEntryId.equals(right.historyEntryId);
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
            clipperExtension.setMessageDelegate(null, NATIVE_APP);
        }
        // The clipper's port outlives this activity (the runtime is app-wide).
        // Close it so the bridge reconnects and the next activity (after a
        // theme change, for example) gets its own port.
        if (clipperPort != null) {
            clipperPort.setDelegate(null);
            clipperPort.disconnect();
            clipperPort = null;
        }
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

    /** Links the app handles itself and denies to Gecko. */
    private static boolean isAppLink(String url) {
        return url != null
                && (url.startsWith(HomePage.SCHEME) || isObsidianUri(url));
    }

    private static boolean isObsidianUri(String url) {
        return url != null
                && url.toLowerCase(Locale.ROOT).startsWith("obsidian:");
    }

    private static boolean isWebUrl(String url) {
        if (url == null) {
            return false;
        }
        String lower = url.toLowerCase(Locale.ROOT);
        return lower.startsWith("http://") || lower.startsWith("https://");
    }

    private static boolean sameSourceUrl(String left, String right) {
        if (left == null || right == null) {
            return left == right;
        }
        return left.equals(right);
    }

    private static final class ClipContext {
        private final String historyEntryId;
        private final long navigationGeneration;
        private final String sourceUrl;
        private final long documentRevision;

        private ClipContext(
                String historyEntryId,
                long navigationGeneration,
                String sourceUrl,
                long documentRevision
        ) {
            this.historyEntryId = historyEntryId;
            this.navigationGeneration = navigationGeneration;
            this.sourceUrl = sourceUrl;
            this.documentRevision = documentRevision;
        }
    }

    private int dp(int value) {
        return Math.round(
                value * getResources().getDisplayMetrics().density
        );
    }
}
