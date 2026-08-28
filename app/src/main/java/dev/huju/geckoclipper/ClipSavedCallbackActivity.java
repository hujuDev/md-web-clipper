package dev.huju.geckoclipper;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;

import java.util.List;

/** Receives Obsidian's x-success response without pulling the user out of Obsidian. */
public final class ClipSavedCallbackActivity extends Activity {
    private static final String TAG = "MarkdownClipper";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        handleCallback(getIntent());
        finish();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleCallback(intent);
        finish();
    }

    private void handleCallback(Intent intent) {
        if (intent == null || !Intent.ACTION_VIEW.equals(intent.getAction())) {
            return;
        }
        Uri data = intent.getData();
        if (data == null
                || !ClipCallbackContract.SCHEME.equalsIgnoreCase(data.getScheme())
                || !ClipCallbackContract.SAVED_HOST.equalsIgnoreCase(data.getHost())) {
            return;
        }

        List<String> pathSegments = data.getPathSegments();
        if (pathSegments.size() != 1 || pathSegments.get(0).isBlank()) {
            return;
        }
        String entryId = pathSegments.get(0);
        ObsidianNoteTarget actualTarget = ObsidianNoteTarget.parseOpenUri(
                data.getQueryParameter("url")
        );
        if (actualTarget == null) {
            Log.w(TAG, "Ignoring Obsidian callback without a safe note target");
            return;
        }

        final boolean changed;
        try {
            changed = ClipHistoryRepositories.create(this).markSaved(
                    entryId,
                    actualTarget
            );
        } catch (RuntimeException error) {
            Log.e(TAG, "Could not persist Obsidian save callback", error);
            return;
        }
        Log.d(TAG, changed
                ? "Confirmed saved Obsidian note in clip history"
                : "Ignored stale or duplicate Obsidian save callback");
    }
}
