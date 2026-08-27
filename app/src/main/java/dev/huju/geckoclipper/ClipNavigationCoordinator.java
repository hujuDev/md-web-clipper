package dev.huju.geckoclipper;

/**
 * Owns the asynchronous readiness state for one top-level clipping navigation.
 *
 * <p>Gecko callbacks and extension actions can arrive after a newer page has
 * started. Every callback is therefore correlated with a monotonically
 * increasing generation. The coordinator also owns the delayed auto-open task
 * so it can never leak from one shared page into the next.</p>
 */
final class ClipNavigationCoordinator {
    interface Scheduler {
        void postDelayed(Runnable runnable, long delayMillis);

        void removeCallbacks(Runnable runnable);
    }

    private final Scheduler scheduler;
    private final long settleDelayMillis;

    private long generation;
    private String currentUrl;
    private boolean autoClipRequested;
    private boolean autoClipScheduled;
    private boolean pageLoaded;
    private boolean firstContentfulPaint;
    private boolean pageActionReady;
    private boolean recoveryNeeded;
    private boolean hostStarted;
    private Runnable pendingAutoOpen;

    ClipNavigationCoordinator(Scheduler scheduler, long settleDelayMillis) {
        this.scheduler = scheduler;
        this.settleDelayMillis = settleDelayMillis;
    }

    long beginNavigation(String url, boolean requestAutoClip) {
        cancelPendingAutoOpen();
        generation++;
        currentUrl = url;
        autoClipRequested = requestAutoClip;
        autoClipScheduled = false;
        pageLoaded = false;
        firstContentfulPaint = false;
        pageActionReady = false;
        recoveryNeeded = false;
        return generation;
    }

    long beginRecovery() {
        boolean resumeAutoClip = autoClipRequested;
        return beginNavigation(currentUrl, resumeAutoClip);
    }

    long currentGeneration() {
        return generation;
    }

    String currentUrl() {
        return currentUrl;
    }

    void updateCurrentUrl(long callbackGeneration, String url) {
        if (isCurrent(callbackGeneration) && url != null && !url.isBlank()) {
            currentUrl = url;
        }
    }

    boolean isCurrent(long callbackGeneration) {
        return callbackGeneration == generation;
    }

    void onPageLoaded(long callbackGeneration, boolean success) {
        if (!isCurrent(callbackGeneration)) {
            return;
        }
        pageLoaded = success;
        if (!success) {
            firstContentfulPaint = false;
        }
    }

    void onPageStarted(long callbackGeneration) {
        if (!isCurrent(callbackGeneration)) {
            return;
        }
        cancelPendingAutoOpen();
        pageLoaded = false;
        firstContentfulPaint = false;
        pageActionReady = false;
    }

    void onFirstContentfulPaint(long callbackGeneration) {
        if (isCurrent(callbackGeneration)) {
            firstContentfulPaint = true;
        }
    }

    void onPaintStatusReset(long callbackGeneration) {
        if (!isCurrent(callbackGeneration)) {
            return;
        }
        cancelPendingAutoOpen();
        firstContentfulPaint = false;
    }

    void onPageActionReady(long callbackGeneration) {
        if (isCurrent(callbackGeneration)) {
            pageActionReady = true;
        }
    }

    void maybeScheduleAutoOpen(Runnable openClipper) {
        if (!canAutoOpen() || autoClipScheduled) {
            return;
        }

        autoClipScheduled = true;
        long scheduledGeneration = generation;
        pendingAutoOpen = () -> {
            pendingAutoOpen = null;
            autoClipScheduled = false;
            if (scheduledGeneration != generation
                    || !autoClipRequested
                    || !pageLoaded
                    || !firstContentfulPaint
                    || !pageActionReady
                    || !hostStarted) {
                return;
            }
            openClipper.run();
        };
        scheduler.postDelayed(pendingAutoOpen, settleDelayMillis);
    }

    boolean canAutoOpen() {
        return autoClipRequested
                && hasClipEligibleUrl()
                && pageLoaded
                && firstContentfulPaint
                && pageActionReady
                && hostStarted
                && !recoveryNeeded;
    }

    boolean canClipManually() {
        return hasClipEligibleUrl()
                && pageLoaded
                && firstContentfulPaint
                && pageActionReady
                && hostStarted
                && !recoveryNeeded;
    }

    void onSessionUnavailable(long callbackGeneration) {
        if (!isCurrent(callbackGeneration)) {
            return;
        }
        cancelPendingAutoOpen();
        pageLoaded = false;
        firstContentfulPaint = false;
        pageActionReady = false;
        recoveryNeeded = true;
    }

    boolean needsRecovery() {
        return recoveryNeeded;
    }

    void onSaveHandoff() {
        autoClipRequested = false;
        cancelPendingAutoOpen();
    }

    void onClipperOpened() {
        autoClipRequested = false;
        cancelPendingAutoOpen();
    }

    void onHostStopped() {
        hostStarted = false;
        cancelPendingAutoOpen();
    }

    void onHostStarted() {
        hostStarted = true;
    }

    void cancel() {
        cancelPendingAutoOpen();
        autoClipRequested = false;
        autoClipScheduled = false;
    }

    private void cancelPendingAutoOpen() {
        if (pendingAutoOpen != null) {
            scheduler.removeCallbacks(pendingAutoOpen);
            pendingAutoOpen = null;
        }
        autoClipScheduled = false;
    }

    private boolean hasClipEligibleUrl() {
        return currentUrl != null
                && (currentUrl.regionMatches(true, 0, "http://", 0, 7)
                || currentUrl.regionMatches(true, 0, "https://", 0, 8));
    }
}
