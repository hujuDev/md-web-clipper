package dev.huju.geckoclipper;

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
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.ComponentActivity;
import androidx.activity.OnBackPressedCallback;

import org.mozilla.geckoview.AllowOrDeny;
import org.mozilla.geckoview.GeckoResult;
import org.mozilla.geckoview.GeckoRuntime;
import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.GeckoView;
import org.mozilla.geckoview.WebExtension;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class MainActivity extends ComponentActivity implements
        WebExtension.ActionDelegate,
        WebExtension.TabDelegate,
        WebExtension.SessionTabDelegate {

    private static final String TAG = "MarkdownClipper";
    private static final String EXTENSION_ID = "gecko-clipper-mvp@huju.local";
    private static final String EXTENSION_LOCATION =
            "resource://android/assets/extensions/gecko-clipper/";
    private static final String STATE_CURRENT_URL = "current_url";
    private static final long AUTO_CLIP_SETTLE_MILLIS = 700;

    private GeckoRuntime runtime;
    private GeckoSession pageSession;
    private GeckoSession popupSession;
    private final List<GeckoSession> detachedSessions = new ArrayList<>();

    private GeckoView pageView;
    private GeckoView popupView;
    private View popupContainer;
    private EditText addressInput;
    private ProgressBar progress;
    private TextView status;
    private Button clipButton;
    private LinearLayout stateCard;
    private TextView stateTitle;
    private TextView stateMessage;
    private ProgressBar stateSpinner;
    private Button retryButton;

    private WebExtension clipperExtension;
    private WebExtension.Action defaultAction;
    private WebExtension.Action pageAction;

    private ClipNavigationCoordinator navigation;
    private boolean canGoBack;
    private boolean activityStarted;
    private boolean handoffPending;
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
                AUTO_CLIP_SETTLE_MILLIS
        );

        installBundledExtension();
        String restoredUrl = savedInstanceState != null
                ? savedInstanceState.getString(STATE_CURRENT_URL)
                : null;
        if (restoredUrl != null && !restoredUrl.isBlank()) {
            if (isWebUrl(restoredUrl)) {
                addressInput.setText(restoredUrl);
            }
            loadUrl(restoredUrl, false);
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
        super.onSaveInstanceState(outState);
    }

    @Override
    protected void onStart() {
        super.onStart();
        activityStarted = true;
        navigation.onHostStarted();
        ensurePageSessionReady();
        setPopupSessionActive(true);
        maybeAutoOpenClipper();
    }

    @Override
    protected void onResume() {
        super.onResume();
        ensurePageSessionReady();
        setPopupSessionActive(true);
        if (handoffPending) {
            hidePopup();
            handoffPending = false;
            setStatus(getString(R.string.status_sent), R.color.clipper_success);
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
        hidePopup();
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

        clipButton = primaryButton(getString(R.string.action_clip));
        clipButton.setEnabled(false);
        clipButton.setOnClickListener(view -> openClipper());
        header.addView(clipButton, new LinearLayout.LayoutParams(dp(92), dp(46)));
        root.addView(
                header,
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                )
        );

        LinearLayout toolbar = new LinearLayout(this);
        toolbar.setOrientation(LinearLayout.HORIZONTAL);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        toolbar.setPadding(dp(10), dp(4), dp(10), dp(10));

        Button backButton = secondaryButton("‹");
        backButton.setTextSize(24);
        backButton.setContentDescription(getString(R.string.action_back));
        backButton.setOnClickListener(view -> navigateBack());
        toolbar.addView(backButton, new LinearLayout.LayoutParams(dp(48), dp(48)));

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
        toolbar.addView(addressInput, addressParams);

        Button goButton = secondaryButton(getString(R.string.action_go));
        goButton.setOnClickListener(view -> loadTypedUrl());
        LinearLayout.LayoutParams goParams = new LinearLayout.LayoutParams(dp(54), dp(48));
        goParams.setMarginStart(dp(7));
        toolbar.addView(goButton, goParams);

        Button reloadButton = secondaryButton("↻");
        reloadButton.setTextSize(20);
        reloadButton.setContentDescription(getString(R.string.action_reload));
        reloadButton.setOnClickListener(view -> reloadCurrentPage());
        LinearLayout.LayoutParams reloadParams =
                new LinearLayout.LayoutParams(dp(48), dp(48));
        reloadParams.setMarginStart(dp(7));
        toolbar.addView(reloadButton, reloadParams);

        root.addView(
                toolbar,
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
        pageView = new GeckoView(this);
        browserFrame.addView(
                pageView,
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
        retryButton.setOnClickListener(view -> reloadCurrentPage());
        LinearLayout.LayoutParams retryParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(46)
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

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(16), dp(6), dp(10), dp(6));
        header.setBackgroundColor(getColor(R.color.clipper_surface_muted));

        TextView title = new TextView(this);
        title.setText(R.string.clipper_title);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextSize(17);
        title.setTextColor(getColor(R.color.clipper_text));
        header.addView(
                title,
                new LinearLayout.LayoutParams(0, dp(48), 1)
        );

        Button close = secondaryButton(getString(R.string.action_close));
        close.setOnClickListener(view -> hidePopup());
        header.addView(close, new LinearLayout.LayoutParams(dp(78), dp(46)));
        panel.addView(
                header,
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                )
        );

        popupView = new GeckoView(this);
        popupView.setViewBackend(GeckoView.BACKEND_TEXTURE_VIEW);
        panel.addView(
                popupView,
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        0,
                        1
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

    private GeckoSession createSession(boolean isPrimaryPage, long generation) {
        GeckoSession session = new GeckoSession();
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
                    hideBrowserState();
                    setStatus(getString(R.string.status_ready), R.color.clipper_text_muted);
                    updateClipButton();
                    maybeAutoOpenClipper();
                }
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
                    openObsidian(request.uri);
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
                    addressInput.setText(url);
                    navigation.updateCurrentUrl(generation, url);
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
                GeckoSession child = createDetachedSession();
                showSessionInPopup(child);
                return GeckoResult.fromValue(child);
            }
        });
        session.setProgressDelegate(new GeckoSession.ProgressDelegate() {
            @Override
            public void onPageStart(GeckoSession source, String url) {
                if (isCurrentPageCallback(source, generation)) {
                    navigation.onPageStarted(generation);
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
            hidePopup();
            return;
        }
        detachedSessions.remove(session);
        if (session != null && session.isOpen()) {
            session.close();
        }
    }

    private GeckoSession createDetachedSession() {
        GeckoSession session = createSession(false, -1);
        detachedSessions.add(session);
        if (clipperExtension != null) {
            registerSessionDelegates(session);
        }
        return session;
    }

    private void replacePageSession(long generation) {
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

        pageSession = createSession(true, generation);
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

    private void recoverPageSession() {
        String url = navigation.currentUrl();
        if (url == null || url.isBlank()) {
            showStartPage();
            return;
        }

        long generation = navigation.beginRecovery();
        Log.i(TAG, "Recovering generation=" + generation + "; url=" + url);
        pageAction = null;
        canGoBack = false;
        replacePageSession(generation);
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
        if (Intent.ACTION_SEND.equals(intent.getAction())) {
            CharSequence shared = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
            url = ShareUrlExtractor.firstWebUrl(shared);
        } else if (Intent.ACTION_VIEW.equals(intent.getAction())
                && intent.getData() != null) {
            String candidate = intent.getData().toString();
            if (isWebUrl(candidate)) {
                url = candidate;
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

        addressInput.setText(url);
        loadUrl(url, true);
    }

    private void showStartPage() {
        addressInput.setText("");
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
                + "<p>You can also paste a URL above and tap <code>Go</code>.</p>"
                + "</div></main>";
        loadUrl(
                "data:text/html;charset=utf-8," + Uri.encode(html),
                false
        );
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
        addressInput.setText(url);
        loadUrl(url, false);
    }

    private void reloadCurrentPage() {
        String typed = addressInput.getText().toString().trim();
        if (!typed.isEmpty()) {
            String lower = typed.toLowerCase(Locale.ROOT);
            String url = lower.startsWith("http://") || lower.startsWith("https://")
                    ? typed
                    : "https://" + typed;
            addressInput.setText(url);
            loadUrl(url, false);
            return;
        }

        String currentUrl = navigation.currentUrl();
        if (currentUrl != null && !currentUrl.isBlank()) {
            loadUrl(currentUrl, false);
        } else {
            showStartPage();
        }
    }

    private void loadUrl(String url, boolean requestAutoClip) {
        hidePopup();
        long generation = navigation.beginNavigation(url, requestAutoClip);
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
        replacePageSession(generation);
        pageSession.loadUri(url);
        updateClipButton();
    }

    private void maybeAutoOpenClipper() {
        if (navigation == null || !activityStarted) {
            return;
        }
        navigation.maybeScheduleAutoOpen(this::openClipper);
        updateClipButton();
    }

    private void openClipper() {
        if (pageSession == null || !pageSession.isOpen()) {
            setStatus(getString(R.string.status_restoring), R.color.clipper_error);
            recoverPageSession();
            return;
        }
        WebExtension.Action action = resolvedAction();
        if (!navigation.canClipManually() || !isActionEnabled(action)) {
            setStatus("Waiting for this page to finish preparing…", R.color.clipper_text_muted);
            return;
        }
        setStatus("Opening clipper…", R.color.clipper_text_muted);
        navigation.onClipperOpened();
        clipButton.setEnabled(false);
        action.click();
    }

    private WebExtension.Action resolvedAction() {
        if (pageAction != null && defaultAction != null) {
            return pageAction.withDefault(defaultAction);
        }
        return pageAction != null ? pageAction : defaultAction;
    }

    private void updateClipButton() {
        clipButton.setEnabled(
                navigation != null
                        && navigation.canClipManually()
                        && isActionEnabled(resolvedAction())
                        && popupContainer.getVisibility() != View.VISIBLE
        );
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
        if (popupContainer.getVisibility() == View.VISIBLE) {
            hidePopup();
            return null;
        }
        return createExtensionPopupSession();
    }

    @Override
    public GeckoResult<GeckoSession> onOpenPopup(
            WebExtension extension,
            WebExtension.Action action
    ) {
        if (popupContainer.getVisibility() == View.VISIBLE
                && popupSession != null
                && popupSession.isOpen()) {
            return GeckoResult.fromValue(popupSession);
        }
        return createExtensionPopupSession();
    }

    private GeckoResult<GeckoSession> createExtensionPopupSession() {
        hidePopup();
        popupSession = createSession(false, -1);
        registerSessionDelegates(popupSession);
        showSessionInPopup(popupSession);
        setStatus(getString(R.string.status_clipper_open), R.color.clipper_success);
        return GeckoResult.fromValue(popupSession);
    }

    private void showSessionInPopup(GeckoSession session) {
        GeckoSession old = popupView.releaseSession();
        if (old != null && old != session && old.isOpen()) {
            old.close();
        }
        detachedSessions.remove(session);
        popupSession = session;
        popupView.setSession(session);
        popupView.coverUntilFirstPaint(getColor(R.color.clipper_surface));
        setPopupSessionActive(activityStarted);
        popupContainer.setVisibility(View.VISIBLE);
        popupContainer.bringToFront();
        updateClipButton();
    }

    private void hidePopup() {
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
        updateClipButton();
    }

    @Override
    public GeckoResult<GeckoSession> onNewTab(
            WebExtension source,
            WebExtension.CreateTabDetails details
    ) {
        GeckoSession session = createDetachedSession();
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
            openObsidian(details.url);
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
            hidePopup();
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

    private void openObsidian(String url) {
        runOnUiThread(() -> {
            try {
                Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                startActivity(intent);
                navigation.onSaveHandoff();
                handoffPending = true;
                // Tear down the overlay deterministically in this UI turn. The
                // previous delayed View callback raced the Activity pause and
                // could leave a dead full-screen Gecko surface on return.
                hidePopup();
                setStatus(getString(R.string.status_sent), R.color.clipper_success);
            } catch (ActivityNotFoundException error) {
                handoffPending = false;
                setStatus("Obsidian is not installed", R.color.clipper_error);
                Toast.makeText(
                        this,
                        "No app is registered for obsidian: URLs.",
                        Toast.LENGTH_LONG
                ).show();
            }
        });
    }

    private void navigateBack() {
        if (popupContainer.getVisibility() == View.VISIBLE) {
            hidePopup();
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
        }
    }

    private void hideBrowserState() {
        stateCard.setVisibility(View.GONE);
    }

    @Override
    protected void onDestroy() {
        destroying = true;
        if (navigation != null) {
            navigation.cancel();
        }
        if (clipperExtension != null) {
            clipperExtension.setActionDelegate(null);
            clipperExtension.setTabDelegate(null);
        }
        hidePopup();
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

    private int dp(int value) {
        return Math.round(
                value * getResources().getDisplayMetrics().density
        );
    }
}
