package dev.huju.geckoclipper;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Color;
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

    private WebExtension clipperExtension;
    private WebExtension.Action defaultAction;
    private WebExtension.Action pageAction;

    private boolean pageLoaded;
    private boolean canGoBack;
    private boolean autoClipRequested;
    private boolean autoClipStarted;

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
        createPageSession();
        installBundledExtension();
        handleIntent(getIntent());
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
        root.setBackgroundColor(Color.rgb(245, 243, 255));

        LinearLayout toolbar = new LinearLayout(this);
        toolbar.setOrientation(LinearLayout.HORIZONTAL);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        toolbar.setPadding(dp(8), dp(6), dp(8), dp(6));

        Button backButton = toolbarButton("‹");
        backButton.setContentDescription("Back");
        backButton.setOnClickListener(view -> navigateBack());
        toolbar.addView(backButton, new LinearLayout.LayoutParams(dp(48), dp(48)));

        addressInput = new EditText(this);
        addressInput.setSingleLine(true);
        addressInput.setHint("Paste or share a web URL");
        addressInput.setTextSize(14);
        addressInput.setPadding(dp(12), 0, dp(12), 0);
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
                loadTypedUrl(false);
                return true;
            }
            return false;
        });
        toolbar.addView(
                addressInput,
                new LinearLayout.LayoutParams(0, dp(48), 1)
        );

        Button goButton = toolbarButton("Go");
        goButton.setOnClickListener(view -> loadTypedUrl(false));
        toolbar.addView(goButton, new LinearLayout.LayoutParams(dp(56), dp(48)));

        clipButton = toolbarButton("Clip");
        clipButton.setEnabled(false);
        clipButton.setTypeface(Typeface.DEFAULT_BOLD);
        clipButton.setOnClickListener(view -> openClipper());
        toolbar.addView(clipButton, new LinearLayout.LayoutParams(dp(68), dp(48)));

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
        pageView = new GeckoView(this);
        browserFrame.addView(
                pageView,
                new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                )
        );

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
        status.setTextColor(Color.rgb(58, 52, 79));
        status.setTextSize(12);
        status.setPadding(dp(12), dp(7), dp(12), dp(7));
        root.addView(
                status,
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                )
        );

        setContentView(root);
    }

    private View createPopupContainer() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(Color.WHITE);
        panel.setElevation(dp(16));

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(12), dp(4), dp(6), dp(4));
        header.setBackgroundColor(Color.rgb(238, 235, 255));

        TextView title = new TextView(this);
        title.setText(R.string.clipper_title);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextSize(16);
        title.setTextColor(Color.rgb(39, 32, 74));
        header.addView(
                title,
                new LinearLayout.LayoutParams(0, dp(48), 1)
        );

        Button close = toolbarButton("Close");
        close.setOnClickListener(view -> hidePopup());
        header.addView(close, new LinearLayout.LayoutParams(dp(76), dp(48)));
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

    private Button toolbarButton(String label) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextSize(13);
        button.setAllCaps(false);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setPadding(dp(6), 0, dp(6), 0);
        return button;
    }

    private void createPageSession() {
        pageSession = createSession(true);
        pageSession.setActive(true);
        runtime.getWebExtensionController().setTabActive(pageSession, true);
        pageView.setSession(pageSession);
    }

    private GeckoSession createSession(boolean isPrimaryPage) {
        GeckoSession session = new GeckoSession();
        session.setContentDelegate(new GeckoSession.ContentDelegate() {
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
                if (isPrimaryPage && url != null && isWebUrl(url)) {
                    addressInput.setText(url);
                }
            }

            @Override
            public void onCanGoBack(GeckoSession source, boolean value) {
                if (isPrimaryPage) {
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
                if (isPrimaryPage) {
                    pageLoaded = false;
                    progress.setProgress(5);
                    setStatus("Loading page…");
                }
            }

            @Override
            public void onProgressChange(GeckoSession source, int value) {
                if (isPrimaryPage) {
                    progress.setProgress(value);
                }
            }

            @Override
            public void onPageStop(GeckoSession source, boolean success) {
                if (isPrimaryPage) {
                    progress.setProgress(success ? 100 : 0);
                    pageLoaded = success;
                    setStatus(success
                            ? "Page ready"
                            : "Page failed to load");
                    maybeAutoOpenClipper();
                }
            }
        });
        session.open(runtime);
        return session;
    }

    private GeckoSession createDetachedSession() {
        GeckoSession session = createSession(false);
        detachedSessions.add(session);
        if (clipperExtension != null) {
            registerSessionDelegates(session);
        }
        return session;
    }

    private void installBundledExtension() {
        setStatus("Installing bundled clipper…");
        runtime.getWebExtensionController()
                .ensureBuiltIn(EXTENSION_LOCATION, EXTENSION_ID)
                .accept(
                        extension -> {
                            clipperExtension = extension;
                            extension.setActionDelegate(this);
                            extension.setTabDelegate(this);
                            registerSessionDelegates(pageSession);
                            setStatus("Clipper ready");
                            maybeAutoOpenClipper();
                        },
                        error -> {
                            Log.e(TAG, "Bundled extension installation failed", error);
                            setStatus("Clipper install failed: " + error.getMessage());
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
            autoClipRequested = url != null;
            autoClipStarted = false;
        } else if (Intent.ACTION_VIEW.equals(intent.getAction())
                && intent.getData() != null) {
            String candidate = intent.getData().toString();
            if (isWebUrl(candidate)) {
                url = candidate;
                autoClipRequested = true;
                autoClipStarted = false;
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
        loadUrl(url);
    }

    private void showStartPage() {
        autoClipRequested = false;
        autoClipStarted = false;
        String html = "<!doctype html><meta name=\"viewport\" "
                + "content=\"width=device-width,initial-scale=1\">"
                + "<style>body{font:18px system-ui;padding:36px;line-height:1.5;"
                + "color:#28223d;background:#faf9ff}h1{font-size:28px}"
                + "code{background:#eeeafd;padding:2px 5px;border-radius:4px}</style>"
                + "<h1>Markdown Clipper</h1>"
                + "<p>Share a link from any Android app and choose "
                + "<strong>Clip with Markdown Clipper</strong>.</p>"
                + "<p>The page will load in a persistent Gecko profile and the "
                + "bundled clipper will open automatically.</p>"
                + "<p>You can also paste a URL above and tap <code>Go</code>.</p>";
        pageSession.loadUri(
                "data:text/html;charset=utf-8," + Uri.encode(html)
        );
    }

    private void loadTypedUrl(boolean requestAutoClip) {
        String raw = addressInput.getText().toString().trim();
        if (raw.isEmpty()) {
            return;
        }
        String url = raw;
        if (!raw.toLowerCase(Locale.ROOT).startsWith("http://")
                && !raw.toLowerCase(Locale.ROOT).startsWith("https://")) {
            url = "https://" + raw;
        }
        autoClipRequested = requestAutoClip;
        autoClipStarted = false;
        loadUrl(url);
    }

    private void loadUrl(String url) {
        hidePopup();
        pageLoaded = false;
        progress.setProgress(0);
        setStatus("Loading shared URL…");
        pageSession.loadUri(url);
    }

    private void maybeAutoOpenClipper() {
        if (!autoClipRequested
                || autoClipStarted
                || !pageLoaded
                || resolvedAction() == null) {
            updateClipButton();
            return;
        }

        autoClipStarted = true;
        pageView.postDelayed(this::openClipper, 450);
    }

    private void openClipper() {
        WebExtension.Action action = resolvedAction();
        if (action == null) {
            setStatus("Clipper action is not ready yet");
            return;
        }
        setStatus("Opening clipper…");
        action.click();
    }

    private WebExtension.Action resolvedAction() {
        if (pageAction != null && defaultAction != null) {
            return pageAction.withDefault(defaultAction);
        }
        return pageAction != null ? pageAction : defaultAction;
    }

    private void updateClipButton() {
        clipButton.setEnabled(pageLoaded && resolvedAction() != null);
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
        } else if (session == pageSession) {
            pageAction = action;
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
                && popupSession != null) {
            return GeckoResult.fromValue(popupSession);
        }
        return createExtensionPopupSession();
    }

    private GeckoResult<GeckoSession> createExtensionPopupSession() {
        popupSession = createSession(false);
        registerSessionDelegates(popupSession);
        showSessionInPopup(popupSession);
        setStatus("Clipper open");
        return GeckoResult.fromValue(popupSession);
    }

    private void showSessionInPopup(GeckoSession session) {
        GeckoSession old = popupView.releaseSession();
        if (old != null && old != session) {
            detachedSessions.add(old);
        }
        popupSession = session;
        popupView.setSession(session);
        popupContainer.setVisibility(View.VISIBLE);
        popupContainer.bringToFront();
    }

    private void hidePopup() {
        if (popupContainer == null
                || popupContainer.getVisibility() != View.VISIBLE) {
            return;
        }
        popupContainer.setVisibility(View.GONE);
        GeckoSession released = popupView.releaseSession();
        if (released != null) {
            released.close();
            detachedSessions.remove(released);
        }
        popupSession = null;
        setStatus(pageLoaded ? "Page ready" : "Loading page…");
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
        setStatus("The clipper requested its settings page");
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
            session.close();
            return GeckoResult.allow();
        }
        return GeckoResult.deny();
    }

    private void openObsidian(String url) {
        runOnUiThread(() -> {
            try {
                Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                startActivity(intent);
                setStatus("Sent clip to Obsidian");
                popupView.postDelayed(this::hidePopup, 250);
            } catch (ActivityNotFoundException error) {
                setStatus("Obsidian is not installed");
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
        } else if (canGoBack) {
            pageSession.goBack();
        } else {
            finish();
        }
    }

    @Override
    protected void onDestroy() {
        if (popupView != null) {
            popupView.releaseSession();
        }
        if (pageView != null) {
            pageView.releaseSession();
        }
        if (popupSession != null && popupSession.isOpen()) {
            popupSession.close();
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

    private void setStatus(String message) {
        status.setText(message);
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
