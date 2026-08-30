package dev.huju.geckoclipper;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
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
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import org.mozilla.geckoview.AllowOrDeny;
import org.mozilla.geckoview.GeckoResult;
import org.mozilla.geckoview.GeckoRuntime;
import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.GeckoView;
import org.mozilla.geckoview.WebExtension;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;

public final class MainActivity extends ComponentActivity implements
        WebExtension.ActionDelegate,
        WebExtension.TabDelegate,
        WebExtension.SessionTabDelegate {

    private static final String TAG = "MarkdownClipper";
    private static final String EXTENSION_ID = "gecko-clipper-mvp@huju.local";
    private static final String EXTENSION_LOCATION =
            "resource://android/assets/extensions/gecko-clipper/";
    private static final String OBSIDIAN_PACKAGE = "md.obsidian";
    private static final String STATE_CURRENT_URL = "current_url";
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
    private EditText addressInput;
    private LinearLayout websiteToolbar;
    private ProgressBar progress;
    private TextView status;
    private Button websiteButton;
    private Button clipButton;
    private ImageButton historyButton;
    private HistoryPanel historyPanel;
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
    private String currentPageTitle;
    private ClipContext pendingPopupContext;
    private ClipContext activePopupContext;
    private final Map<GeckoSession, ClipContext> sessionClipContexts =
            Collections.synchronizedMap(new WeakHashMap<>());
    private boolean canGoBack;
    private boolean activityStarted;
    private boolean handoffPending;
    private String pendingHandoffHistoryEntryId;
    private String lastHandoffKey;
    private Surface selectedSurface = Surface.WEBSITE;
    private long documentRevision;
    private long refreshGeneration = -1;
    private boolean destroying;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getOnBackPressedDispatcher().addCallback(
                this,
                new OnBackPressedCallback(true) {
                    @Override
                    public void handleOnBackPressed() {
                        navigateBack();
                    }
                }
        );
        runtime = ((ClipperApplication) getApplication()).getRuntime();
        historyRepository = ClipHistoryRepositories.create(this);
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
        if (restoredUrl != null && !restoredUrl.isBlank()) {
            if (isWebUrl(restoredUrl)) {
                setAddressText(restoredUrl);
            }
            loadPage(PageLoadRequest.preserve(restoredUrl, false));
        } else {
            handleIntent(getIntent());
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
            historyPanel.render(historyRepository.entries());
        }
        maybeAutoOpenClipper();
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
        discardPopup();
        handleIntent(intent);
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(getColor(R.color.clipper_background));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(16), dp(10), dp(12), dp(8));
        header.setBackgroundColor(getColor(R.color.clipper_background));

        LinearLayout brand = new LinearLayout(this);
        brand.setOrientation(LinearLayout.VERTICAL);
        TextView brandTitle = new TextView(this);
        brandTitle.setText(R.string.app_name);
        brandTitle.setTextColor(getColor(R.color.clipper_text));
        brandTitle.setTextSize(20);
        brandTitle.setTypeface(Typeface.DEFAULT_BOLD);
        brand.addView(brandTitle);

        TextView tagline = new TextView(this);
        tagline.setText(R.string.app_tagline);
        tagline.setTextColor(getColor(R.color.clipper_text_muted));
        tagline.setTextSize(12);
        brand.addView(tagline);
        header.addView(
                brand,
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1)
        );

        historyButton = new ImageButton(this);
        historyButton.setImageResource(R.drawable.ic_history);
        historyButton.setBackgroundResource(R.drawable.bg_button_secondary);
        historyButton.setContentDescription(getString(R.string.action_history));
        historyButton.setTooltipText(getString(R.string.action_history));
        historyButton.setPadding(dp(11), dp(11), dp(11), dp(11));
        historyButton.setOnClickListener(view -> showHistory());
        LinearLayout.LayoutParams historyParams =
                new LinearLayout.LayoutParams(dp(48), dp(48));
        header.addView(historyButton, historyParams);
        root.addView(
                header,
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                )
        );

        LinearLayout modeSwitch = new LinearLayout(this);
        modeSwitch.setOrientation(LinearLayout.HORIZONTAL);
        modeSwitch.setPadding(dp(4), dp(4), dp(4), dp(4));
        modeSwitch.setBackgroundResource(R.drawable.bg_mode_switch);

        websiteButton = secondaryButton(getString(R.string.action_website));
        websiteButton.setOnClickListener(view -> selectWebsiteSurface());
        modeSwitch.addView(
                websiteButton,
                new LinearLayout.LayoutParams(0, dp(48), 1)
        );

        clipButton = secondaryButton(getString(R.string.action_clip));
        clipButton.setEnabled(false);
        clipButton.setOnClickListener(view -> openClipper());
        LinearLayout.LayoutParams clipModeParams =
                new LinearLayout.LayoutParams(0, dp(48), 1);
        clipModeParams.setMarginStart(dp(4));
        modeSwitch.addView(clipButton, clipModeParams);

        LinearLayout.LayoutParams modeParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        );
        modeParams.setMargins(dp(12), 0, dp(12), dp(6));
        root.addView(modeSwitch, modeParams);

        websiteToolbar = new LinearLayout(this);
        websiteToolbar.setOrientation(LinearLayout.HORIZONTAL);
        websiteToolbar.setGravity(Gravity.CENTER_VERTICAL);
        websiteToolbar.setPadding(dp(10), dp(2), dp(10), dp(10));

        Button backButton = secondaryButton("‹");
        backButton.setTextSize(24);
        backButton.setContentDescription(getString(R.string.action_back));
        backButton.setOnClickListener(view -> navigateBack());
        websiteToolbar.addView(
                backButton,
                new LinearLayout.LayoutParams(dp(48), dp(48))
        );

        addressInput = new EditText(this);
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
                new LinearLayout.LayoutParams(0, dp(48), 1);
        addressParams.setMarginStart(dp(7));
        websiteToolbar.addView(addressInput, addressParams);

        Button reloadButton = secondaryButton("↻");
        reloadButton.setTextSize(20);
        reloadButton.setContentDescription(getString(R.string.action_reload));
        reloadButton.setOnClickListener(view -> refreshCurrentPage());
        LinearLayout.LayoutParams reloadParams =
                new LinearLayout.LayoutParams(dp(48), dp(48));
        reloadParams.setMarginStart(dp(7));
        websiteToolbar.addView(reloadButton, reloadParams);

        root.addView(
                websiteToolbar,
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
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
        });
        historyPanel.setVisibility(View.GONE);
        browserFrame.addView(
                historyPanel,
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

        status = new TextView(this);
        status.setText(R.string.status_starting);
        status.setTextColor(getColor(R.color.clipper_text_muted));
        status.setTextSize(12);
        status.setGravity(Gravity.CENTER_VERTICAL);
        status.setBackgroundResource(R.drawable.bg_status_bar);
        status.setPadding(dp(14), dp(8), dp(14), dp(8));
        root.addView(
                status,
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                )
        );

        setContentView(root);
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
        FrameLayout panel = new FrameLayout(this);
        panel.setBackgroundColor(getColor(R.color.clipper_surface));
        panel.setElevation(dp(16));

        popupView = new GeckoView(this);
        popupView.setViewBackend(GeckoView.BACKEND_TEXTURE_VIEW);
        panel.addView(
                popupView,
                new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                )
        );
        return panel;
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
        GeckoSession session = new GeckoSession();
        if (clipContext != null) {
            sessionClipContexts.put(session, clipContext);
        }
        session.setContentDelegate(new GeckoSession.ContentDelegate() {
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
                GeckoSession child = createDetachedSession(
                        contextForSession(source)
                );
                showSessionInPopup(child);
                return GeckoResult.fromValue(child);
            }
        });
        session.setProgressDelegate(new GeckoSession.ProgressDelegate() {
            @Override
            public void onPageStart(GeckoSession source, String url) {
                if (isCurrentPageCallback(source, generation)) {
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
                    progress.setProgress(5);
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
                    progress.setProgress(value);
                }
            }

            @Override
            public void onPageStop(GeckoSession source, boolean success) {
                if (isCurrentPageCallback(source, generation)) {
                    progress.setProgress(success ? 100 : 0);
                    navigation.onPageLoaded(generation, success);
                    finishPageRefresh(generation);
                    if (success) {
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
        session.open(runtime);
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
        String html = "<!doctype html><meta name=\"viewport\" "
                + "content=\"width=device-width,initial-scale=1\">"
                + "<style>body{font:17px system-ui;padding:34px;line-height:1.55;"
                + "color:#29243d;background:#fbfaff;margin:0}main{max-width:620px;"
                + "margin:auto}h1{font-size:30px;line-height:1.15;margin:0 0 14px}"
                + ".card{background:white;border:1px solid #d9d4eb;border-radius:18px;"
                + "padding:22px;box-shadow:0 8px 30px #35286b12}"
                + "strong{color:#5846c5}code{background:#efecff;padding:3px 6px;"
                + "border-radius:6px}</style><main><div class=\"card\">"
                + "<h1>Ready when you are</h1>"
                + "<p>Share a link from any Android app and choose "
                + "<strong>Clip with Markdown Clipper</strong>.</p>"
                + "<p>The page opens in a persistent private profile, then the "
                + "clipper prepares clean Markdown for Obsidian.</p>"
                + "<p>You can also paste a URL above and press Go on the keyboard.</p>"
                + "</div></main>";
        loadPage(PageLoadRequest.preserve(
                "data:text/html;charset=utf-8," + Uri.encode(html),
                false
        ));
    }

    private void loadTypedUrl() {
        String raw = addressInput.getText().toString().trim();
        if (raw.isEmpty()) {
            Toast.makeText(this, R.string.address_hint, Toast.LENGTH_SHORT).show();
            return;
        }
        String lower = raw.toLowerCase(Locale.ROOT);
        String url = lower.startsWith("http://") || lower.startsWith("https://")
                ? raw
                : "https://" + raw;
        setAddressText(url);
        loadPage(PageLoadRequest.recorded(url, false, Origin.TYPED));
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
                request.autoClipRequested()
        );
        pageAction = null;
        canGoBack = false;
        progress.setProgress(0);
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
        navigation.maybeScheduleAutoOpen(this::openClipper);
        updateClipButton();
    }

    private void selectWebsiteSurface() {
        hideHistory();
        selectedSurface = Surface.WEBSITE;
        setPopupSessionActive(false);
        updateClipButton();
    }

    private void openClipper() {
        hideHistory();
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

    private void updateClipButton() {
        if (clipButton == null || websiteButton == null) {
            return;
        }

        boolean historyVisible = historyPanel != null
                && historyPanel.getVisibility() == View.VISIBLE;
        boolean popupReady = isPopupReady();
        boolean clipVisible = selectedSurface == Surface.CLIP
                && popupReady
                && !historyVisible;
        boolean canOpenClip = navigation != null
                && navigation.canClipManually()
                && isActionEnabled(resolvedAction());

        popupContainer.setVisibility(clipVisible ? View.VISIBLE : View.GONE);
        setPopupSessionActive(activityStarted && clipVisible);
        if (clipVisible) {
            popupContainer.bringToFront();
        }

        boolean websiteSelected = selectedSurface == Surface.WEBSITE;
        styleModeButton(websiteButton, websiteSelected);
        styleModeButton(clipButton, !websiteSelected);
        websiteButton.setSelected(websiteSelected);
        clipButton.setSelected(!websiteSelected);
        clipButton.setEnabled(popupReady || canOpenClip);
        clipButton.setAlpha(clipButton.isEnabled() ? 1f : 0.5f);

        websiteToolbar.setVisibility(websiteSelected ? View.VISIBLE : View.GONE);
        progress.setVisibility(websiteSelected ? View.VISIBLE : View.GONE);
        boolean canPullRefresh = websiteSelected
                && !historyVisible
                && navigation != null
                && isWebUrl(navigation.currentUrl())
                && (stateCard.getVisibility() != View.VISIBLE
                || pageRefresh.isRefreshing());
        pageRefresh.setEnabled(canPullRefresh);
        pageRefresh.setImportantForAccessibility(
                websiteSelected && !historyVisible
                        ? View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                        : View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        );
        stateCard.setImportantForAccessibility(
                websiteSelected && !historyVisible
                        ? View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                        : View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        );
        popupContainer.setImportantForAccessibility(
                clipVisible
                        ? View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                        : View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        );
    }

    private void styleModeButton(Button button, boolean selected) {
        button.setBackgroundResource(
                selected
                        ? R.drawable.bg_button_primary
                        : R.drawable.bg_button_secondary
        );
        button.setTextColor(getColor(
                selected ? android.R.color.white : R.color.clipper_text
        ));
        button.setTypeface(selected ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        button.setElevation(selected ? dp(2) : 0);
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

    private void showSessionInPopup(GeckoSession session) {
        attachSessionToPopup(session, true);
    }

    private void attachSessionToPopup(GeckoSession session, boolean show) {
        if (show) {
            hideHistory();
        }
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
        historyPanel.render(historyRepository.entries());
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
                            historyPanel.render(historyRepository.entries());
                        }
                )
                .show();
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
        GeckoSession session = createDetachedSession(clipContext);
        showSessionInPopup(session);
        return GeckoResult.fromValue(session);
    }

    @Override
    public void onOpenOptionsPage(WebExtension source) {
        setStatus("Opening clipper settings…", R.color.clipper_text_muted);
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
            if (handoffPending) {
                Log.d(TAG, "Ignoring duplicate Obsidian handoff callback");
                return;
            }

            ClipContext popupContext = suppliedContext != null
                    ? suppliedContext
                    : activePopupContext;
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
        });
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
        if (historyPanel.getVisibility() == View.VISIBLE) {
            hideHistory();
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
        status.setText(message);
        status.setTextColor(getColor(colorResource));
        Log.d(TAG, message);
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
